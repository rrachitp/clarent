package dev.rrachitp.mtl.core.common

/**
 * Owns a group of [AutoCloseable] resources (native model sessions, bitmaps, streams) and closes them in
 * reverse order. Every native resource in the app must have exactly one owner (DESIGN.md §6).
 *
 * Closing continues even if one resource throws; the first error is rethrown with the others suppressed.
 */
class ResourceScope : AutoCloseable {
    private val resources = ArrayDeque<AutoCloseable>()
    private var closed = false

    @Synchronized
    fun <T : AutoCloseable> own(resource: T): T {
        check(!closed) { "ResourceScope is already closed" }
        resources.addLast(resource)
        return resource
    }

    @get:Synchronized
    val size: Int get() = resources.size

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        var first: Throwable? = null
        while (resources.isNotEmpty()) {
            val resource = resources.removeLast()
            try {
                resource.close()
            } catch (t: Throwable) {
                if (first == null) first = t else first.addSuppressed(t)
            }
        }
        first?.let { throw it }
    }
}

/** Runs [block] with a fresh [ResourceScope] that is always closed afterwards. */
inline fun <R> resourceScope(block: (ResourceScope) -> R): R = ResourceScope().use(block)
