package app.anchor.protection

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The phone's position, straight from Android. It's only stored when a place is saved, and never sent anywhere. */
object Positions {
    /** A position that could be further off than this can't tell a gym from the house next door. */
    const val MAX_ACCURACY_M = 100f

    fun manager(ctx: Context): LocationManager = ctx.getSystemService(LocationManager::class.java)

    fun isOn(ctx: Context) = manager(ctx).isLocationEnabled

    /** Precise location while the app is open: enough to save a place. */
    fun canLocate(ctx: Context) = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)

    /** "Allow all the time": needed to notice arriving and leaving while Anchor is closed. */
    fun canWatch(ctx: Context) = canLocate(ctx) && granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun granted(ctx: Context, permission: String) =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    /** Precise enough, and not made up by a mock location app. */
    fun isUsable(position: Location) =
        !LocationCompat.isMock(position) && position.hasAccuracy() && position.accuracy <= MAX_ACCURACY_M

    @SuppressLint("MissingPermission") // Callers check canLocate or canWatch first.
    fun listen(
        ctx: Context,
        intervalMs: Long,
        listener: LocationListenerCompat,
        durationMs: Long = Long.MAX_VALUE,
    ) {
        val manager = manager(ctx)
        val request = LocationRequestCompat.Builder(intervalMs)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setDurationMillis(durationMs)
            .build()
        // Fused combines the others, but Android 11 doesn't offer it to apps.
        val available = manager.allProviders
        val providers =
            if (FUSED in available) listOf(FUSED)
            else listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in available }
        for (provider in providers) {
            LocationManagerCompat.requestLocationUpdates(manager, provider, request, listener, Looper.getMainLooper())
        }
    }

    @SuppressLint("MissingPermission")
    fun stopListening(ctx: Context, listener: LocationListenerCompat) =
        LocationManagerCompat.removeUpdates(manager(ctx), listener)

    /** Where the phone is now, or null when nothing usable comes in before [timeoutMs]. */
    suspend fun current(ctx: Context, timeoutMs: Long = 30_000): Location? = withTimeoutOrNull(timeoutMs) {
        callbackFlow {
            val listener = LocationListenerCompat { trySend(it) }
            listen(ctx, intervalMs = 1_000, listener)
            awaitClose { stopListening(ctx, listener) }
        }.first { isUsable(it) && ageMs(it) < 10_000 }
    }

    fun ageMs(position: Location) =
        SystemClock.elapsedRealtime() - LocationCompat.getElapsedRealtimeMillis(position)

    private const val FUSED = "fused"
}
