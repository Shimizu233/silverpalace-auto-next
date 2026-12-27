package io.github.silverpalace.auto.core.flow

import io.github.silverpalace.auto.core.model.CharacterRules
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Point
import io.github.silverpalace.auto.core.model.RecognizedCard
import io.github.silverpalace.auto.core.model.Rect
import io.github.silverpalace.auto.core.text.PrivacyScrubber
import io.github.silverpalace.auto.core.text.TraditionalToSimplified
import kotlin.math.roundToLong
import kotlin.random.Random

interface ScreenOcrPort {
    fun readFullScreen(): List<OcrLine>
    fun readRegion(region: Rect, upscale: Int = 2): List<OcrLine>
    fun readNumber(region: Rect, freshFrame: Boolean = true): Int?
    fun readMoney(freshFrame: Boolean = true): Int?
    fun readShopPrice(slotCenter: Point): Int?
    fun readSellPrice(sellBtnCenter: Point): Int?
}

/**
 * Wraps any [ScreenOcrPort] to normalize Traditional Chinese OCR lines into Simplified Chinese.
 */
class NormalizingScreenOcrPort(
    private val delegate: ScreenOcrPort,
) : ScreenOcrPort by delegate {
    override fun readFullScreen(): List<OcrLine> =
        TraditionalToSimplified.normalizeLines(delegate.readFullScreen())

    override fun readRegion(region: Rect, upscale: Int): List<OcrLine> =
        TraditionalToSimplified.normalizeLines(delegate.readRegion(region, upscale))
}

interface HandReaderPort {
    fun readHand(waitStable: Boolean = true): List<RecognizedCard>
    fun verifySelection(desired: List<Int>, before: List<RecognizedCard>): Set<Int>?

    /** Capture once and return both the recognized hand and verified raised indices from the exact same frame. */
    fun scanSelection(before: List<RecognizedCard>): Pair<List<RecognizedCard>, Set<Int>?> =
        readHand(waitStable = false) to verifySelection(emptyList(), before)
}

interface InputPort {
    fun tap(x: Int, y: Int, holdMs: Long = 60L)
}

/**
 * Adds modest coordinate and timing jitter on top of any [InputPort] to avoid robotic tap patterns.
 */
class HumanizedInputPort(
    private val delegate: InputPort,
    private val jitterPx: Int = 4,
    private val holdMinMs: Long = 45L,
    private val holdMaxMs: Long = 95L,
    private val random: Random = Random.Default,
) : InputPort {
    override fun tap(x: Int, y: Int, holdMs: Long) {
        val dx = if (jitterPx > 0) random.nextInt(-jitterPx, jitterPx + 1) else 0
        val dy = if (jitterPx > 0) random.nextInt(-jitterPx, jitterPx + 1) else 0
        val jitteredHold = if (holdMaxMs > holdMinMs) {
            random.nextLong(holdMinMs, holdMaxMs + 1)
        } else {
            holdMs
        }
        delegate.tap(x + dx, y + dy, jitteredHold)
    }
}

interface StateStorePort {
    fun load(): GameState
    fun save(state: GameState)
    fun saveCharacterRules(rules: CharacterRules)
    fun loadCharacterRules(): CharacterRules?
}

interface StopSignal {
    fun isStopRequested(): Boolean
}

interface ClockAndSleep {
    fun nowMs(): Long
    fun sleepMs(ms: Long)
}

class HumanizedClock(
    private val delegate: ClockAndSleep,
    private val jitterRatio: Double = 0.15,
    private val random: Random = Random.Default,
) : ClockAndSleep {
    override fun nowMs(): Long = delegate.nowMs()
    override fun sleepMs(ms: Long) {
        if (ms <= 0L || jitterRatio <= 0.0) {
            delegate.sleepMs(ms)
            return
        }
        val factor = 1.0 + random.nextDouble(-jitterRatio, jitterRatio)
        delegate.sleepMs(maxOf(1L, (ms * factor).roundToLong()))
    }
}

interface RunLogger {
    fun rawLog(scrubbedMessage: String)
    fun log(message: String) = rawLog(PrivacyScrubber.scrub(message))
}

data class RunConfig(
    val enhanced: Boolean = true,
    val verifySelection: Boolean = true,
    val claimRewards: Boolean = true,
    val oneCharacter: Boolean = false,
    val loopUntilStaminaEmpty: Boolean = false,
    val oneRun: Boolean = false,
    val kuratiFlush: Boolean = false,
)

class StopRequestedException(message: String = "Stop requested") : RuntimeException(message)
class PilotAbortException(message: String) : RuntimeException(message)
