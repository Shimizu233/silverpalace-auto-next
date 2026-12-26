package io.github.silverpalace.auto.driver.keepalive

/**
 * Pure JVM adaptive pacing guard driven by Android `PowerManager.THERMAL_STATUS_*` callbacks.
 * Adds extra delay while the device is at or above moderate thermal pressure and clears only
 * after cooling remains sustained for [coolDownWindowMs].
 */
class ThermalThrottleGuard(
    private val coolDownWindowMs: Long = DEFAULT_COOLDOWN_MS,
    private val moderateThreshold: Int = DEFAULT_MODERATE_STATUS,
    private val throttledExtraDelayMs: Long = DEFAULT_EXTRA_DELAY_MS,
) {
    var throttled: Boolean = false
        private set

    private var latestStatus: Int? = null
    private var coolStartedAtMs: Long? = null

    fun onThermalStatus(status: Int, uptimeMs: Long): Boolean {
        if (status !in 0..6) return false
        val wasThrottled = throttled
        latestStatus = status
        if (status >= moderateThreshold) {
            throttled = true
            coolStartedAtMs = null
        } else if (throttled && coolStartedAtMs == null) {
            coolStartedAtMs = uptimeMs
        }
        evaluateRecovery(uptimeMs)
        return wasThrottled != throttled
    }

    fun extraSleepMs(uptimeMs: Long): Long {
        evaluateRecovery(uptimeMs)
        return if (throttled) throttledExtraDelayMs else 0L
    }

    private fun evaluateRecovery(uptimeMs: Long) {
        val status = latestStatus ?: return
        val started = coolStartedAtMs ?: return
        if (status < moderateThreshold && uptimeMs >= started && uptimeMs - started >= coolDownWindowMs) {
            throttled = false
            coolStartedAtMs = null
        }
    }

    companion object {
        const val DEFAULT_MODERATE_STATUS = 2
        const val DEFAULT_COOLDOWN_MS = 45_000L
        const val DEFAULT_EXTRA_DELAY_MS = 400L
    }
}
