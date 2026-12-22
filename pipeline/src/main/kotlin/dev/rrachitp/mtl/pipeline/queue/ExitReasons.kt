package dev.rrachitp.mtl.pipeline.queue

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Why the app's process ended last time, for the log: since Android 17 the system also ends apps that use too much memory. */
fun interface ExitReasons {
    fun last(): String
}

class AndroidExitReasons
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) : ExitReasons {
    override fun last(): String {
        val info = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return "reason unknown"
        val reason =
            when (info.reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                ApplicationExitInfo.REASON_CRASH -> "crash"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                ApplicationExitInfo.REASON_ANR -> "not responding"
                ApplicationExitInfo.REASON_SIGNALED -> "signal ${info.status}"
                ApplicationExitInfo.REASON_USER_REQUESTED -> "user"
                else -> "reason ${info.reason}"
            }
        return listOfNotNull(reason, info.description?.take(80)).joinToString(", ") + ", PSS ${info.pss / 1024} MB"
    }
}
