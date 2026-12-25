package io.github.silverpalace.auto.vision

/**
 * Platform-independent ARGB image container (`0xAARRGGBB`).
 * On Android, construct directly from `Bitmap.getPixels(...)` without pulling in OpenCV.
 */
class RgbImage(
    val width: Int,
    val height: Int,
    val argb: IntArray,
) {
    init {
        require(width >= 0 && height >= 0) { "Negative image dimensions: ${width}x$height" }
        require(argb.size == width * height) {
            "Pixel buffer size ${argb.size} does not match ${width}x$height"
        }
    }

    fun pixel(x: Int, y: Int): Int = argb[y * width + x]
    fun r(x: Int, y: Int): Int = (argb[y * width + x] ushr 16) and 0xFF
    fun g(x: Int, y: Int): Int = (argb[y * width + x] ushr 8) and 0xFF
    fun b(x: Int, y: Int): Int = argb[y * width + x] and 0xFF

    fun crop(left: Int, top: Int, w: Int, h: Int): RgbImage {
        if (left < 0 || top < 0 || w <= 0 || h <= 0 || left + w > width || top + h > height) {
            return RgbImage(0, 0, IntArray(0))
        }
        val out = IntArray(w * h)
        for (row in 0 until h) {
            argb.copyInto(out, row * w, (top + row) * width + left, (top + row) * width + left + w)
        }
        return RgbImage(w, h, out)
    }

    companion object {
        fun packRgb(r: Int, g: Int, b: Int): Int =
            (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
