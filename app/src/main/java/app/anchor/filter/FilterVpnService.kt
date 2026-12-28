package app.anchor.filter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.ContextCompat
import app.anchor.data.Rules
import app.anchor.protection.PlaceWatcher
import app.anchor.protection.Policies
import app.anchor.protection.Watchdog
import app.anchor.update.SelfUpdater
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Only DNS goes through the tunnel. The phone gets a fake DNS server, and only that address and the
 * big public resolvers are routed in. Plain DNS to them is filtered and DoH/DoT is dropped, so apps
 * can't hard-code their way around the filter.
 */
class FilterVpnService : VpnService() {
    @Volatile private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private var updater: Thread? = null
    private var checking = false
    private val handler = Handler(Looper.getMainLooper())
    private val pool = ThreadPoolExecutor(WORKERS, WORKERS, 30, TimeUnit.SECONDS, LinkedBlockingQueue())
        .apply { allowCoreThreadTimeOut(true) }
    private lateinit var networkDns: NetworkDns
    private lateinit var familyDns: Upstream
    private lateinit var plainDns: Upstream
    private lateinit var filter: DnsFilter
    private lateinit var places: PlaceWatcher

    private val packageAdded = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Policies.syncApps(context)
    }

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkTunnel()
    }

    override fun onCreate() {
        super.onCreate()
        networkDns = NetworkDns(applicationContext) {
            familyDns.reset()
            plainDns.reset()
        }
        familyDns = Upstream(FAMILY_DNS, { networkDns.servers }, protect = ::protect)
        plainDns = Upstream(PLAIN_DNS, { networkDns.servers }, protect = ::protect)
        networkDns.start()
        filter = DnsFilter(applicationContext) { query, filtered -> (if (filtered) familyDns else plainDns).ask(query) }
        val intentFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(this, packageAdded, intentFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_ON)
        ContextCompat.registerReceiver(this, screenOn, screenFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        updater = thread(name = "anchor-lists", isDaemon = true) { updateLoop() }
        places = PlaceWatcher(applicationContext).apply { start() }
        Watchdog.arm(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        BlockList.reload(this)
        places.refresh()
        if (tun == null) establish() else checkTunnel()
        return START_STICKY
    }

    /** Android binds to the filter once the tunnel is up. */
    override fun onBind(intent: Intent?): IBinder? {
        // Started in the background, like after a reboot, Anchor only gets a position every 10 minutes, and
        // Android doesn't lift that for a request it already has. From here on Anchor counts as foreground.
        places.restart()
        return super.onBind(intent)
    }

    private fun establish() {
        val builder = Builder()
            .setSession("Anchor filter")
            .addAddress(TUN_V4, 24)
            .addAddress(TUN_V6, 64)
            .addDnsServer(FAKE_DNS)
            .addRoute(FAKE_DNS, 32)
            .setBlocking(true)
            // Otherwise Wi-Fi counts as mobile data, and backups and app updates wait for a Wi-Fi that never comes.
            .setMetered(false)
        HIJACKED_RESOLVERS.forEach { (ip, prefix) -> builder.addRoute(ip, prefix) }
        val pfd = builder.establish() ?: return
        tun = pfd
        running = true
        reader = thread(name = "anchor-dns", isDaemon = true) { readLoop(pfd) }
    }

    private fun readLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buf = ByteArray(Short.MAX_VALUE.toInt())
        while (!Thread.currentThread().isInterrupted) {
            val n = try {
                input.read(buf)
            } catch (e: IOException) {
                -1
            }
            if (n < 0) break
            val query = DnsPacket.parse(buf, n) ?: continue
            if (DnsPacket.questionName(query.dns) == SELF_CHECK) {
                // Not left to the workers, which can all be waiting for a bad network while the tunnel is fine.
                reply(query, DnsPacket.nxdomain(query.dns), output)
                continue
            }
            try {
                pool.execute { handle(query, output) }
            } catch (e: RejectedExecutionException) {
                break
            }
        }
        // Does nothing when the tunnel was closed on purpose.
        handler.post { if (tun === pfd) checkTunnel() }
    }

    /**
     * A tunnel that doesn't answer takes the whole phone offline, and Android doesn't notice. So it's
     * tested, rebuilt if it's stuck, and given up if that doesn't help: better unfiltered than no network.
     * The next start or [Watchdog] tries again.
     */
    private fun checkTunnel(rebuilt: Boolean = false) {
        val pfd = tun
        if (pfd == null || checking) return
        checking = true
        thread(name = "anchor-check", isDaemon = true) {
            val ok = tunnelAnswers()
            handler.post {
                checking = false
                if (ok || tun !== pfd) return@post
                Log.w("Anchor", if (rebuilt) "The tunnel still doesn't answer, closing it" else "The tunnel doesn't answer, rebuilding it")
                if (rebuilt) {
                    shutdown()
                } else {
                    rebuild()
                    checkTunnel(rebuilt = true)
                }
            }
        }
    }

    /**
     * Opens the new tunnel before closing the old one. The other way around, the new one gets the old one's
     * name, and Android takes it for the same tunnel and never sets up its routes.
     */
    private fun rebuild() {
        val old = tun
        reader?.interrupt()
        tun = null
        running = false
        establish()
        close(old)
    }

    /** Answered by [readLoop] itself, so this works without a network and nothing leaves the phone. */
    private fun tunnelAnswers(): Boolean {
        val query = DnsPacket.query(SELF_CHECK, DnsPacket.TYPE_A)
        repeat(3) {
            try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 1_000
                    socket.connect(InetAddress.getByName(FAKE_DNS), 53)
                    socket.send(DatagramPacket(query, query.size))
                    val reply = DatagramPacket(ByteArray(512), 512)
                    socket.receive(reply)
                    if (DnsPacket.isAnswerTo(query, reply.data.copyOf(reply.length))) return true
                }
            } catch (_: IOException) {
            }
        }
        return false
    }

    private fun handle(query: DnsQuery, out: FileOutputStream) {
        try {
            reply(query, filter.answer(query.dns) ?: return, out)
        } catch (e: RuntimeException) {
            // One odd packet must not take the filter down with it.
            Log.w("Anchor", "Couldn't answer a lookup", e)
        }
    }

    private fun reply(query: DnsQuery, answer: ByteArray, out: FileOutputStream) {
        val packet = DnsPacket.reply(query, answer)
        try {
            synchronized(out) { out.write(packet) }
        } catch (_: IOException) {
        }
    }

    private fun updateLoop() {
        // The first check waits a minute so the tunnel is up before we download through it.
        var delayMs = 60_000L
        try {
            while (true) {
                Thread.sleep(delayMs)
                ListUpdater.updateIfDue(applicationContext)
                SelfUpdater.checkIfDue(applicationContext)
                delayMs = 6 * 60 * 60_000L
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun shutdown() {
        running = false
        reader?.interrupt()
        reader = null
        close(tun)
        tun = null
    }

    private fun close(tunnel: ParcelFileDescriptor?) {
        try {
            tunnel?.close()
        } catch (_: IOException) {
        }
    }

    override fun onRevoke() {
        shutdown()
        super.onRevoke()
    }

    override fun onDestroy() {
        places.stop()
        networkDns.stop()
        unregisterReceiver(packageAdded)
        unregisterReceiver(screenOn)
        updater?.interrupt()
        shutdown()
        pool.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "app.anchor.STOP_FILTER"
        private const val TUN_V4 = "10.111.222.1"
        private const val TUN_V6 = "fd00:a9c4:7e11::1"
        private const val FAKE_DNS = "10.111.222.2"

        private const val WORKERS = 32
        private const val SELF_CHECK = "check.anchor.invalid"

        // Cloudflare for Families: blocks adult content we haven't listed.
        private val FAMILY_DNS = servers("1.1.1.3", "1.0.0.3")

        // The same without the blocking, or a site it blocks could never be allowed.
        private val PLAIN_DNS = servers("1.1.1.1", "1.0.0.1")

        private fun servers(vararg ips: String) = ips.map { InetSocketAddress(it, 53) }

        private val HIJACKED_RESOLVERS = listOf(
            "8.8.8.8" to 32, "8.8.4.4" to 32,
            "1.1.1.1" to 32, "1.0.0.1" to 32,
            "1.1.1.2" to 32, "1.0.0.2" to 32,
            "9.9.9.9" to 32, "149.112.112.112" to 32,
            "208.67.222.222" to 32, "208.67.220.220" to 32,
            "94.140.14.14" to 32, "94.140.15.15" to 32,
            "45.90.28.0" to 24, "45.90.30.0" to 24,
            "2001:4860:4860::8888" to 128, "2001:4860:4860::8844" to 128,
            "2606:4700:4700::1111" to 128, "2606:4700:4700::1001" to 128,
            "2620:fe::fe" to 128, "2620:fe::9" to 128,
        )

        fun start(ctx: Context) {
            if (!Rules.dnsFilter(ctx)) return
            runCatching { ctx.startService(Intent(ctx, FilterVpnService::class.java)) }
        }

        @Volatile
        var running = false
            private set

        /** Has the running filter look at places, permission and position again. */
        fun refreshPlaces(ctx: Context) {
            if (running) start(ctx)
        }

        fun stop(ctx: Context) {
            if (!running) return
            runCatching { ctx.startService(Intent(ctx, FilterVpnService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
