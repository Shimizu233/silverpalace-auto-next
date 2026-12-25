package io.github.silverpalace.auto.driver.keepalive

/**
 * Monotonic thermal throttling state machine with hysteresis.
 */
class ThermalPolicy(private val recoveryMs: Long = RECOVERY_MS) {
    var status: Int? = null
        private set
    var lightweight: Boolean = false
        private set
    var coolSince: Long? = null
        private set

    fun update(value: Int, nowMs: Long): Boolean {
        if (value !in 0..6) return false
        val before = Triple(status, lightweight, coolSince)
        status = value
        if (value >= MODERATE) {
            lightweight = true
            coolSince = null
        } else if (lightweight && coolSince == null) {
            coolSince = nowMs
        }
        advance(nowMs)
        return Triple(status, lightweight, coolSince) != before
    }

    fun advance(nowMs: Long): Boolean {
        val since = coolSince ?: return false
        val cur = status ?: return false
        if (cur !in 0 until MODERATE || nowMs < since || nowMs - since < recoveryMs) return false
        lightweight = false
        coolSince = null
        return true
    }

    companion object {
        const val MODERATE = 2
        const val RECOVERY_MS = 30_000L
    }
}
