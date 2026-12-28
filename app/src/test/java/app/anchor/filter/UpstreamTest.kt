package app.anchor.filter

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class UpstreamTest {
    /** A DNS server on this computer. [reply] turns a lookup into an answer, or null to stay silent. */
    private class Server(@Volatile var reply: (ByteArray) -> ByteArray?) {
        private val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val address = InetSocketAddress(socket.localAddress, socket.localPort)
        val asked = AtomicInteger()

        init {
            thread(isDaemon = true) {
                val packet = DatagramPacket(ByteArray(512), 512)
                try {
                    while (true) {
                        socket.receive(packet)
                        asked.incrementAndGet()
                        val answer = reply(packet.data.copyOf(packet.length)) ?: continue
                        socket.send(DatagramPacket(answer, answer.size, packet.socketAddress))
                    }
                } catch (_: SocketException) {
                }
            }
        }

        fun close() = socket.close()
    }

    private val answering = { query: ByteArray -> DnsPacket.noData(query) }
    private val silent = { _: ByteArray -> null }
    private val first = Server(answering)
    private val second = Server(answering)
    private val network = Server(answering)
    private val servers = listOf(first, second, network)
    private var networkServers = listOf(network.address)
    private val upstream = upstream()

    private fun upstream(protect: (DatagramSocket) -> Boolean = { true }) =
        Upstream(listOf(first.address, second.address), { networkServers }, stepMs = 200, totalMs = 1_000, protect = protect)

    @After
    fun tearDown() = servers.forEach { it.close() }

    private fun ask(): ByteArray? {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        return upstream.ask(DnsPacket.query("example.com", DnsPacket.TYPE_A))
    }

    private fun asked() = servers.map { it.asked.getAndSet(0) }

    @Test
    fun `only the first server is asked when it answers`() {
        assertNotNull(ask())
        assertEquals(listOf(1, 0, 0), asked())
    }

    @Test
    fun `a dead server is only waited for once`() {
        first.reply = silent
        assertNotNull(ask())
        assertEquals(listOf(1, 1, 0), asked())
        assertNotNull(ask())
        assertEquals(listOf(0, 1, 0), asked())
    }

    @Test
    fun `a network that blocks other DNS servers is asked itself, and ours again later`() {
        first.reply = silent
        second.reply = silent
        assertNotNull(ask())
        assertEquals(listOf(1, 1, 1), asked())
        assertNotNull(ask())
        assertEquals(listOf(0, 0, 1), asked())

        first.reply = answering
        ShadowSystemClock.advanceBy(Duration.ofMillis(Upstream.NETWORK_FIRST_MS))
        assertNotNull(ask())
        assertEquals(listOf(1, 0, 0), asked())
    }

    @Test
    fun `our servers are asked first again on a new network`() {
        first.reply = silent
        second.reply = silent
        ask()
        asked()
        first.reply = answering
        upstream.reset()
        assertNotNull(ask())
        assertEquals(listOf(1, 0, 0), asked())
    }

    @Test
    fun `refusals and answers to something else don't count`() {
        first.reply = { query -> DnsPacket.noData(query).also { it[3] = 5 } }
        second.reply = { query -> DnsPacket.noData(query).also { it[0] = (it[0] + 1).toByte() } }
        assertNotNull(ask())
        assertEquals(listOf(1, 1, 1), asked())
    }

    @Test
    fun `a slow answer is still taken after moving on`() {
        first.reply = { query ->
            Thread.sleep(400)
            DnsPacket.noData(query)
        }
        second.reply = silent
        networkServers = emptyList()
        assertNotNull(ask())
        assertEquals(listOf(1, 1, 0), asked())
    }

    @Test
    fun `no answer when nothing answers`() {
        servers.forEach { it.reply = silent }
        assertNull(ask())
    }

    @Test
    fun `nothing is sent when the lookup would end up in the tunnel again`() {
        assertNull(upstream(protect = { false }).ask(DnsPacket.query("example.com", DnsPacket.TYPE_A)))
        assertEquals(listOf(0, 0, 0), asked())
    }
}
