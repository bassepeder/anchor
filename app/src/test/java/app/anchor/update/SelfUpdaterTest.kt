package app.anchor.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SelfUpdaterTest {
    private fun release(tag: String, vararg urls: String) = """
        {"tag_name": "$tag", "assets": [${urls.joinToString { """{"browser_download_url": "$it"}""" }}]}
    """

    private val apk = "https://github.com/bassepeder/anchor/releases/download/v0.1.3/anchor-0.1.3.apk"

    @Test
    fun `version codes match the build file`() {
        assertEquals(10203, SelfUpdater.versionCode("1.2.3"))
        assertEquals(103, SelfUpdater.versionCode("v0.1.3"))
        assertNull(SelfUpdater.versionCode("1.2"))
        assertNull(SelfUpdater.versionCode("1.2.300"))
        assertNull(SelfUpdater.versionCode("1.2.3-beta"))
    }

    @Test
    fun `only a higher version is newer`() {
        assertTrue(SelfUpdater.isNewer("0.1.3", "0.1.2"))
        assertTrue(SelfUpdater.isNewer("0.2.0", "0.1.9"))
        assertTrue(SelfUpdater.isNewer("0.1.10", "0.1.9"))
        assertFalse(SelfUpdater.isNewer("0.1.2", "0.1.2"))
        assertFalse(SelfUpdater.isNewer("0.1.1", "0.1.2"))
        assertFalse(SelfUpdater.isNewer("nonsense", "0.1.2"))
    }

    @Test
    fun `reads the version and APK from a release`() {
        val parsed = SelfUpdater.parseRelease(release("v0.1.3", "https://example.com/notes.txt", apk))
        assertEquals(SelfUpdater.Release("0.1.3", apk), parsed)
    }

    @Test
    fun `rejects releases without a usable APK`() {
        assertNull(SelfUpdater.parseRelease(release("v0.1.3")))
        assertNull(SelfUpdater.parseRelease(release("v0.1.3", "https://evil.example/anchor-0.1.3.apk")))
        assertNull(SelfUpdater.parseRelease(release("v0.1.3", "https://github.com/someone/else/releases/download/v9/a.apk")))
        assertNull(SelfUpdater.parseRelease(release("latest", apk)))
        assertNull(SelfUpdater.parseRelease("not json"))
        assertNull(SelfUpdater.parseRelease("{}"))
    }
}
