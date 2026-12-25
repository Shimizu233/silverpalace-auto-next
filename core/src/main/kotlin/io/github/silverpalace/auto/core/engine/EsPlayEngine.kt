package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.MoveDecision
import io.github.silverpalace.auto.core.model.MoveKind
import io.github.silverpalace.auto.core.rng.PythonRandom
import kotlin.math.sqrt

/**
 * Exact port of upstream `es_play.py`: paired remaining-hand search with McNemar test,
 * `keepHigh`, and `breakTie`.
 */
object EsPlayEngine {
    const val N = 256
    const val K = 10
    const val FLOOR = 0.5
    const val MARGIN = 0.02
    const val Z = 2.0

    fun choose(cards: List<Card>, st: GameState, need: Int): MoveDecision {
        val s = st.copy(enhanced = true)
        if (s.moonFeather && s.preferFlush) {
            val best = HandEvaluator.solve(cards, s, discards = s.disc)[0]
            ClassicStrategy.flushPlan(cards, s, need, best)?.let { return it }
        }
        val ref = RolloutPlanner.choose(cards, st, need)
        val plays = s.plays
        val disc = s.disc
        val base = ClassicStrategy.plan(cards, s, need)
        if (base.kind == MoveKind.PLAY && base.eval.score >= need) return ref
        if (plays == 1 && disc == 0) return ref
        val owned = ClassicStrategy.names(s)
        if ("辐射" in owned) return ref
        val pool = RolloutCore.unseen(cards, s)
        if (pool.size < 5 * (plays + disc - 1)) return ref

        val choices = HandEvaluator.solve(cards, s, discards = disc)
        val actions = ArrayList<MoveDecision>()
        val keys = HashSet<Pair<MoveKind, List<Int>>>()
        fun add(a: MoveDecision) {
            val key = a.kind to a.positions.sorted()
            if (keys.add(key)) actions.add(a)
        }
        add(ref)
        add(base)
        for (a in RolloutCore.candidates(cards, s, base, choices)) {
            add(a)
        }
        if (plays > 1) {
            val bestScore = choices[0].score
            val leftSeen = HashSet<List<String>>()
            var extra = 0
            for (c in choices) {
                if (c.score < FLOOR * bestScore || extra >= K) break
                val posSet = c.positions.toSet()
                val left = cards.mapIndexedNotNull { i, x -> if ((i + 1) !in posSet) x.code else null }.sorted()
                if (!leftSeen.add(left)) continue
                extra++
                add(MoveDecision(MoveKind.PLAY, c.positions.toList(), c))
            }
        }
        if (actions.size < 2) return ref

        val evaluator = RolloutCore.RolloutEvaluator(s)
        fun rollout(action: MoveDecision, deck: List<Card>, totals: IntArray): Int {
            var kind = action.kind
            var hand = cards
            var picked = action.positions.map { cards[it - 1] }
            var p = plays
            var d = disc
            var rest = need
            var pairs = 0
            var fives = 0
            var offset = 0
            var points = action.eval.score
            var boost = RolloutCore.gain(action.eval)
            while (true) {
                if (kind == MoveKind.PLAY) {
                    rest -= points
                    p--
                    pairs += boost.first
                    fives += boost.second
                    if (rest <= 0) {
                        totals[0] += p
                        if (d >= 3) totals[1]++
                        totals[2] += pairs
                        totals[3] += fives
                        return 1
                    }
                    if (p == 0) return 0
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
                if (points < rest && d > 0 && (p == 1 || points * p < rest * 0.85)) {
                    kind = MoveKind.DISCARD
                    val (_, suits) = RolloutCore.groups(hand, "同盟" in owned)
                    val suit = suits.values.maxBy { it.size }
                    val keep = if (suit.size == 4 && used.size < 4) suit else used
                    picked = RolloutCore.without(hand, keep).reversed().take(5)
                } else {
                    kind = MoveKind.PLAY
                    picked = bestCombo
                }
            }
        }

        val seed = cards.joinToString("|") { it.code } + "/$need/$disc/$plays/leftover"
        val rng = PythonRandom(seed)
        val res = Array(N) { IntArray(actions.size) }
        val totals = Array(actions.size) { IntArray(4) }
        for (r in 0 until N) {
            val deck = rng.sample(pool, pool.size)
            for (i in actions.indices) {
                res[r][i] = rollout(actions[i], deck, totals[i])
            }
        }
        val wins = IntArray(actions.size) { i -> res.sumOf { it[i] } }
        val top = actions.indices.maxWith(compareBy<Int> { wins[it] }.thenBy { -it })
        val fallback = keepHigh(cards, ref, actions, wins, pool)
        if (top == 0) {
            return if (wins[0] == N && plays > 1) {
                breakTie(cards, s, owned, actions, wins, totals, fallback)
            } else {
                fallback
            }
        }
        var bCount = 0
        var cCount = 0
        for (r in 0 until N) {
            val row = res[r]
            if (row[top] != 0 && row[0] == 0) bCount++
            if (row[0] != 0 && row[top] == 0) cCount++
        }
        val diff = bCount - cCount
        if (diff >= MARGIN * N && diff >= Z * sqrt(maxOf(bCount + cCount, 1).toDouble())) {
            return actions[top]
        }
        return fallback
    }

    fun breakTie(
        cards: List<Card>,
        st: GameState,
        owned: Set<String>,
        actions: List<MoveDecision>,
        wins: IntArray,
        totals: Array<IntArray>,
        fallback: MoveDecision,
    ): MoveDecision {
        if (fallback.kind != MoveKind.PLAY || fallback.positions.size == fallback.eval.scoringCards.size) {
            return fallback
        }
        val parts = st.curRound?.split("/") ?: return fallback
        if (parts.size != 2) return fallback
        val rnd = parts[0].toIntOrNull() ?: return fallback
        val total = parts[1].toIntOrNull() ?: return fallback
        if (rnd <= 0 || rnd >= total) return fallback

        val growth = listOf("苦修", "双射之冠", "饱和集")
            .mapIndexedNotNull { idx, name -> if (name in owned) idx + 1 else null }
        val ranks = cards.groupingBy { it.rank }.eachCount()
        val baseIdx = actions.indexOf(fallback)
        if (baseIdx < 0) return fallback
        val basePosSet = fallback.positions.toSet()
        var best = baseIdx
        for (i in actions.indices) {
            val move = actions[i]
            if (wins[i] != N || move.kind != fallback.kind || move.positions.size != fallback.positions.size) continue
            if (move.eval.handType != fallback.eval.handType ||
                move.eval.scoringCards != fallback.eval.scoringCards ||
                move.eval.score != fallback.eval.score
            ) continue
            if (move.positions.any { it !in basePosSet && (ranks[cards[it - 1].rank] ?: 0) > 1 }) continue
            if (growth.any { g -> totals[i][g] < totals[baseIdx][g] }) continue
            if (totals[i][0] > totals[best][0] && totals[i][0] - totals[baseIdx][0] >= MARGIN * N) {
                best = i
            }
        }
        return actions[best]
    }

    fun keepHigh(
        cards: List<Card>,
        ref: MoveDecision,
        actions: List<MoveDecision>,
        wins: IntArray,
        pool: List<Card>,
    ): MoveDecision {
        val used = ref.eval.scoringCards
        if (ref.kind != MoveKind.PLAY || used.size == ref.positions.size) return ref
        val ranks = cards.groupingBy { it.rank }.eachCount()
        val outs = pool.groupingBy { it.rank }.eachCount()

        fun penalty(move: MoveDecision): Int? {
            val played = move.positions.map { cards[it - 1] }
            val extras = RolloutCore.without(played, used)
            if (extras.any { (ranks[it.rank] ?: 0) != 1 }) return null
            return extras.sumOf { it.rank.chipValue * (outs[it.rank] ?: 0) }
        }

        var bestCost = penalty(ref) ?: return ref
        var choice = ref
        for (i in actions.indices) {
            val move = actions[i]
            val winsAlt = wins[i]
            if (move.kind != MoveKind.PLAY ||
                move.positions.size != ref.positions.size ||
                winsAlt < wins[0] ||
                move.eval.score != ref.eval.score ||
                move.eval.handType != ref.eval.handType ||
                move.eval.scoringCards != used
            ) continue
            val other = penalty(move)
            if (other != null && other < bestCost) {
                bestCost = other
                choice = move
            }
        }
        return choice
    }
}
