package app.anchor.protection

import android.content.Context
import app.anchor.data.Categories
import app.anchor.data.Category
import app.anchor.data.Places
import app.anchor.data.Rules
import app.anchor.data.Store
import app.anchor.filter.BlockList
import app.anchor.filter.FilterVpnService

/**
 * Every user-facing change goes through here. Stricter changes apply right away. Looser ones need an
 * open unlock, the grace period after turning on, or Anchor still off. Checked again here in case the
 * unlock ran out while the screen was open.
 */
object Control {
    fun canLoosen(ctx: Context) =
        !Policies.isEnforcing(ctx) || Unlock.state(ctx) == UnlockState.OPEN || Unlock.inGrace(ctx)

    fun addSite(ctx: Context, entry: String) {
        Store.addTo(ctx, Store.USER_SITES, entry)
        refreshBlocking(ctx)
    }

    fun removeSite(ctx: Context, entry: String) = loosen(ctx) {
        Store.removeFrom(ctx, Store.USER_SITES, entry)
        refreshBlocking(ctx)
    }

    fun allowSite(ctx: Context, entry: String) = loosen(ctx) {
        Store.addTo(ctx, Store.ALLOWED, entry)
        refreshBlocking(ctx)
    }

    fun unallowSite(ctx: Context, entry: String) {
        Store.removeFrom(ctx, Store.ALLOWED, entry)
        refreshBlocking(ctx)
    }

    /** Free, since a place without sites changes nothing. Allowing a site there is what needs an unlock. */
    fun addPlace(ctx: Context, name: String, latitude: Double, longitude: Double, radius: Int) =
        Places.add(ctx, name, latitude, longitude, radius)

    fun removePlace(ctx: Context, id: String) {
        Places.remove(ctx, id)
        refreshPlaces(ctx)
    }

    fun allowSiteAt(ctx: Context, placeId: String, entry: String): Boolean {
        val place = Places.get(ctx, placeId) ?: return false
        return loosen(ctx) {
            Places.update(ctx, place.with(sites = place.sites + entry))
            refreshPlaces(ctx)
        }
    }

    fun unallowSiteAt(ctx: Context, placeId: String, entry: String) {
        val place = Places.get(ctx, placeId) ?: return
        Places.update(ctx, place.with(sites = place.sites - entry))
        refreshPlaces(ctx)
    }

    fun setPlaceRadius(ctx: Context, placeId: String, radius: Int): Boolean {
        val place = Places.get(ctx, placeId) ?: return false
        return change(ctx, stricter = radius <= place.radius || place.sites.isEmpty()) {
            Places.update(ctx, place.with(radius = radius))
            refreshPlaces(ctx)
        }
    }

    fun setCategory(ctx: Context, category: Category, on: Boolean): Boolean {
        if (category.alwaysOn) return false
        return change(ctx, stricter = on) {
            Categories.setEnabled(ctx, category.id, on)
            refreshBlocking(ctx)
            Policies.syncApps(ctx)
        }
    }

    fun hideApp(ctx: Context, pkg: String) {
        Store.addTo(ctx, Store.USER_HIDDEN_APPS, pkg)
        Policies.syncApps(ctx)
    }

    fun showApp(ctx: Context, pkg: String) = loosen(ctx) {
        Store.removeFrom(ctx, Store.USER_HIDDEN_APPS, pkg)
        Policies.syncApps(ctx)
    }

    fun setRestarts(ctx: Context, value: Int) =
        change(ctx, stricter = value >= Rules.restarts(ctx)) { Rules.setRestarts(ctx, value) }

    fun setGapHours(ctx: Context, value: Int) =
        change(ctx, stricter = value >= Rules.gapHours(ctx)) { Rules.setGapHours(ctx, value) }

    fun setWindowMinutes(ctx: Context, value: Int) =
        change(ctx, stricter = value <= Rules.windowMinutes(ctx)) { Rules.setWindowMinutes(ctx, value) }

    fun setYoutubeStrict(ctx: Context, on: Boolean) = change(ctx, stricter = on) {
        Rules.setYoutubeStrict(ctx, on)
        ChromePolicy.apply(ctx)
    }

    fun setFreezeInstalls(ctx: Context, on: Boolean) = change(ctx, stricter = on) {
        Rules.setFreezeInstalls(ctx, on)
        Policies.applyAll(ctx)
    }

    fun setLockDeveloperOptions(ctx: Context, on: Boolean) = change(ctx, stricter = on) {
        Rules.setLockDeveloperOptions(ctx, on)
        Policies.applyAll(ctx)
    }

    fun setDnsFilter(ctx: Context, on: Boolean) = change(ctx, stricter = on) {
        Rules.setDnsFilter(ctx, on)
        Policies.applyAll(ctx)
        FilterVpnService.start(ctx)
    }

    /** Locking a host when none is locked is stricter; changing or clearing a locked one is looser. */
    fun setPrivateDnsHost(ctx: Context, host: String?) =
        change(ctx, stricter = Rules.privateDnsHost(ctx) == null && host != null) {
            Rules.setPrivateDnsHost(ctx, host)
            Policies.applyAll(ctx)
        }

    fun turnOff(ctx: Context) = loosen(ctx) {
        Policies.releaseAll(ctx)
        Unlock.lock(ctx)
    }

    /** Only once protection is off, or it would be a way around the unlock. */
    fun giveUpDeviceOwner(ctx: Context): Boolean {
        if (Policies.isEnforcing(ctx)) return false
        Policies.giveUpDeviceOwner(ctx)
        return true
    }

    private inline fun change(ctx: Context, stricter: Boolean, block: () -> Unit): Boolean =
        if (stricter) {
            block()
            true
        } else {
            loosen(ctx, block)
        }

    private inline fun loosen(ctx: Context, block: () -> Unit): Boolean {
        if (!canLoosen(ctx)) return false
        block()
        return true
    }

    private fun refreshPlaces(ctx: Context) {
        refreshBlocking(ctx)
        FilterVpnService.refreshPlaces(ctx)
    }

    private fun refreshBlocking(ctx: Context) {
        BlockList.reload(ctx)
        ChromePolicy.apply(ctx)
    }
}
