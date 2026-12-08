package com.savsir.skylayer.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Tells whether the default network actually reaches the internet. */
class ConnectivityObserver(context: Context) {

    private val manager = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    val isOnline: Flow<Boolean> = callbackFlow {
        var currentNetwork: Network? = manager.activeNetwork
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                currentNetwork = network
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                currentNetwork = network
                trySend(capabilities.isUsable())
            }

            override fun onLost(network: Network) {
                if (network == currentNetwork) {
                    currentNetwork = null
                    trySend(isOnlineNow())
                }
            }
        }
        trySend(isOnlineNow())
        var registered = false
        try {
            manager.registerDefaultNetworkCallback(callback)
            registered = true
        } catch (e: SecurityException) {
            Log.w(TAG, "could not register network callback", e)
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not register network callback", e)
        }
        awaitClose {
            if (registered) {
                try {
                    manager.unregisterNetworkCallback(callback)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "could not unregister network callback", e)
                }
            }
        }
    }.distinctUntilChanged()

    fun isOnlineNow(): Boolean =
        manager.getNetworkCapabilities(manager.activeNetwork)?.isUsable() == true

    private fun NetworkCapabilities.isUsable(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private companion object {
        const val TAG = "ConnectivityObserver"
    }
}
