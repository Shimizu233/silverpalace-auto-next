package io.github.silverpalace.auto.driver.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect as AndroidRect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import io.github.silverpalace.auto.driver.capture.ScreenProjectionService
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

    private val captureLock = Any()

    @Volatile
    private var lastShotUptimeMs: Long = 0L

    @Volatile
    private var windowShotUnsupported: Boolean = false

    var overlay: ControlPillOverlay? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ScreenProjectionService.clearStaleStatusIfInactive(this)
        overlay = ControlPillOverlay(this, useAccessibilityOverlay = true) {
            onStopCallback?.invoke()
        }
        if (AccessibilityAutoHealer.hasWriteSecureSettings(this)) {
            AccessibilityAutoHealer.setAutoHealEnabled(this, true)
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
        list.firstOrNull { win ->
            val pkg = win.root?.packageName?.toString()
            pkg != null && pkg in packages
        }?.let { return it.id }
        // Unreal Engine surfaces often omit AccessibilityNodeInfo root; fall back to fullscreen landscape app window.
        val bounds = AndroidRect()
        return list.firstOrNull { win ->
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@firstOrNull false
            win.getBoundsInScreen(bounds)
            bounds.width() > bounds.height() && bounds.width() >= 1_200
        }?.id
    }

    fun takeGameScreenshot(timeoutMs: Long = 3_500L): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !windowShotUnsupported) {
            val targetWindowId = findTargetGameWindowId()
            if (targetWindowId != null) {
                val (winBmp, winErr) = captureOnce(timeoutMs) { cb ->
                    takeScreenshotOfWindow(targetWindowId, callbackExecutor, cb)
                }
                if (winBmp != null) {
                    return winBmp
                }
                Log.d(TAG, "takeScreenshotOfWindow failed (windowId=$targetWindowId err=$winErr)")
                if (winErr != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    windowShotUnsupported = true
                }
            }
        }
        val pill = overlay
        val dm = resources.displayMetrics
        val shouldHide = pill != null && pill.needsHideForCapture(dm.widthPixels, dm.heightPixels)
        return try {
            if (shouldHide && !pill.hideForCapture(true)) return null
            val (bmp, dispErr) = captureOnce(timeoutMs) { cb ->
                takeScreenshot(Display.DEFAULT_DISPLAY, callbackExecutor, cb)
            }
            if (bmp == null) Log.d(TAG, "takeScreenshot(DEFAULT_DISPLAY) failed (err=$dispErr)")
            bmp
        } finally {
            if (shouldHide) pill.hideForCapture(false)
        }
    }

    private fun captureOnce(
        timeoutMs: Long,
        start: (TakeScreenshotCallback) -> Unit,
    ): Pair<Bitmap?, Int> {
        repeat(2) { attempt ->
            val elapsed = SystemClock.uptimeMillis() - lastShotUptimeMs
            if (lastShotUptimeMs > 0L && elapsed < MIN_SHOT_INTERVAL_MS) {
                SystemClock.sleep(MIN_SHOT_INTERVAL_MS - elapsed)
            }
            val latch = CountDownLatch(1)
            var accepting = true
            var bitmap: Bitmap? = null
            var errorCode = 0
            val callback = object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val hw = result.hardwareBuffer
                    var copy: Bitmap? = null
                    try {
                        val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                        if (wrapped != null) {
                            val converted = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped.recycle()
                            if (converted != null && !looksBlack(converted)) {
                                copy = converted
                            } else {
                                converted?.recycle()
                            }
                        }
                        synchronized(captureLock) {
                            if (accepting) {
                                bitmap = copy
                                errorCode = if (copy != null) 0 else -2
                                copy = null
                            }
                        }
                    } finally {
                        copy?.recycle()
                        hw.close()
                        latch.countDown()
                    }
                }

                override fun onFailure(code: Int) {
                    synchronized(captureLock) {
                        if (accepting) errorCode = code
                    }
                    latch.countDown()
                }
            }
            lastShotUptimeMs = SystemClock.uptimeMillis()
            start(callback)
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            val resultBmp: Bitmap?
            val resultErr: Int
            synchronized(captureLock) {
                accepting = false
                resultBmp = bitmap
                bitmap = null
                resultErr = errorCode
            }
            if (resultBmp != null) return resultBmp to 0
            if (resultErr != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || attempt == 1) {
                return null to resultErr
            }
            SystemClock.sleep(MIN_SHOT_INTERVAL_MS)
        }
        return null to -1
    }

    companion object {
        private const val TAG = "SpA11y"
        private const val MIN_SHOT_INTERVAL_MS = 1_050L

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

        fun isEnabledInSystem(context: Context): Boolean {
            if (isConnected()) return true
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
            val expectedCls = GameA11yService::class.java.name
            return runCatching {
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                    val si = info.resolveInfo?.serviceInfo
                    si != null && si.packageName == context.packageName && si.name == expectedCls
                }
            }.getOrDefault(false)
        }
    }
}
