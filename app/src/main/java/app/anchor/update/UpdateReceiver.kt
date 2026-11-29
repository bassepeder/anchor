package app.anchor.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import app.anchor.protection.Policies

/** Gets the result of a self-update. After a successful one the app restarts and BootReceiver takes over. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_SUCCESS) {
            Log.w("Anchor", "Self-update not installed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Only happens when Anchor isn't device owner. Never show an install prompt; drop the update.
            val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            runCatching { context.packageManager.packageInstaller.abandonSession(id) }
        }
        Policies.applyAll(context)
    }
}
