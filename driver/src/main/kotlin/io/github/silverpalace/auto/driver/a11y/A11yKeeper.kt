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
 * Restores [GameA11yService] when `WRITE_SECURE_SETTINGS` is held and the service was stripped
 * or left listed-but-unbound after force-stop / ROM cleanup / APK upgrade.
 */
object A11yKeeper {
    private const val TAG = "SpA11yKeeper"
    private const val PREFS = "sp_a11y_keeper"
    private const val KEY_ENABLED = "keep_enabled"
    private const val REBIND_GAP_MS = 1_000L

    private val switchLock = Any()
    private var plan: KeeperPlan? = null

    fun granted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(switchLock) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        }
    }

    @Synchronized
    fun check(context: Context): Boolean {
        val app = context.applicationContext
        val currentPlan = plan ?: KeeperPlan(app.packageName, GameA11yService::class.java.name).also { plan = it }
        val on = isEnabled(app)
        val connected = GameA11yService.isEnabledInSystem(app)
        val hasPerm = on && !connected && granted(app)
        val list = if (hasPerm) read(app) else null
        val step = currentPlan.next(on, hasPerm, list, connected, SystemClock.elapsedRealtime())
        try {
            when (step) {
                KeeperPlan.Step.ADD -> if (!writeIfAllowed(app, currentPlan, enable = true)) return false
                KeeperPlan.Step.REBIND -> {
                    if (!writeIfAllowed(app, currentPlan, enable = false)) return false
                    SystemClock.sleep(REBIND_GAP_MS)
                    if (!writeIfAllowed(app, currentPlan, enable = true)) return false
                }
                KeeperPlan.Step.NONE -> return hasPerm
            }
            Log.i(TAG, "accessibility service ${if (step == KeeperPlan.Step.ADD) "re-added" else "rebound"}")
        } catch (e: Exception) {
            Log.w(TAG, "accessibility restore failed", e)
        }
        return hasPerm
    }

    private fun writeIfAllowed(app: Context, plan: KeeperPlan, enable: Boolean): Boolean =
        synchronized(switchLock) {
            if (!isEnabled(app) || !granted(app)) return@synchronized false
            val current = read(app)
            val updated = if (enable) plan.withMe(current) else plan.withoutMe(current)
            check(Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated))
            if (enable) {
                check(Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1))
            }
            true
        }

    private fun read(app: Context): String? =
        Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            val pending = goAsync()
            Thread({
                try {
                    check(context)
                } finally {
                    pending.finish()
                }
            }, "sp-a11y-keeper").start()
        }
    }
}

/** Pure JVM decision logic for [A11yKeeper]. */
class KeeperPlan(private val pkg: String, private val cls: String) {
    enum class Step { NONE, ADD, REBIND }

    private val me = "$pkg/$cls"
    private var unboundSince = NEVER
    private var heldSince = NEVER
    private var writes = 0
    private var nextAt = 0L

    fun next(on: Boolean, granted: Boolean, list: String?, connected: Boolean, now: Long): Step {
        if (!on) {
            unboundSince = NEVER
            heldSince = NEVER
            writes = 0
            nextAt = 0L
            return Step.NONE
        }
        if (connected) {
            unboundSince = NEVER
            if (heldSince == NEVER) heldSince = now
            if (now - heldSince >= STABLE_MS) {
                writes = 0
                nextAt = 0L
            }
            return Step.NONE
        }
        heldSince = NEVER
        if (!granted) {
            unboundSince = NEVER
            return Step.NONE
        }
        val step = if (!listed(list)) {
            Step.ADD
        } else {
            if (unboundSince == NEVER) unboundSince = now
            if (now - unboundSince < UNBOUND_MS) return Step.NONE
            Step.REBIND
        }
        if (now < nextAt) return Step.NONE
        writes = (writes + 1).coerceAtMost(8)
        nextAt = now + backoff(writes)
        unboundSince = NEVER
        return step
    }

    fun listed(list: String?): Boolean = list.orEmpty().split(':').any(::ours)

    fun withMe(list: String?): String = when {
        listed(list) -> list.orEmpty()
        list.isNullOrEmpty() -> me
        else -> "$list:$me"
    }

    fun withoutMe(list: String?): String = list.orEmpty().split(':').filterNot(::ours).joinToString(":")

    private fun ours(entry: String): Boolean {
        val e = entry.trim()
        val slash = e.indexOf('/')
        if (slash <= 0 || e.substring(0, slash) != pkg) return false
        val c = e.substring(slash + 1)
        return c == cls || (c.startsWith('.') && pkg + c == cls)
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE
        const val UNBOUND_MS = 10_000L
        const val STABLE_MS = 60_000L
        const val BASE_BACKOFF_MS = 5_000L
        const val MAX_BACKOFF_MS = 600_000L

        fun backoff(writes: Int): Long {
            val shift = (writes - 1).coerceIn(0, 7)
            return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
