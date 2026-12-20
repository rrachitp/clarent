package dev.rrachitp.mtl.core.logging

/** Keeps the last [capacity] entries in memory for the in-app Logs screen. */
class RingBufferSink(
    private val capacity: Int = 2_000,
) : LogSink {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val buffer = ArrayDeque<LogEntry>(capacity)

    @Synchronized
    override fun write(entry: LogEntry) {
        if (buffer.size == capacity) buffer.removeFirst()
        buffer.addLast(entry)
    }

    @Synchronized
    fun snapshot(): List<LogEntry> = buffer.toList()

    @Synchronized
    fun clear() = buffer.clear()
}
