package io.github.silverpalace.auto.driver.keepalive

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Standard Android SDK helper for opening system permission screens and checking install source.
 * Uses only public Android framework APIs (no OEM private activities or hidden AppOps).
 */
object DeviceSettingsNavigator {
    enum class SideloadRestriction {
        NONE,
        MAYBE_RESTRICTED,
    }

    fun classifyInstallSource(sdkInt: Int, packageSource: Int?): SideloadRestriction {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) return SideloadRestriction.NONE
        return when (packageSource) {
            PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE,
            PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE,
            -> SideloadRestriction.MAYBE_RESTRICTED
            else -> SideloadRestriction.NONE
        }
    }

    fun detectSideloadRestriction(context: Context): SideloadRestriction {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return SideloadRestriction.NONE
        val source = runCatching {
            context.packageManager.getInstallSourceInfo(context.packageName).packageSource
        }.getOrNull()
        return classifyInstallSource(Build.VERSION.SDK_INT, source)
    }

    fun isBatteryUnrestricted(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openBatteryUnrestrictedPrompt(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            },
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            },
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return
        }
    }
}
