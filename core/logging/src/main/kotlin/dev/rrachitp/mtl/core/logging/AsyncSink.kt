package dev.rrachitp.mtl.core.logging

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Moves writes to one background thread so callers (including the UI thread) never block on disk I/O.
 * The queue is bounded ([capacity]); when it is full the newest entry is dropped and counted in [dropped],
 * so logging can never use unbounded memory.
 */
class AsyncSink(
    private val delegate: LogSink,
    capacity: Int = 4_096,
    threadName: String = "log-writer",
) : LogSink {
    private sealed interface Item {
        data class Write(
            val entry: LogEntry,
        ) : Item

        data class Flush(
            val done: CountDownLatch,
        ) : Item
    }

    private val queue = ArrayBlockingQueue<Item>(capacity)
    val dropped = AtomicLong(0)

    private val worker =
        Thread({
            while (true) {
                val item: Item = queue.take()
                when (item) {
                    is Item.Write ->
                        try {
                            delegate.write(item.entry)
                        } catch (_: Throwable) {
                            // keep the writer alive
                        }

                    is Item.Flush -> {
                        try {
                            delegate.flush()
                        } catch (_: Throwable) {
                            // ignore
                        }
                        item.done.countDown()
                    }
                }
            }
        }, threadName).apply {
            isDaemon = true
            start()
        }

    override fun write(entry: LogEntry) {
        if (!queue.offer(Item.Write(entry))) dropped.incrementAndGet()
    }

    /** Waits (up to [timeoutMs]) until everything queued so far is written and flushed. */
    fun flush(timeoutMs: Long): Boolean {
        val done = CountDownLatch(1)
        if (!queue.offer(Item.Flush(done), timeoutMs, TimeUnit.MILLISECONDS)) return false
        return done.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    override fun flush() {
        flush(2_000)
    }

    val isAlive: Boolean get() = worker.isAlive
}
