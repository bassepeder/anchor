package app.anchor.filter

import android.net.LinkProperties
import app.anchor.appContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowNetwork
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
class NetworkDnsTest {
    private var changes = 0
    private val dns = NetworkDns(appContext) { changes++ }
    private val wifi = ShadowNetwork.newInstance(1)
    private val mobile = ShadowNetwork.newInstance(2)

    private fun link(vararg ips: String) = LinkProperties().apply { setDnsServers(ips.map { InetAddress.getByName(it) }) }
    private fun ips() = dns.servers.map { it.address.hostAddress }

    @Test
    fun `follows the network the phone is on`() {
        dns.onLinkPropertiesChanged(wifi, link("192.168.10.1"))
        dns.onLinkPropertiesChanged(wifi, link("192.168.10.1"))
        assertEquals(listOf("192.168.10.1"), ips())
        assertEquals(1, changes)

        dns.onLinkPropertiesChanged(mobile, link("10.0.0.1", "10.0.0.2"))
        dns.onLost(wifi)
        assertEquals(listOf("10.0.0.1", "10.0.0.2"), ips())
        assertEquals(2, changes)

        dns.onLost(mobile)
        assertTrue(dns.servers.isEmpty())
    }
}
