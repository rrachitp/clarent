package dev.rrachitp.mtl.pipeline.queue

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.data.DataStoreBackgroundSettings
import dev.rrachitp.mtl.core.data.DataStoreTranslationSettings
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.StoredJob
import dev.rrachitp.mtl.core.database.ChapterEntity
import dev.rrachitp.mtl.core.database.MtlDatabase
import dev.rrachitp.mtl.core.database.SeriesEntity
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.DeviceState
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.pipeline.JobResult
import dev.rrachitp.mtl.pipeline.JobWork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** M11.runner: one chapter after the other, whoever runs it, and every way to stop. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class QueueRunnerTest {
    private val db = MtlDatabase.build(InstrumentationRegistry.getInstrumentation().targetContext, name = null)
    private val store = QueueStore(db)
    private val background = DataStoreBackgroundSettings(MemoryPreferences()) { 0 }

    @Volatile private var device = DeviceState()
    private val conditions =
        object : DeviceConditions {
            override fun now() = device

            override val changes: Flow<DeviceState> get() = flowOf(device)
        }

    private inner class Work(
        val block: suspend (StoredJob, suspend () -> QueueBlock?) -> JobResult = { _, _ -> JobResult.Done(0) },
    ) : JobWork {
        val done = ArrayList<Long>()

        override suspend fun run(
            job: StoredJob,
            block: suspend () -> QueueBlock?,
        ): JobResult {
            done += job.chapterId
            return this.block(job, block)
        }

        override suspend fun cleanUp(neededChapters: Set<Long>) = Unit
    }

    private fun runner(work: JobWork) = QueueRunner(store, work, conditions, background, DataStoreTranslationSettings(MemoryPreferences()), { "test" }, 20.milliseconds)

    private suspend fun chapters(n: Int): List<Long> {
        val s = db.library().insertSeries(SeriesEntity(0, "S", "S", "S", "S", "ja", "S", 0, 0, 0, 0, 0, 0, null, null, 0, 0))
        return (1..n).map { db.library().insertChapter(ChapterEntity(0, s, "c$it", "CBZ", "c$it", 1, 1, "c$it", it.toDouble(), null, null, 4, null, false)) }
    }

    private suspend fun states() = store.jobs.first().map { it.state }

    private suspend fun until(condition: suspend () -> Boolean) = withTimeout(10.seconds) { while (!condition()) delay(5) }

    @After
    fun close() = db.close()

    @Test
    fun theQueueIsWorkedOff() = runBlocking<Unit> {
        val c = chapters(4)
        store.add(c)
        val work = Work { job, _ ->
            if (job.chapterId == c[1]) {
                JobResult.Failed(JobProblem.STORAGE_FULL, null)
            } else if (job.chapterId == c[2]) {
                error("a bug")
            } else {
                JobResult.Done(1)
            }
        }
        assertThat(runner(work).run()).isEqualTo(RunReport(RunEnd.Empty, done = 2, failed = 2))
        assertThat(work.done).isEqualTo(c)
        assertThat(store.jobs.first().map { it.problem }).containsExactly(null, JobProblem.STORAGE_FULL, JobProblem.INTERNAL, null).inOrder()
    }

    @Test
    fun theUserStopsOneJobAndTheNextOneStarts() = runBlocking<Unit> {
        val c = chapters(2)
        store.add(c)
        val started = CompletableDeferred<Unit>()
        val runner =
            runner(
                Work { job, _ ->
                    if (job.chapterId == c[0]) {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                    JobResult.Done(0)
                },
            )
        val run = async(Dispatchers.Default) { runner.run() }
        started.await()
        val id = store.jobs.first().first().id
        store.dismiss(id)
        runner.stop(id)
        assertThat(run.await()).isEqualTo(RunReport(RunEnd.Empty, done = 1))
        assertThat(states()).containsExactly(JobState.DONE)
    }

    @Test
    fun stoppedFromOutsideTheJobKeepsItsPlace() = runBlocking<Unit> {
        store.add(chapters(2))
        val started = CompletableDeferred<Unit>()
        val runner =
            runner(
                Work { _, _ ->
                    started.complete(Unit)
                    awaitCancellation()
                },
            )
        val run = launch(Dispatchers.Default) { runner.run() }
        started.await()
        run.cancelAndJoin()
        assertThat(states()).containsExactly(JobState.QUEUED, JobState.QUEUED)
        assertThat(runner.isRunning).isFalse()
    }

    /** The service takes the queue over from the worker, never the other way round. */
    @Test
    fun theServiceTakesOver() = runBlocking<Unit> {
        store.add(chapters(1))
        var runs = 0
        val started = CompletableDeferred<Unit>()
        val runner =
            runner(
                Work { _, _ ->
                    if (runs++ == 0) {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                    JobResult.Done(0)
                },
            )
        val worker = async(Dispatchers.Default) { runner.run() }
        started.await()
        assertThat(runner.run()).isEqualTo(RunReport(RunEnd.Busy))
        assertThat(runner.takeOver(1.seconds)).isEqualTo(RunReport(RunEnd.Empty, done = 1))
        assertThat(worker.await()).isEqualTo(RunReport(RunEnd.Busy))
        assertThat(runs).isEqualTo(2)
    }

    @Test
    fun aHotPhoneIsWaitedForAndALowBatteryIsNot() = runBlocking<Unit> {
        store.add(chapters(1))
        device = DeviceState(thermal = 3)
        val work = Work()
        val runner = runner(work)
        assertThat(runner.run()).isEqualTo(RunReport(RunEnd.Blocked(QueueBlock.HOT)))
        val run = async(Dispatchers.Default) { runner.run(1.minutes) }
        until { runner.isCooling }
        // Cooler, but not cool enough to go on.
        device = DeviceState(thermal = 2)
        delay(100)
        assertThat(work.done).isEmpty()
        device = DeviceState(thermal = 1)
        assertThat(run.await().done).isEqualTo(1)

        store.add(chapters2())
        device = DeviceState(batteryPercent = 10)
        assertThat(runner.run(1.minutes).end).isEqualTo(RunEnd.Blocked(QueueBlock.BATTERY_LOW))
        device = DeviceState(batteryPercent = 80)
        background.setChargingOnly(true)
        assertThat(runner.run(1.minutes).end).isEqualTo(RunEnd.Blocked(QueueBlock.NOT_CHARGING))
        assertThat(states()).containsExactly(JobState.DONE, JobState.QUEUED)
    }

    private suspend fun chapters2(): List<Long> {
        val s = db.library().allSeries().first().id
        return listOf(db.library().insertChapter(ChapterEntity(0, s, "x", "CBZ", "x", 1, 1, "x", 9.0, null, null, 4, null, false)))
    }

    /** It gets hot in the middle of a chapter: the job goes back, the run waits, and the same job goes on. */
    @Test
    fun heatInsideAChapter() = runBlocking<Unit> {
        store.add(chapters(1))
        var runs = 0
        val runner =
            runner(
                Work { _, block ->
                    if (runs++ == 0) device = DeviceState(thermal = 4)
                    block()?.let { JobResult.Blocked(it) } ?: JobResult.Done(0)
                },
            )
        val run = async(Dispatchers.Default) { runner.run(1.minutes) }
        until { runner.isCooling }
        assertThat(states()).containsExactly(JobState.QUEUED)
        device = DeviceState()
        assertThat(run.await()).isEqualTo(RunReport(RunEnd.Empty, done = 1))
        assertThat(runs).isEqualTo(2)
    }

    @Test
    fun waitingJobsAreTriedAgainOrReported() = runBlocking<Unit> {
        store.add(chapters(1))
        var runs = 0
        val runner = runner(Work { _, _ -> if (runs++ == 0) JobResult.Wait(JobProblem.NO_CONNECTION, null, 2.minutes) else JobResult.Done(0) })
        val end = runner.run().end as RunEnd.Later
        assertThat(end.needsConnection).isTrue()
        assertThat(end.after).isGreaterThan(1.minutes)
        // The user opens the app: tried at once.
        store.dontWait()
        assertThat(runner.run().done).isEqualTo(1)
    }

    @Test
    fun newWorkWakesAWaitingRun() = runBlocking<Unit> {
        val c = chapters(2)
        store.add(c.take(1))
        val runner = runner(Work { job, _ -> if (job.chapterId == c[0]) JobResult.Wait(JobProblem.SERVICE_BUSY, null, 1.minutes) else JobResult.Done(0) })
        val run = async(Dispatchers.Default) { runner.run(5.minutes) }
        until { store.jobs.first().first().problem == JobProblem.SERVICE_BUSY }
        store.add(c.drop(1))
        runner.wake()
        until { states().contains(JobState.DONE) }
        run.cancelAndJoin()
    }

    @Test
    fun aJobWhoseAppDiedGoesOn() = runBlocking<Unit> {
        store.add(chapters(1))
        store.take()
        assertThat(states()).containsExactly(JobState.RUNNING)
        assertThat(runner(Work()).run().done).isEqualTo(1)
    }
}
