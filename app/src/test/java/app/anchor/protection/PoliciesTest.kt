package app.anchor.protection

import app.anchor.appContext
import app.anchor.data.Store
import app.anchor.turnOnProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PoliciesTest {
    private val ctx get() = appContext

    @Before
    fun setUp() = turnOnProtection()

    @Test
    fun `Brave isn't hidden with the other browsers, but can still be hidden by hand`() {
        Store.addTo(ctx, Store.AUTO_HIDDEN, listOf(Policies.BRAVE, "org.mozilla.firefox"))
        assertFalse(Policies.BRAVE in Policies.desiredHidden(ctx))
        assertNull(Policies.managedBy(ctx, Policies.BRAVE))
        assertTrue("org.mozilla.firefox" in Policies.desiredHidden(ctx))

        Control.hideApp(ctx, Policies.BRAVE)
        assertTrue(Policies.BRAVE in Policies.desiredHidden(ctx))
    }

    @Test
    fun `Brave gets the same policies as Chrome`() {
        ChromePolicy.apply(ctx)
        fun policy(pkg: String) = Policies.dpm(ctx).getApplicationRestrictions(Policies.admin(ctx), pkg)
        assertEquals("off", policy(Policies.BRAVE).getString("DnsOverHttpsMode"))
        assertEquals(1, policy(Policies.BRAVE).getInt("IncognitoModeAvailability"))
        assertEquals(
            policy(Policies.CHROME).getStringArray("URLBlocklist")!!.toList(),
            policy(Policies.BRAVE).getStringArray("URLBlocklist")!!.toList(),
        )
    }
}
