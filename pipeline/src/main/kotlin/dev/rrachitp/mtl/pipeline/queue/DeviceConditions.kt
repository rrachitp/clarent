package dev.rrachitp.mtl.pipeline.queue

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.model.DeviceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/** Battery, charger, heat and network of the phone. */
interface DeviceConditions {
    fun now(): DeviceState

    /** The state now and after every change, while somebody listens. */
    val changes: Flow<DeviceState>
}

@Singleton
class AndroidDeviceConditions
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
) : DeviceConditions {
    private val power by lazy { context.getSystemService(PowerManager::class.java) }
    private val network by lazy { context.getSystemService(ConnectivityManager::class.java) }

    override fun now(): DeviceState {
        // A sticky broadcast: no receiver is registered, the last one is returned.
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return DeviceState(
            batteryPercent = if (level < 0 || scale <= 0) 100 else level * 100 / scale,
            // Plugged, not "charging": a phone that holds its battery at 80% is not charging either.
            charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            thermal = power.currentThermalStatus,
            unmetered = network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
        )
    }

    override val changes: Flow<DeviceState> =
        callbackFlow {
            val battery =
                object : BroadcastReceiver() {
                    override fun onReceive(
                        context: Context,
                        intent: Intent,
                    ) {
                        trySend(now())
                    }
                }
            val heat = PowerManager.OnThermalStatusChangedListener { trySend(now()) }
            val connection =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities,
                    ) {
                        trySend(now())
                    }

                    override fun onLost(network: Network) {
                        trySend(now())
                    }
                }
            trySend(now())
            ContextCompat.registerReceiver(context, battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            power.addThermalStatusListener(heat)
            network.registerDefaultNetworkCallback(connection)
            awaitClose {
                context.unregisterReceiver(battery)
                power.removeThermalStatusListener(heat)
                network.unregisterNetworkCallback(connection)
            }
        }.conflate().distinctUntilChanged().flowOn(Dispatchers.Default)
}
