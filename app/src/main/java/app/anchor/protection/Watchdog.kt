package app.anchor.protection

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import app.anchor.data.Rules
import app.anchor.filter.FilterVpnService

/**
 * Brings the filter back when Anchor's process dies, which Android doesn't always do by itself. Until then
 * DNS is unfiltered, and the browsers keep any site a place allowed. The alarm outlives the process.
 */
class Watchdog : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Policies.isEnforcing(context) || !Rules.dnsFilter(context)) {
            alarms(context).cancel(pendingIntent(context))
            return
        }
        if (!FilterVpnService.running) Policies.applyAll(context)
        // When it's already running, this has it check that its tunnel still answers.
        FilterVpnService.start(context)
    }

    companion object {
        const val INTERVAL_MS = 5 * 60_000L

        /** Doesn't wake the phone: while it sleeps, nobody is browsing. */
        fun arm(ctx: Context) = alarms(ctx).setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            INTERVAL_MS,
            pendingIntent(ctx),
        )

        private fun alarms(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)

        private fun pendingIntent(ctx: Context) =
            PendingIntent.getBroadcast(ctx, 0, Intent(ctx, Watchdog::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}
