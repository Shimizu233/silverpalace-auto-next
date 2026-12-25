package io.github.silverpalace.auto.driver

import android.app.AppOpsManager
import io.github.silverpalace.auto.driver.a11y.CaptureVisibility
import io.github.silverpalace.auto.driver.a11y.KeeperPlan
import io.github.silverpalace.auto.driver.keepalive.RestrictedSettings
import io.github.silverpalace.auto.driver.keepalive.ThermalPolicy
import io.github.silverpalace.auto.driver.keepalive.VendorSettings
import io.github.silverpalace.auto.driver.ocr.PpOcrV6Engine
import io.github.silverpalace.auto.driver.ocr.PpOcrV6ModelStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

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

    @Test
    fun ppOcrModelStoreExtractsVerifiesAndSkipsRedundantCopy() {
        val dir = Files.createTempDirectory("sp-ocr-store-ok").toFile()
        try {
            val payloads = mapOf(
                "det.onnx" to "det-model-bytes".toByteArray(Charsets.UTF_8),
                "rec.onnx" to "rec-model-bytes-longer".toByteArray(Charsets.UTF_8),
                "ppocrv6_dict.txt" to "a\nb\nc\n".toByteArray(Charsets.UTF_8),
            )
            val specs = payloads.map { (name, bytes) ->
                PpOcrV6ModelStore.ModelSpec(name, bytes.size.toLong(), sha256Hex(bytes))
            }
            var openCount = 0
            val opener: (String) -> ByteArrayInputStream? = { path ->
                openCount++
                payloads[path.substringAfterLast('/')]?.let(::ByteArrayInputStream)
            }

            assertFalse(PpOcrV6ModelStore.isBundleUpToDate(dir, specs))
            assertTrue(PpOcrV6ModelStore.ensureReady(dir, specs, opener))
            assertEquals(3, openCount)
            assertTrue(PpOcrV6ModelStore.isBundleUpToDate(dir, specs))
            assertTrue(File(dir, PpOcrV6ModelStore.MANIFEST_FILE).isFile)

            assertTrue(PpOcrV6ModelStore.ensureReady(dir, specs, opener))
            assertEquals(3, openCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ppOcrModelStoreRejectsCorruptedAssetWithoutLeavingPartials() {
        val dir = Files.createTempDirectory("sp-ocr-store-bad").toFile()
        try {
            val good = "valid-bytes".toByteArray(Charsets.UTF_8)
            val specs = listOf(
                PpOcrV6ModelStore.ModelSpec("det.onnx", good.size.toLong(), sha256Hex(good)),
            )
            assertThrows(IllegalStateException::class.java) {
                PpOcrV6ModelStore.ensureReady(dir, specs) {
                    ByteArrayInputStream("tamper-byte".toByteArray(Charsets.UTF_8))
                }
            }
            assertFalse(File(dir, "det.onnx.tmp").exists())
            assertFalse(File(dir, "det.onnx").exists())
            assertFalse(PpOcrV6ModelStore.isBundleUpToDate(dir, specs))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ppOcrModelStoreMissingAssetFallsBackToManualFiles() {
        val dir = Files.createTempDirectory("sp-ocr-store-missing").toFile()
        try {
            val specs = listOf(
                PpOcrV6ModelStore.ModelSpec("det.onnx", 10L, "0".repeat(64)),
                PpOcrV6ModelStore.ModelSpec("rec.onnx", 10L, "1".repeat(64)),
            )
            assertFalse(PpOcrV6ModelStore.ensureReady(dir, specs) { null })
            File(dir, "det.onnx").writeBytes(byteArrayOf(1, 2, 3))
            File(dir, "rec.onnx").writeBytes(byteArrayOf(4, 5, 6))
            assertTrue(PpOcrV6ModelStore.ensureReady(dir, specs) { null })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ppOcrUnclipPaddingMatchesDbNetFormula() {
        assertEquals(10, PpOcrV6Engine.unclipPadding(80, 14))
        assertEquals(2, PpOcrV6Engine.unclipPadding(2, 2))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
