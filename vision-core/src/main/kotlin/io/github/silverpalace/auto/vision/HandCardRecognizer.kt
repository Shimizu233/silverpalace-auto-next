package io.github.silverpalace.auto.vision

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.Rank
import io.github.silverpalace.auto.core.model.RecognizedCard
import io.github.silverpalace.auto.core.model.Suit
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Precomputed zero-mean binary rank template (`{0, 255}` grayscale) for fast `TM_CCOEFF_NORMED`.
 */
class BinaryGlyph(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    val minValue: Int
    val maxValue: Int
    val zeroMean: DoubleArray
    val norm: Double

    init {
        require(pixels.size == width * height) { "Glyph size mismatch: ${pixels.size} != ${width}x$height" }
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        var sum = 0.0
        for (v in pixels) {
            if (v < lo) lo = v
            if (v > hi) hi = v
            sum += v
        }
        minValue = lo
        maxValue = hi
        val mean = if (pixels.isEmpty()) 0.0 else sum / pixels.size
        zeroMean = DoubleArray(pixels.size)
        var sq = 0.0
        for (i in pixels.indices) {
            val d = pixels[i] - mean
            zeroMean[i] = d
            sq += d * d
        }
        norm = sqrt(sq)
    }

    val isUsable: Boolean get() = pixels.isNotEmpty() && minValue < maxValue
}

data class CardAnchor(val left: Int, val top: Int)
data class RankMatch(val rank: Rank?, val confidence: Double)
data class SuitMatch(val suit: Suit?, val confidence: Double)

/**
 * Pure-Kotlin port of upstream `recog.py` with zero OpenCV/NumPy dependency and instance-scoped state.
 */
class HandCardRecognizer(
    val geometry: HandGeometryProfile,
    rawTemplates: Map<Rank, List<BinaryGlyph>>,
) {
    private val templates: Map<Rank, List<BinaryGlyph>>
    private var lastConfirmedCount: Int? = null

    init {
        geometry.requireCalibrated()
        val usable = LinkedHashMap<Rank, List<BinaryGlyph>>()
        for ((rank, list) in rawTemplates) {
            val filtered = list.filter {
                it.isUsable && it.width == geometry.glyphWidth && it.height == geometry.glyphHeight
            }
            if (filtered.isNotEmpty()) usable[rank] = filtered
        }
        val missing = Rank.RECOG_ORDER.filter { it !in usable }
        require(missing.isEmpty()) {
            "模板缺失：缺少点数 ${missing.joinToString(" ") { it.code.toString() }} 的可用模板"
        }
        templates = usable
    }

    fun resetHistory() {
        lastConfirmedCount = null
    }

    fun setLastConfirmedCountForTest(count: Int?) {
        lastConfirmedCount = count
    }

    fun detectCards(image: RgbImage, fixedCount: Int? = null): List<CardAnchor> =
        layout(ImageOps.minRgbBand(image, geometry.bandStartY), image.width, image.height - geometry.bandStartY, fixedCount)

    private fun layout(band: IntArray, frameW: Int, bandH: Int, fixedCount: Int? = null): List<CardAnchor> {
        val searchH = minOf(geometry.bandSearchHeight, bandH)
        var xMin = Int.MAX_VALUE
        var xMax = Int.MIN_VALUE
        for (x in geometry.searchLeftX until minOf(geometry.searchRightX, frameW)) {
            var count = 0
            for (y in 0 until searchH) {
                if (band[y * frameW + x] > geometry.whiteThreshold) count++
            }
            if (count > geometry.colWhiteMinPixels) {
                if (x < xMin) xMin = x
                if (x > xMax) xMax = x
            }
        }
        if (xMin == Int.MAX_VALUE) return emptyList()
        val span = xMax - xMin + 1
        val cw = geometry.cardWidth
        var n = round(span.toDouble() / cw).toInt()
        if (span - n * cw > geometry.spanSlackPx) n++
        if (fixedCount != null) n = fixedCount
        if (n <= 0) return emptyList()
        val pitch = if (n > 1 && (span - n * cw < -geometry.spanSlackPx || span - n * cw > geometry.spanSlackPx)) {
            (span - cw).toDouble() / (n - 1)
        } else {
            cw.toDouble()
        }
        return List(n) { i ->
            val left = (xMin + i * pitch).roundToInt()
            CardAnchor(left, cardTop(band, frameW, bandH, left))
        }
    }

    private fun cardTop(band: IntArray, frameW: Int, bandH: Int, left: Int): Int {
        val searchH = minOf(geometry.bandSearchHeight, bandH)
        val xStart = (left + geometry.topMarginOffsetXStart).coerceIn(0, frameW)
        val xEnd = (left + geometry.topMarginOffsetXEnd).coerceIn(0, frameW)
        val spanW = xEnd - xStart
        if (spanW <= 0) return geometry.defaultTopY

        val bodyStart = (left + geometry.bodyCheckOffsetXStart).coerceIn(0, frameW)
        val bodyEnd = (left + geometry.bodyCheckOffsetXEnd).coerceIn(0, frameW)
        var run = 0
        for (y in 0 until searchH) {
            var bright = 0
            val rowOff = y * frameW
            for (x in xStart until xEnd) {
                if (band[rowOff + x] > geometry.whiteThreshold) bright++
            }
            if (bright.toDouble() / spanW > geometry.topMarginRowRatio) {
                run++
                if (run >= geometry.topMarginRunRows) {
                    val y0 = y - (geometry.topMarginRunRows - 1)
                    val y1 = minOf(y0 + geometry.bodyCheckHeight, bandH)
                    var bodyBright = 0
                    var bodyTotal = 0
                    for (by in y0 until y1) {
                        val bOff = by * frameW
                        for (bx in bodyStart until bodyEnd) {
                            bodyTotal++
                            if (band[bOff + bx] > geometry.bodyWhiteThreshold) bodyBright++
                        }
                    }
                    if (bodyTotal > 0 && bodyBright.toDouble() / bodyTotal > geometry.bodyCheckRatio) {
                        return geometry.bandStartY + y0
                    }
                    run = 0
                }
            } else {
                run = 0
            }
        }
        return geometry.defaultTopY
    }

    fun extractGlyph(image: RgbImage, left: Int, top: Int): IntArray? {
        val gx = left + geometry.glyphOffsetX
        val gy = top + geometry.glyphOffsetY
        val gw = geometry.glyphWidth
        val gh = geometry.glyphHeight
        if (gx < 0 || gy < 0 || gx + gw > image.width || gy + gh > image.height) return null
        val out = IntArray(gw * gh)
        var dst = 0
        for (y in gy until gy + gh) {
            var src = y * image.width + gx
            for (x in 0 until gw) {
                val px = image.argb[src++]
                val gray = ImageOps.rgbToGrayU8((px ushr 16) and 0xFF, (px ushr 8) and 0xFF, px and 0xFF)
                out[dst++] = if (gray < geometry.glyphInkThreshold) 255 else 0
            }
        }
        return out
    }

    fun matchRank(glyph: IntArray): RankMatch {
        val gw = geometry.glyphWidth
        val gh = geometry.glyphHeight
        val pad = geometry.glyphPadPx
        val padded = ImageOps.padZeroBorder(glyph, gw, gh, pad)
        val pw = gw + pad * 2
        val ph = gh + pad * 2

        var bestRank: Rank? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var secondScore = 0.0
        for ((rank, list) in templates) {
            var rankMax = Double.NEGATIVE_INFINITY
            for (tpl in list) {
                val sc = ImageOps.matchTemplateCcoeffNormedMax(padded, pw, ph, tpl.zeroMean, tpl.norm, tpl.width, tpl.height)
                if (sc > rankMax) rankMax = sc
            }
            if (rankMax > bestScore) {
                secondScore = if (bestRank == null) 0.0 else bestScore
                bestScore = rankMax
                bestRank = rank
            } else if (rankMax > secondScore) {
                secondScore = rankMax
            }
        }
        if (bestRank == null) return RankMatch(null, 0.0)
        var score = bestScore
        if (score >= 0.65 && score - secondScore >= 0.15) {
            score = maxOf(score, 0.85)
        }
        return RankMatch(bestRank, round2(score))
    }

    fun classifySuit(image: RgbImage, left: Int, top: Int): SuitMatch {
        val x0 = (left + geometry.suitOffsetX).coerceAtLeast(0)
        val y0 = (top + geometry.suitOffsetY).coerceAtLeast(0)
        val x1 = (left + geometry.suitOffsetX + geometry.suitWidth).coerceAtMost(image.width)
        val y1 = (top + geometry.suitOffsetY + geometry.suitHeight).coerceAtMost(image.height)
        var vivid = 0
        var rVotes = 0
        var mVotes = 0
        var fVotes = 0
        var sVotes = 0
        for (y in y0 until y1) {
            val rowOff = y * image.width
            for (x in x0 until x1) {
                val px = image.argb[rowOff + x]
                val hsv = ImageOps.rgbToOpenCvHsv((px ushr 16) and 0xFF, (px ushr 8) and 0xFF, px and 0xFF)
                if (hsv[1] > geometry.suitMinSaturation && hsv[2] > geometry.suitMinValue) {
                    vivid++
                    val h = hsv[0]
                    if (h < 8 || h > 165) rVotes++
                    if (h in 12..32) mVotes++
                    if (h in 40..90) fVotes++
                    if (h in 95..130) sVotes++
                }
            }
        }
        if (vivid < 40) return SuitMatch(null, 0.0)
        val candidates = listOf(
            Suit.ROSE to rVotes,
            Suit.MOON to mVotes,
            Suit.FEATHER to fVotes,
            Suit.SNOW to sVotes,
        )
        val winner = candidates.maxBy { it.second }
        return SuitMatch(winner.first, round2(winner.second.toDouble() / vivid))
    }

    private fun checkRaised(
        image: RgbImage,
        band: IntArray,
        bandH: Int,
        inputLayout: List<CardAnchor>,
        rankAt: (Int, Int) -> RankMatch,
    ): List<CardAnchor> {
        if (inputLayout.size < 5) return inputLayout
        val base = inputLayout.maxOf { it.top }
        if (inputLayout.all { base - it.top <= geometry.raisedDeltaPx }) return inputLayout
        val sortedTops = inputLayout.map { it.top }.sorted()
        val row = sortedTops[inputLayout.size / 2]
        if (base - row > 3 || inputLayout.count { abs(it.top - row) <= 3 } * 2 <= inputLayout.size) {
            return inputLayout
        }

        fun whiteTopRatio(left: Int, top: Int): Double {
            val yStart = (top - geometry.bandStartY).coerceAtLeast(0)
            val yEnd = minOf(yStart + geometry.whiteTopCheckHeight, bandH)
            val xStart = (left + geometry.whiteTopCheckOffsetX).coerceAtLeast(0)
            val xEnd = minOf(xStart + geometry.whiteTopCheckWidth, image.width)
            var total = 0
            var bright = 0
            for (y in yStart until yEnd) {
                val off = y * image.width
                for (x in xStart until xEnd) {
                    total++
                    if (band[off + x] > geometry.bodyWhiteThreshold) bright++
                }
            }
            return if (total == 0) 0.0 else bright.toDouble() / total
        }

        return inputLayout.map { anchor ->
            val l = anchor.left
            var t = anchor.top
            if (row - t > geometry.raisedDeltaPx &&
                rankAt(l, t).confidence < 0.8 &&
                whiteTopRatio(l, t) < 0.5 &&
                whiteTopRatio(l, row) >= 0.7 &&
                rankAt(l, row).confidence >= 0.8 &&
                classifySuit(image, l, row).confidence >= 0.6
            ) {
                t = row
            }
            CardAnchor(l, t)
        }
    }

    fun readHand(image: RgbImage): List<RecognizedCard> {
        if (image.width != geometry.frameWidth || image.height != geometry.frameHeight) return emptyList()
        val bandH = image.height - geometry.bandStartY
        val band = ImageOps.minRgbBand(image, geometry.bandStartY)
        var cs = layout(band, image.width, bandH)
        val rankCache = HashMap<CardAnchor, RankMatch>()

        fun rankAt(left: Int, top: Int): RankMatch =
            rankCache.getOrPut(CardAnchor(left, top)) {
                val g = extractGlyph(image, left, top)
                if (g != null) matchRank(g) else RankMatch(null, 0.0)
            }

        if (cs.size == 9) {
            val ten = layout(band, image.width, bandH, 10)
            fun quality(list: List<CardAnchor>): Double =
                if (list.isEmpty()) 0.0 else list.sumOf { rankAt(it.left, it.top).confidence } / list.size
            if (quality(ten) > quality(cs)) cs = ten

            if (cs.minOf { rankAt(it.left, it.top).confidence } < 0.8) {
                var upgraded = false
                for (count in intArrayOf(11, 12)) {
                    val candidate = layout(band, image.width, bandH, count)
                    if (candidate.all { it.top in geometry.flatRowMinY..geometry.flatRowMaxY } &&
                        candidate.all { rankAt(it.left, it.top).confidence >= 0.8 } &&
                        candidate.all { classifySuit(image, it.left, it.top).confidence >= 0.6 }
                    ) {
                        cs = candidate
                        upgraded = true
                        break
                    }
                }
                val prevCount = lastConfirmedCount
                if (!upgraded && (prevCount == 11 || prevCount == 12)) {
                    val candidate = layout(band, image.width, bandH, prevCount)
                    if (candidate.any { it.top < geometry.raisedRowTopY }) {
                        cs = candidate
                    }
                }
            }
        }

        cs = checkRaised(image, band, bandH, cs, ::rankAt)
        var base = cs.maxOfOrNull { it.top } ?: 0
        val raised = cs.any { base - it.top > geometry.raisedDeltaPx }
        val confirmedCount = lastConfirmedCount
        if (!raised) {
            lastConfirmedCount = cs.size
        } else if (confirmedCount != null && confirmedCount != cs.size) {
            cs = checkRaised(image, band, bandH, layout(band, image.width, bandH, confirmedCount), ::rankAt)
            base = cs.maxOfOrNull { it.top } ?: 0
        }

        val out = ArrayList<RecognizedCard>(cs.size)
        for (anchor in cs) {
            val rm = rankAt(anchor.left, anchor.top)
            val rank = rm.rank ?: return emptyList()
            val sm = classifySuit(image, anchor.left, anchor.top)
            val suit = sm.suit ?: return emptyList()
            out.add(
                RecognizedCard(
                    card = Card(rank, suit),
                    rankConf = rm.confidence,
                    suitConf = sm.confidence,
                    x = anchor.left + geometry.cardWidth / 2,
                    y = anchor.top + geometry.cardCenterOffsetY,
                    selected = (base - anchor.top) > geometry.raisedDeltaPx,
                ),
            )
        }
        return out
    }

    fun edgeSelection(image: RgbImage, before: List<RecognizedCard>): Set<Int>? {
        val out = LinkedHashSet<Int>()
        for ((idx, old) in before.withIndex()) {
            if (old.selected) return null
            val y0 = old.y + geometry.edgeStripOffsetYStart
            val y1 = old.y + geometry.edgeStripOffsetYEnd
            val x0 = old.x + geometry.edgeStripOffsetXStart
            val x1 = old.x + geometry.edgeStripOffsetXEnd
            if (y0 < 0 || x0 < 0 || y1 > image.height || x1 > image.width ||
                y1 - y0 != geometry.edgeStripHeight || x1 - x0 != geometry.edgeStripWidth
            ) {
                return null
            }
            var white = 0
            var total = 0
            for (y in y0 until y1) {
                val off = y * image.width
                for (x in x0 until x1) {
                    total++
                    val px = image.argb[off + x]
                    if (((px ushr 16) and 0xFF) > 200 && ((px ushr 8) and 0xFF) > 200 && (px and 0xFF) > 200) {
                        white++
                    }
                }
            }
            val ratio = white.toDouble() / total
            when {
                ratio < 0.1 -> out.add(idx + 1)
                ratio < 0.6 -> return null
            }
        }
        return out
    }

    fun checkedSelection(
        image: RgbImage,
        current: List<RecognizedCard>,
        before: List<RecognizedCard>,
    ): Set<Int>? {
        val check = internalCheckedSelection(image, current, before)
        if (check === LAYOUT_LOST) return edgeSelection(image, before)
        if (check == null &&
            before.size >= 2 &&
            before[1].x - before[0].x < geometry.tightPitchThreshold &&
            current.size == before.size &&
            image.width == geometry.frameWidth &&
            image.height == geometry.frameHeight
        ) {
            val edge = edgeSelection(image, before)
            val flagged = current.mapIndexedNotNull { i, c -> if (c.selected) i + 1 else null }.toSet()
            if (edge != null && edge == flagged) return edge
        }
        @Suppress("UNCHECKED_CAST")
        return check as Set<Int>?
    }

    private fun internalCheckedSelection(
        image: RgbImage,
        current: List<RecognizedCard>,
        before: List<RecognizedCard>,
    ): Any? {
        if (before.isEmpty() || image.width != geometry.frameWidth || image.height != geometry.frameHeight) {
            return null
        }
        if (current.size != before.size) return LAYOUT_LOST
        if (before.zip(current).any { (o, n) -> abs(o.x - n.x) > geometry.raisedCenterMaxShiftX } && before.none { it.selected }) {
            return LAYOUT_LOST
        }
        val selected = LinkedHashSet<Int>()
        for (idx in before.indices) {
            val old = before[idx]
            val now = current[idx]
            if (old.selected || abs(old.x - now.x) > geometry.raisedCenterMaxShiftX) return null
            val normal = old.y - geometry.cardCenterOffsetY
            val top = now.y - geometry.cardCenterOffsetY
            val expected = old.card
            val left = now.x - geometry.cardWidth / 2
            val originalLeft = old.x - geometry.cardWidth / 2

            fun matches(y: Int): Boolean {
                val xs = LinkedHashSet<Int>()
                xs.add(left)
                xs.add(originalLeft)
                xs.add(left - 5)
                xs.add(left + 5)
                if (y < normal - geometry.raisedDeltaPx) {
                    xs.add(originalLeft - geometry.raisedCenterShiftX)
                }
                for (x in xs) {
                    var r: Rank?
                    var score: Double
                    if (x == left && y == top) {
                        r = now.card.rank
                        score = now.rankConf
                    } else {
                        val g = extractGlyph(image, x, y) ?: continue
                        val rm = matchRank(g)
                        r = rm.rank
                        score = rm.confidence
                    }
                    if ((score < 0.8 || r != expected.rank) && y < normal - geometry.raisedDeltaPx) {
                        val corner = image.crop(x, y, geometry.raisedCornerWidth, geometry.raisedCornerHeight)
                        if (corner.width == geometry.raisedCornerWidth && corner.height == geometry.raisedCornerHeight) {
                            val resized = ImageOps.resizeBilinear(corner, geometry.resizedCornerWidth, geometry.resizedCornerHeight)
                            val g = extractGlyph(resized, 0, 0)
                            if (g != null) {
                                val rm = matchRank(g)
                                r = rm.rank
                                score = rm.confidence
                            }
                        }
                    }
                    if (score >= 0.8 && r == expected.rank) {
                        val sm = if (y == top) SuitMatch(now.card.suit, now.suitConf) else classifySuit(image, left, y)
                        return sm.confidence < 0.6 || sm.suit == expected.suit
                    }
                }
                return false
            }

            if (abs(normal - top) <= geometry.raisedDeltaPx) {
                if (!matches(top)) {
                    if (abs(normal - top) > 3 || now.rankConf >= 0.8 || now.suitConf < 0.6 || now.card.suit != expected.suit) {
                        return null
                    }
                    val x0 = old.x + geometry.stationaryEdgeOffsetXStart
                    val x1 = old.x + geometry.stationaryEdgeOffsetXEnd
                    val y0 = normal + geometry.stationaryEdgeOffsetYStart
                    val y1 = normal + geometry.stationaryEdgeOffsetYEnd
                    if (y0 < 0 || x0 < 0 || y1 > image.height || x1 > image.width) return null
                    var upperWhite = 0
                    var upperTotal = 0
                    var lowerWhite = 0
                    var lowerTotal = 0
                    val stripH = y1 - y0
                    val upperEnd = (stripH * 40) / 83
                    val lowerStart = (stripH * 48) / 83
                    for (ry in 0 until stripH) {
                        val off = (y0 + ry) * image.width
                        for (x in x0 until x1) {
                            val px = image.argb[off + x]
                            val isWhite = ((px ushr 16) and 0xFF) > 200 &&
                                ((px ushr 8) and 0xFF) > 200 &&
                                (px and 0xFF) > 200
                            if (ry < upperEnd) {
                                upperTotal++
                                if (isWhite) upperWhite++
                            } else if (ry >= lowerStart) {
                                lowerTotal++
                                if (isWhite) lowerWhite++
                            }
                        }
                    }
                    if (upperTotal == 0 || lowerTotal == 0) return null
                    if (upperWhite.toDouble() / upperTotal > 0.25 || lowerWhite.toDouble() / lowerTotal < 0.70) {
                        return null
                    }
                }
                continue
            }
            if (top > normal) return null
            var up = matches(top)
            val down = matches(normal)
            if (!up && normal - top > geometry.raisedActionButtonGap) {
                up = matches(normal - geometry.raisedFallbackOffsetY)
            }
            if (up == down) return null
            if (up) selected.add(idx + 1)
        }
        return selected
    }

    companion object {
        private val LAYOUT_LOST = Any()

        private fun round2(value: Double): Double = round(value * 100.0) / 100.0
    }
}
