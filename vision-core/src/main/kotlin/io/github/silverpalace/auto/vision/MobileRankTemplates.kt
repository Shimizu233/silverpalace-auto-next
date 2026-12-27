package io.github.silverpalace.auto.vision

import io.github.silverpalace.auto.core.model.Rank

/**
 * Pure-Kotlin loader for bundled binary PGM (`P5`) mobile rank glyph templates.
 */
object MobileRankTemplates {
    private const val DIR_2688x1216 = "silverpalace/templates_2688x1216"

    fun parsePgm(bytes: ByteArray): BinaryGlyph {
        var pos = 0
        fun nextToken(): String {
            while (pos < bytes.size) {
                val b = bytes[pos].toInt() and 0xFF
                if (b == '#'.code) {
                    while (pos < bytes.size && bytes[pos].toInt() != '\n'.code) pos++
                } else if (b <= 32) {
                    pos++
                } else {
                    break
                }
            }
            val start = pos
            while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) > 32) pos++
            return String(bytes, start, pos - start, Charsets.US_ASCII)
        }

        val magic = nextToken()
        require(magic == "P5") { "Unsupported PGM format: $magic" }
        val width = nextToken().toInt()
        val height = nextToken().toInt()
        val maxVal = nextToken().toInt()
        require(maxVal == 255) { "Unsupported PGM maxVal: $maxVal" }
        // Exactly one whitespace byte separates maxVal from binary pixel payload.
        if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) <= 32) pos++
        val count = width * height
        require(bytes.size - pos >= count) { "Truncated PGM payload: ${bytes.size - pos} < $count" }
        val pixels = IntArray(count) { i -> bytes[pos + i].toInt() and 0xFF }
        return BinaryGlyph(width, height, pixels)
    }

    fun load2688x1216(): Map<Rank, List<BinaryGlyph>> {
        val loader = MobileRankTemplates::class.java.classLoader
        val out = LinkedHashMap<Rank, List<BinaryGlyph>>(Rank.RECOG_ORDER.size)
        for (rank in Rank.RECOG_ORDER) {
            val path = "$DIR_2688x1216/${rank.code}.pgm"
            val stream = loader.getResourceAsStream(path)
                ?: throw IllegalStateException("Missing mobile rank template resource: $path")
            val glyph = stream.use { parsePgm(it.readBytes()) }
            out[rank] = listOf(glyph)
        }
        return out
    }

    /** Loads rank templates resized (bilinear + threshold) to match [geometry]'s glyph box. */
    fun loadFor(geometry: HandGeometryProfile): Map<Rank, List<BinaryGlyph>> {
        val base = load2688x1216()
        val dstW = geometry.glyphWidth
        val dstH = geometry.glyphHeight
        if (dstW == 44 && dstH == 44) return base
        return base.mapValues { (_, list) ->
            list.map { src ->
                val rgb = IntArray(src.pixels.size) { i ->
                    val v = src.pixels[i]
                    RgbImage.packRgb(v, v, v)
                }
                val resized = ImageOps.resizeBilinear(RgbImage(src.width, src.height, rgb), dstW, dstH)
                val binarized = IntArray(dstW * dstH) { i ->
                    if ((resized.argb[i] and 0xFF) >= 128) 255 else 0
                }
                BinaryGlyph(dstW, dstH, binarized)
            }
        }
    }
}
