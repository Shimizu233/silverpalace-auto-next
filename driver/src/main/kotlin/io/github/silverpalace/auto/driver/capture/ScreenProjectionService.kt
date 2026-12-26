package io.github.silverpalace.auto.driver.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import io.github.silverpalace.auto.vision.RgbImage
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * Dedicated `mediaProjection` Foreground Service owning a persistent [VirtualDisplay] and
 * [ImageReader] with rotation-safe resize (avoids Android 14+ repeat consent prompts).
 */
class ScreenProjectionService : Service() {
    private val readerThread = HandlerThread("sp-projection-reader").apply { start() }
    private val readerHandler = Handler(readerThread.looper)

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val latestFrame = AtomicReference<RgbImage?>(null)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startProjectionForeground()
        when (intent?.action) {
            ACTION_STOP -> {
                release()
                stopSelf()
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startCapture(resultCode, data)
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startProjectionForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "屏幕捕获", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("白银助手 · 屏幕捕获中")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        release()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mgr.getMediaProjection(resultCode, data) ?: run {
            stopSelf()
            return
        }
        mp.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    release()
                    stopSelf()
                }
            },
            readerHandler,
        )
        projection = mp
        instance = this
        updateStatusFile(true)

        val (w, h, dpi) = currentMetrics()
        val reader = createReader(w, h)
        imageReader = reader
        virtualDisplay = mp.createVirtualDisplay(
            "sp-capture",
            w,
            h,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            readerHandler,
        )
    }

    /** Reuses the existing [VirtualDisplay] on rotation so Android 14+ does not re-prompt. */
    fun resizeIfNeeded() {
        val vd = virtualDisplay ?: return
        val (w, h, dpi) = currentMetrics()
        val old = imageReader
        if (old != null && old.width == w && old.height == h) return
        vd.setSurface(null)
        old?.close()
        val next = createReader(w, h)
        imageReader = next
        vd.resize(w, h, dpi)
        vd.setSurface(next.surface)
    }

    fun captureLatest(): RgbImage? {
        resizeIfNeeded()
        return latestFrame.get()
    }

    private fun createReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    latestFrame.set(img.toRgbImage())
                } finally {
                    img.close()
                }
            }, readerHandler)
        }

    private fun currentMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            val dpi = resources.configuration.densityDpi
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), dpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.densityDpi)
        }
    }

    private fun updateStatusFile(running: Boolean) {
        runCatching {
            File(filesDir, STATUS_FILE).writeText(if (running) "running" else "idle", Charsets.UTF_8)
        }
    }

    private fun release() {
        if (instance === this) instance = null
        updateStatusFile(false)
        latestFrame.set(null)
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        val mp = projection
        projection = null
        runCatching { mp?.stop() }
    }

    override fun onDestroy() {
        release()
        readerThread.quitSafely()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "io.github.silverpalace.auto.action.START_PROJECTION"
        const val ACTION_STOP = "io.github.silverpalace.auto.action.STOP_PROJECTION"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "sp_projection"
        private const val NOTIFICATION_ID = 2002
        private const val STATUS_FILE = "projection.status"

        @Volatile
        var instance: ScreenProjectionService? = null
            private set

        fun isActive(): Boolean = instance != null

        fun isRunning(context: Context): Boolean =
            isActive() || runCatching {
                File(context.filesDir, STATUS_FILE).readText(Charsets.UTF_8).trim() == "running"
            }.getOrDefault(false)
    }
}
