package app.anchor.protection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import app.anchor.data.Places
import app.anchor.filter.BlockList

/**
 * Keeps [Places.here] right for as long as the filter service runs. It never turns location on or asks
 * for it. It waits for the user to do that, and everything stays blocked until there is a fresh, precise
 * position inside a place. Location off, no permission, no recent position or a restart all mean blocked.
 */
class PlaceWatcher(private val ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val listener = LocationListenerCompat(::onPosition)
    private val firstListener = LocationListenerCompat(::onPosition)
    private val expire = Runnable { refresh() }
    private var listening = false
    private var listeningSince = 0L
    private var position: Location? = null

    private val changed = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    fun start() {
        val filter = IntentFilter(LocationManager.MODE_CHANGED_ACTION).apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            // The expiry timer stands still while the phone sleeps, so it's checked again on waking.
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(ctx, changed, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // The browsers keep their policy when Anchor's process dies, so a site allowed back then is taken out.
        setHere(emptySet())
        refresh()
    }

    fun stop() {
        ctx.unregisterReceiver(changed)
        listen(false)
        setHere(emptySet())
    }

    fun refresh() {
        val watch = Positions.isOn(ctx) && Positions.canWatch(ctx) && Places.all(ctx).any { it.sites.isNotEmpty() }
        listen(watch)
        if (position?.let { Positions.ageMs(it) >= MAX_AGE_MS } == true) position = null
        update()
    }

    /** Asks for positions from scratch. */
    fun restart() {
        listen(false)
        refresh()
    }

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            listeningSince = SystemClock.elapsedRealtime()
            Positions.listen(ctx, INTERVAL_MS, listener)
            // Once a minute is enough to notice leaving, but too slow to wait for after arriving.
            Positions.listen(ctx, FIRST_INTERVAL_MS, firstListener, durationMs = INTERVAL_MS)
        } else {
            Positions.stopListening(ctx, listener)
            Positions.stopListening(ctx, firstListener)
            handler.removeCallbacks(expire)
            position = null
        }
    }

    private fun onPosition(new: Location) {
        // One more can still arrive after location was turned off, and the first one after it's turned on
        // can be a remembered position from before.
        if (!listening || LocationCompat.getElapsedRealtimeMillis(new) < listeningSince) return
        position = next(position, new)
        handler.removeCallbacks(expire)
        position?.let { handler.postDelayed(expire, (MAX_AGE_MS - Positions.ageMs(it)).coerceAtLeast(0)) }
        update()
    }

    private fun update() {
        val at = position
        val here = if (at == null) emptySet() else Places.all(ctx).filter { it.contains(at) }.map { it.id }.toSet()
        if (here != Places.here) setHere(here)
    }

    private fun setHere(here: Set<String>) {
        Places.here = here
        BlockList.reload(ctx)
        ChromePolicy.apply(ctx)
    }

    companion object {
        const val INTERVAL_MS = 60_000L
        const val FIRST_INTERVAL_MS = 2_000L

        /** Long enough to survive a few missed updates indoors, short enough to not follow you home. */
        const val MAX_AGE_MS = 3 * 60_000L

        /** The position to go by after [new] came in, or null when there is none to trust. */
        fun next(old: Location?, new: Location): Location? = when {
            Positions.ageMs(new) >= MAX_AGE_MS -> old
            Positions.isUsable(new) -> new
            // Too vague to place you anywhere, but it can still show that you've left.
            old != null && new.hasAccuracy() && old.distanceTo(new) > old.accuracy + new.accuracy -> null
            else -> old
        }
    }
}
