package dev.rrachitp.mtl

import android.app.Application
import android.os.StrictMode
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.logging.AppLogging
import dev.rrachitp.mtl.ml.runtime.memory.AndroidMemoryBudget
import javax.inject.Inject

@HiltAndroidApp
class MtlApplication :
    Application(),
    Configuration.Provider {
    @Inject lateinit var appLogging: AppLogging

    @Inject lateinit var memoryBudget: AndroidMemoryBudget

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override fun onCreate() {
        if (BuildConfig.DEBUG) enableStrictMode()
        super.onCreate()
        appLogging.install()
        memoryBudget.install()
        Log.i(TAG, "app started version=${BuildConfig.VERSION_NAME} debug=${BuildConfig.DEBUG}")
    }

    /**
     * WorkManager starts on demand with Hilt-injected workers (model downloads, M04). The default start-up
     * initializer is removed in the manifest, so nothing opens WorkManager's database at app start.
     */
    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(workerFactory)
                .setMinimumLoggingLevel(if (BuildConfig.DEBUG) android.util.Log.INFO else android.util.Log.ERROR)
                .build()

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy
                .Builder()
                .detectAll()
                .penaltyLog()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy
                .Builder()
                .detectLeakedClosableObjects()
                .detectLeakedRegistrationObjects()
                .detectActivityLeaks()
                .penaltyLog()
                .build(),
        )
    }

    private companion object {
        const val TAG = "App"
    }
}
