package io.github.silverpalace.auto.driver.a11y

/** Main-thread reference-counted overlay visibility coordinator. */
class CaptureVisibility {
    private var holds = 0
    val hidden: Boolean get() = holds > 0

    fun update(hide: Boolean): Boolean {
        val before = hidden
        if (hide) holds++ else if (holds > 0) holds--
        return before != hidden
    }
}
