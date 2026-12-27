package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.Rank
import io.github.silverpalace.auto.core.model.Suit

object HandClassifier {
    fun classify(cards: List<Card>): HandType {
        require(cards.isNotEmpty()) { "Cannot classify an empty hand" }
        val counts = LinkedHashMap<Int, Int>()
        var minRank = Int.MAX_VALUE
        var maxRank = Int.MIN_VALUE
        val suits = HashSet<Suit>(cards.size)
        for (c in cards) {
            val idx = c.rank.index
            counts[idx] = (counts[idx] ?: 0) + 1
            if (idx < minRank) minRank = idx
            if (idx > maxRank) maxRank = idx
            suits.add(c.suit)
        }
        val flush = cards.size == 5 && suits.size == 1
        val straight = cards.size == 5 && counts.size == 5 &&
            (maxRank - minRank == 4 || counts.keys == LOW_ACE_STRAIGHT_INDICES)
        val kind = counts.values.sortedDescending()
        return when {
            straight && flush -> HandType.ROYAL_FLUSH
            kind[0] == 4 -> HandType.FOUR_OF_A_KIND
            kind.size == 2 && kind[0] == 3 && kind[1] == 2 -> HandType.FULL_HOUSE
            flush -> HandType.FLUSH
            straight -> HandType.STRAIGHT
            kind[0] == 3 -> HandType.THREE_OF_A_KIND
            kind.size >= 2 && kind[0] == 2 && kind[1] == 2 -> HandType.TWO_PAIR
            kind[0] == 2 -> HandType.PAIR
            kind[0] == 5 -> throw IllegalArgumentException("五张相同点数未验证")
            else -> HandType.HIGH_CARD
        }
    }

    fun classifyWithEffects(
        cards: List<Card>,
        hasAlliance: Boolean,
        hasLeap: Boolean,
    ): HandType {
        val effectiveCards = if (hasAlliance) {
            cards.map { c ->
                val mappedSuit = when (c.suit) {
                    Suit.ROSE -> Suit.MOON
                    Suit.FEATHER -> Suit.SNOW
                    else -> c.suit
                }
                if (mappedSuit == c.suit) c else Card(c.rank, mappedSuit)
            }
        } else {
            cards
        }
        var name = classify(effectiveCards)
        if (hasLeap && cards.size == 5 && name in LEAP_ELIGIBLE) {
            val sortedRanks = cards.map { it.rank.index }.sorted()
            val sortedLowAce = cards.map { if (it.rank == Rank.ACE) -1 else it.rank.index }.sorted()
            if (sortedRanks.distinct().size == 5 &&
                listOf(sortedRanks, sortedLowAce).any { seq ->
                    seq.zipWithNext().all { (a, b) -> (b - a) in 1..2 }
                }
            ) {
                name = if (name == HandType.FLUSH) HandType.ROYAL_FLUSH else HandType.STRAIGHT
            }
        }
        return name
    }

    private val LOW_ACE_STRAIGHT_INDICES = setOf(0, 1, 2, 3, 12)

    private val LEAP_ELIGIBLE = setOf(
        HandType.THREE_OF_A_KIND,
        HandType.TWO_PAIR,
        HandType.PAIR,
        HandType.HIGH_CARD,
        HandType.FLUSH,
    )
}
