package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

/**
 * Monitors real Android device network connectivity via ConnectivityManager so pending
 * offline messages automatically synchronize upon reconnection.
 */
class NetworkConnectivityObserver(
    context: Context,
) : Closeable {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(computeIsOnlineNow())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = computeIsOnlineNow()
        }

        override fun onLost(network: Network) {
            _isOnline.value = computeIsOnlineNow()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            _isOnline.value = computeIsOnlineNow()
        }

        override fun onUnavailable() {
            _isOnline.value = false
        }
    }

    private var registered = false

    init {
        register()
    }

    private fun register() {
        val cm = connectivityManager ?: return
        if (registered) return
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            registered = true
        }.onFailure {
            runCatching {
                cm.registerDefaultNetworkCallback(networkCallback)
                registered = true
            }
        }
    }

    fun refreshNow(): Boolean {
        val online = computeIsOnlineNow()
        _isOnline.value = online
        return online
    }

    private fun computeIsOnlineNow(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrElse {
            runCatching {
                val active = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }.getOrDefault(false)
        }
    }

    override fun close() {
        val cm = connectivityManager ?: return
        if (registered) {
            runCatching { cm.unregisterNetworkCallback(networkCallback) }
            registered = false
        }
    }
}
