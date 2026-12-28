package app.anchor.filter

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.InetSocketAddress

/** Knows the DNS servers of the Wi-Fi or mobile network under the tunnel. */
class NetworkDns(ctx: Context, private val onChange: () -> Unit) : ConnectivityManager.NetworkCallback() {
    private val connectivity = ctx.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = null

    @Volatile
    var servers: List<InetSocketAddress> = emptyList()
        private set

    fun start() {
        // The default network is the tunnel itself. A request leaves VPNs out unless told otherwise.
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val handler = Handler(Looper.getMainLooper())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            connectivity.registerBestMatchingNetworkCallback(request, this, handler)
        } else {
            connectivity.registerNetworkCallback(request, this, handler)
        }
    }

    fun stop() = connectivity.unregisterNetworkCallback(this)

    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
        val new = linkProperties.dnsServers.map { InetSocketAddress(it, 53) }
        if (network == this.network && new == servers) return
        this.network = network
        servers = new
        onChange()
    }

    override fun onLost(network: Network) {
        if (network != this.network) return
        this.network = null
        servers = emptyList()
    }
}
