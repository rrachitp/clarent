package dev.rrachitp.mtl.core.common

import java.time.Instant

/** Wall-clock source. Inject it instead of calling System.currentTimeMillis() so tests can fix the time. */
fun interface Clock {
    fun now(): Instant

    companion object {
        val System: Clock = Clock { Instant.now() }
    }
}
