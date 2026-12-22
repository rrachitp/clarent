package dev.rrachitp.mtl.pipeline.queue

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.data.ApplicationScope
import dev.rrachitp.mtl.core.data.BackgroundSettingsRepository
import dev.rrachitp.mtl.core.data.ChapterSource
import dev.rrachitp.mtl.core.data.LibraryRepository
import dev.rrachitp.mtl.core.data.QueueStore
import dev.rrachitp.mtl.core.data.TranslationQueue
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.JobProblem
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.QueueBlock
import dev.rrachitp.mtl.core.model.QueueJob
import dev.rrachitp.mtl.core.model.QueueRules
import dev.rrachitp.mtl.core.model.ScanState
import dev.rrachitp.mtl.pipeline.ChapterJob
import dev.rrachitp.mtl.pipeline.DefaultPageStages
import dev.rrachitp.mtl.pipeline.JobFolder
import dev.rrachitp.mtl.pipeline.JobWork
import dev.rrachitp.mtl.pipeline.PageStages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultTranslationQueue
@Inject
constructor(
    private val store: QueueStore,
    private val runner: QueueRunner,
    private val scheduler: QueueScheduler,
    private val source: ChapterSource,
    private val stages: PageStages,
    private val background: BackgroundSettingsRepository,
    private val library: LibraryRepository,
    conditions: DeviceConditions,
    translation: TranslationSettingsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) : TranslationQueue {
    override val jobs: Flow<List<QueueJob>> = store.jobs

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val block: Flow<QueueBlock?> =
        store.jobs
            .map { list -> list.any { it.state == JobState.QUEUED } && list.none { it.state == JobState.RUNNING } }
            .distinctUntilChanged()
            // The phone is watched only while the answer matters.
            .flatMapLatest { idle ->
                if (idle) combine(conditions.changes, background.settings, translation.route) { d, s, r -> QueueRules.block(d, s, r, wasHot = runner.isCooling) } else flowOf(null)
            }.distinctUntilChanged()

    override suspend fun translate(chapterIds: Collection<Long>): JobProblem? {
        if (!source.canWrite()) return JobProblem.NO_WRITE_ACCESS
        stages.missing()?.let { return it }
        val added = store.add(chapterIds)
        Log.i(TAG, "$added chapter(s) added")
        if (added > 0) scheduler.start()
        return null
    }

    override suspend fun cancel(jobId: Long) {
        // First the mark, then the stop: the runner puts a stopped job back only if nobody dismissed it.
        store.dismiss(jobId)
        runner.stop(jobId)
    }

    override suspend fun cancelAll() = store.active().forEach { cancel(it) }

    override suspend fun retry(jobId: Long) {
        store.retry(jobId)
        scheduler.start()
    }

    override suspend fun clearFinished() = store.clearFinished()

    override fun resume() {
        scope.launch {
            store.dontWait()
            if (store.active().isNotEmpty()) scheduler.start()
        }
    }

    override suspend fun autoTranslateChanged() = scheduler.lookForDownloads(store.autoTranslates(background.settings.first()))

    private val attached = AtomicBoolean()

    override fun attach() {
        if (!attached.compareAndSet(false, true)) return
        resume()
        scope.launch {
            // Every scan, also the ones that a pull or the start of the app began.
            library.scanState.map { (it as? ScanState.Done)?.finishedAt }.distinctUntilChanged().collect { finished ->
                if (finished == null) return@collect
                val added = store.addNew(background.settings.first())
                if (added > 0) {
                    Log.i(TAG, "auto-translate: $added new chapter(s)")
                    scheduler.start()
                }
            }
        }
    }

    private companion object {
        const val TAG = "Queue"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class QueueModule {
    @Binds
    abstract fun queue(impl: DefaultTranslationQueue): TranslationQueue

    @Binds
    abstract fun scheduler(impl: AndroidQueueScheduler): QueueScheduler

    @Binds
    abstract fun conditions(impl: AndroidDeviceConditions): DeviceConditions

    @Binds
    abstract fun exits(impl: AndroidExitReasons): ExitReasons

    @Binds
    abstract fun stages(impl: DefaultPageStages): PageStages

    @Binds
    abstract fun work(impl: ChapterJob): JobWork

    companion object {
        /** The app's data folder as a plain path: no disk access while Hilt builds this on the main thread. */
        @Provides
        @Singleton
        fun jobFolder(
            @ApplicationContext context: Context,
        ): JobFolder = JobFolder(File(context.applicationInfo.dataDir, "no_backup/jobs"))
    }
}
