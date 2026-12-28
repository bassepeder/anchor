package app.anchor.protection

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.UserManager
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.net.toUri
import app.anchor.AdminReceiver
import app.anchor.BuildConfig
import app.anchor.data.Categories
import app.anchor.data.Rules
import app.anchor.data.Store
import app.anchor.filter.FilterVpnService
import kotlin.concurrent.thread

object Policies {
    const val CHROME = "com.android.chrome"
    const val BRAVE = "com.brave.browser"

    /** Browsers that may stay visible. Both are Chromium, so they take the same managed policies. */
    val BROWSERS = listOf(CHROME, BRAVE)
    private const val TAG = "Anchor"

    fun admin(ctx: Context) = ComponentName(ctx, AdminReceiver::class.java)
    fun dpm(ctx: Context): DevicePolicyManager = ctx.getSystemService(DevicePolicyManager::class.java)
    fun isDeviceOwner(ctx: Context) = dpm(ctx).isDeviceOwnerApp(ctx.packageName)
    fun isEnforcing(ctx: Context) = isDeviceOwner(ctx) && Store.isActivated(ctx)

    private fun baseRestrictions(strict: Boolean): List<String> = buildList {
        add(UserManager.DISALLOW_CONFIG_DATE_TIME)    // can't fast-forward the unlock clock
        add(UserManager.DISALLOW_ADD_USER)            // no guest or second user
        add(UserManager.DISALLOW_USER_SWITCH)
        // Raw strings because the constants aren't public on every SDK level.
        add("no_add_clone_profile")                   // Android 14+: app cloning (Dual Messenger)
        add("no_add_private_profile")                 // Android 15+: private space
        add(UserManager.DISALLOW_FACTORY_RESET)       // Settings reset blocked; recovery mode still works
        if (strict) {
            add(UserManager.DISALLOW_SAFE_BOOT)                         // safe mode would skip Anchor
            add(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)  // no sideloaded browsers
        }
    }

    fun applyAll(ctx: Context) {
        if (!isEnforcing(ctx)) return
        val dpm = dpm(ctx)
        val a = admin(ctx)
        baseRestrictions(BuildConfig.STRICT).forEach { r -> safe("restriction $r") { dpm.addUserRestriction(a, r) } }
        setRestriction(dpm, a, UserManager.DISALLOW_INSTALL_APPS, Rules.freezeInstalls(ctx))
        // Debug builds always keep adb, or they couldn't be removed.
        setRestriction(
            dpm, a, UserManager.DISALLOW_DEBUGGING_FEATURES,
            BuildConfig.STRICT && Rules.lockDeveloperOptions(ctx),
        )
        safe("block own uninstall") { dpm.setUninstallBlocked(a, ctx.packageName, true) }
        safe("automatic time") { dpm.setAutoTimeEnabled(a, true) }
        safe("enable chrome") { dpm.enableSystemApp(a, CHROME) }
        safe("unhide chrome") { dpm.setApplicationHidden(a, CHROME, false) }
        safe("keep chrome") { dpm.setUninstallBlocked(a, CHROME, true) }
        ChromePolicy.apply(ctx)
        syncApps(ctx)
        applyDns(ctx, dpm, a)
    }

    /** For Anchor's own update only. The next applyAll puts Freeze apps back. */
    fun allowInstalls(ctx: Context) {
        if (!isDeviceOwner(ctx)) return
        safe("allow installs") { dpm(ctx).clearUserRestriction(admin(ctx), UserManager.DISALLOW_INSTALL_APPS) }
    }

    private fun applyDns(ctx: Context, dpm: DevicePolicyManager, a: ComponentName) {
        val filter = Rules.dnsFilter(ctx)
        val host = Rules.privateDnsHost(ctx)
        setRestriction(dpm, a, UserManager.DISALLOW_CONFIG_VPN, filter)                       // can't switch VPN or turn off always-on
        setRestriction(dpm, a, UserManager.DISALLOW_CONFIG_PRIVATE_DNS, filter || host != null) // can't point DNS around the filter
        if (filter) {
            // Strict Private DNS would send lookups past the VPN, so it's kept on automatic.
            safe("private dns") { dpm.setGlobalPrivateDnsModeOpportunistic(a) }
            // lockdown = false: lockdown blocks everything that doesn't go through the tunnel, and only
            // DNS does. Always-on still restarts the filter, and DISALLOW_CONFIG_VPN keeps it in place.
            safe("always-on vpn") { dpm.setAlwaysOnVpnPackage(a, ctx.packageName, false) }
        } else {
            // Give up the VPN slot so another filter (e.g. the AdGuard app) can use it.
            safe("always-on vpn off") {
                if (dpm.getAlwaysOnVpnPackage(a) == ctx.packageName) dpm.setAlwaysOnVpnPackage(a, null, false)
            }
            FilterVpnService.stop(ctx)
            // This call checks that the host answers, which can take seconds, so it runs off the main thread.
            if (host != null) thread(name = "anchor-private-dns") {
                safe("private dns host") { dpm.setGlobalPrivateDnsModeSpecifiedHost(a, host) }
            }
        }
    }

    private fun setRestriction(dpm: DevicePolicyManager, a: ComponentName, restriction: String, on: Boolean) {
        safe("restriction $restriction") {
            if (on) dpm.addUserRestriction(a, restriction) else dpm.clearUserRestriction(a, restriction)
        }
    }

    private fun autoHidden(ctx: Context) = Store.stringSet(ctx, Store.AUTO_HIDDEN) - BROWSERS

    fun desiredHidden(ctx: Context): Set<String> =
        autoHidden(ctx) +
            Categories.enabled(ctx).flatMap { it.apps } +
            Store.stringSet(ctx, Store.USER_HIDDEN_APPS)

    /** Why an app is hidden when it's not the user's own choice, or null. */
    fun managedBy(ctx: Context, pkg: String): String? {
        if (pkg in autoHidden(ctx)) return "Other browsers aren't allowed"
        return Categories.enabled(ctx).firstOrNull { pkg in it.apps }?.let { "Blocked by ${it.name}" }
    }

    fun syncApps(ctx: Context) {
        if (!isEnforcing(ctx)) return
        val dpm = dpm(ctx)
        val a = admin(ctx)
        val keep = protectedPackages(ctx)
        // Browsers stay hidden once found, since a hidden app no longer shows up in the browser query.
        Store.addTo(ctx, Store.AUTO_HIDDEN, installedBrowsers(ctx) - keep - BROWSERS)
        val wanted = desiredHidden(ctx) - keep
        for (pkg in wanted) {
            safe("hide $pkg") {
                // isApplicationHidden is also true for apps that aren't installed.
                if (!dpm.isApplicationHidden(a, pkg) && dpm.setApplicationHidden(a, pkg, true)) {
                    Store.addTo(ctx, Store.HIDDEN, pkg)
                }
            }
        }
        for (pkg in Store.stringSet(ctx, Store.HIDDEN) - wanted) {
            safe("unhide $pkg") {
                dpm.setApplicationHidden(a, pkg, false)
                Store.removeFrom(ctx, Store.HIDDEN, pkg)
            }
        }
    }

    /** Apps that must never be hidden, or the phone stops being usable. */
    fun protectedPackages(ctx: Context): Set<String> {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val home = pm.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
        val dialer = runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()
        return setOfNotNull(ctx.packageName, CHROME, "com.android.settings", home, dialer, sms)
    }

    private fun installedBrowsers(ctx: Context): Set<String> {
        // A made-up host only matches general-purpose browsers, not apps with deep links for their own domain.
        val probe = Intent(Intent.ACTION_VIEW, "https://anchor-probe.invalid/".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        return ctx.packageManager
            .queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .toSet()
    }

    /** Lifts everything but stays device owner, so turning protection on again takes one tap. */
    fun releaseAll(ctx: Context) {
        if (!isDeviceOwner(ctx)) return
        val dpm = dpm(ctx)
        val a = admin(ctx)
        safe("always-on vpn off") { dpm.setAlwaysOnVpnPackage(a, null, false) }
        FilterVpnService.stop(ctx)
        val extra = listOf(
            UserManager.DISALLOW_INSTALL_APPS,
            UserManager.DISALLOW_DEBUGGING_FEATURES,
            UserManager.DISALLOW_CONFIG_VPN,
            UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
        )
        (baseRestrictions(strict = true) + extra).forEach { r ->
            safe("clear $r") { dpm.clearUserRestriction(a, r) }
        }
        Store.stringSet(ctx, Store.HIDDEN).forEach { pkg -> safe("unhide $pkg") { dpm.setApplicationHidden(a, pkg, false) } }
        Store.edit(ctx) {
            remove(Store.HIDDEN)
            remove(Store.AUTO_HIDDEN)
        }
        BROWSERS.forEach { pkg -> safe("policy $pkg") { dpm.setApplicationRestrictions(a, pkg, Bundle()) } }
        safe("release chrome") { dpm.setUninstallBlocked(a, CHROME, false) }
        safe("release self") { dpm.setUninstallBlocked(a, ctx.packageName, false) }
        Store.setActivated(ctx, false)
    }

    /** Android doesn't let a device owner be uninstalled. Getting the role back takes a computer and a phone without accounts. */
    fun giveUpDeviceOwner(ctx: Context) {
        if (!isDeviceOwner(ctx) || isEnforcing(ctx)) return
        @Suppress("DEPRECATION")
        safe("clear device owner") { dpm(ctx).clearDeviceOwnerApp(ctx.packageName) }
    }

    private inline fun safe(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "Failed: $what", e)
        }
    }
}
