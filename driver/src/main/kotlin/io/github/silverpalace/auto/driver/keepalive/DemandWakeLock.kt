package io.github.silverpalace.auto.driver.keepalive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * Non-reference-counted `PARTIAL_WAKE_LOCK` with an 8 s idle grace window to prevent thrashing.
 */
class DemandWakeLock(
    context: Context,
    tag: String = "${context.packageName}:runner",
    private val idleGraceMs: Long = 8_000L,
) {
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
        setReferenceCounted(false)
    }
    private val main = Handler(Looper.getMainLooper())
    private var active = false
    private val releaseRunnable = Runnable {
        if (!active && lock.isHeld) {
            runCatching { lock.release() }
        }
    }

    @Synchronized
    fun setActive(needed: Boolean) {
        active = needed
        main.removeCallbacks(releaseRunnable)
        if (needed) {
            if (!lock.isHeld) {
                runCatching { lock.acquire() }
            }
        } else if (lock.isHeld) {
            main.postDelayed(releaseRunnable, idleGraceMs)
        }
    }

    @Synchronized
    fun releaseNow() {
        active = false
        main.removeCallbacks(releaseRunnable)
        if (lock.isHeld) {
            runCatching { lock.release() }
        }
    }
}
