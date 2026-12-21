package dev.rrachitp.mtl.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.rrachitp.mtl.core.logging.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A call was stopped because the user switched offline mode on. */
class OfflineException : IOException("offline mode is on")

/**
 * The global offline switch (More > Offline mode, ROADMAP M07). While it is on, no request leaves the phone: new calls
 * fail with [OfflineException] before a connection is made, and calls that are running are cancelled.
 */
interface OfflineMode {
    val enabled: Flow<Boolean>

    suspend fun set(on: Boolean)

    /** The saved choice right now. Reads the settings, so never call it on the main thread. */
    fun isOn(): Boolean
}

/** Keeps the switch in the app's settings and guards every call of the clients it makes. */
class DataStoreOfflineMode(
    private val store: DataStore<Preferences>,
) : OfflineMode {
    private val active: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    override val enabled: Flow<Boolean> =
        store.data
            .map { it[KEY] ?: false }
            .catch { e ->
                // Settings that can't be read might say "offline": stay off the network rather than guess.
                if (e is IOException) emit(true) else throw e
            }.distinctUntilChanged()

    override suspend fun set(on: Boolean) {
        store.edit { it[KEY] = on }
        // Saved first, then cancelled: a call that starts in between sees the new value in the interceptor.
        if (on) active.toList().forEach { it.cancel() }
        Log.i(TAG, "offline mode ${if (on) "on" else "off"}")
    }

    override fun isOn(): Boolean = runBlocking { enabled.first() }

    private val interceptor = Interceptor { chain ->
        if (isOn()) throw OfflineException()
        chain.proceed(chain.request())
    }

    /** Counts a call as running until its response body is read or closed, so long downloads are cancelled too. */
    private val tracker =
        object : EventListener() {
            override fun callStart(call: Call) {
                active += call
            }

            override fun callEnd(call: Call) {
                active -= call
            }

            override fun callFailed(
                call: Call,
                ioe: IOException,
            ) {
                active -= call
            }
        }

    /** The app's HTTP client. Derive others with `newBuilder()`; they keep the guard. */
    fun client(configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient = OkHttpClient
        .Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .apply(configure)
        .addInterceptor(interceptor)
        // Again per network request, so a redirect or retry can't slip out after the switch.
        .addNetworkInterceptor { chain: Interceptor.Chain -> guard(chain) }
        .eventListener(tracker)
        .build()

    private fun guard(chain: Interceptor.Chain): Response {
        if (isOn()) throw OfflineException()
        return chain.proceed(chain.request())
    }

    private companion object {
        const val TAG = "Network"
        val KEY = booleanPreferencesKey("offline_mode")
    }
}
