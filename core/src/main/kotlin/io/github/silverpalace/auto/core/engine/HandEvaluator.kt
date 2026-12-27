package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.EvalResult
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.Suit
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Exact port of upstream `score.py` and `advise.py` scoring and exhaustive 1..5-card solver.
 */
object HandEvaluator {
    private val SUIT_BONUS: Map<String, Suit> = mapOf(
        "金月之冠" to Suit.MOON,
        "霜雪之冠" to Suit.SNOW,
        "血蔷之冠" to Suit.ROSE,
        "长风之冠" to Suit.FEATHER,
    )

    private val LAGER_STEP: Map<HandType, Int> = mapOf(
        HandType.HIGH_CARD to 10,
        HandType.PAIR to 15,
        HandType.TWO_PAIR to 20,
        HandType.THREE_OF_A_KIND to 20,
        HandType.STRAIGHT to 30,
        HandType.FLUSH to 15,
        HandType.FULL_HOUSE to 25,
        HandType.FOUR_OF_A_KIND to 40,
        HandType.ROYAL_FLUSH to 40,
    )

    private val PAIR_USED_ONLY = setOf(
        HandType.FOUR_OF_A_KIND,
        HandType.THREE_OF_A_KIND,
        HandType.TWO_PAIR,
        HandType.PAIR,
    )

    /** Recorded-hand crown evaluator matching `score.py:evaluate()`. */
    fun evaluateCrowns(
        cards: List<Card>,
        crowns: List<String> = emptyList(),
        base: Map<HandType, Pair<Int, Int>> = emptyMap(),
    ): EvalResult {
        val name = HandClassifier.classify(cards)
        val (baseBlue, baseRed) = base[name] ?: (name.baseBlue to name.baseRed)
        var blue = baseBlue
        var red = baseRed.toDouble()
        val counts = cards.groupingBy { it.rank }.eachCount()
        val used = when {
            name == HandType.HIGH_CARD -> listOf(cards.maxBy { it.rank.index })
            name in PAIR_USED_ONLY -> cards.filter { (counts[it.rank] ?: 0) > 1 }
            else -> cards.toList()
        }
        blue += used.sumOf { it.rank.chipValue }
        if ("moon" in crowns) {
            red += 3 * used.count { it.suit == Suit.MOON }
        }
        for (crown in crowns) {
            when (crown) {
                "moon" -> red += 10
                "pair" -> {
                    if (name == HandType.TWO_PAIR) blue += 60
                    red *= 1.5
                }
                else -> throw IllegalArgumentException("Unknown crown: $crown")
            }
        }
        return EvalResult(
            handType = name,
            scoringCards = used,
            blue = blue,
            red = red,
            score = Math.rint(blue * red).toInt(),
            playedCards = cards.toList(),
        )
    }

    /** Full knower-aware evaluator matching `advise.py:evaluate()`. */
    fun evaluate(
        cards: List<Card>,
        st: GameState,
        joy: Collection<Card> = emptySet(),
        discards: Int = 4,
    ): EvalResult {
        val offline = st.enhanced || st.offlineEval
        val hasAlliance = st.knowers.any { it.id == "alliance" }
        val hasRadiate = st.knowers.any { it.id == "radiate" }
        val names = st.knowers.map { it.name }
        val hasLeap = "跳跃" in names
        val hasOdd = "奇数至上" in names
        val hasEven = "偶数至上" in names
        val hasEncore = "安可" in names

        val name = HandClassifier.classifyWithEffects(cards, hasAlliance, hasLeap)
        val level = st.levelOf(name)
        var blue = level.blue
        var red = level.red.toDouble()

        val rankCounts = HashMap<Int, Int>(cards.size)
        for (c in cards) {
            val r = c.rank.index
            rankCounts[r] = (rankCounts[r] ?: 0) + 1
        }
        val used = when {
            hasRadiate -> cards.toList()
            name == HandType.HIGH_CARD -> listOf(cards.maxBy { it.rank.index })
            name in PAIR_USED_ONLY -> cards.filter { (rankCounts[it.rank.index] ?: 0) > 1 }
            else -> cards.toList()
        }
        val pair = name.isPairFamily
        val twoPair = name == HandType.TWO_PAIR || name == HandType.FULL_HOUSE
        val three = name == HandType.THREE_OF_A_KIND || name == HandType.FULL_HOUSE || name == HandType.FOUR_OF_A_KIND
        val flush = name.isFlushFamily
        val straight = name.isStraightFamily
        val allFace = "群像" in names

        for (c in used) {
            val face = allFace || c.rank.isFace
            val even = c.rank.isEven
            val odd = c.rank.isOddTrigger
            val triggers = 1 +
                (if (hasOdd && odd) 1 else 0) +
                (if (hasEven && even) 1 else 0) +
                (if (hasEncore && face) 1 else 0)
            for (t in 0 until triggers) {
                blue += c.rank.chipValue
                // Per-card modifiers resolve in slot order.
                for (effect in names) {
                    when (effect) {
                        "储君之冠" -> {
                            blue += 3
                            red += 2
                        }
                        "偶合之冠" -> if (even) red += 4
                        "奇巧之冠" -> if (odd) blue += 31
                        "首秀" -> if (face) red += 6
                        "上流阶层" -> if (face) blue += 30
                        "加冕" -> if (c.rank == io.github.silverpalace.auto.core.model.Rank.KING ||
                            c.rank == io.github.silverpalace.auto.core.model.Rank.QUEEN
                        ) red *= 2.0
                        else -> {
                            val bonusSuit = SUIT_BONUS[effect]
                            if (bonusSuit != null && bonusSuit == c.suit) red += 3
                        }
                    }
                }
                if (c in joy) red *= 1.5
            }
        }

        val unused = cards.size - used.size
        for (k in st.knowers) {
            when (k.name) {
                "穷途之冠" -> if (discards >= 2) red += 15
                "节俭" -> blue += 25 * discards
                "同谋" -> red += 3 * names.size
                "公信之冠" -> {
                    var totalLevels = HandType.entries.size
                    for ((hand, lv) in st.levels) {
                        val step = LAGER_STEP[hand] ?: continue
                        if (lv.blue >= hand.baseBlue) {
                            totalLevels += (lv.blue - hand.baseBlue) / step
                        }
                    }
                    red += 2 * totalLevels
                }
                "孤行之冠" -> red += 5 + 4 * unused
                "稳定结构" -> if (unused == 2) red += 10
                "双子之冠", "双射之冠" -> if (pair) red += 8
                "孪生之冠" -> if (pair || ((offline || st.moonFeather) && flush && rankCounts.size < used.size)) blue += 50
                "默契之冠" -> if (twoPair) blue += 60
                "镜中之冠" -> if (twoPair) red += 10
                "众者之冠" -> if (three) red += 12
                "二进之冠" -> if (used.size == 2) red += 15
                "同乐之冠" -> if (flush) red += 10
                "血亲之冠" -> if (flush) blue += 60
                "亲与爱" -> if (flush) red *= 2.0
                "顺与从" -> if (straight) red *= 3.0
                "流淌之冠" -> if (straight) red += 12
                "承继之冠" -> if (straight) blue += 60
                "最后一战" -> if (st.lastPlay) red *= 3.0
                "饱和集" -> if (used.size == 5) red += 4
                "弃子之冠" -> blue += 20 * unused
                "互斥集" -> if (used.size >= 2 && rankCounts.size == cards.size) blue += 60
            }
            blue += k.blue
            red += k.red
            red *= k.mult
            red *= k.joy
        }

        val product = blue * red
        val finalScore = if (offline) product.toInt() else Math.rint(product).toInt()
        val displayRed = round2Even(red)
        return EvalResult(
            handType = name,
            scoringCards = used,
            blue = blue,
            red = displayRed,
            score = finalScore,
            playedCards = cards.toList(),
        )
    }

    /** Exhaustive 1..5-card solver matching `advise.py:solve()`. */
    fun solve(
        hand: List<Card>,
        st: GameState,
        joy: Collection<Card> = emptySet(),
        discards: Int = 4,
    ): List<EvalResult> {
        val out = ArrayList<EvalResult>()
        val maxN = minOf(5, hand.size)
        for (n in 1..maxN) {
            forEachCombination(hand.size, n) { indices ->
                val play = ArrayList<Card>(n)
                val pos1 = ArrayList<Int>(n)
                for (idx in indices) {
                    play.add(hand[idx])
                    pos1.add(idx + 1)
                }
                val eval = evaluate(play, st, joy, discards)
                out.add(eval.copy(positions = pos1, playedCards = play))
            }
        }
        out.sortWith(compareByDescending<EvalResult> { it.score }.thenBy { it.positions.size })
        return out
    }

    inline fun forEachCombination(n: Int, k: Int, action: (IntArray) -> Unit) {
        if (k < 0 || k > n) return
        val idx = IntArray(k) { it }
        if (k == 0) {
            action(idx)
            return
        }
        while (true) {
            action(idx)
            var i = k - 1
            while (i >= 0 && idx[i] == i + n - k) {
                i--
            }
            if (i < 0) break
            idx[i]++
            for (j in i + 1 until k) {
                idx[j] = idx[j - 1] + 1
            }
        }
    }

    private fun round2Even(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return value
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).toDouble()
    }
}
