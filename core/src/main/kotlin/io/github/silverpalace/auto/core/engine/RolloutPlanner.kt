package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.EvalResult
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.MoveDecision
import io.github.silverpalace.auto.core.model.MoveKind
import io.github.silverpalace.auto.core.rng.PythonRandom

data class RolloutStats(
    var searches: Int = 0,
    var samples: Int = 0,
    var switches: Int = 0,
    var thriftSearches: Int = 0,
    var thriftSwitches: Int = 0,
)

/**
 * Exact port of upstream `rollout.py` and `planner.py`.
 */
object RolloutCore {
    val CARD_ORDER: Comparator<Card> = compareBy<Card>({ -it.rank.index }, { it.suit.code })

    fun unseen(cards: List<Card>, st: GameState): List<Card> = ClassicStrategy.unseen(cards, st)

    fun without(hand: List<Card>, picked: List<Card>): List<Card> {
        val left = ArrayList(hand)
        for (card in picked) {
            left.remove(card)
        }
        return left
    }

    fun groups(
        hand: List<Card>,
        alliance: Boolean,
    ): Pair<LinkedHashMap<Char, MutableList<Card>>, LinkedHashMap<Char, MutableList<Card>>> {
        val ranks = LinkedHashMap<Char, MutableList<Card>>()
        val suits = LinkedHashMap<Char, MutableList<Card>>()
        for (c in hand) {
            ranks.getOrPut(c.rank.code) { ArrayList() }.add(c)
            val suitKey = if (alliance) {
                if (c.suit.code == 'M' || c.suit.code == 'R') 'M' else 'S'
            } else {
                c.suit.code
            }
            suits.getOrPut(suitKey) { ArrayList() }.add(c)
        }
        return ranks to suits
    }

    fun proposals(hand: List<Card>, owned: Set<String>): List<List<Card>> {
        val (ranks, suits) = groups(hand, "同盟" in owned)
        val out = ArrayList<List<Card>>(16)
        out.add(hand.take(1))
        out.add(hand.take(5))
        val pairs = ArrayList<List<Card>>()
        for (group in ranks.values) {
            if (group.size >= 2) {
                pairs.add(group)
                out.add(group.take(2))
                if (group.size > 2) {
                    out.add(group.toList())
                }
            }
        }
        for (i in pairs.indices) {
            val a = pairs[i]
            for (j in i + 1 until pairs.size) {
                val b = pairs[j]
                out.add(a.take(2) + b.take(2))
                if (a.size >= 3) out.add(a.take(3) + b.take(2))
                if (b.size >= 3) out.add(a.take(2) + b.take(3))
            }
        }
        for (group in suits.values) {
            if (group.size >= 5) out.add(group.take(5))
        }
        val high = ranks.values.map { it[0] }
        val maxSpan = if ("跳跃" in owned) 8 else 4
        for (start in 0 until high.size - 4) {
            val run = high.subList(start, start + 5)
            if (run[0].rank.index - run[4].rank.index <= maxSpan) {
                out.add(run.toList())
            }
        }
        return out
    }

    fun gain(result: EvalResult): Pair<Int, Int> =
        (if (result.handType in ClassicStrategy.PAIR_HANDS) 1 else 0) to
            (if (result.scoringCards.size == 5) 1 else 0)

    fun candidates(
        cards: List<Card>,
        st: GameState,
        base: MoveDecision,
        choices: List<EvalResult>,
    ): List<MoveDecision> {
        val actions = ArrayList<MoveDecision>()
        actions.add(base)
        val keys = HashSet<Pair<MoveKind, List<Int>>>()
        keys.add(base.kind to base.positions.sorted())

        fun add(kind: MoveKind, indices: List<Int>, result: EvalResult) {
            val key = kind to indices.sorted()
            if (indices.isNotEmpty() && keys.add(key)) {
                actions.add(MoveDecision(kind, indices.toList(), result))
            }
        }

        val best = choices[0]
        if (st.plays > 1) {
            add(MoveKind.PLAY, best.positions, best)
            val alt = choices.firstOrNull { it.scoringCards != best.scoringCards && it.score >= 0.75 * best.score }
            if (alt != null) {
                add(MoveKind.PLAY, alt.positions, alt)
            }
        }
        if (st.disc > 0) {
            val owned = ClassicStrategy.names(st)
            fun keep(group: List<Card>) {
                val saved = ArrayList(group)
                val drop = ArrayList<Int>()
                for ((i, card) in cards.withIndex()) {
                    if (!saved.remove(card)) {
                        drop.add(i + 1)
                    }
                }
                add(MoveKind.DISCARD, drop.reversed().take(5), best)
            }
            keep(best.scoringCards)
            val (ranks, suits) = groups(cards, "同盟" in owned)
            keep(ranks.values.filter { it.size >= 2 }.flatten())
            for (suit in suits.values) {
                if (suit.size >= 3) keep(suit)
            }
            keep(emptyList())
        }
        return actions
    }

    fun kickerMoves(
        cards: List<Card>,
        st: GameState,
        choices: List<EvalResult>,
        base: MoveDecision,
    ): List<EvalResult> {
        val owned = ClassicStrategy.names(st)
        if (st.plays < 2 || st.disc > 1 || "辐射" in owned) return emptyList()
        val best = choices[0]
        if (best.handType !in ClassicStrategy.PAIR_HANDS || best.scoringCards.size >= 5) return emptyList()
        val result = ArrayList<EvalResult>()
        if (base.kind == MoveKind.DISCARD) {
            val drop = base.positions.sorted()
            val same = choices.firstOrNull { it.positions == drop }
            if (same != null && same.score == best.score && same.handType == best.handType) {
                result.add(same)
            }
        }

        fun potentialKey(move: EvalResult): IntArray {
            val posSet = move.positions.toSet()
            val left = cards.filterIndexed { i, _ -> (i + 1) !in posSet }
            val (ranks, suits) = groups(left, "同盟" in owned)
            var run = 0
            for (i in 0 until 9) {
                val count = (i until i + 5).count { rIdx ->
                    val ch = io.github.silverpalace.auto.core.model.Rank.SCORE_ORDER[rIdx].code
                    ch in ranks
                }
                if (count > run) run = count
            }
            val suit = suits.values.maxOfOrNull { it.size } ?: 0
            val pairs = ranks.values.sumOf { it.size - 1 }
            return intArrayOf(
                (if (run >= 4) 1 else 0) + (if (suit >= 4) 1 else 0),
                pairs,
                maxOf(run, suit),
                left.sumOf { it.rank.chipValue },
            )
        }

        val bySize = LinkedHashMap<Int, MutableList<EvalResult>>()
        for (c in choices) {
            if (c.score < best.score) break
            if (c.handType == best.handType && c.positions.size > c.scoringCards.size) {
                bySize.getOrPut(c.positions.size) { ArrayList() }.add(c)
            }
        }
        for (group in bySize.values) {
            result.add(group.maxWith { a, b -> compareIntArrays(potentialKey(a), potentialKey(b)) })
        }
        return result
    }

    internal data class StateCacheKey(val last: Boolean, val pairs: Int, val fives: Int)
    internal data class ScoreCacheKey(
        val combo: List<Card>,
        val last: Boolean,
        val disc: Int,
        val pairs: Int,
        val fives: Int,
    )

    internal data class CachedEval(val score: Int, val used: List<Card>, val boost: Pair<Int, Int>)

    internal class RolloutEvaluator(private val st: GameState) {
        private val stateCache = HashMap<StateCacheKey, GameState>()
        private val scoreCache = HashMap<ScoreCacheKey, CachedEval>()

        private fun state(last: Boolean, pairs: Int, fives: Int): GameState =
            stateCache.getOrPut(StateCacheKey(last, pairs, fives)) {
                val ks = st.knowers.map { k ->
                    when (k.name) {
                        "双射之冠" -> k.copy(red = k.red + 8 * pairs)
                        "饱和集" -> k.copy(red = k.red + 4 * fives)
                        else -> k
                    }
                }
                st.copy(knowers = ks, lastPlay = last)
            }

        fun score(combo: List<Card>, last: Boolean, disc: Int, pairs: Int, fives: Int): CachedEval {
            val key = ScoreCacheKey(combo, last, disc, pairs, fives)
            scoreCache[key]?.let { return it }
            if (scoreCache.size >= 16384) scoreCache.clear()
            val b = HandEvaluator.evaluate(combo, state(last, pairs, fives), discards = disc)
            val entry = CachedEval(b.score, b.scoringCards, gain(b))
            scoreCache[key] = entry
            return entry
        }
    }

    fun search(
        cards: List<Card>,
        st: GameState,
        need: Int,
        base: MoveDecision,
        actions: List<MoveDecision>,
        stats: RolloutStats,
    ): MoveDecision {
        val owned = ClassicStrategy.names(st)
        val pool = unseen(cards, st)
        val seed = cards.joinToString("|") { it.code } + "/$need/${st.disc}/${st.plays}"
        val rng = PythonRandom(seed)
        if (pool.size < 5 * (st.plays + st.disc - 1)) return base

        val evaluator = RolloutEvaluator(st)

        fun rollout(action: MoveDecision, deck: List<Card>): Int {
            var kind = action.kind
            var hand = cards
            var picked = action.positions.map { cards[it - 1] }
            var plays = st.plays
            var disc = st.disc
            var left = need
            var pairs = 0
            var fives = 0
            var offset = 0
            var points = action.eval.score
            var boost = gain(action.eval)
            while (true) {
                if (kind == MoveKind.PLAY) {
                    left -= points
                    plays--
                    pairs += boost.first
                    fives += boost.second
                    if (left <= 0 || plays == 0) return if (left <= 0) 1 else 0
                } else {
                    disc--
                }
                val end = offset + picked.size
                val nextHand = ArrayList(without(hand, picked))
                for (i in offset until end) nextHand.add(deck[i])
                nextHand.sortWith(CARD_ORDER)
                hand = nextHand
                offset = end

                var bestEval: CachedEval? = null
                var bestCombo: List<Card> = emptyList()
                for (x in proposals(hand, owned)) {
                    val ev = evaluator.score(x, plays == 1, disc, pairs, fives)
                    if (bestEval == null || ev.score > bestEval.score) {
                        bestEval = ev
                        bestCombo = x
                    }
                }
                points = bestEval!!.score
                boost = bestEval.boost
                val used = bestEval.used
                if (points >= left) return 1
                if (disc > 0 && (plays == 1 || points * plays < left * 0.85)) {
                    kind = MoveKind.DISCARD
                    val (_, suits) = groups(hand, "同盟" in owned)
                    val suit = suits.values.maxBy { it.size }
                    val keep = if (suit.size == 4 && used.size < 4) suit else used
                    picked = without(hand, keep).reversed().take(5)
                } else {
                    kind = MoveKind.PLAY
                    picked = bestCombo
                }
            }
        }

        val wins = IntArray(actions.size)
        var n = 0
        var top = 0
        var gap = 0
        for (limit in intArrayOf(64, 128, 256)) {
            while (n < limit) {
                val deck = rng.sample(pool, pool.size)
                for (i in actions.indices) {
                    wins[i] += rollout(actions[i], deck)
                }
                n++
            }
            top = wins.indices.maxBy { wins[it] }
            gap = wins[top] - wins[0]
            if (gap == 0 || gap >= 0.20 * n || gap < 0.04 * n) break
        }
        stats.searches++
        stats.samples += n
        if (gap >= 0.10 * n) {
            stats.switches++
            return actions[top]
        }
        return base
    }

    fun preservesFlushDraw(cards: List<Card>, st: GameState, base: MoveDecision): Boolean {
        if (st.disc != 1 || base.kind != MoveKind.DISCARD) return false
        val dropSet = base.positions.toSet()
        val kept = cards.filterIndexed { i, _ -> (i + 1) !in dropSet }
        val (_, suits) = groups(kept, "同盟" in ClassicStrategy.names(st))
        return suits.values.any { it.size >= 4 }
    }

    fun plan(
        cards: List<Card>,
        st: GameState,
        need: Int,
        stats: RolloutStats,
        kickers: Boolean = false,
    ): MoveDecision {
        val base = ClassicStrategy.plan(cards, st, need)
        val plays = st.plays
        val disc = st.disc
        if ((base.kind == MoveKind.PLAY && base.eval.score >= need) || (plays == 1 && disc == 0)) {
            return base
        }
        if ("辐射" in ClassicStrategy.names(st) || preservesFlushDraw(cards, st, base)) return base
        if (plays == 2 && base.kind == MoveKind.PLAY && base.eval.score * plays >= need * 0.85) return base
        if (plays > 3 || (plays > 1 && base.eval.score * plays >= need * (if (plays == 3) 0.95 else 1.2))) {
            return base
        }
        val choices = HandEvaluator.solve(cards, st, discards = disc)
        if (plays == 2 && ClassicStrategy.twoPlayFinish(choices, st, need, base.eval) != null) return base
        val actions = ArrayList(candidates(cards, st, base, choices))
        if (kickers) {
            val keys = actions.mapTo(HashSet()) { it.kind to it.positions.sorted() }
            for (move in kickerMoves(cards, st, choices, base)) {
                val key = MoveKind.PLAY to move.positions.sorted()
                if (keys.add(key)) {
                    actions.add(MoveDecision(MoveKind.PLAY, move.positions, move))
                }
            }
        }
        if (actions.size < 2) return base
        return search(cards, st, need, base, actions, stats)
    }

    private fun compareIntArrays(a: IntArray, b: IntArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = a[i].compareTo(b[i])
            if (c != 0) return c
        }
        return a.size.compareTo(b.size)
    }
}

/**
 * Exact port of upstream `planner.py`.
 */
object RolloutPlanner {
    const val LAM = 0.04
    const val MU = 0.02
    const val TOL = 0.015
    private const val SAVE = true
    private const val GROW = true
    private const val DYNAMIC = true
    private const val CAP_ZERO = true

    fun coinValue(money: Int?, left: Int): Double {
        if (left <= 0) return 0.0
        val v = LAM * minOf(1.0, left / 6.0)
        if (!DYNAMIC || money == null) return v
        if (money < 25) {
            val bonus = if ((money + 1) % 5 == 0) 0.5 else 0.2
            return v * (1.0 + bonus * minOf(left, 4) / 4.0)
        }
        if (CAP_ZERO) return 0.0
        return v * (if (money < 40) 0.7 else 0.4)
    }

    fun plan(
        cards: List<Card>,
        st: GameState,
        need: Int,
        stats: RolloutStats,
        tol: Double = TOL,
    ): MoveDecision {
        val plays = st.plays
        val disc = st.disc
        val owned = ClassicStrategy.names(st)
        val left = parseRoundsLeft(st.curRound) ?: 8

        if (left <= 0) return RolloutCore.plan(cards, st, need, stats)
        val base = ClassicStrategy.plan(cards, st, need)
        if (plays == 1 || disc == 0 || (base.kind == MoveKind.PLAY && base.eval.score >= need)) {
            return RolloutCore.plan(cards, st, need, stats)
        }
        if ("苦修" in owned || "辐射" in owned) {
            return RolloutCore.plan(cards, st, need, stats)
        }
        val pool = RolloutCore.unseen(cards, st)
        if (pool.size < 5 * (plays + disc - 1)) {
            return RolloutCore.plan(cards, st, need, stats)
        }
        val ref = RolloutCore.plan(cards, st, need, stats)
        val choices = HandEvaluator.solve(cards, st, discards = disc)
        val actions = ArrayList<MoveDecision>()
        actions.add(ref)
        val keys = HashSet<Pair<MoveKind, List<Int>>>()
        keys.add(ref.kind to ref.positions.sorted())
        for (a in RolloutCore.candidates(cards, st, base, choices)) {
            if (keys.add(a.kind to a.positions.sorted())) {
                actions.add(a)
            }
        }
        if (actions.size < 2) return ref

        val lam = if (SAVE) coinValue(st.money, left) else 0.0
        val mu = if (GROW) MU * minOf(1.0, left / 6.0) else 0.0
        val grow = owned.intersect(setOf("双射之冠", "饱和集"))
        val seed = cards.joinToString("|") { it.code } + "/$need/$disc/$plays/thrift"
        val rng = PythonRandom(seed)
        val evaluator = RolloutCore.RolloutEvaluator(st)

        fun rollout(action: MoveDecision, deck: List<Card>): Triple<Int, Int, Int> {
            var kind = action.kind
            var hand = cards
            var picked = action.positions.map { cards[it - 1] }
            var p = plays
            var d = disc
            var rest = need
            var pairs = 0
            var fives = 0
            var offset = 0
            var growth = 0
            var points = action.eval.score
            var boost = RolloutCore.gain(action.eval)
            while (true) {
                if (kind == MoveKind.PLAY) {
                    rest -= points
                    p--
                    pairs += boost.first
                    fives += boost.second
                    growth += (if ("双射之冠" in grow) boost.first else 0) +
                        (if ("饱和集" in grow) boost.second else 0)
                    if (rest <= 0) return Triple(1, p, growth)
                    if (p == 0) return Triple(0, 0, 0)
                } else {
                    d--
                }
                val end = offset + picked.size
                val nextHand = ArrayList(RolloutCore.without(hand, picked))
                for (i in offset until end) nextHand.add(deck[i])
                nextHand.sortWith(RolloutCore.CARD_ORDER)
                hand = nextHand
                offset = end

                var bestEval: RolloutCore.CachedEval? = null
                var bestCombo: List<Card> = emptyList()
                for (x in RolloutCore.proposals(hand, owned)) {
                    val ev = evaluator.score(x, p == 1, d, pairs, fives)
                    if (bestEval == null || ev.score > bestEval.score) {
                        bestEval = ev
                        bestCombo = x
                    }
                }
                points = bestEval!!.score
                boost = bestEval.boost
                val used = bestEval.used
                if (points >= rest || d == 0) {
                    kind = MoveKind.PLAY
                    picked = bestCombo
                } else {
                    kind = MoveKind.DISCARD
                    val (_, suits) = RolloutCore.groups(hand, "同盟" in owned)
                    val suit = suits.values.maxBy { it.size }
                    val keep = if (suit.size == 4 && used.size < 4) suit else used
                    picked = RolloutCore.without(hand, keep).reversed().take(5)
                }
            }
        }

        val n = 160
        val wins = IntArray(actions.size)
        val value = DoubleArray(actions.size)
        for (iter in 0 until n) {
            val deck = rng.sample(pool, pool.size)
            for (i in actions.indices) {
                val (w, saved, g) = rollout(actions[i], deck)
                wins[i] += w
                value[i] += w * (1.0 + lam * saved + mu * g)
            }
        }
        stats.thriftSearches++
        val ok = actions.indices.filter { wins[it] >= wins[0] - tol * n }
        val top = ok.maxBy { value[it] }
        if (top != 0) stats.thriftSwitches++
        return actions[top]
    }

    fun choose(cards: List<Card>, st: GameState, need: Int): MoveDecision =
        plan(cards, st.copy(enhanced = true), need, RolloutStats())

    private fun parseRoundsLeft(curRound: String?): Int? {
        if (curRound == null) return null
        val parts = curRound.split("/")
        if (parts.size != 2) return null
        val r = parts[0].toIntOrNull() ?: return null
        val total = parts[1].toIntOrNull() ?: return null
        return total - r
    }
}
