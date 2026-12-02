package com.byedpi.smart.adaptive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Watches the active network (Wi-Fi / cellular) without requesting any new
 * permission. SSID is only used when the location permission happens to be
 * already granted; otherwise all Wi-Fi networks share one profile.
 */
object NetworkMonitor {

    private val state = MutableStateFlow<NetInfo?>(null)
    val info: StateFlow<NetInfo?> = state.asStateFlow()

    private var registered = false

    fun start(context: Context) {
        val app = context.applicationContext
        if (registered) {
            refresh(app)
            return
        }
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refresh(app, network)
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                refresh(app, network, capabilities)
            }

            override fun onLost(network: Network) {
                refresh(app)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                manager.registerDefaultNetworkCallback(callback)
                registered = true
            } catch (_: SecurityException) {
                // current() still works synchronously.
            }
        }
        refresh(app)
    }

    fun refresh(context: Context, network: Network? = null, capabilities: NetworkCapabilities? = null) {
        val app = context.applicationContext
        state.value = readNetInfo(app, network, capabilities)
    }

    fun current(context: Context): NetInfo? {
        val app = context.applicationContext
        return readNetInfo(app)
    }

    private fun readNetInfo(
        context: Context,
        network: Network? = null,
        capabilities: NetworkCapabilities? = null,
    ): NetInfo? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            val type = when (manager.activeNetworkInfo?.takeIf { it.isConnected }?.type) {
                ConnectivityManager.TYPE_WIFI -> NetType.WIFI
                ConnectivityManager.TYPE_MOBILE -> NetType.CELLULAR
                else -> return null
            }
            return NetInfo(
                type = type,
                ssid = if (type == NetType.WIFI) readSsid(context) else null,
                carrier = if (type == NetType.CELLULAR) readCarrier(context) else null,
            )
        }
        val active = network ?: manager.activeNetwork ?: return null
        val caps = capabilities ?: manager.getNetworkCapabilities(active) ?: return null

        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetType.CELLULAR
            else -> return null
        }
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        return NetInfo(
            type = type,
            ssid = if (type == NetType.WIFI) readSsid(context) else null,
            carrier = if (type == NetType.CELLULAR) readCarrier(context) else null,
            validated = validated,
        )
    }

    private fun readSsid(context: Context): String? {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        return try {
            @Suppress("DEPRECATION")
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                ?: return null
            manager.connectionInfo?.ssid
                ?.removeSurrounding("\"")
                ?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
        } catch (_: Exception) {
            null
        }
    }

    private fun readCarrier(context: Context): String? {
        return try {
            val manager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return null
            manager.simOperator?.takeIf { it.isNotEmpty() } ?: manager.networkOperator?.takeIf { it.isNotEmpty() }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    fun labelFor(info: NetInfo): String = when (info.type) {
        NetType.WIFI -> info.ssid?.let { "Wi-Fi $it" } ?: "Wi-Fi"
        NetType.CELLULAR -> info.carrier?.let { "Mobile ($it)" } ?: "Mobile"
    }
}
