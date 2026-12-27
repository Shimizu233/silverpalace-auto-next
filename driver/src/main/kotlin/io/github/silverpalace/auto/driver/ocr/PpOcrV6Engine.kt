package io.github.silverpalace.auto.driver.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.silverpalace.auto.core.flow.ScreenOcrPort
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Point
import io.github.silverpalace.auto.core.model.Rect
import io.github.silverpalace.auto.vision.ImageOps
import io.github.silverpalace.auto.vision.RgbImage
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lazy-loaded ONNX Runtime (`1.27.0+`) PP-OCRv6 small inference engine implementing [ScreenOcrPort].
 *
 * Models are auto-extracted from bundled APK assets via [PpOcrV6ModelStore] into
 * `filesDir/models/ppocrv6/` and loaded on demand:
 * - `det.onnx` (DBNet text detector)
 * - `rec.onnx` (SVTR_LCNet + CTC recognizer)
 * - `ppocrv6_dict.txt` (character dictionary)
 *
 * Preprocessing matches upstream `onnxocr-ppocrv6` (BGR channel order, DBNet unclip expansion,
 * and right-padded width >= 320 for recognition). Uses direct off-heap [FloatBuffer] reuse and skips
 * DBNet on small numeric/price crops via [recognizeCropOnly] for fast mobile inference and low GC churn.
 */
class PpOcrV6Engine(
    private val modelDir: File,
    private val frameProvider: () -> RgbImage?,
    private val detLimitSideLen: Int = 960,
    private val detThreshold: Float = 0.3f,
    private val boxScoreThreshold: Float = 0.5f,
    private val detUnclipRatio: Float = 1.6f,
    private val dropScore: Float = 0.5f,
    private val intraOpThreads: Int = 2,
) : ScreenOcrPort, Closeable {
    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var dictionary: List<String> = emptyList()
    private var detInputName: String = "x"
    private var recInputName: String = "x"

    private var detBuffer: FloatBuffer? = null
    private var recBuffer: FloatBuffer? = null
    private var visitedBuf: BooleanArray = BooleanArray(0)
    private var queueBuf: IntArray = IntArray(0)

    @Volatile
    var lastDetMs: Long = 0L
        private set

    @Volatile
    var lastRecMs: Long = 0L
        private set

    fun hasModels(): Boolean =
        File(modelDir, DET_FILE).isFile &&
            File(modelDir, REC_FILE).isFile &&
            File(modelDir, DICT_FILE).isFile

    @Synchronized
    private fun ensureLoaded(): Boolean {
        if (detSession != null && recSession != null && dictionary.isNotEmpty()) return true
        if (!hasModels()) return false
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(intraOpThreads)
            setInterOpNumThreads(1)
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        opts.use {
            val det = ortEnv.createSession(File(modelDir, DET_FILE).absolutePath, it)
            val rec = ortEnv.createSession(File(modelDir, REC_FILE).absolutePath, it)
            val dictLines = File(modelDir, DICT_FILE).readLines(Charsets.UTF_8)
            // PaddleOCR CTC layout: index 0 = blank, 1..N = dict lines, N+1 = space.
            dictionary = buildList(dictLines.size + 2) {
                add("")
                addAll(dictLines)
                add(" ")
            }
            detInputName = det.inputNames.first()
            recInputName = rec.inputNames.first()
            detSession = det
            recSession = rec
        }
        return true
    }

    @Synchronized
    override fun readFullScreen(): List<OcrLine> {
        val frame = frameProvider() ?: return emptyList()
        if (!ensureLoaded()) return emptyList()
        return detectAndRecognize(frame)
    }

    @Synchronized
    override fun readRegion(region: Rect, upscale: Int): List<OcrLine> {
        val frame = frameProvider() ?: return emptyList()
        if (!ensureLoaded()) return emptyList()
        val crop = frame.crop(region.left, region.top, region.width, region.height)
        if (crop.width <= 0 || crop.height <= 0) return emptyList()
        val input = if (upscale > 1) {
            ImageOps.resizeBilinear(crop, crop.width * upscale, crop.height * upscale)
        } else {
            crop
        }
        val (text, score) = recognizeCropOnly(input, minWidth = 320)
        return if (text.isNotBlank() && score >= dropScore) {
            listOf(OcrLine(text, (region.left + region.right) / 2, (region.top + region.bottom) / 2, region))
        } else {
            emptyList()
        }
    }

    @Synchronized
    override fun readNumber(region: Rect, freshFrame: Boolean): Int? {
        val frame = frameProvider() ?: return null
        if (!ensureLoaded()) return null
        val crop = frame.crop(region.left, region.top, region.width, region.height)
        if (crop.width <= 0 || crop.height <= 0) return null
        val (text, score) = recognizeCropOnly(crop, minWidth = 320)
        if (score < dropScore) return null
        val digits = text.filter { it.isDigit() }
        return digits.toIntOrNull()
    }

    override fun readMoney(freshFrame: Boolean): Int? = null

    override fun readShopPrice(slotCenter: Point): Int? = null

    override fun readSellPrice(sellBtnCenter: Point): Int? = null

    fun readMoneyInRect(rect: Rect): Int? = readNumber(rect, freshFrame = true)

    fun readPriceInRect(rect: Rect): Int? {
        val frame = frameProvider() ?: return null
        if (!ensureLoaded()) return null
        val crop = frame.crop(rect.left, rect.top, rect.width, rect.height)
        if (crop.width <= 0 || crop.height <= 0) return null
        val scaled = ImageOps.resizeBilinear(crop, crop.width * 3, crop.height * 3)
        val (text, score) = recognizeCropOnly(scaled, minWidth = 320)
        if (score < dropScore) return null
        val trimmed = text.trim().filter { it.isDigit() }
        return trimmed.toIntOrNull()?.takeIf { it in 0..19 }
    }

    @Synchronized
    fun detectAndRecognize(frame: RgbImage): List<OcrLine> {
        val t0 = System.nanoTime()
        val boxes = detectBoxes(frame)
        val t1 = System.nanoTime()
        lastDetMs = (t1 - t0) / 1_000_000L
        val results = ArrayList<OcrLine>(boxes.size)
        for (box in boxes) {
            val crop = frame.crop(box.left, box.top, box.width, box.height)
            if (crop.width < 2 || crop.height < 2) continue
            val (rawText, conf) = recognizeCropOnly(crop)
            if (conf >= dropScore) {
                val cleaned = cleanCjkSpaces(rawText)
                if (cleaned.isNotBlank() && "UID" !in cleaned.uppercase()) {
                    results.add(
                        OcrLine(
                            text = cleaned,
                            cx = (box.left + box.right) / 2,
                            cy = (box.top + box.bottom) / 2,
                            bounds = box,
                        ),
                    )
                }
            }
        }
        lastRecMs = (System.nanoTime() - t1) / 1_000_000L
        return results
    }

    private fun detectBoxes(frame: RgbImage): List<Rect> {
        val ortEnv = env ?: return emptyList()
        val session = detSession ?: return emptyList()
        val maxSide = max(frame.width, frame.height).coerceAtLeast(1)
        val ratio = if (maxSide > detLimitSideLen) detLimitSideLen.toFloat() / maxSide else 1f
        val resizeW = max(32, (ceil((frame.width * ratio) / 32.0) * 32).toInt())
        val resizeH = max(32, (ceil((frame.height * ratio) / 32.0) * 32).toInt())
        val resized = if (resizeW == frame.width && resizeH == frame.height) {
            frame
        } else {
            ImageOps.resizeBilinear(frame, resizeW, resizeH)
        }

        val planeSize = resizeW * resizeH
        val totalFloats = 3 * planeSize
        val buf = acquireBuffer(detBuffer, totalFloats).also { detBuffer = it }
        buf.clear()
        buf.limit(totalFloats)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        // Upstream onnxocr-ppocrv6 feeds OpenCV BGR planes directly without swapping to RGB.
        for (i in 0 until planeSize) {
            val px = resized.argb[i]
            val b = ((px and 0xFF) / 255f - mean[0]) / std[0]
            val g = (((px ushr 8) and 0xFF) / 255f - mean[1]) / std[1]
            val r = (((px ushr 16) and 0xFF) / 255f - mean[2]) / std[2]
            buf.put(i, b)
            buf.put(planeSize + i, g)
            buf.put(planeSize * 2 + i, r)
        }
        buf.rewind()

        val tensor = OnnxTensor.createTensor(ortEnv, buf, longArrayOf(1, 3, resizeH.toLong(), resizeW.toLong()))
        tensor.use {
            session.run(mapOf(detInputName to it)).use { output ->
                val outTensor = output[0] as? OnnxTensor ?: return emptyList()
                val probBuf = outTensor.floatBuffer ?: return emptyList()
                return extractConnectedBoxes(probBuf, resizeW, resizeH, frame.width, frame.height)
            }
        }
    }

    /** Fast SVTR_LCNet + CTC recognition on a cropped text line (skips DBNet). */
    @Synchronized
    fun recognizeCropOnly(crop: RgbImage, minWidth: Int = 48): Pair<String, Float> {
        val ortEnv = env ?: return "" to 0f
        val session = recSession ?: return "" to 0f
        val targetH = 48
        val aspect = crop.width.toFloat() / crop.height.coerceAtLeast(1)
        val resizedW = max(1, ceil(targetH * aspect).toInt()).coerceAtMost(1280)
        val tensorW = alignedRecWidth(resizedW, minWidth = minWidth)
        val resized = if (crop.width == resizedW && crop.height == targetH) {
            crop
        } else {
            ImageOps.resizeBilinear(crop, resizedW, targetH)
        }
        val planeSize = targetH * tensorW
        val totalFloats = 3 * planeSize
        val buf = acquireBuffer(recBuffer, totalFloats).also { recBuffer = it }
        buf.clear()
        buf.limit(totalFloats)
        // Match predict_rec.py: BGR planes normalized to [-1, 1], right-padded with 0f to aligned width.
        for (y in 0 until targetH) {
            val srcRow = y * resizedW
            val dstRow = y * tensorW
            for (x in 0 until resizedW) {
                val px = resized.argb[srcRow + x]
                buf.put(dstRow + x, ((px and 0xFF) / 127.5f) - 1f)
                buf.put(planeSize + dstRow + x, (((px ushr 8) and 0xFF) / 127.5f) - 1f)
                buf.put(planeSize * 2 + dstRow + x, (((px ushr 16) and 0xFF) / 127.5f) - 1f)
            }
            for (x in resizedW until tensorW) {
                buf.put(dstRow + x, 0f)
                buf.put(planeSize + dstRow + x, 0f)
                buf.put(planeSize * 2 + dstRow + x, 0f)
            }
        }
        buf.rewind()

        val tensor = OnnxTensor.createTensor(ortEnv, buf, longArrayOf(1, 3, targetH.toLong(), tensorW.toLong()))
        tensor.use {
            session.run(mapOf(recInputName to it)).use { output ->
                val outTensor = output[0] as? OnnxTensor ?: return "" to 0f
                val shape = outTensor.info.shape
                if (shape.size < 3) return "" to 0f
                val steps = shape[1].toInt()
                val classes = shape[2].toInt()
                val fb = outTensor.floatBuffer ?: return "" to 0f
                val sb = StringBuilder()
                var prevIdx = 0
                var scoreSum = 0f
                var charCount = 0
                for (s in 0 until steps) {
                    val base = s * classes
                    var bestIdx = 0
                    var bestProb = fb.get(base)
                    for (c in 1 until classes) {
                        val prob = fb.get(base + c)
                        if (prob > bestProb) {
                            bestProb = prob
                            bestIdx = c
                        }
                    }
                    if (bestIdx != 0 && bestIdx != prevIdx && bestIdx < dictionary.size) {
                        sb.append(dictionary[bestIdx])
                        scoreSum += bestProb
                        charCount++
                    }
                    prevIdx = bestIdx
                }
                val avg = if (charCount == 0) 0f else scoreSum / charCount
                return sb.toString() to avg
            }
        }
    }

    private fun extractConnectedBoxes(
        prob: FloatBuffer,
        w: Int,
        h: Int,
        origW: Int,
        origH: Int,
    ): List<Rect> {
        val total = w * h
        if (visitedBuf.size < total) {
            visitedBuf = BooleanArray(total)
        } else {
            visitedBuf.fill(false, 0, total)
        }
        if (queueBuf.size < total) {
            queueBuf = IntArray(total)
        }
        val visited = visitedBuf
        val queue = queueBuf
        val scaleX = origW.toFloat() / w
        val scaleY = origH.toFloat() / h
        val boxes = ArrayList<Rect>()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val start = y * w + x
                if (visited[start] || prob.get(start) <= detThreshold) continue
                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var sumScore = 0f
                var count = 0
                while (head < tail) {
                    val idx = queue[head++]
                    val cy = idx / w
                    val cx = idx - cy * w
                    sumScore += prob.get(idx)
                    count++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    if (cx > 0 && !visited[idx - 1] && prob.get(idx - 1) > detThreshold) {
                        visited[idx - 1] = true; queue[tail++] = idx - 1
                    }
                    if (cx + 1 < w && !visited[idx + 1] && prob.get(idx + 1) > detThreshold) {
                        visited[idx + 1] = true; queue[tail++] = idx + 1
                    }
                    if (cy > 0 && !visited[idx - w] && prob.get(idx - w) > detThreshold) {
                        visited[idx - w] = true; queue[tail++] = idx - w
                    }
                    if (cy + 1 < h && !visited[idx + w] && prob.get(idx + w) > detThreshold) {
                        visited[idx + w] = true; queue[tail++] = idx + w
                    }
                }
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                if (bw < 3 || bh < 3 || (sumScore / count) < boxScoreThreshold) continue
                val pad = unclipPadding(bw, bh, detUnclipRatio)
                val left = ((minX - pad) * scaleX).roundToInt().coerceIn(0, origW - 1)
                val top = ((minY - pad) * scaleY).roundToInt().coerceIn(0, origH - 1)
                val right = ((maxX + pad + 1) * scaleX).roundToInt().coerceIn(left + 1, origW)
                val bottom = ((maxY + pad + 1) * scaleY).roundToInt().coerceIn(top + 1, origH)
                boxes.add(Rect(left, top, right, bottom))
            }
        }
        boxes.sortWith(compareBy<Rect> { it.top / 16 }.thenBy { it.left })
        return boxes
    }

    private fun acquireBuffer(existing: FloatBuffer?, floatCount: Int): FloatBuffer =
        if (existing != null && existing.capacity() >= floatCount) {
            existing
        } else {
            ByteBuffer.allocateDirect(floatCount * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        }

    @Synchronized
    override fun close() {
        runCatching { detSession?.close() }
        runCatching { recSession?.close() }
        detSession = null
        recSession = null
        detBuffer = null
        recBuffer = null
        visitedBuf = BooleanArray(0)
        queueBuf = IntArray(0)
        dictionary = emptyList()
    }

    companion object {
        const val DET_FILE = "det.onnx"
        const val REC_FILE = "rec.onnx"
        const val DICT_FILE = "ppocrv6_dict.txt"
        private val CJK_GAP = Regex("(?<=[^\\x00-\\x7f]) (?=[^\\x00-\\x7f])")

        fun alignedRecWidth(resizedW: Int, minWidth: Int = 48): Int =
            max(minWidth, ((resizedW + 7) / 8) * 8)

        fun unclipPadding(bw: Int, bh: Int, unclipRatio: Float = 1.6f): Int {
            val denom = 2f * (bw + bh)
            if (denom <= 0f) return 2
            val dist = (bw.toFloat() * bh.toFloat() * unclipRatio) / denom
            return max(2, dist.roundToInt())
        }

        fun cleanCjkSpaces(text: String): String = CJK_GAP.replace(text, "")
    }
}
