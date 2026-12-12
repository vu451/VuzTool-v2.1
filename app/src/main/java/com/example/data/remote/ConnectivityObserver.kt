package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

data class NetworkStatus(
  val isOnline: Boolean = false,
  val isWifi: Boolean = false,
  val isMetered: Boolean = false,
  val transportLabel: String = "Offline",
)

class ConnectivityObserver(context: Context) {
  private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  fun currentStatus(): NetworkStatus {
    val active = cm.activeNetwork ?: return NetworkStatus()
    val caps = cm.getNetworkCapabilities(active) ?: return NetworkStatus()
    return mapCapabilities(caps)
  }

  fun observe(): Flow<NetworkStatus> = callbackFlow {
    trySend(currentStatus())
    val callback = object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        trySend(currentStatus())
      }

      override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        trySend(mapCapabilities(networkCapabilities))
      }

      override fun onLost(network: Network) {
        trySend(currentStatus())
      }
    }
    try {
      cm.registerDefaultNetworkCallback(callback)
    } catch (e: Exception) {
      if (e is kotlinx.coroutines.CancellationException) throw e
      com.example.security.VuzLogger.w("ConnectivityObserver", "Failed to register default network callback", e)
      trySend(currentStatus())
    }
    awaitClose {
      runCatching { cm.unregisterNetworkCallback(callback) }
    }
  }.distinctUntilChanged()

  private fun mapCapabilities(caps: NetworkCapabilities): NetworkStatus {
    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    val isEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    val online = hasInternet && (isValidated || isWifi || isCellular || isEthernet)
    val label = when {
      !online -> "Offline"
      isWifi -> "Wi-Fi"
      isEthernet -> "Ethernet"
      isCellular -> "Cellular (4G/5G)"
      else -> "Online"
    }
    return NetworkStatus(
      isOnline = online,
      isWifi = isWifi,
      isMetered = isMetered,
      transportLabel = label,
    )
  }
}
