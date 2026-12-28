package app.anchor.filter

import app.anchor.appContext
import app.anchor.data.Categories
import app.anchor.data.Places
import app.anchor.data.Store
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BlockListTest {
    private val ctx get() = appContext

    @Before
    fun setUp() = BlockList.reload(ctx)

    @After
    fun tearDown() {
        Places.here = emptySet()
    }

    private fun userSites(vararg entries: String) {
        Store.addTo(ctx, Store.USER_SITES, entries.toList())
        BlockList.reload(ctx)
    }

    @Test
    fun `normalize strips scheme, www and trailing slash`() {
        assertEquals("youtube.com/shorts", BlockList.normalize("https://www.YouTube.com/shorts/"))
        assertEquals("example.com", BlockList.normalize("  http://example.com  "))
        assertEquals("m.example.com", BlockList.normalize("m.example.com"))
    }

    @Test
    fun `normalize rejects things that aren't sites`() {
        assertNull(BlockList.normalize(""))
        assertNull(BlockList.normalize("example"))
        assertNull(BlockList.normalize("ex_ample.com"))
        assertNull(BlockList.normalize("example.com/some path"))
    }

    @Test
    fun `built-in domains are blocked with their subdomains`() {
        assertTrue(BlockList.isBlocked("pornhub.com"))
        assertTrue(BlockList.isBlocked("www.pornhub.com"))
        assertTrue(BlockList.isBlocked("PornHub.com."))
    }

    @Test
    fun `matching stops at label boundaries`() {
        assertFalse(BlockList.isBlocked("notpornhub.com"))
        assertFalse(BlockList.isBlocked("pornhub.com.example.org"))
        assertFalse(BlockList.isBlocked("example.com"))
    }

    @Test
    fun `user sites are blocked with their subdomains`() {
        userSites("example.com")
        assertTrue(BlockList.isBlocked("news.example.com"))
    }

    @Test
    fun `paths are only blocked in Chrome`() {
        userSites("example.org/feed")
        assertFalse(BlockList.isBlocked("example.org"))
        assertTrue("example.org/feed" in BlockList.chromeBlocklist())
        assertTrue("youtube.com/shorts" in BlockList.chromeBlocklist())
        assertFalse(BlockList.isBlocked("www.youtube.com"))
    }

    @Test
    fun `chrome-only entries don't block other apps`() {
        assertTrue("facebook.com" in BlockList.chromeBlocklist())
        assertFalse(BlockList.isBlocked("facebook.com"))
    }

    @Test
    fun `allowed sites win, including their subdomains`() {
        userSites("example.com")
        Store.addTo(ctx, Store.ALLOWED, "docs.example.com")
        BlockList.reload(ctx)
        assertFalse(BlockList.isBlocked("docs.example.com"))
        assertFalse(BlockList.isBlocked("api.docs.example.com"))
        assertTrue(BlockList.isBlocked("www.example.com"))
        assertEquals(listOf("docs.example.com"), BlockList.chromeAllowlist())
    }

    @Test
    fun `a place only allows its own sites, and only while you're there`() {
        userSites("youtube.com", "example.com")
        val gym = Places.add(ctx, "Gym", 59.9139, 10.7522, 150)
        Places.update(ctx, gym.with(sites = setOf("youtube.com")))
        BlockList.reload(ctx)
        assertTrue(BlockList.isBlocked("www.youtube.com"))

        Places.here = setOf(gym.id)
        BlockList.reload(ctx)
        assertFalse(BlockList.isBlocked("www.youtube.com"))
        assertTrue(BlockList.isBlocked("example.com"))
        assertEquals(listOf("youtube.com"), BlockList.chromeAllowlist())
        // Shorts keep their own, more specific entry.
        assertTrue("youtube.com/shorts" in BlockList.chromeBlocklist())
    }

    @Test
    fun `blocked elsewhere ignores places but not the always-allowed list`() {
        userSites("youtube.com")
        assertTrue(BlockList.isBlockedElsewhere(ctx, "youtube.com"))
        assertTrue(BlockList.isBlockedElsewhere(ctx, "m.youtube.com"))
        assertTrue(BlockList.isBlockedElsewhere(ctx, "facebook.com/reel"))
        assertFalse(BlockList.isBlockedElsewhere(ctx, "example.com"))
        Store.addTo(ctx, Store.ALLOWED, "youtube.com")
        assertFalse(BlockList.isBlockedElsewhere(ctx, "youtube.com"))
    }

    @Test
    fun `switching a category off unblocks its domains`() {
        assertTrue(BlockList.isBlocked("instagram.com"))
        Categories.setEnabled(ctx, "social", false)
        BlockList.reload(ctx)
        assertFalse(BlockList.isBlocked("instagram.com"))
    }

    @Test
    fun `dating sites on the downloaded list follow the dating category`() {
        File(ctx.filesDir, "adult-list.txt").writeText("tinder.com\nbadoocdn.com\nadult.example\n")
        BlockList.reloadDownloaded(ctx)
        try {
            assertFalse(BlockList.isBlocked("tinder.com"))
            assertFalse(BlockList.isBlocked("img.badoocdn.com"))
            assertFalse(BlockList.isBlockedElsewhere(ctx, "tinder.com"))
            assertTrue(BlockList.isBlocked("adult.example"))
            Categories.setEnabled(ctx, "dating", true)
            BlockList.reload(ctx)
            assertTrue(BlockList.isBlocked("tinder.com"))
        } finally {
            File(ctx.filesDir, "adult-list.txt").delete()
            BlockList.reloadDownloaded(ctx)
        }
    }

    @Test
    fun `banks, payments and ID services are never blocked, whatever is switched on`() {
        Categories.all(ctx).forEach { Categories.setEnabled(ctx, it.id, true) }
        BlockList.reload(ctx)
        val needed = listOf(
            "nordea.no", "android.backend.nordea.com", "dnb.no", "sparebank1.no", "vipps.no", "api.vipps.no",
            "bankid.no", "api.app.bankid.no", "idporten.no", "altinn.no", "nets.eu", "paypal.com", "klarna.com",
            "pay.google.com", "fcm.googleapis.com", "playintegrity.googleapis.com", "accounts.google.com",
        )
        assertEquals(emptyList<String>(), needed.filter { BlockList.isBlocked(it) || SafeSearch.target(it, true) != null })
    }
}
