package io.github.silverpalace.auto.driver.keepalive

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Chinese OEM background survival settings launcher with exported-activity guards.
 */
object VendorSettings {
    data class Page(
        val pkg: String,
        val cls: String? = null,
        val action: String? = null,
        val packageExtra: String? = null,
        val labelExtra: String? = null,
    )

    enum class Switch(val wire: String) {
        BACKGROUND("background"),
        AUTOSTART("autostart"),
        POPUP("popup"),
    }

    const val VIVO = "vivo"
    const val XIAOMI = "xiaomi"
    const val HUAWEI = "huawei"
    const val HONOR = "honor"
    const val OPPO = "oppo"
    const val SAMSUNG = "samsung"

    private const val VIVO_PERMISSIONS = "com.vivo.permissionmanager"
    private const val IQOO_SECURE = "com.iqoo.secure"
    private const val MIUI_SECURITY = "com.miui.securitycenter"
    private const val HUAWEI_MANAGER = "com.huawei.systemmanager"
    private const val HONOR_MANAGER = "com.hihonor.systemmanager"

    fun vendorOf(manufacturer: String?, brand: String?): String? = match(manufacturer) ?: match(brand)

    private fun match(name: String?): String? {
        val n = name?.trim()?.lowercase() ?: return null
        fun any(vararg keys: String) = keys.any { n.startsWith(it) }
        return when {
            any("vivo", "iqoo") -> VIVO
            any("xiaomi", "redmi", "poco") -> XIAOMI
            any("huawei") -> HUAWEI
            any("honor", "hihonor") -> HONOR
            any("oppo", "oneplus", "realme") -> OPPO
            any("samsung") -> SAMSUNG
            else -> null
        }
    }

    fun pages(vendor: String?, switch: Switch = Switch.BACKGROUND): List<Page> = when (vendor) {
        VIVO -> when (switch) {
            Switch.BACKGROUND -> listOf(
                Page("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"),
                Page("com.iqoo.powersaving", "com.iqoo.powersaving.PowerSavingManagerActivity"),
            )
            Switch.AUTOSTART -> listOf(
                Page(VIVO_PERMISSIONS, "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                Page(IQOO_SECURE, "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                Page(IQOO_SECURE, "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            )
            Switch.POPUP -> listOf(
                Page(VIVO_PERMISSIONS, "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity", packageExtra = "packagename"),
                Page(VIVO_PERMISSIONS, action = "permission.intent.action.softPermissionDetail", packageExtra = "packagename"),
                Page(VIVO_PERMISSIONS, "com.vivo.permissionmanager.activity.PurviewTabActivity"),
            )
        }
        XIAOMI -> when (switch) {
            Switch.BACKGROUND -> listOf(
                Page("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", packageExtra = "package_name", labelExtra = "package_label"),
            )
            Switch.AUTOSTART -> listOf(Page(MIUI_SECURITY, "com.miui.permcenter.autostart.AutoStartManagementActivity"))
            Switch.POPUP -> listOf(
                Page(MIUI_SECURITY, "com.miui.permcenter.permissions.PermissionsEditorActivity", packageExtra = "extra_pkgname"),
                Page(MIUI_SECURITY, "com.miui.permcenter.permissions.AppPermissionsEditorActivity", packageExtra = "extra_pkgname"),
            )
        }
        HUAWEI -> if (switch == Switch.BACKGROUND) {
            listOf(
                Page(HUAWEI_MANAGER, "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                Page(HUAWEI_MANAGER, "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
                Page(HUAWEI_MANAGER, "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
        } else {
            emptyList()
        }
        HONOR -> if (switch == Switch.BACKGROUND) {
            listOf(
                Page(HONOR_MANAGER, "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                Page(HUAWEI_MANAGER, "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            )
        } else {
            emptyList()
        }
        else -> emptyList()
    }

    fun availableSwitches(vendor: String?): List<Switch> = when (vendor) {
        VIVO, XIAOMI -> listOf(Switch.BACKGROUND, Switch.AUTOSTART, Switch.POPUP)
        HUAWEI, HONOR, OPPO -> listOf(Switch.BACKGROUND)
        else -> emptyList()
    }

    fun openVendorPage(context: Context, switch: Switch): Boolean {
        val vendor = vendorOf(android.os.Build.MANUFACTURER, android.os.Build.BRAND)
        val appLabel = runCatching {
            context.applicationInfo.loadLabel(context.packageManager).toString()
        }.getOrDefault(context.packageName)
        for (page in pages(vendor, switch)) {
            val intent = Intent().apply {
                if (page.cls != null) component = ComponentName(page.pkg, page.cls)
                if (page.action != null) {
                    action = page.action
                    setPackage(page.pkg)
                }
                page.packageExtra?.let { putExtra(it, context.packageName) }
                page.labelExtra?.let { putExtra(it, appLabel) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val resolved = runCatching { intent.resolveActivityInfo(context.packageManager, 0) }.getOrNull()
            if (resolved?.exported == true) {
                val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                if (started) return true
            }
        }
        RestrictedSettings.openAppDetails(context)
        return false
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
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
