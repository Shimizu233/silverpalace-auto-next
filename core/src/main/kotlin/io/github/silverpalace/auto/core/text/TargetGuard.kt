package io.github.silverpalace.auto.core.text

/** Exact port of upstream `target_guard.py`. */
object TargetGuard {
    fun confirmedTarget(
        first: Int?,
        readAgain: () -> Int?,
        previous: Int? = null,
        full: String? = null,
        log: ((String) -> Unit)? = null,
    ): Int? {
        val second = readAgain()
        val fullIsDigits = full != null && full.isNotEmpty() && full.all { it.isDigit() }
        val suspect = first != second ||
            first == null ||
            first < 100 ||
            (previous != null && (first < previous || first > 8 * previous)) ||
            (fullIsDigits && full.toIntOrNull() != first)
        if (!suspect) return first

        val reads = listOf(readAgain(), readAgain(), readAgain())
        log?.invoke("目标复读 first=$first second=$second reads=$reads")
        for (value in reads) {
            if (value != null && value >= 100 && reads.count { it == value } >= 2) {
                if (previous != null && value > 8 * previous && value.toString() != full) {
                    return null
                }
                return value
            }
        }
        return null
    }
}
