package io.github.silverpalace.auto.driver.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import io.github.silverpalace.auto.driver.capture.looksBlack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * AccessibilityService providing gesture dispatch, API 30+/34+ screenshot capture, and the
 * exempt `TYPE_ACCESSIBILITY_OVERLAY` floating emergency-stop pill.
 */
class GameA11yService : AccessibilityService() {
    private val gestureThread = HandlerThread("sp-a11y-gesture").apply { start() }
    private val gestureHandler = Handler(gestureThread.looper)
    private val shotExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "sp-a11y-shot") }
    private val callbackExecutor = Executor { runnable ->
        runCatching { shotExecutor.execute(runnable) }.onFailure { runnable.run() }
    }

    var overlay: ControlPillOverlay? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = ControlPillOverlay(this, useAccessibilityOverlay = true) {
            onStopCallback?.invoke()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        overlay?.dismiss()
        overlay = null
        if (instance === this) instance = null
        gestureThread.quitSafely()
        shotExecutor.shutdown()
        super.onDestroy()
    }

    fun dispatchTap(x: Int, y: Int, holdMs: Long = 60L, timeoutMs: Long = 2_000L): Boolean {
        overlay?.setPassThrough(true)
        try {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs.coerceAtLeast(20L))
            val description = GestureDescription.Builder().addStroke(stroke).build()
            val latch = CountDownLatch(1)
            var completed = false
            val sent = dispatchGesture(
                description,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed = true
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                },
                gestureHandler,
            )
            if (!sent) return false
            latch.await(holdMs + timeoutMs, TimeUnit.MILLISECONDS)
            return completed
        } finally {
            overlay?.setPassThrough(false)
        }
    }

    fun findTargetGameWindowId(packages: Set<String> = TARGET_PACKAGES): Int? {
        val list = windows ?: return null
        return list.firstOrNull { win ->
            val pkg = win.root?.packageName?.toString()
            pkg != null && pkg in packages
        }?.id
    }

    fun takeGameScreenshot(timeoutMs: Long = 2_500L): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val targetWindowId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            findTargetGameWindowId()
        } else {
            null
        }
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val hw = result.hardwareBuffer
                try {
                    val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                    if (wrapped != null) {
                        val copy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                        wrapped.recycle()
                        if (!looksBlack(copy)) {
                            bitmap = copy
                        } else {
                            copy.recycle()
                        }
                    }
                } finally {
                    hw.close()
                    latch.countDown()
                }
            }

            override fun onFailure(errorCode: Int) {
                latch.countDown()
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && targetWindowId != null) {
            takeScreenshotOfWindow(targetWindowId, callbackExecutor, callback)
        } else {
            val pill = overlay
            try {
                if (pill != null && !pill.hideForCapture(true)) return null
                takeScreenshot(Display.DEFAULT_DISPLAY, callbackExecutor, callback)
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } finally {
                pill?.hideForCapture(false)
            }
            return bitmap
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return bitmap
    }

    companion object {
        val TARGET_PACKAGES: Set<String> = setOf(
            "com.happyelements.silverpalace",
            "com.elementagames.silverpalace.google",
        )

        @Volatile
        var instance: GameA11yService? = null
            private set

        @Volatile
        var onStopCallback: (() -> Unit)? = null

        fun isConnected(): Boolean = instance != null
    }
}
