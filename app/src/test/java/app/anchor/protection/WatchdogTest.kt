package app.anchor.protection

import android.app.AlarmManager
import android.content.Intent
import android.os.Bundle
import app.anchor.appContext
import app.anchor.data.Rules
import app.anchor.data.Store
import app.anchor.filter.FilterVpnService
import app.anchor.turnOnProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WatchdogTest {
    private val ctx get() = appContext
    private val alarms get() = shadowOf(ctx.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private fun startedService() = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService

    @Before
    fun setUp() {
        turnOnProtection()
        Watchdog.arm(ctx)
    }

    private fun fire() = Watchdog().onReceive(ctx, Intent())

    @Test
    fun `a dead filter is started and the browsers lose what a place allowed`() {
        val stale = Bundle().apply { putStringArray("URLAllowlist", arrayOf("youtube.com")) }
        Policies.dpm(ctx).setApplicationRestrictions(Policies.admin(ctx), Policies.BRAVE, stale)
        fire()
        val policy = Policies.dpm(ctx).getApplicationRestrictions(Policies.admin(ctx), Policies.BRAVE)
        assertFalse("youtube.com" in policy.getStringArray("URLAllowlist")!!)
        assertEquals(FilterVpnService::class.java.name, startedService().component!!.className)
        assertEquals(1, alarms.size)
    }

    @Test
    fun `it does nothing and stops once Anchor or its filter is off`() {
        Rules.setDnsFilter(ctx, false)
        fire()
        assertNull(startedService())
        assertTrue(alarms.isEmpty())

        Rules.setDnsFilter(ctx, true)
        Store.setActivated(ctx, false)
        Watchdog.arm(ctx)
        fire()
        assertNull(startedService())
        assertTrue(alarms.isEmpty())
    }
}
