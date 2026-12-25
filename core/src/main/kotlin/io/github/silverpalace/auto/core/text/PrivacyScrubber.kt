package io.github.silverpalace.auto.core.text

/** Exact port of upstream `privacy.py`. */
object PrivacyScrubber {
    private val LONG_DIGITS = Regex("\\d{8,}")
    private val UID_LABEL = Regex("(?i)(?:UID|U[丨|lI1]D|[引J]ID|[引J]D)\\s*[:：]?\\s*\\S*")

    fun scrub(text: Any?): String =
        LONG_DIGITS.replace(UID_LABEL.replace(text.toString(), "UID:****"), "<id>")
}
