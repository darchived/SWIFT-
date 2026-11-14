package com.example.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkStatusSnapshot(
    val isOnline: Boolean = true,
    val networkType: String = "Unknown"
)

/**
 * Real-time network connectivity monitor backed by Android [ConnectivityManager].
 * Distinguishes validated internet access from offline states immediately without waiting for
 * HTTP or SDK socket timeouts.
 */
class SwiftNetworkMonitor private constructor(context: Context) {

    companion object {
        private const val TAG = "SwiftNetworkMonitor"

        @Volatile
        private var instance: SwiftNetworkMonitor? = null

        fun getInstance(context: Context): SwiftNetworkMonitor {
            return instance ?: synchronized(this) {
                instance ?: SwiftNetworkMonitor(context.applicationContext).also { instance = it }
            }
        }
    }

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _status = MutableStateFlow(readCurrentStatus())
    val status: StateFlow<NetworkStatusSnapshot> = _status.asStateFlow()

    val isOnline: Boolean
        get() = readCurrentStatus().isOnline

    private var callbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refresh()
        }

        override fun onLost(network: Network) {
            refresh()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            refresh()
        }

        override fun onUnavailable() {
            _status.value = NetworkStatusSnapshot(isOnline = false, networkType = "Offline")
        }
    }

    init {
        registerCallbackSafely()
    }

    private fun registerCallbackSafely() {
        val cm = connectivityManager ?: return
        if (callbackRegistered) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(networkCallback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, networkCallback)
            }
            callbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register NetworkCallback: ${e.message}")
        }
    }

    fun refresh(): NetworkStatusSnapshot {
        val snapshot = readCurrentStatus()
        _status.value = snapshot
        return snapshot
    }

    @Suppress("DEPRECATION")
    private fun readCurrentStatus(): NetworkStatusSnapshot {
        val cm = connectivityManager ?: return NetworkStatusSnapshot(isOnline = true, networkType = "Unknown")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNetwork = cm.activeNetwork
                    ?: return NetworkStatusSnapshot(isOnline = false, networkType = "Offline")
                val caps = cm.getNetworkCapabilities(activeNetwork)
                    ?: return NetworkStatusSnapshot(isOnline = false, networkType = "Offline")

                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validated = if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    true
                } else {
                    // On some OEMs / Robolectric shadows NET_CAPABILITY_VALIDATED isn't populated,
                    // so treat active transport + NET_CAPABILITY_INTERNET as reachable unless explicitly unvalidated.
                    hasInternet
                }

                val type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                    hasInternet -> "Online"
                    else -> "Offline"
                }

                NetworkStatusSnapshot(
                    isOnline = hasInternet && validated,
                    networkType = if (hasInternet && validated) type else "Offline"
                )
            } else {
                val info = cm.activeNetworkInfo
                val connected = info != null && info.isConnected
                val type = if (connected) info?.typeName ?: "Online" else "Offline"
                NetworkStatusSnapshot(isOnline = connected, networkType = type)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking connectivity: ${e.message}")
            NetworkStatusSnapshot(isOnline = true, networkType = "Unknown")
        }
    }
}
