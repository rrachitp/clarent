package dev.rrachitp.mtl

import android.app.Application
import android.os.StrictMode
import dagger.hilt.android.HiltAndroidApp
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.logging.AppLogging
import javax.inject.Inject

@HiltAndroidApp
class MtlApplication : Application() {
    @Inject lateinit var appLogging: AppLogging

    override fun onCreate() {
        if (BuildConfig.DEBUG) enableStrictMode()
        super.onCreate()
        appLogging.install()
        Log.i(TAG, "app started version=${BuildConfig.VERSION_NAME} debug=${BuildConfig.DEBUG}")
    }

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
