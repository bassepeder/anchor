package app.anchor.filter

import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

/**
 * Sends lookups to real DNS servers, outside the tunnel. Some networks block every DNS server but their
 * own, so when none of [servers] answers, the network's own servers are asked instead. Otherwise nothing
 * on the phone would get online there. Anchor's own lists still apply, since they come before this.
 */
class Upstream(
    private val servers: List<InetSocketAddress>,
    private val networkServers: () -> List<InetSocketAddress>,
    private val stepMs: Long = 1_000,
    private val totalMs: Long = 5_000,
    private val protect: (DatagramSocket) -> Boolean,
) {
    /** The one of [servers] that answered last. It's asked first, so a dead one only costs time once. */
    @Volatile private var best = 0
    @Volatile private var answeredAt = Long.MIN_VALUE
    @Volatile private var networkFirstUntil = Long.MIN_VALUE

    /** Asks one server at a time and moves on after [stepMs], but still takes a late answer from the earlier ones. */
    fun ask(dns: ByteArray): ByteArray? {
        val startedAt = now()
        val own = servers.drop(best) + servers.take(best)
        val networkFirst = startedAt < networkFirstUntil
        val order = if (networkFirst) networkServers() + own else own + networkServers()
        try {
            DatagramSocket().use { socket ->
                // Without this our own lookup would be routed back into the tunnel.
                if (!protect(socket)) return null
                val asked = mutableListOf<InetSocketAddress>()
                for ((i, server) in order.withIndex()) {
                    try {
                        socket.send(DatagramPacket(dns, dns.size, server))
                    } catch (_: IOException) {
                        continue
                    }
                    asked += server
                    val until = if (i == order.lastIndex) startedAt + totalMs else minOf(now() + stepMs, startedAt + totalMs)
                    val (from, answer) = receive(socket, dns, asked, until) ?: continue
                    remember(from, startedAt, networkFirst)
                    return answer
                }
            }
        } catch (_: IOException) {
        }
        return null
    }

    /** On a new network the usual servers get a new chance. */
    fun reset() {
        best = 0
        networkFirstUntil = Long.MIN_VALUE
    }

    private fun remember(from: InetSocketAddress, startedAt: Long, networkFirst: Boolean) {
        val i = servers.indexOf(from)
        if (i >= 0) {
            best = i
            answeredAt = now()
            networkFirstUntil = Long.MIN_VALUE
        } else if (!networkFirst && answeredAt < startedAt) {
            // None of our own servers answered any lookup in the meantime, so it wasn't just one lost packet.
            networkFirstUntil = now() + NETWORK_FIRST_MS
        }
    }

    private fun receive(
        socket: DatagramSocket,
        dns: ByteArray,
        asked: List<InetSocketAddress>,
        until: Long,
    ): Pair<InetSocketAddress, ByteArray>? {
        val buf = ByteArray(4096)
        while (true) {
            val left = until - now()
            if (left <= 0) return null
            socket.soTimeout = left.toInt()
            val packet = DatagramPacket(buf, buf.size)
            try {
                socket.receive(packet)
            } catch (_: IOException) {
                return null
            }
            val from = packet.socketAddress as InetSocketAddress
            val answer = buf.copyOf(packet.length)
            if (from in asked && DnsPacket.isAnswerTo(dns, answer)) return from to answer
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        /** How long to go straight to the network's own servers before trying ours again. */
        const val NETWORK_FIRST_MS = 5 * 60_000L
    }
}
