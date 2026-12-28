package app.anchor.filter

import android.content.Context
import app.anchor.data.Categories
import app.anchor.data.Places
import app.anchor.data.Store

object BlockList {
    @Volatile private var dnsDomains: Set<String> = emptySet()
    @Volatile private var switchedOff: Set<String> = emptySet()
    @Volatile private var allowed: Set<String> = emptySet()
    @Volatile private var allowedHere: Set<String> = emptySet()
    @Volatile private var chromeBlock: List<String> = emptyList()
    @Volatile private var downloaded: Set<String>? = null

    fun reload(ctx: Context) {
        val categories = Categories.enabled(ctx)
        val user = Store.stringSet(ctx, Store.USER_SITES)
        // Paths are encrypted on the wire, so entries like youtube.com/shorts only work in Chrome.
        dnsDomains = (categories.flatMap { it.domains } + user).filter { '/' !in it }.toHashSet()
        switchedOff = (Categories.all(ctx) - categories.toSet()).flatMap { it.domains }.toHashSet()
        chromeBlock = (categories.flatMap { it.domains + it.chromeOnly } + user).distinct()
        allowedHere = Places.sitesAllowedNow(ctx)
        allowed = Store.stringSet(ctx, Store.ALLOWED) + allowedHere
        if (downloaded == null) downloaded = ListUpdater.load(ctx)
    }

    fun reloadDownloaded(ctx: Context) {
        downloaded = ListUpdater.load(ctx)
    }

    fun chromeBlocklist(): List<String> = chromeBlock
    fun chromeAllowlist(): List<String> = allowed.toList()

    fun isBlocked(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (matches(h, allowed)) return false
        return matches(h, dnsDomains) || isListed(h)
    }

    /** On the user's own list of allowed sites, or allowed by a place right now. */
    fun isAllowed(host: String) = matches(host.lowercase().trimEnd('.'), allowed)

    /** Allowed because of where the phone is, so that can end at any moment. */
    fun isAllowedHere(host: String) = matches(host.lowercase().trimEnd('.'), allowedHere)

    /** Whether something blocks [entry] outside of places. Allowing it at a place does nothing otherwise. */
    fun isBlockedElsewhere(ctx: Context, entry: String): Boolean {
        val host = entry.substringBefore('/')
        if (matches(host, Store.stringSet(ctx, Store.ALLOWED))) return false
        return entry in chromeBlock || matches(host, chromeBlock.toHashSet()) || isListed(host)
    }

    /** The downloaded list has dating sites too, but those follow their own category. */
    private fun isListed(host: String) = matches(host, downloaded ?: emptySet()) && !matches(host, switchedOff)

    private fun matches(host: String, domains: Set<String>): Boolean {
        if (domains.isEmpty()) return false
        var h = host
        while (true) {
            if (h in domains) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    fun normalize(input: String): String? {
        val s = input.trim().lowercase()
            .removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .trimEnd('/')
        val host = s.substringBefore('/')
        if (host.isEmpty() || '.' !in host || !host.matches(Regex("[a-z0-9.-]+"))) return null
        if (s.any { it.isWhitespace() }) return null
        return s
    }
}
