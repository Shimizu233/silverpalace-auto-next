package io.github.silverpalace.auto.vision

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin replacements for the minimal OpenCV/NumPy operations used by `recog.py`.
 */
object ImageOps {
    /** Fixed-point BT.601 luminance matching OpenCV `COLOR_RGB2GRAY`. */
    fun rgbToGrayU8(r: Int, g: Int, b: Int): Int =
        ((4899 * r + 9617 * g + 1868 * b + 8192) ushr 14).coerceIn(0, 255)

    fun toGrayscaleU8(image: RgbImage): IntArray {
        val out = IntArray(image.argb.size)
        for (i in image.argb.indices) {
            val px = image.argb[i]
            out[i] = rgbToGrayU8((px ushr 16) and 0xFF, (px ushr 8) and 0xFF, px and 0xFF)
        }
        return out
    }

    /**
     * Converts RGB `0..255` to OpenCV `COLOR_RGB2HSV` uint8 ranges:
     * `H ∈ [0..179]`, `S ∈ [0..255]`, `V ∈ [0..255]`.
     */
    fun rgbToOpenCvHsv(r: Int, g: Int, b: Int): IntArray {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val v = maxC
        val s = if (maxC == 0) 0 else ((delta * 255.0) / maxC).roundToInt().coerceIn(0, 255)
        val h = if (delta == 0) {
            0
        } else {
            var hue = when (maxC) {
                r -> 60.0 * (g - b) / delta
                g -> 120.0 + 60.0 * (b - r) / delta
                else -> 240.0 + 60.0 * (r - g) / delta
            }
            if (hue < 0.0) hue += 360.0
            (hue / 2.0).roundToInt() % 180
        }
        return intArrayOf(h, s, v)
    }

    /** Returns `min(R, G, B)` for rows `[startY, image.height)`. */
    fun minRgbBand(image: RgbImage, startY: Int): IntArray {
        val h = image.height - startY
        if (h <= 0) return IntArray(0)
        val w = image.width
        val out = IntArray(w * h)
        var dst = 0
        for (y in startY until image.height) {
            var src = y * w
            for (x in 0 until w) {
                val px = image.argb[src++]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                out[dst++] = minOf(r, g, b)
            }
        }
        return out
    }

    /** Bilinear resize matching OpenCV `INTER_LINEAR` pixel-center alignment. */
    fun resizeBilinear(image: RgbImage, dstW: Int, dstH: Int): RgbImage {
        if (dstW <= 0 || dstH <= 0 || image.width <= 0 || image.height <= 0) {
            return RgbImage(0, 0, IntArray(0))
        }
        val out = IntArray(dstW * dstH)
        val scaleX = image.width.toDouble() / dstW
        val scaleY = image.height.toDouble() / dstH
        for (dy in 0 until dstH) {
            val fy = ((dy + 0.5) * scaleY - 0.5).coerceIn(0.0, (image.height - 1).toDouble())
            val y0 = floor(fy).toInt()
            val y1 = minOf(y0 + 1, image.height - 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = ((dx + 0.5) * scaleX - 0.5).coerceIn(0.0, (image.width - 1).toDouble())
                val x0 = floor(fx).toInt()
                val x1 = minOf(x0 + 1, image.width - 1)
                val wx = fx - x0

                val p00 = image.argb[y0 * image.width + x0]
                val p01 = image.argb[y0 * image.width + x1]
                val p10 = image.argb[y1 * image.width + x0]
                val p11 = image.argb[y1 * image.width + x1]

                val r = bilerp((p00 ushr 16) and 0xFF, (p01 ushr 16) and 0xFF, (p10 ushr 16) and 0xFF, (p11 ushr 16) and 0xFF, wx, wy)
                val g = bilerp((p00 ushr 8) and 0xFF, (p01 ushr 8) and 0xFF, (p10 ushr 8) and 0xFF, (p11 ushr 8) and 0xFF, wx, wy)
                val b = bilerp(p00 and 0xFF, p01 and 0xFF, p10 and 0xFF, p11 and 0xFF, wx, wy)
                out[dy * dstW + dx] = RgbImage.packRgb(r, g, b)
            }
        }
        return RgbImage(dstW, dstH, out)
    }

    private fun bilerp(v00: Int, v01: Int, v10: Int, v11: Int, wx: Double, wy: Double): Int {
        val top = v00 + (v01 - v00) * wx
        val bot = v10 + (v11 - v10) * wx
        return (top + (bot - top) * wy).roundToInt().coerceIn(0, 255)
    }

    fun padZeroBorder(src: IntArray, width: Int, height: Int, pad: Int): IntArray {
        val outW = width + pad * 2
        val outH = height + pad * 2
        val out = IntArray(outW * outH)
        for (y in 0 until height) {
            src.copyInto(out, (y + pad) * outW + pad, y * width, (y + 1) * width)
        }
        return out
    }

    /**
     * Exact maximum response of OpenCV `cv2.matchTemplate(img, tpl, TM_CCOEFF_NORMED)`.
     * Returns `0.0` if template or candidate patch has zero variance.
     */
    fun matchTemplateCcoeffNormedMax(
        image: IntArray,
        imageW: Int,
        imageH: Int,
        tplZeroMean: DoubleArray,
        tplNorm: Double,
        tplW: Int,
        tplH: Int,
    ): Double {
        if (tplNorm <= 1e-12 || imageW < tplW || imageH < tplH) return 0.0
        val n = (tplW * tplH).toDouble()
        var best = Double.NEGATIVE_INFINITY
        val maxOx = imageW - tplW
        val maxOy = imageH - tplH
        for (oy in 0..maxOy) {
            for (ox in 0..maxOx) {
                var sumI = 0.0
                var sumI2 = 0.0
                var sumIT = 0.0
                var tIdx = 0
                for (ty in 0 until tplH) {
                    var imgIdx = (oy + ty) * imageW + ox
                    for (tx in 0 until tplW) {
                        val v = image[imgIdx++].toDouble()
                        sumI += v
                        sumI2 += v * v
                        sumIT += v * tplZeroMean[tIdx++]
                    }
                }
                val varI = sumI2 - (sumI * sumI) / n
                val score = if (varI <= 1e-12) 0.0 else sumIT / (tplNorm * sqrt(varI))
                if (score > best) best = score
            }
        }
        return if (best.isFinite()) best else 0.0
    }
}
