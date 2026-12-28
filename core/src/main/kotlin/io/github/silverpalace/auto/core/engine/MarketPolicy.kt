package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.Knower
import io.github.silverpalace.auto.core.model.LayoutProfile
import io.github.silverpalace.auto.core.model.OcrLine
import kotlin.math.abs

data class LagerSpec(val handType: HandType, val blue: Int, val red: Int)

data class MarketOffer(
    val weight: Int,
    val name: String,
    val x: Int,
    val y: Int,
    val knower: Knower?,
)

/**
 * Exact port of upstream `market.py`.
 * Shop coordinates come exclusively from the passed [LayoutProfile] (never hardcoded inside policy).
 */
object MarketPolicy {
    val WEIGHTS: Map<String, Int> = mapOf(
        "二进之冠" to 13, "双射之冠" to 16, "同盟" to 12, "苦修" to 13, "节俭" to 14, "加冕" to 13,
        "饱和集" to 10, "穷途之冠" to 12,
        "公信之冠" to 15, "孤行之冠" to 15, "稳定结构" to 13, "好事之徒" to 13, "镜中之冠" to 10,
        "同乐之冠" to 10, "众者之冠" to 9, "流淌之冠" to 9, "奇巧之冠" to 8, "白银生长" to 10, "群像" to 6,
        "辐射" to 9, "同谋" to 10, "上流阶层" to 9, "孪生之冠" to 11,
        "双子之冠" to 8, "最后一战" to 10, "安可" to 7, "亲与爱" to 9, "顺与从" to 8, "跳跃" to 7,
        "偶数至上" to 6, "奇数至上" to 6, "储君之冠" to 8, "特权" to 9, "首秀" to 7, "默契之冠" to 8,
        "血亲之冠" to 7, "偶合之冠" to 7, "金月之冠" to 7, "霜雪之冠" to 7, "长风之冠" to 7, "血蔷之冠" to 7,
    )

    val KURATI_WEIGHTS: Map<String, Int> = WEIGHTS + mapOf(
        "公信之冠" to 0, "孤行之冠" to 0, "稳定结构" to 0, "好事之徒" to 0,
        "镜中之冠" to 0, "同乐之冠" to 0, "众者之冠" to 0, "流淌之冠" to 0,
        "奇巧之冠" to 0, "白银生长" to 0, "群像" to 0,
        "同盟" to 0, "霜雪之冠" to 0, "血蔷之冠" to 0, "饱和集" to 19, "亲与爱" to 19,
        "血亲之冠" to 13, "金月之冠" to 12, "长风之冠" to 12, "首秀" to 11, "偶合之冠" to 11,
        "特权" to 14, "储君之冠" to 12, "最后一战" to 15, "苦修" to 17, "节俭" to 10,
        "双子之冠" to 5, "默契之冠" to 4, "顺与从" to 3, "二进之冠" to 8, "双射之冠" to 11,
        "穷途之冠" to 13, "加冕" to 14, "同谋" to 11, "孪生之冠" to 12,
    )

    val LAGER: Map<String, LagerSpec> = mapOf(
        "孤独拉格" to LagerSpec(HandType.HIGH_CARD, 10, 2),
        "完美拉格" to LagerSpec(HandType.ROYAL_FLUSH, 40, 5),
        "四彩拉格" to LagerSpec(HandType.FOUR_OF_A_KIND, 40, 4),
        "琥珀拉格" to LagerSpec(HandType.PAIR, 15, 2),
        "双料拉格" to LagerSpec(HandType.TWO_PAIR, 20, 2),
        "同心拉格" to LagerSpec(HandType.FLUSH, 15, 3),
        "五月拉格" to LagerSpec(HandType.STRAIGHT, 30, 3),
        "三花拉格" to LagerSpec(HandType.THREE_OF_A_KIND, 20, 2),
        "烟熏拉格" to LagerSpec(HandType.FULL_HOUSE, 25, 3),
    )

    val KNOWER_IDS: Map<String, String> = mapOf(
        "穷途之冠" to "qiongtu",
        "同盟" to "alliance",
        "辐射" to "radiate",
        "苦修" to "kuxiu",
    )

    const val REROLL_MIN = 23
    const val REROLL_TURNS = 3

    private val NON_HANZI = Regex("[^一-鿿]")
    private val NO_SALE_REGEX = Regex("宿命|(?:无|不|禁).{0,3}(?:卖出|出售)|(?:卖出|出售)或")
    private val FEAR_REGEX = Regex("恐惧[：:]")
    private val CUNNING_REGEX = Regex("狡猾[：:]")
    private val JOY_REGEX = Regex("[愉怵]悦[：:]")
    private val ROUND_PROGRESS = Regex("([0-9]+)/([0-9]+)")
    private val NO_FACE_KNOWERS = setOf("加冕", "上流阶层", "首秀", "安可")
    private val UNUSED_KNOWERS = setOf("二进之冠", "孤行之冠", "稳定结构")
    private val FACE_SYNERGY_KNOWERS = setOf("上流阶层", "首秀", "安可")
    private val NO_FACE_BOOST_KNOWERS = setOf("偶合之冠", "偶数至上", "奇数至上", "奇巧之冠")
    private val MULT_KNOWERS = setOf("苦修", "加冕", "亲与爱", "顺与从", "最后一战", "好事之徒")
    private val DOUBLE_BIJ_PENALTY = setOf(
        "特权", "跳跃", "首秀", "同盟", "金月之冠", "长风之冠", "血蔷之冠", "霜雪之冠", "偶合之冠",
    )
    private val DEFAULT_MAIN_HANDS = setOf(HandType.PAIR, HandType.TWO_PAIR)

    fun shouldReroll(
        st: GameState,
        money: Int,
        turn: Int,
        countKnown: Boolean = true,
        refreshed: Boolean = false,
    ): Boolean {
        if (turn >= REROLL_TURNS) return false
        if (money >= REROLL_MIN) return true
        val slots = st.slots
        val match = ROUND_PROGRESS.matchEntire(st.curRound.orEmpty())
        if (match != null && countKnown && !refreshed && turn == 0 && money >= 14 &&
            slots > st.knowers.size && st.knowers.size < 3
        ) {
            val rnd = match.groupValues[1].toInt()
            val total = match.groupValues[2].toInt()
            if (rnd in 3 until total) return true
        }
        if (!st.offlineEval || refreshed || !countKnown || money < 15) return false
        if (match == null || slots <= 0 || slots - st.knowers.size < 3) return false
        val rnd = match.groupValues[1].toInt()
        val total = match.groupValues[2].toInt()
        return rnd in 1 until total && total - rnd <= 3
    }

    /** Apply refresh growth once, only after the shop charge is verified. */
    fun recordRefresh(st: GameState): GameState {
        val grown = st.knowers.map { k ->
            if (k.name == "好事之徒") {
                k.copy(
                    blue = k.blue + 20,
                    mult = kotlin.math.round((k.mult + 0.1) * 100.0) / 100.0,
                )
            } else {
                k
            }
        }
        return if (grown == st.knowers) st else st.copy(knowers = grown)
    }

    fun saleStatus(desc: String?, fated: Boolean? = null, sellable: Boolean? = null): Boolean? {
        val compact = desc.orEmpty().replace(Regex("\\s+"), "")
        if (fated == true || NO_SALE_REGEX.containsMatchIn(compact)) return false
        return sellable
    }

    fun affordable(weight: Int, cost: Int, money: Int, isKnower: Boolean, countKnown: Boolean = true): Boolean {
        if (cost > money || cost !in 1..18) return false
        if (money - cost < 5 && weight < 10) return false
        return !(isKnower && !countKnown)
    }

    fun offers(
        st: GameState,
        lines: List<OcrLine>,
        layout: LayoutProfile,
        weights: Map<String, Int>? = null,
    ): List<MarketOffer> {
        val slotLayout = layout.requireValue(layout.shopSlots, "shopSlots")
        val focused = weights == null && st.moonFeather && st.focusShop
        val activeWeights = weights ?: if (focused) KURATI_WEIGHTS else WEIGHTS
        val held = st.knowerNames
        val freeSlots = st.slots - held.size
        val rnd = (st.curRound ?: "1/1").split("/")[0].toIntOrNull() ?: 1
        val rows = ArrayList<MarketOffer>()

        for (btn in slotLayout.buyButtons) {
            val x = btn.x
            val y = btn.y
            val titles = lines.filter {
                abs(it.cx - (x + slotLayout.titleOffsetX)) <= slotLayout.titleTolX &&
                    abs(it.cy - (y + slotLayout.titleOffsetY)) <= slotLayout.titleTolY
            }.map { NON_HANZI.replace(it.text, "") }
            if (titles.size != 1) continue
            val name = titles[0]
            val desc = lines.filter {
                it.cx > x + slotLayout.descRectOffset.left &&
                    it.cx < x + slotLayout.descRectOffset.right &&
                    it.cy > y + slotLayout.descRectOffset.top &&
                    it.cy < y + slotLayout.descRectOffset.bottom
            }.joinToString("") { it.text.replace(" ", "") }

            var w: Int
            var rec: Knower?
            val lager = LAGER[name]
            if (lager != null) {
                val hand = lager.handType
                if ("提升" !in desc || hand.zhName !in desc) continue
                val uses = st.played[hand] ?: 0
                w = if (hand == HandType.HIGH_CARD || hand == HandType.PAIR || hand == HandType.TWO_PAIR) 8 else 6
                w += minOf(5, 2 * uses)
                if (hand == HandType.HIGH_CARD && held.any { it == "加冕" || it == "上流阶层" || it == "首秀" }) w += 2
                if (hand == HandType.PAIR && "二进之冠" in held) w += 4
                if ((hand == HandType.PAIR || hand == HandType.TWO_PAIR) &&
                    held.any { it == "双射之冠" || it == "孪生之冠" || it == "双子之冠" || it == "默契之冠" }
                ) w += 4
                if (hand == HandType.FLUSH && held.any { it == "同盟" || it == "亲与爱" || it == "血亲之冠" }) w += 6
                if (hand == HandType.STRAIGHT && held.any { it == "跳跃" || it == "顺与从" }) w += 5
                if (held.size < 3) w -= 2
                rec = null
                if (focused) {
                    if (hand == HandType.FLUSH) {
                        w = 20
                    } else if (uses < 2) {
                        continue
                    }
                }
            } else if (name in activeWeights && name !in held && freeSlots > 0 &&
                !(st.noFace && name in NO_FACE_KNOWERS)
            ) {
                if (name in UNUSED_KNOWERS && "辐射" in held) continue
                if (name == "辐射" && held.any { it in UNUSED_KNOWERS }) continue
                if (name == "群像" && held.none { it in FACE_SYNERGY_KNOWERS }) continue
                w = activeWeights.getValue(name)
                if (focused && w == 0) continue
                var blueBonus = if (name == "好事之徒") 20 else 0
                var redBonus = 0.0
                var joyMult = 1.0
                if (FEAR_REGEX.containsMatchIn(desc)) {
                    blueBonus += 50
                    w += 5
                }
                if (CUNNING_REGEX.containsMatchIn(desc)) {
                    redBonus = 10.0
                    w += 3
                }
                if (JOY_REGEX.containsMatchIn(desc)) {
                    joyMult = 1.5
                    w += 6
                }
                rec = Knower(
                    id = KNOWER_IDS[name] ?: "named",
                    name = name,
                    blue = blueBonus,
                    red = redBonus,
                    joy = joyMult,
                )
                if ("加冕" in held && name == "安可") w += 9
                if (name == "苦修" && rnd > 8) w -= 6
                if (name == "好事之徒" && rnd > 9) w -= 5
                if (name == "白银生长" && rnd > 6) w -= 5
                if (name == "群像") w += 8
                if (name == "奇巧之冠" && "奇数至上" in held) w += 4
                if (st.noFace && name in NO_FACE_BOOST_KNOWERS) w += 3
                if (name == "同乐之冠" && "同盟" in held) w += 3
                if (name == "流淌之冠" && "跳跃" in held) w += 3
                if (name == "安可" && "上流阶层" in held) w += 5
                if (name == "亲与爱" && "同盟" in held) w += 5
                if (name in DOUBLE_BIJ_PENALTY && "双射之冠" in held) w -= 3
                if (name == "最后一战" && rnd >= 7 && held.none { it in MULT_KNOWERS }) w += 2
                if (freeSlots <= 2 && w < 11) w -= 4
                if ("宿命" in desc && w < 10) w -= 3
                if (focused && w < 11) continue
            } else {
                continue
            }
            if (w >= 8) {
                rows.add(MarketOffer(w, name, x, y, rec))
            }
        }
        rows.sortByDescending { it.weight }
        return rows
    }

    fun selectLagers(st: GameState, rows: List<MarketOffer>): List<MarketOffer> {
        val top = st.played.entries.sortedByDescending { it.value }.take(2)
        val main = top.filter { it.value >= 2 }.mapTo(HashSet()) { it.key }
        if (main.size < 2) main.addAll(DEFAULT_MAIN_HANDS)
        return rows.filter { row ->
            val lager = LAGER[row.name]
            lager == null || lager.handType in main
        }
    }
}
