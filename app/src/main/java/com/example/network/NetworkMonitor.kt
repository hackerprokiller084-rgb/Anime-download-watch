package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConnectionTransport {
    WIFI,
    CELLULAR,
    OTHER,
    NONE
}

data class NetworkState(
    val isConnected: Boolean = false,
    val transport: ConnectionTransport = ConnectionTransport.NONE
)

/**
 * Observes real Android ConnectivityManager network status without polling.
 */
class NetworkMonitor(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _networkState = MutableStateFlow(readCurrentNetworkState())
    val networkState: StateFlow<NetworkState> = _networkState.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _networkState.value = readCurrentNetworkState()
        }

        override fun onLost(network: Network) {
            _networkState.value = readCurrentNetworkState()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            _networkState.value = extractState(networkCapabilities)
        }
    }

    private var registered = false

    fun start() {
        if (registered) return
        _networkState.value = readCurrentNetworkState()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            connectivityManager.registerNetworkCallback(request, callback)
            registered = true
        }
    }

    fun stop() {
        if (!registered) return
        runCatching {
            connectivityManager.unregisterNetworkCallback(callback)
        }
        registered = false
    }

    fun refresh() {
        _networkState.value = readCurrentNetworkState()
    }

    private fun readCurrentNetworkState(): NetworkState {
        val activeNetwork = connectivityManager.activeNetwork ?: return NetworkState(false, ConnectionTransport.NONE)
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork)
            ?: return NetworkState(false, ConnectionTransport.NONE)
        return extractState(caps)
    }

    private fun extractState(caps: NetworkCapabilities): NetworkState {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) return NetworkState(false, ConnectionTransport.NONE)

        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> ConnectionTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> ConnectionTransport.CELLULAR
            else -> ConnectionTransport.OTHER
        }
        return NetworkState(isConnected = true, transport = transport)
    }
}
