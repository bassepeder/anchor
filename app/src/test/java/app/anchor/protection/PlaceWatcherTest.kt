package app.anchor.protection

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import app.anchor.appContext
import app.anchor.data.Places
import app.anchor.data.Store
import app.anchor.filter.BlockList
import app.anchor.turnOnProtection
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

private const val LAT = 59.9139
private const val LON = 10.7522

@Suppress("DEPRECATION") // getLocationUpdateListeners has no replacement that returns listeners.
@RunWith(RobolectricTestRunner::class)
class PlaceWatcherTest {
    private val ctx get() = appContext
    private val location get() = ctx.getSystemService(LocationManager::class.java)
    private val watcher by lazy { PlaceWatcher(ctx) }
    private lateinit var gym: String

    @Before
    fun setUp() {
        turnOnProtection()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        shadowOf(location).setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        setLocation(on = false)
        Store.addTo(ctx, Store.USER_SITES, "youtube.com")
        val place = Places.add(ctx, "Gym", LAT, LON, 150)
        Places.update(ctx, place.with(sites = setOf("youtube.com")))
        gym = place.id
    }

    @After
    fun tearDown() {
        Places.here = emptySet()
    }

    private fun setLocation(on: Boolean) {
        shadowOf(location).setLocationEnabled(on)
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** One degree of latitude is about 111 km. */
    private fun position(metresNorth: Int = 0, accuracy: Float = 20f, mock: Boolean = false) =
        Location(LocationManager.FUSED_PROVIDER).apply {
            latitude = LAT + metresNorth / 111_000.0
            longitude = LON
            this.accuracy = accuracy
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            isMock = mock
        }

    private fun moveTo(position: Location) {
        shadowOf(location).simulateLocation(position)
        idle()
    }

    private fun youtubeBlocked(): Boolean {
        val policy = ctx.getSystemService(DevicePolicyManager::class.java)
            .getApplicationRestrictions(Policies.admin(ctx), Policies.BRAVE)
        val blocked = BlockList.isBlocked("www.youtube.com")
        assertEquals("DNS and browser policy disagree", !blocked, "youtube.com" in policy.getStringArray("URLAllowlist")!!)
        return blocked
    }

    private fun arriveAtGym() {
        watcher.start()
        setLocation(on = true)
        moveTo(position())
        assertFalse(youtubeBlocked())
    }

    @Test
    fun `turning location on at the place allows its sites, turning it off blocks them right away`() {
        watcher.start()
        assertTrue(youtubeBlocked())

        setLocation(on = true)
        assertTrue(youtubeBlocked())
        moveTo(position())
        assertFalse(youtubeBlocked())
        assertEquals(setOf(gym), Places.here)

        setLocation(on = false)
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `turning location back on needs a new position`() {
        arriveAtGym()
        setLocation(on = false)
        setLocation(on = true)
        assertTrue(youtubeBlocked())
        pass(PlaceWatcher.INTERVAL_MS)
        moveTo(position())
        assertFalse(youtubeBlocked())
    }

    @Test
    fun `a position remembered from before location was turned on doesn't count`() {
        arriveAtGym()
        val remembered = position()
        setLocation(on = false)
        pass(1_000)
        setLocation(on = true)
        moveTo(remembered)
        assertTrue(youtubeBlocked())
        pass(PlaceWatcher.FIRST_INTERVAL_MS)
        moveTo(position())
        assertFalse(youtubeBlocked())
    }

    @Test
    fun `leaving blocks again`() {
        arriveAtGym()
        pass(PlaceWatcher.INTERVAL_MS)
        moveTo(position(metresNorth = 400))
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `turning location on somewhere else allows nothing`() {
        watcher.start()
        setLocation(on = true)
        moveTo(position(metresNorth = 5_000))
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `a vague position doesn't count as being there`() {
        watcher.start()
        setLocation(on = true)
        moveTo(position(accuracy = 800f))
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `a vague position nearby keeps you there, one far away doesn't`() {
        arriveAtGym()
        pass(PlaceWatcher.INTERVAL_MS)
        moveTo(position(metresNorth = 300, accuracy = 800f))
        assertFalse(youtubeBlocked())
        pass(PlaceWatcher.INTERVAL_MS)
        moveTo(position(metresNorth = 3_000, accuracy = 800f))
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `without a new position it blocks after a few minutes`() {
        arriveAtGym()
        pass(PlaceWatcher.MAX_AGE_MS - 1_000)
        assertFalse(youtubeBlocked())
        pass(2_000)
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `a mock position is never trusted`() {
        watcher.start()
        setLocation(on = true)
        moveTo(position(mock = true))
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `nothing is allowed without permission to look in the background`() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        watcher.start()
        setLocation(on = true)
        moveTo(position())
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `location isn't used until a place has a site`() {
        Places.update(ctx, Places.get(ctx, gym)!!.with(sites = emptySet()))
        watcher.start()
        setLocation(on = true)
        assertTrue(shadowOf(location).getLocationUpdateListeners(LocationManager.FUSED_PROVIDER).isEmpty())

        Places.update(ctx, Places.get(ctx, gym)!!.with(sites = setOf("youtube.com")))
        watcher.refresh()
        assertFalse(shadowOf(location).getLocationUpdateListeners(LocationManager.FUSED_PROVIDER).isEmpty())
    }

    @Test
    fun `starting again takes out what an earlier process allowed`() {
        arriveAtGym()
        // The old process is gone, but the browsers still have the policy it set.
        val restarted = PlaceWatcher(ctx)
        shadowOf(location).setLocationEnabled(false)
        Places.here = emptySet()
        restarted.start()
        assertTrue(youtubeBlocked())
    }

    @Test
    fun `restarting asks for positions again and needs a new one`() {
        arriveAtGym()
        watcher.restart()
        assertTrue(youtubeBlocked())
        assertFalse(shadowOf(location).getLocationUpdateListeners(LocationManager.FUSED_PROVIDER).isEmpty())
        pass(PlaceWatcher.FIRST_INTERVAL_MS)
        moveTo(position())
        assertFalse(youtubeBlocked())
    }

    @Test
    fun `stopping blocks again and stops listening`() {
        arriveAtGym()
        watcher.stop()
        assertTrue(youtubeBlocked())
        assertTrue(shadowOf(location).getLocationUpdateListeners(LocationManager.FUSED_PROVIDER).isEmpty())
    }

    @Test
    fun `waking the phone checks the age of the position`() {
        arriveAtGym()
        // Asleep: real time passes, but the timer doesn't run.
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(PlaceWatcher.MAX_AGE_MS + 1_000))
        idle()
        assertFalse(youtubeBlocked())
        ctx.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        idle()
        assertTrue(youtubeBlocked())
    }
}
