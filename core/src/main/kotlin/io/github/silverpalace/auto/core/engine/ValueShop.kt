package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandLevel
import io.github.silverpalace.auto.core.model.Knower
import io.github.silverpalace.auto.core.model.ShopDecision
import io.github.silverpalace.auto.core.model.ShopItem
import io.github.silverpalace.auto.core.rng.PythonRandom

/**
 * Exact port of upstream `es_value.py` (frozen six-round horizon shop valuation).
 * [value] is `open` to match upstream unit test mocking cleanly.
 */
open class ValueShop(
    baseState: GameState,
    val money: Int,
    val rnd: Int,
    val targets: IntArray = TARGETS,
) {
    val st: GameState = baseState.copy(offlineEval = true)
    private val cache = HashMap<RoundScoreKey, List<Int>>()
    private val handSize: Int = st.baseHand

    private val lam = 0.01
    private val mu = 0.004
    private val sigma = 0.02
    private val reserve = 25
    private val rmax = 2
    private val horizon = 6
    private val weights = doubleArrayOf(1.0, 0.8, 0.6, 0.5, 0.4, 0.3)
    private val probeRounds = 16

    private data class KnowerSig(val name: String, val red: Double, val blue: Int, val mult: Double, val joy: Double)
    private data class RoundScoreKey(
        val knowers: List<KnowerSig>,
        val levels: List<Pair<String, HandLevel>>,
    )

    data class ShopCandidate(
        val isSwap: Boolean,
        val slot: Int,
        val sellIndex: Int?,
        val newState: GameState,
        val cost: Int,
        val usesSlot: Int,
    )

    fun handSizeOf(state: GameState): Int =
        handSize + state.knowers.count { it.name == "特权" }

    fun roundScores(state: GameState): List<Int> {
        val key = RoundScoreKey(
            knowers = state.knowers.map { KnowerSig(it.name, it.red, it.blue, it.mult, it.joy) },
            levels = state.levels.entries.map { it.key.zhName to it.value }.sortedBy { it.first },
        )
        cache[key]?.let { return it }
        val plays = state.maxPlays
        val hands = probeHands(
            handSize = handSizeOf(state),
            plays = plays,
            discards = state.maxDisc,
            rounds = probeRounds,
            noFace = state.noFace,
            moonFeather = state.moonFeather,
        )
        val owned = state.knowerNames
        val out = ArrayList<Int>(probeRounds)
        var acc = 0
        for ((idx, h) in hands.withIndex()) {
            val i = idx + 1
            val evalState = state.copy(lastPlay = (i % plays == 0))
            val d = state.maxDisc
            var bestScore = Int.MIN_VALUE
            for (c in RolloutCore.proposals(h, owned)) {
                val sc = HandEvaluator.evaluate(c, evalState, discards = d).score
                if (sc > bestScore) bestScore = sc
            }
            acc += bestScore
            if (i % plays == 0) {
                out.add(acc)
                acc = 0
            }
        }
        cache[key] = out
        return out
    }

    fun project(state: GameState, j: Int): GameState {
        if (j == 0 || state.knowers.none { it.name in GROWTH && !it.staticGrowth }) return state
        val ks = state.knowers.map { k ->
            val growth = GROWTH[k.name]
            if (growth != null && !k.staticGrowth) {
                val (field, step) = growth
                if (field == "mult") k.copy(mult = k.mult + step * j)
                else k.copy(red = k.red + step * j)
            } else {
                k
            }
        }
        return state.copy(knowers = ks)
    }

    open fun value(state: GameState): Double {
        var v = 0.0
        val count = minOf(horizon, weights.size)
        for (j in 0 until count) {
            if (rnd + j >= targets.size) break
            val scores = roundScores(project(state, j))
            val t = targets[rnd + j].toDouble()
            val capped = scores.sumOf { minOf(it / t, 1.0) } / scores.size
            v += weights[j] * capped
        }
        return v
    }

    fun recFor(item: ShopItem): Knower {
        val desc = item.desc
        val baseBlue = (if ("恐惧" in desc) 50 else 0) + (if (item.name == "好事之徒") 20 else 0)
        return Knower(
            id = IDS[item.name] ?: "named",
            name = item.name,
            paid = item.price,
            fated = MarketPolicy.saleStatus(desc) == false,
            blue = baseBlue,
            red = if ("狡猾" in desc) 10.0 else 0.0,
            mult = 1.0,
            joy = if ("愉悦" in desc || "怵悦" in desc) 1.5 else 1.0,
        )
    }

    fun candidates(shop: List<ShopItem?>): List<ShopCandidate> {
        val held = st.knowerNames
        val free = st.slots - st.knowers.size
        val out = ArrayList<ShopCandidate>()
        for ((slot, item) in shop.withIndex()) {
            if (item == null) continue
            val name = item.name
            val lager = MarketPolicy.LAGER[name]
            if (lager != null) {
                val cur = st.levelOf(lager.handType)
                val nextLevels = st.levels + (lager.handType to HandLevel(cur.blue + lager.blue, cur.red + lager.red))
                out.add(ShopCandidate(false, slot, null, st.copy(levels = nextLevels), item.price, 0))
            } else if (name in MODELED && name !in held) {
                if (st.noFace && name in NO_FACE_KNOWERS) continue
                val rec = recFor(item)
                if (free > 0) {
                    out.add(ShopCandidate(false, slot, null, st.copy(knowers = st.knowers + rec), item.price, 1))
                } else {
                    for ((i, k) in st.knowers.withIndex()) {
                        val credit = refund(k) ?: continue
                        val after = st.knowers.filterIndexed { j, _ -> j != i } + rec
                        out.add(ShopCandidate(true, slot, i, st.copy(knowers = after), item.price - credit, 0))
                    }
                }
            }
        }
        return out.filter { cand ->
            val names = cand.newState.knowerNames
            if ("辐射" in names && names.any { it in UNUSED_SYNERGY_KNOWERS }) return@filter false
            if ("群像" in names && names.none { it in FACE_SYNERGY_KNOWERS }) return@filter false
            true
        }
    }

    fun scoreAction(
        base: Double,
        slot: Int,
        newState: GameState,
        cost: Int,
        usesSlot: Int,
        shop: List<ShopItem?>,
    ): Pair<Double, Double> {
        val left = targets.size - rnd
        var gain = value(newState) - base
        val name = shop[slot]!!.name
        if (name == "白银生长" && left > 2) {
            gain += 4 * maxOf(0, left - 1) * lam
        }
        val last = left == 1
        val effLam = if (last) 0.0 else lam * minOf(left, 8) / 8.0
        val lostInterest = minOf(5, money / 5) - minOf(5, maxOf(0, money - cost) / 5)
        var pen = if (last) 0.0 else mu * lostInterest
        val free = st.slots - st.knowers.size
        if (usesSlot != 0 && !last) {
            pen += sigma / maxOf(free, 1)
        }
        val priority = if (name in CORE && !last) 1e6 else 0.0
        return (gain - effLam * cost - pen + priority) to gain
    }

    open fun choose(shop: List<ShopItem?>, rerolls: Int): ShopDecision {
        val base = value(st)
        var bestScore = Double.NEGATIVE_INFINITY
        var bestDecision: ShopDecision? = null
        for (cand in candidates(shop)) {
            if (cand.cost > money) continue
            val (score, _) = scoreAction(base, cand.slot, cand.newState, cand.cost, cand.usesSlot, shop)
            if (score > 0 && score > bestScore) {
                bestScore = score
                bestDecision = if (cand.isSwap) {
                    ShopDecision.Swap(cand.slot, cand.sellIndex!!)
                } else {
                    ShopDecision.Buy(cand.slot)
                }
            }
        }
        if (bestDecision != null) return bestDecision
        val left = targets.size - rnd
        val room = st.slots > st.knowers.size || st.knowers.any { refund(it) != null }
        val effReserve = if (left == 1) 0 else reserve
        val canRefresh = left == 1 || rerolls < rmax
        if (left > 0 && room && canRefresh && money - (4 + rerolls) >= effReserve) {
            return ShopDecision.Reroll
        }
        return ShopDecision.Leave
    }

    companion object {
        val TARGETS = intArrayOf(
            150, 225, 300, 1500, 2250, 3000, 4000, 6000, 8000, 10000, 15000, 20000, 25000, 37500,
        )
        val CORE: Set<String> = setOf("双射之冠", "饱和集")
        val EXTRA: Set<String> = "公信之冠 孤行之冠 稳定结构 好事之徒 众者之冠 奇巧之冠 群像".split(" ").toSet()
        val MODELED: Set<String> = (
            "储君之冠 偶合之冠 首秀 上流阶层 加冕 金月之冠 霜雪之冠 血蔷之冠 长风之冠 奇数至上 偶数至上 安可 穷途之冠 " +
                "节俭 同谋 双子之冠 双射之冠 孪生之冠 默契之冠 二进之冠 同乐之冠 镜中之冠 血亲之冠 亲与爱 顺与从 流淌之冠 " +
                "承继之冠 最后一战 饱和集 弃子之冠 互斥集 辐射 同盟 跳跃 苦修 特权 白银生长"
            ).split(" ").toSet() + EXTRA
        val IDS: Map<String, String> = mapOf(
            "穷途之冠" to "qiongtu",
            "同盟" to "alliance",
            "辐射" to "radiate",
            "苦修" to "kuxiu",
        )
        val GROWTH: Map<String, Pair<String, Double>> = mapOf(
            "双射之冠" to ("red" to 8.0 * 1.5),
            "饱和集" to ("red" to 4.0 * 1.0),
            "苦修" to ("mult" to 0.3 * 0.5),
            // Project one two-kicker trigger per future round; never mutate live counters.
            "孤行之冠" to ("red" to 8.0),
            "稳定结构" to ("red" to 10.0),
        )
        private val NO_FACE_KNOWERS = setOf("加冕", "上流阶层", "首秀", "安可")
        private val UNUSED_SYNERGY_KNOWERS = setOf("二进之冠", "孤行之冠", "稳定结构")
        private val FACE_SYNERGY_KNOWERS = setOf("上流阶层", "首秀", "安可")

        private data class ProbeKey(
            val handSize: Int,
            val plays: Int,
            val discards: Int,
            val rounds: Int,
            val noFace: Boolean,
            val moonFeather: Boolean,
        )

        private val probeCache = LinkedHashMap<ProbeKey, List<List<Card>>>(32, 0.75f, true)

        @Synchronized
        fun probeHands(
            handSize: Int,
            plays: Int,
            discards: Int,
            rounds: Int,
            noFace: Boolean = false,
            moonFeather: Boolean = false,
        ): List<List<Card>> {
            val key = ProbeKey(handSize, plays, discards, rounds, noFace, moonFeather)
            probeCache[key]?.let { return it }
            val deck = RolloutCore.unseen(emptyList(), GameState(noFace = noFace, moonFeather = moonFeather))
            val rng = PythonRandom("value-policy-probes-v1")
            val size = minOf(deck.size, handSize + minOf(2, discards))
            val out = List(rounds * plays) {
                rng.sample(deck, size).sortedWith(RolloutCore.CARD_ORDER)
            }
            if (probeCache.size >= 32) {
                val eldest = probeCache.keys.iterator().next()
                probeCache.remove(eldest)
            }
            probeCache[key] = out
            return out
        }

        fun refund(k: Knower): Int? {
            if (k.fated != false || k.name in CORE || k.name !in MODELED) return null
            val paid = k.paid ?: return null
            if (paid !in 1..18) return null
            return paid / 2
        }
    }
}
