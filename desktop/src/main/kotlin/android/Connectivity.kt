@file:Suppress("UNUSED_PARAMETER")

package android.net

// A computer's connection isn't metered mobile data, so "Wi-Fi only" never holds downloads back.

class Network

class NetworkCapabilities {
    fun hasCapability(capability: Int) = true

    companion object {
        const val NET_CAPABILITY_INTERNET = 0
        const val NET_CAPABILITY_NOT_METERED = 1
    }
}

class NetworkRequest {
    class Builder {
        fun addCapability(capability: Int) = this
        fun build() = NetworkRequest()
    }
}

class ConnectivityManager {
    val activeNetwork: Network? = null

    fun getNetworkCapabilities(network: Network?): NetworkCapabilities? = NetworkCapabilities()
    fun registerNetworkCallback(request: NetworkRequest, callback: NetworkCallback) {}

    open class NetworkCallback {
        open fun onAvailable(network: Network) {}
        open fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {}
        open fun onLost(network: Network) {}
    }
}
