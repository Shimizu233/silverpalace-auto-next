package io.github.silverpalace.auto.vision

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.RecognizedCard

/**
 * Shared stability poller for hand recognition.
 *
 * Exits early after [emptyEarlyExitCount] consecutive empty frames (for example during
 * round-end scoring animations) instead of burning all [maxAttempts] retries.
 */
object HandStabilityPoller {
    fun poll(
        waitStable: Boolean,
        initialCards: List<RecognizedCard>? = null,
        maxAttempts: Int = 8,
        emptyEarlyExitCount: Int = 2,
        sleepMs: Long = 350L,
        sleep: (Long) -> Unit,
        captureAndRead: () -> List<RecognizedCard>,
    ): List<RecognizedCard> {
        var prevSig: List<Pair<Int, Card>>? = null
        var last: List<RecognizedCard> = emptyList()
        var emptyStreak = 0
        if (waitStable && initialCards != null) {
            last = initialCards
            if (initialCards.isEmpty()) {
                emptyStreak = 1
            } else {
                prevSig = initialCards.map { it.x to it.card }
            }
            sleep(sleepMs)
        }
        val tries = if (waitStable) maxAttempts else 1
        repeat(tries) {
            val cards = captureAndRead()
            last = cards
            if (!waitStable) return cards
            if (cards.isEmpty()) {
                emptyStreak++
                prevSig = null
                if (emptyStreak >= emptyEarlyExitCount) return emptyList()
            } else {
                emptyStreak = 0
                val sig = cards.map { it.x to it.card }
                if (sig == prevSig) return cards
                prevSig = sig
            }
            sleep(sleepMs)
        }
        return last
    }
}
