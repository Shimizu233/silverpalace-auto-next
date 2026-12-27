package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.EvalResult
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.MoveDecision
import io.github.silverpalace.auto.core.model.MoveKind
import io.github.silverpalace.auto.core.model.Rank
import io.github.silverpalace.auto.core.model.Suit
import io.github.silverpalace.auto.core.rng.PythonRandom

/**
 * Exact port of upstream `strategy.py`. Pure, immutable, deterministic.
 */
object ClassicStrategy {
    val PAIR_HANDS: Set<HandType> = setOf(
        HandType.PAIR,
        HandType.TWO_PAIR,
        HandType.THREE_OF_A_KIND,
        HandType.FULL_HOUSE,
        HandType.FOUR_OF_A_KIND,
    )

    private val HIGH_KEEP_HANDS = setOf(
        HandType.FULL_HOUSE,
        HandType.FOUR_OF_A_KIND,
        HandType.ROYAL_FLUSH,
    )

    fun names(st: GameState): Set<String> = st.knowerNames

    fun unseen(cards: List<Card>, st: GameState): List<Card> {
        val suits = if (st.moonFeather) {
            listOf(Suit.MOON, Suit.MOON, Suit.FEATHER, Suit.FEATHER)
        } else {
            listOf(Suit.MOON, Suit.ROSE, Suit.SNOW, Suit.FEATHER)
        }
        val remaining = ArrayList<Card>(52)
        for (r in Rank.SCORE_ORDER) {
            for (s in suits) {
                if (!(st.noFace && r.isFace)) {
                    remaining.add(Card(r, s))
                }
            }
        }
        for (c in cards) remaining.remove(c)
        for (c in st.seen) remaining.remove(c)
        return remaining
    }

    fun twoPlayFinish(
        choices: List<EvalResult>,
        st: GameState,
        need: Int,
        preferred: EvalResult,
    ): EvalResult? {
        val owned = names(st)
        val boosters = st.knowers.filter { it.name == "双射之冠" || it.name == "饱和集" }
        val cache = HashMap<List<Int>, List<Pair<Int, Set<Int>>>>()

        fun followups(first: EvalResult): List<Pair<Int, Set<Int>>> {
            val bonus = boosters.map { k ->
                when {
                    k.name == "双射之冠" && first.handType in PAIR_HANDS -> 8
                    k.name == "饱和集" && first.scoringCards.size == 5 -> 4
                    else -> 0
                }
            }
            return cache.getOrPut(bonus) {
                if (bonus.all { it == 0 } && "最后一战" !in owned) {
                    choices.map { it.score to it.positions.toSet() }
                } else {
                    var bIdx = 0
                    val updatedKnowers = st.knowers.map { k ->
                        if (k.name == "双射之冠" || k.name == "饱和集") {
                            val gain = bonus[bIdx++]
                            k.copy(red = k.red + gain)
                        } else {
                            k
                        }
                    }
                    val finalState = st.copy(knowers = updatedKnowers, plays = 1, lastPlay = true)
                    choices.map { x ->
                        HandEvaluator.evaluate(x.playedCards, finalState, discards = st.disc).score to
                            x.positions.toSet()
                    }.sortedByDescending { it.first }
                }
            }
        }

        val order = ArrayList<EvalResult>(choices.size + 1)
        order.add(preferred)
        order.addAll(choices)
        for (first in order) {
            val firstPos = first.positions.toSet()
            for ((score, positions) in followups(first)) {
                if (first.score + score < need) break
                if (positions.none { it in firstPos }) {
                    return first
                }
            }
        }
        return null
    }

    fun flushPlan(
        cards: List<Card>,
        st: GameState,
        need: Int,
        best: EvalResult,
    ): MoveDecision? {
        if (best.score >= need) return MoveDecision(MoveKind.PLAY, best.positions, best)
        if (st.disc <= 0 || cards.any { it.suit != Suit.MOON && it.suit != Suit.FEATHER }) return null
        if ("苦修" in names(st) && st.disc == 3 && st.plays > 1) return null

        val pool = unseen(cards, st)
        fun handsNeeded(points: Int): Int =
            if (points > 0) minOf(st.plays + 1, (need + points - 1) / points) else st.plays + 1

        val baseline = handsNeeded(best.score)
        val made = best.handType == HandType.FLUSH || best.handType == HandType.ROYAL_FLUSH
        val options = ArrayList<Triple<Double, Double, List<Int>>>()

        for (suit in listOf(Suit.MOON, Suit.FEATHER)) {
            val keep: List<Card>
            val drop: List<Int>
            if (made) {
                if (best.playedCards[0].suit != suit) continue
                keep = best.playedCards
                val keepPos = best.positions.toSet()
                drop = (1..cards.size).filter { it !in keepPos }
            } else {
                keep = cards.filter { it.suit == suit }
                drop = cards.mapIndexedNotNull { idx, c -> if (c.suit != suit) idx + 1 else null }
                if (keep.size != 4) continue
            }
            val n = drop.size
            if (n !in 1..minOf(5, pool.size)) continue

            fun valueOf(group: List<Card>): Int {
                val sorted = group.sortedByDescending { it.rank.index }
                return HandEvaluator.evaluate(sorted, st, discards = st.disc - 1).score
            }

            val floor = if (made) valueOf(keep) else 0
            val scores = ArrayList<Int>()
            for (card in pool) {
                if (card.suit == suit) {
                    val combined = keep + card
                    var bestScore = Int.MIN_VALUE
                    HandEvaluator.forEachCombination(combined.size, 5) { idx ->
                        val g = List(5) { combined[idx[it]] }
                        val s = valueOf(g)
                        if (s > bestScore) bestScore = s
                    }
                    scores.add(bestScore)
                }
            }
            val total = comb(pool.size, n).toDouble()
            val miss = comb(pool.size - scores.size, n).toDouble()
            var points = floor * miss
            var turns = handsNeeded(floor) * miss
            val sortedScores = scores.sortedDescending()
            for ((i, score) in sortedScores.withIndex()) {
                val count = comb(pool.size - i - 1, n - 1).toDouble()
                points += count * score
                turns += count * handsNeeded(score)
            }
            val saved = baseline - turns / total
            val expected = points / total
            if ((saved > 0 && expected >= best.score) ||
                (!made && st.plays > 1 && expected > best.score && saved >= 0)
            ) {
                options.add(Triple(saved, expected, drop))
            }
        }
        if (options.isEmpty()) return null
        val chosen = options.maxWith(
            compareBy<Triple<Double, Double, List<Int>>>({ it.first }, { it.second })
                .thenComparator { a, b -> compareIntLists(a.third, b.third) },
        )
        return MoveDecision(MoveKind.DISCARD, chosen.third, best)
    }

    fun plan(cards: List<Card>, st: GameState, need: Int): MoveDecision {
        val disc = st.disc
        val plays = st.plays
        val owned = names(st)
        val choices = HandEvaluator.solve(cards, st, discards = disc)
        var best = choices[0]
        val goal = need.toDouble() / maxOf(plays, 1)

        if (st.moonFeather && st.preferFlush) {
            flushPlan(cards, st, need, best)?.let { return it }
        }
        if ("双射之冠" in owned) {
            val pair = choices.firstOrNull { it.handType in PAIR_HANDS }
            if (pair != null && (pair.score >= need ||
                    (plays > 1 && best.score < need && pair.score >= best.score * 0.86))
            ) {
                best = pair
            }
        }
        val direct = MoveDecision(MoveKind.PLAY, best.positions, best)
        val score = best.score
        if (score >= need) return direct

        if (disc > 0 && (plays == 1 || score < goal * 0.85 || (disc >= 3 && score < goal && score < 1000))) {
            if (plays > 1 && best.handType in HIGH_KEEP_HANDS) return direct
            if (disc == 2 && "穷途之冠" in owned && plays > 1 && score >= goal * 0.55) return direct
            val drop = draw(cards, st, if (plays == 1) need.toDouble() else goal, score)
            if (drop.isNotEmpty()) return MoveDecision(MoveKind.DISCARD, drop, best)
        }

        if (plays > 1) {
            val hasCrown = "加冕" in owned
            val tied = choices.filter {
                it.score == score && it.handType == best.handType && it.scoringCards == best.scoringCards
            }
            best = tied.maxBy { b ->
                val posSet = b.positions.toSet()
                val left = cards.filterIndexed { i, _ -> (i + 1) !in posSet }
                val counts = left.groupingBy { it.rank }.eachCount()
                val pairs = counts.values.sumOf { n -> n * (n - 1) / 2 }
                val high = if (hasCrown) left.count { it.rank == Rank.KING || it.rank == Rank.QUEEN } else 0
                4 * pairs + 3 * high + b.positions.size
            }
        }
        if ((st.enhanced || st.offlineEval) && plays == 2 && disc == 0) {
            best = twoPlayFinish(choices, st, need, best) ?: best
        }
        return MoveDecision(MoveKind.PLAY, best.positions, best)
    }

    fun draw(cards: List<Card>, st: GameState, goal: Double, score: Int): List<Int> {
        val remaining = unseen(cards, st)
        if (remaining.size < 5) return emptyList()
        val owned = names(st)
        val counts = cards.groupingBy { it.rank }.eachCount()
        val candidates = HashSet<List<Int>>()

        fun keep(predicate: (Int, Card) -> Boolean) {
            val drop = cards.indices
                .filter { i -> !predicate(i, cards[i]) }
                .sortedBy { i -> cards[i].rank.chipValue }
                .take(5)
            if (drop.isNotEmpty()) {
                candidates.add(drop.sorted())
            }
        }

        val hasCrown = "加冕" in owned
        keep { _, c ->
            (counts[c.rank] ?: 0) >= 2 ||
                (hasCrown && (c.rank == Rank.KING || c.rank == Rank.QUEEN))
        }
        keep { _, _ -> false }

        val suitGroups = if ("同盟" in owned) {
            listOf(setOf(Suit.MOON, Suit.ROSE), setOf(Suit.SNOW, Suit.FEATHER))
        } else {
            listOf(setOf(Suit.MOON), setOf(Suit.ROSE), setOf(Suit.SNOW), setOf(Suit.FEATHER))
        }
        for (sg in suitGroups) {
            if (cards.count { it.suit in sg } >= 3) {
                keep { _, c -> c.suit in sg }
            }
        }

        val cardRanks = cards.mapTo(HashSet()) { it.rank.index }
        val straightRuns = buildList {
            add(setOf(Rank.ACE.index, Rank.TWO.index, Rank.THREE.index, Rank.FOUR.index, Rank.FIVE.index))
            for (r in 0 until 9) {
                add((r until r + 5).toSet())
            }
        }
        for (runs in straightRuns) {
            if (cardRanks.intersect(runs).size >= 4) {
                keep { i, c ->
                    c.rank.index in runs && (0 until i).none { prev -> cards[prev].rank == c.rank }
                }
            }
        }

        if (st.plays == 1 && st.disc == 1) {
            for ((rank, cnt) in counts) {
                if (cnt == 3) keep { _, c -> c.rank == rank }
            }
        }

        val seed = cards.joinToString("") { it.code } + st.disc.toString()
        val rng = PythonRandom(seed)
        val samples = List(16) { rng.sample(remaining, 5) }

        val evalCache = HashMap<List<Card>, Int>()
        fun valueOf(combo: List<Card>): Int =
            evalCache.getOrPut(combo) {
                if (evalCache.size >= 32768) evalCache.clear()
                HandEvaluator.evaluate(combo, st, discards = st.disc - 1).score
            }

        fun capped(hand: List<Card>): Double {
            var maximum = 0.0
            for (size in minOf(5, hand.size) downTo 1) {
                var hitGoal = false
                HandEvaluator.forEachCombination(hand.size, size) { idx ->
                    if (!hitGoal) {
                        val combo = List(size) { hand[idx[it]] }
                        val v = valueOf(combo).toDouble()
                        if (v > maximum) maximum = v
                        if (maximum >= goal) hitGoal = true
                    }
                }
                if (hitGoal) return goal
            }
            return maximum
        }

        var topHits = -1
        var topAvg = -1.0
        var result: List<Int> = emptyList()
        val sortedCandidates = candidates.sortedWith { a, b -> compareIntLists(a, b) }
        for (drop in sortedCandidates) {
            val dropSet = drop.toSet()
            val left = cards.filterIndexed { i, _ -> i !in dropSet }
            var hits = 0
            var sum = 0.0
            for (s in samples) {
                val combined = ArrayList<Card>(left.size + drop.size)
                combined.addAll(left)
                for (j in 0 until drop.size) combined.add(s[j])
                val v = capped(combined)
                if (v >= goal) hits++
                sum += minOf(goal, v)
            }
            val avg = sum / samples.size
            if (hits > topHits || (hits == topHits && avg > topAvg)) {
                topHits = hits
                topAvg = avg
                result = drop.map { it + 1 }
            }
        }
        return if (st.plays == 1 || topAvg > score * 1.06) result else emptyList()
    }

    fun comb(n: Int, k: Int): Long {
        if (k < 0 || k > n) return 0L
        val m = minOf(k, n - k)
        var res = 1L
        for (i in 1..m) {
            res = res * (n - m + i) / i
        }
        return res
    }

    internal fun compareIntLists(a: List<Int>, b: List<Int>): Int {
        val minSize = minOf(a.size, b.size)
        for (i in 0 until minSize) {
            val c = a[i].compareTo(b[i])
            if (c != 0) return c
        }
        return a.size.compareTo(b.size)
    }
}
