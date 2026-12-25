package io.github.silverpalace.auto.driver

import android.app.AppOpsManager
import io.github.silverpalace.auto.driver.a11y.CaptureVisibility
import io.github.silverpalace.auto.driver.a11y.KeeperPlan
import io.github.silverpalace.auto.driver.keepalive.RestrictedSettings
import io.github.silverpalace.auto.driver.keepalive.ThermalPolicy
import io.github.silverpalace.auto.driver.keepalive.VendorSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DriverPolicyTests {
    @Test
    fun keeperPlanAddZombieRebindAndBackoff() {
        val pkg = "io.github.silverpalace.auto"
        val cls = "$pkg.driver.a11y.GameA11yService"
        val other = "com.example.tool/.OtherService"
        val plan = KeeperPlan(pkg, cls)

        assertEquals(KeeperPlan.Step.ADD, plan.next(on = true, granted = true, list = other, connected = false, now = 0L))
        assertEquals("$other:$pkg/$cls", plan.withMe(other))
        assertEquals(other, plan.withoutMe("$other:$pkg/$cls"))

        // Backoff blocks immediate repeat.
        assertEquals(KeeperPlan.Step.NONE, plan.next(on = true, granted = true, list = other, connected = false, now = 1_000L))

        // Zombie state (listed but unbound for 10 s) triggers REBIND after backoff.
        assertEquals(KeeperPlan.Step.NONE, plan.next(on = true, granted = true, list = "$pkg/$cls", connected = false, now = 6_000L))
        assertEquals(KeeperPlan.Step.REBIND, plan.next(on = true, granted = true, list = "$pkg/$cls", connected = false, now = 16_000L))

        // Connected for 60 s resets backoff.
        assertEquals(KeeperPlan.Step.NONE, plan.next(on = true, granted = true, list = "$pkg/$cls", connected = true, now = 20_000L))
        assertEquals(KeeperPlan.Step.NONE, plan.next(on = true, granted = true, list = "$pkg/$cls", connected = true, now = 81_000L))
        assertEquals(KeeperPlan.Step.ADD, plan.next(on = true, granted = true, list = "", connected = false, now = 82_000L))
    }

    @Test
    fun restrictedSettingsStatesAcrossAndroidVersions() {
        assertEquals(RestrictedSettings.CLEAR, RestrictedSettings.state(32, AppOpsManager.MODE_ERRORED, 3))
        assertEquals(RestrictedSettings.CLEAR, RestrictedSettings.state(33, AppOpsManager.MODE_ALLOWED, 3))
        assertEquals(RestrictedSettings.GUARDED, RestrictedSettings.state(33, AppOpsManager.MODE_ERRORED, 3))
        assertEquals(RestrictedSettings.ACKNOWLEDGED, RestrictedSettings.state(33, AppOpsManager.MODE_IGNORED, 3))
        assertEquals(RestrictedSettings.GUARDED, RestrictedSettings.state(35, AppOpsManager.MODE_DEFAULT, 3))
        assertEquals(RestrictedSettings.GUARDED, RestrictedSettings.state(35, AppOpsManager.MODE_DEFAULT, 4))
        assertEquals(RestrictedSettings.CLEAR, RestrictedSettings.state(35, AppOpsManager.MODE_DEFAULT, 2))
        assertNull(RestrictedSettings.state(35, AppOpsManager.MODE_DEFAULT, null))
    }

    @Test
    fun vendorSettingsChecksHuaweiBeforeHonor() {
        assertEquals(VendorSettings.HUAWEI, VendorSettings.vendorOf("HUAWEI", "HONOR"))
        assertEquals(VendorSettings.HONOR, VendorSettings.vendorOf("HONOR", "HONOR"))
        assertEquals(VendorSettings.XIAOMI, VendorSettings.vendorOf("Xiaomi", "Redmi"))
        assertEquals(VendorSettings.VIVO, VendorSettings.vendorOf("vivo", "iQOO"))
        assertEquals(VendorSettings.OPPO, VendorSettings.vendorOf("OnePlus", "OnePlus"))
        assertEquals(VendorSettings.SAMSUNG, VendorSettings.vendorOf("samsung", "samsung"))
        assertNull(VendorSettings.vendorOf("Google", "google"))
        assertTrue(VendorSettings.pages(VendorSettings.XIAOMI, VendorSettings.Switch.AUTOSTART).isNotEmpty())
        assertTrue(VendorSettings.pages(VendorSettings.VIVO, VendorSettings.Switch.BACKGROUND).isNotEmpty())
    }

    @Test
    fun thermalPolicyHysteresisAndUnknownIgnored() {
        val policy = ThermalPolicy(recoveryMs = 30_000L)
        assertFalse(policy.update(99, 1_000L))
        assertTrue(policy.update(ThermalPolicy.MODERATE, 2_000L))
        assertTrue(policy.lightweight)
        assertTrue(policy.update(0, 5_000L))
        assertTrue(policy.lightweight)
        assertFalse(policy.advance(34_999L))
        assertTrue(policy.advance(35_000L))
        assertFalse(policy.lightweight)
    }

    @Test
    fun captureVisibilityRefCounting() {
        val vis = CaptureVisibility()
        assertFalse(vis.hidden)
        assertTrue(vis.update(true))
        assertFalse(vis.update(true))
        assertTrue(vis.hidden)
        assertFalse(vis.update(false))
        assertTrue(vis.hidden)
        assertTrue(vis.update(false))
        assertFalse(vis.hidden)
    }
}
