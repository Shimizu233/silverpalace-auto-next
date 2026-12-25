package io.github.silverpalace.auto.driver.capture

import android.graphics.Bitmap
import android.media.Image
import io.github.silverpalace.auto.vision.RgbImage
import java.nio.ByteBuffer

fun Bitmap.toRgbImage(): RgbImage {
    val safe = if (config == Bitmap.Config.ARGB_8888) this else copy(Bitmap.Config.ARGB_8888, false)
    val out = IntArray(safe.width * safe.height)
    safe.getPixels(out, 0, safe.width, 0, 0, safe.width, safe.height)
    if (safe !== this) safe.recycle()
    return RgbImage(width, height, out)
}

/**
 * Converts an `RGBA_8888` [Image] plane into an [RgbImage], handling GPU `rowStride` padding cleanly.
 */
fun Image.toRgbImage(): RgbImage {
    val plane = planes[0]
    val buffer: ByteBuffer = plane.buffer
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val w = width
    val h = height
    val argb = IntArray(w * h)
    val rowBytes = ByteArray(rowStride)
    buffer.rewind()
    var dst = 0
    for (y in 0 until h) {
        val remaining = buffer.remaining()
        val toRead = minOf(rowStride, remaining)
        buffer.get(rowBytes, 0, toRead)
        var col = 0
        for (x in 0 until w) {
            val r = rowBytes[col].toInt() and 0xFF
            val g = rowBytes[col + 1].toInt() and 0xFF
            val b = rowBytes[col + 2].toInt() and 0xFF
            argb[dst++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            col += pixelStride
        }
    }
    return RgbImage(w, h, argb)
}

/** Detects `FLAG_SECURE` or blank frames by sampling a 32x32 grid. */
fun looksBlack(bitmap: Bitmap): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return true
    var dark = 0
    var total = 0
    val stepsX = 32
    val stepsY = 32
    for (sy in 0 until stepsY) {
        val y = (sy * h / stepsY).coerceIn(0, h - 1)
        for (sx in 0 until stepsX) {
            val x = (sx * w / stepsX).coerceIn(0, w - 1)
            val px = bitmap.getPixel(x, y)
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            total++
            if (maxOf(r, g, b) < 12) dark++
        }
    }
    return dark.toDouble() / total >= 0.97
}
