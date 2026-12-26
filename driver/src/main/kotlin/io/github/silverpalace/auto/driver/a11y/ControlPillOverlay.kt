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
import io.github.silverpalace.auto.core.model.Rect
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Minimal static floating status pill + emergency stop button.
 *
 * Defaults to the bottom-left UID corner so full-display screenshots stay flicker-free without
 * hiding the pill; callers filter [currentBounds] from OCR output and only hide temporarily if
 * the user drags the pill out of the safe dock zones.
 */
class ControlPillOverlay(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean,
    private val onStopRequested: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val windowContext: Context = resolveWindowContext(context, useAccessibilityOverlay)
    private val wm = windowContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: LinearLayout? = null
    private var statusView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var hideDepth = 0
    private var passThrough = false
    private var shown = false

    @Volatile
    private var cachedBounds: Rect? = null

    fun currentBounds(): Rect? = if (shown) cachedBounds else null

    fun needsHideForCapture(screenWidth: Int, screenHeight: Int): Boolean {
        if (!shown) return false
        val b = cachedBounds ?: return false
        if (screenWidth <= 0 || screenHeight <= 0) return false
        val inBottomLeftSafeZone =
            b.right <= (screenWidth * 0.22f).toInt() && b.top >= (screenHeight * 0.84f).toInt()
        val inTopCenterSafeZone =
            b.bottom <= (screenHeight * 0.12f).toInt() &&
                b.left >= (screenWidth * 0.32f).toInt() &&
                b.right <= (screenWidth * 0.70f).toInt()
        return !(inBottomLeftSafeZone || inTopCenterSafeZone)
    }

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
                gravity = Gravity.BOTTOM or Gravity.START
                x = dp(8)
                y = dp(6)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setCanPlayMoveAnimation(false)
                }
            }
            container.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                updateCachedBounds(v)
            }
            attachDrag(container, lp)
            runCatching {
                wm.addView(container, lp)
                rootView = container
                params = lp
                shown = true
                container.post { updateCachedBounds(container) }
            }
        }
    }

    fun updateStatus(text: String) {
        main.post {
            statusView?.text = text
            rootView?.let(::updateCachedBounds)
        }
    }

    fun dismiss() {
        main.post {
            val view = rootView ?: return@post
            runCatching { wm.removeView(view) }
            rootView = null
            statusView = null
            params = null
            hideDepth = 0
            cachedBounds = null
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

    /** Temporarily hides the pill only when [needsHideForCapture] indicates it overlaps game UI. */
    fun hideForCapture(hide: Boolean): Boolean {
        if (!shown) return true
        val latch = CountDownLatch(1)
        var updated = true
        main.post {
            try {
                val wasHidden = hideDepth > 0
                if (hide) hideDepth++ else if (hideDepth > 0) hideDepth--
                val isHidden = hideDepth > 0
                if (wasHidden != isHidden) applyVisibility(isHidden)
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

    private fun updateCachedBounds(view: View) {
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        cachedBounds = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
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
            if (!useAccessibilityOverlay && hideDepth == 0) lp.alpha = 1f
        }
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun applyVisibility(hidden: Boolean) {
        val view = rootView ?: return
        val lp = params ?: return
        if (hidden) {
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
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), 0x66FFFFFF)
        }
        val row = LinearLayout(windowContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dp(10), dp(4), dp(6), dp(4))
        }
        val status = TextView(windowContext).apply {
            text = initialStatus
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(8), 0)
            maxLines = 1
        }
        val stopBg = GradientDrawable().apply {
            setColor(0xFFE53935.toInt())
            cornerRadius = dp(10).toFloat()
        }
        val stopBtn = TextView(windowContext).apply {
            text = "停止"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            background = stopBg
            setPadding(dp(8), dp(3), dp(8), dp(3))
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
        view.setOnTouchListener { v, ev ->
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
                    // Inverted Y offset because gravity anchors the pill to Gravity.BOTTOM.
                    lp.y = (startY - (ev.rawY - touchY).toInt()).coerceAtLeast(0)
                    runCatching { wm.updateViewLayout(v, lp) }
                    v.post { updateCachedBounds(v) }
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
