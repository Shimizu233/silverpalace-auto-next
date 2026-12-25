package io.github.silverpalace.auto.driver.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Minimal static floating status pill + emergency stop button with zero GPU animation overhead.
 * Prefers `TYPE_ACCESSIBILITY_OVERLAY` (exempt from Android 12+ untrusted touch blocking) and
 * falls back to `TYPE_APPLICATION_OVERLAY` with `alpha = 0f` when hidden/untouchable.
 */
class ControlPillOverlay(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean,
    private val onStopRequested: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val visibility = CaptureVisibility()
    private val windowContext: Context = resolveWindowContext(context, useAccessibilityOverlay)
    private val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var statusView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var passThrough = false
    private var shown = false

    fun show(initialStatus: String = "红藤待命") {
        main.post {
            if (shown) {
                statusView?.text = initialStatus
                return@post
            }
            if (!useAccessibilityOverlay && !Settings.canDrawOverlays(context)) return@post
            val container = buildView(initialStatus)
            val type = if (useAccessibilityOverlay) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(24)
                y = dp(120)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setCanPlayMoveAnimation(false)
                }
            }
            attachDrag(container, lp)
            runCatching {
                wm.addView(container, lp)
                rootView = container
                params = lp
                shown = true
            }
        }
    }

    fun updateStatus(text: String) {
        main.post { statusView?.text = text }
    }

    fun dismiss() {
        main.post {
            val view = rootView ?: return@post
            runCatching { wm.removeView(view) }
            rootView = null
            statusView = null
            params = null
            shown = false
        }
    }

    /** Temporarily makes the pill untouchable before injecting gestures (+80 ms InputFlinger settle). */
    fun setPassThrough(enabled: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyPassThrough(enabled)
            return
        }
        val latch = CountDownLatch(1)
        main.post {
            try {
                applyPassThrough(enabled)
            } finally {
                latch.countDown()
            }
        }
        latch.await(500L, TimeUnit.MILLISECONDS)
        if (enabled) SystemClock.sleep(80L)
    }

    /** Ref-counted self-hide before full-display screenshots (+120 ms SurfaceFlinger settle). */
    fun hideForCapture(hide: Boolean): Boolean {
        if (!shown) return true
        val latch = CountDownLatch(1)
        var updated = true
        main.post {
            try {
                val changed = visibility.update(hide)
                if (changed) applyVisibility()
            } catch (_: Exception) {
                updated = false
            } finally {
                latch.countDown()
            }
        }
        val ok = latch.await(500L, TimeUnit.MILLISECONDS) && updated
        if (hide && ok) SystemClock.sleep(120L)
        return ok
    }

    private fun applyPassThrough(enabled: Boolean) {
        passThrough = enabled
        val view = rootView ?: return
        val lp = params ?: return
        if (enabled) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (!useAccessibilityOverlay) lp.alpha = 0f
        } else {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            if (!useAccessibilityOverlay && !visibility.hidden) lp.alpha = 1f
        }
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun applyVisibility() {
        val view = rootView ?: return
        val lp = params ?: return
        if (visibility.hidden) {
            view.visibility = View.INVISIBLE
            if (!useAccessibilityOverlay) {
                lp.alpha = 0f
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { wm.updateViewLayout(view, lp) }
            }
        } else {
            view.visibility = View.VISIBLE
            if (!useAccessibilityOverlay && !passThrough) {
                lp.alpha = 1f
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }
    }

    private fun buildView(initialStatus: String): LinearLayout {
        val bg = GradientDrawable().apply {
            setColor(0xD91A1D24.toInt())
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0x66FFFFFF)
        }
        val row = LinearLayout(windowContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dp(12), dp(6), dp(8), dp(6))
        }
        val status = TextView(windowContext).apply {
            text = initialStatus
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, dp(10), 0)
            maxLines = 1
        }
        val stopBg = GradientDrawable().apply {
            setColor(0xFFE53935.toInt())
            cornerRadius = dp(12).toFloat()
        }
        val stopBtn = TextView(windowContext).apply {
            text = "停止"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = stopBg
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onStopRequested() }
        }
        statusView = status
        row.addView(status)
        row.addView(stopBtn)
        return row
    }

    private fun attachDrag(view: View, lp: WindowManager.LayoutParams) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (ev.rawX - touchX).toInt()
                    lp.y = startY + (ev.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(view, lp) }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), windowContext.resources.displayMetrics).toInt()

    companion object {
        private fun resolveWindowContext(context: Context, useA11yOverlay: Boolean): Context {
            if (!useA11yOverlay || context !is AccessibilityService) return context
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return context
                runCatching {
                    context.createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
                }.getOrDefault(context)
            } else {
                context
            }
        }
    }
}
