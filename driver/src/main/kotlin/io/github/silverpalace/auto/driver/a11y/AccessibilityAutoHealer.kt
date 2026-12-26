package io.github.silverpalace.auto.driver.a11y

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/**
 * Restores [GameA11yService] via standard `Settings.Secure` APIs when `WRITE_SECURE_SETTINGS`
 * has been explicitly granted by the user (e.g. via ADB or Shizuku).
 */
object AccessibilityAutoHealer {
    private const val TAG = "SpA11yHealer"
    private const val PREF_FILE = "sp_a11y_heal"
    private const val PREF_ARMED = "armed"
    private const val TOGGLE_PAUSE_MS = 1_000L

    private val lock = Any()
    private var scheduler: HealScheduler? = null

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isAutoHealEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getBoolean(PREF_ARMED, false)

    fun setAutoHealEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_ARMED, enabled)
                .apply()
        }
    }

    @Synchronized
    fun restoreIfNeeded(context: Context): HealAction {
        val app = context.applicationContext
        val component = "${app.packageName}/${GameA11yService::class.java.name}"
        val activeScheduler = scheduler ?: HealScheduler(component).also { scheduler = it }
        val armed = isAutoHealEnabled(app)
        val granted = hasWriteSecureSettings(app)
        val bound = GameA11yService.isEnabledInSystem(app)
        val rawList = if (armed && granted && !bound) readEnabledServices(app) else null
        val action = activeScheduler.decide(
            autoHealEnabled = armed,
            hasPermission = granted,
            enabledListRaw = rawList,
            serviceActive = bound,
            uptimeMs = SystemClock.elapsedRealtime(),
        )
        runCatching {
            when (action) {
                HealAction.SKIP -> Unit
                HealAction.ENABLE -> {
                    if (writeComponentState(app, activeScheduler, enable = true)) {
                        Log.i(TAG, "Accessibility service restored into enabled list")
                    }
                }
                HealAction.CYCLE_REBIND -> {
                    if (writeComponentState(app, activeScheduler, enable = false)) {
                        SystemClock.sleep(TOGGLE_PAUSE_MS)
                        writeComponentState(app, activeScheduler, enable = true)
                        Log.i(TAG, "Accessibility service cycled to trigger rebind")
                    }
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to restore accessibility service", err)
        }
        return action
    }

    private fun writeComponentState(app: Context, helper: HealScheduler, enable: Boolean): Boolean =
        synchronized(lock) {
            if (!isAutoHealEnabled(app) || !hasWriteSecureSettings(app)) return@synchronized false
            val current = readEnabledServices(app)
            val updated = if (enable) helper.appendService(current) else helper.removeService(current)
            val wroteList = Settings.Secure.putString(
                app.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                updated,
            )
            if (!wroteList) return@synchronized false
            if (enable) {
                Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            } else {
                true
            }
        }

    private fun readEnabledServices(app: Context): String? =
        Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

    class PackageUpgradeReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            val pending = goAsync()
            Thread({
                try {
                    restoreIfNeeded(context)
                } finally {
                    pending.finish()
                }
            }, "sp-a11y-upgrade-heal").start()
        }
    }
}

enum class HealAction {
    SKIP,
    ENABLE,
    CYCLE_REBIND,
}

/**
 * Pure JVM retry and backoff policy for restoring a disabled or unbound accessibility service.
 */
class HealScheduler(
    private val serviceComponent: String,
    private val rebindWaitMs: Long = 10_000L,
    private val stableResetMs: Long = 60_000L,
    private val baseCooldownMs: Long = 10_000L,
    private val maxCooldownMs: Long = 600_000L,
) {
    private val pkgName: String = serviceComponent.substringBefore('/')
    private val fullClass: String = serviceComponent.substringAfter('/')

    private var listedUnboundSinceMs: Long = UNSET
    private var healthySinceMs: Long = UNSET
    private var attemptCount: Int = 0
    private var nextAllowedMs: Long = 0L

    fun decide(
        autoHealEnabled: Boolean,
        hasPermission: Boolean,
        enabledListRaw: String?,
        serviceActive: Boolean,
        uptimeMs: Long,
    ): HealAction {
        if (!autoHealEnabled) {
            resetTimers()
            attemptCount = 0
            nextAllowedMs = 0L
            return HealAction.SKIP
        }
        if (serviceActive) {
            listedUnboundSinceMs = UNSET
            if (healthySinceMs == UNSET) {
                healthySinceMs = uptimeMs
            } else if (uptimeMs - healthySinceMs >= stableResetMs) {
                attemptCount = 0
                nextAllowedMs = 0L
            }
            return HealAction.SKIP
        }
        healthySinceMs = UNSET
        if (!hasPermission) {
            listedUnboundSinceMs = UNSET
            return HealAction.SKIP
        }
        val candidateAction = if (!containsService(enabledListRaw)) {
            listedUnboundSinceMs = UNSET
            HealAction.ENABLE
        } else {
            if (listedUnboundSinceMs == UNSET) {
                listedUnboundSinceMs = uptimeMs
                return HealAction.SKIP
            }
            if (uptimeMs - listedUnboundSinceMs < rebindWaitMs) {
                return HealAction.SKIP
            }
            HealAction.CYCLE_REBIND
        }
        if (uptimeMs < nextAllowedMs) {
            return HealAction.SKIP
        }
        nextAllowedMs = uptimeMs + cooldownForAttempt(attemptCount)
        attemptCount = (attemptCount + 1).coerceAtMost(8)
        listedUnboundSinceMs = UNSET
        return candidateAction
    }

    fun containsService(rawList: String?): Boolean =
        rawList.orEmpty()
            .split(':')
            .any(::matchesComponent)

    fun appendService(rawList: String?): String = when {
        containsService(rawList) -> rawList.orEmpty()
        rawList.isNullOrBlank() -> serviceComponent
        else -> "$rawList:$serviceComponent"
    }

    fun removeService(rawList: String?): String =
        rawList.orEmpty()
            .split(':')
            .filter { it.isNotBlank() && !matchesComponent(it) }
            .joinToString(":")

    fun cooldownForAttempt(attemptIndex: Int): Long {
        val exponent = attemptIndex.coerceIn(0, 7)
        return (baseCooldownMs shl exponent).coerceAtMost(maxCooldownMs)
    }

    private fun resetTimers() {
        listedUnboundSinceMs = UNSET
        healthySinceMs = UNSET
    }

    private fun matchesComponent(entry: String): Boolean {
        val trimmed = entry.trim()
        val sep = trimmed.indexOf('/')
        if (sep <= 0) return false
        val pkg = trimmed.substring(0, sep)
        if (pkg != pkgName) return false
        val cls = trimmed.substring(sep + 1)
        val expanded = if (cls.startsWith('.')) pkg + cls else cls
        return expanded == fullClass
    }

    companion object {
        private const val UNSET = Long.MIN_VALUE
    }
}
