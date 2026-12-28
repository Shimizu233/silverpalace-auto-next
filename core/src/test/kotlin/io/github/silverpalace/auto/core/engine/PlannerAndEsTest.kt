package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandLevel
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.Knower
import io.github.silverpalace.auto.core.model.MoveKind
import io.github.silverpalace.auto.core.model.ShopDecision
import io.github.silverpalace.auto.core.model.ShopItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlannerAndEsTest {
    private fun stubValueShop(
        st: GameState,
        money: Int,
        rnd: Int,
        values: List<Double>,
    ): ValueShop {
        var idx = 0
        return object : ValueShop(st, money, rnd, ValueShop.TARGETS) {
            override fun value(state: GameState): Double = values[idx++]
        }
    }

    @Test
    fun probeHandsMatchCpythonGoldenVectors() {
        val probes = ValueShop.probeHands(8, 3, 3, 16, noFace = false, moonFeather = false)
        assertEquals(48, probes.size)
        assertEquals(
            Card.parseHand("QF QR JR TM 9F 9M 8S 6F 4M 2M"),
            probes[0],
        )
        assertEquals(
            Card.parseHand("AF AR AS QF JM TR 8M 8S 7R 3F"),
            probes[1],
        )
    }

    @Test
    fun coinValueAndLagerFilter() {
        assertTrue(RolloutPlanner.coinValue(24, 5) > RolloutPlanner.coinValue(23, 5))
        assertEquals(0.0, RolloutPlanner.coinValue(25, 5))
        assertEquals(0.0, RolloutPlanner.coinValue(4, 0))

        val rows = listOf("双射之冠", "琥珀拉格", "同心拉格", "三花拉格")
            .map { MarketOffer(1, it, 0, 0, null) }
        assertEquals(rows.take(2), MarketPolicy.selectLagers(GameState(), rows))
        val playedSt = GameState(played = mapOf(HandType.FLUSH to 4, HandType.THREE_OF_A_KIND to 2, HandType.PAIR to 1))
        assertEquals(listOf(rows[0], rows[2], rows[3]), MarketPolicy.selectLagers(playedSt, rows))
    }

    @Test
    fun plannerAndEsMatchCpythonParity() {
        val cards = Card.parseHand("AM KR KF TS 7R 6M 3R 3S")
        val st = GameState(plays = 3, disc = 3, curRound = "4/14", money = 9)
        val before = st.copy()
        val action = RolloutPlanner.choose(cards, st, 1500)
        assertEquals(action, RolloutPlanner.choose(cards, st, 1500))
        assertEquals(before, st)
        assertEquals(MoveKind.DISCARD, action.kind)
        assertEquals(listOf(8, 7, 6, 5, 4), action.positions)
        assertEquals(132, action.eval.score)
        assertEquals(MoveKind.PLAY, RolloutPlanner.choose(cards, st.copy(plays = 1, disc = 0), 1500).kind)

        val esAction = EsPlayEngine.choose(cards, st, 1500)
        assertEquals(MoveKind.DISCARD, esAction.kind)
        assertEquals(listOf(8, 7, 6, 5, 4), esAction.positions)
        assertEquals(132, esAction.eval.score)
    }

    @Test
    fun afuSixKeepKingMatchesUpstream() {
        val cards = Card.parseHand("KF QR QS JF TR TF 7R 3R")
        val st = GameState(
            plays = 3,
            disc = 2,
            money = 9,
            curRound = "6/14",
            seen = Card.parseHand("5R 6R 6F 8R 9S"),
            knowers = listOf("安可", "金月之冠", "双子之冠").map { Knower(name = it) },
            levels = mapOf(
                HandType.STRAIGHT to HandLevel(100, 10),
                HandType.FULL_HOUSE to HandLevel(85, 9),
            ),
        )
        val move = EsPlayEngine.choose(cards, st, 3000)
        assertEquals(MoveKind.PLAY, move.kind)
        assertEquals(listOf(2, 3, 5, 6, 8), move.positions)
        assertEquals(1000, move.eval.score)
        assertEquals(Card.parseHand("QR QS TR TF"), move.eval.scoringCards)
    }

    @Test
    fun refundLockedInstancesAndUnknownCards() {
        val k = Knower(name = "镜中之冠", paid = 5, fated = false)
        assertEquals(2, ValueShop.refund(k))
        assertNull(ValueShop.refund(k.copy(fated = true)))
        assertNull(ValueShop.refund(k.copy(fated = null)))
        assertNull(ValueShop.refund(k.copy(name = "双射之冠")))
        assertNull(ValueShop.refund(k.copy(name = "饱和集")))
        assertNull(ValueShop.refund(Knower(name = "安可", paid = null, fated = false)))
        assertNull(ValueShop.refund(Knower(name = "未知知情者", paid = 5, fated = false)))
        assertNull(ValueShop.refund(Knower(name = "安可", paid = 99, fated = false)))
    }

    @Test
    fun lastShopCoreCompetesOnImmediateValue() {
        val st = GameState(
            knowers = listOf(Knower(name = "同谋", paid = 5, fated = false)),
            slots = 1,
            maxDisc = 3,
            maxPlays = 3,
        )
        for (core in listOf("双射之冠", "饱和集")) {
            for (rerolls in listOf(0, 2, 3)) {
                val shop = listOf(ShopItem(core, 5), ShopItem("加冕", 5))
                for ((gain, expectedLeave) in listOf(-0.2 to true, 0.0 to true, 0.1 to false)) {
                    val policy = stubValueShop(st, 3, 13, listOf(0.6, 0.6 + gain))
                    val got = policy.choose(shop.take(1), rerolls)
                    if (expectedLeave) assertEquals(ShopDecision.Leave, got)
                    else assertTrue(got is ShopDecision.Swap && got.slot == 0 && got.sellIndex == 0)
                }
                val finalPolicy = stubValueShop(st, 3, 13, listOf(0.6, 0.7, 0.8))
                assertEquals(ShopDecision.Swap(1, 0), finalPolicy.choose(shop, rerolls))
                val earlyPolicy = stubValueShop(st, 3, 12, listOf(0.6, 0.4, 0.8))
                assertEquals(ShopDecision.Swap(0, 0), earlyPolicy.choose(shop, rerolls))
            }
        }
    }

    @Test
    fun extraRefreshOnlyAtFinalShop() {
        val st = GameState(slots = 1, maxDisc = 3, maxPlays = 3)
        val cases = listOf(
            Triple(12, 100, 2) to ShopDecision.Leave,
            Triple(12, 30, 1) to ShopDecision.Reroll,
            Triple(12, 29, 1) to ShopDecision.Leave,
            Triple(13, 6, 2) to ShopDecision.Reroll,
            Triple(13, 5, 2) to ShopDecision.Leave,
            Triple(13, 9, 5) to ShopDecision.Reroll,
            Triple(14, 100, 0) to ShopDecision.Leave,
        )
        for ((input, expected) in cases) {
            val (rnd, money, rerolls) = input
            val policy = object : ValueShop(st, money, rnd, ValueShop.TARGETS) {
                override fun value(state: GameState): Double = 0.0
            }
            assertEquals(expected, policy.choose(emptyList(), rerolls), "rnd=$rnd money=$money rerolls=$rerolls")
        }
    }

    @Test
    fun coreSwapRespectsFatedFlag() {
        val shop = listOf(ShopItem("双射之冠", 5))
        val st = GameState(
            knowers = listOf(Knower(name = "镜中之冠", paid = 5, fated = false)),
            slots = 1,
            maxDisc = 3,
            maxPlays = 3,
        )
        assertEquals(ShopDecision.Swap(0, 0), ValueShop(st, 3, 3, ValueShop.TARGETS).choose(shop, 0))
        val fatedSt = st.copy(knowers = listOf(st.knowers[0].copy(fated = true)))
        assertEquals(ShopDecision.Leave, ValueShop(fatedSt, 9, 3, ValueShop.TARGETS).choose(shop, 0))
    }

    @Test
    fun expandedShopExtraKnowersGrowthAndSwapGuards() {
        assertEquals(7, ValueShop.EXTRA.size)
        assertTrue(ValueShop.EXTRA.all { it in ValueShop.MODELED })

        fun policy(names: List<String>, slots: Int = 5): ValueShop {
            val ks = names.map { Knower(id = "named", name = it, paid = 5, fated = false) }
            return ValueShop(GameState(knowers = ks, slots = slots, levels = emptyMap()), 10, 3, ValueShop.TARGETS)
        }

        fun actions(names: List<String>, item: String, slots: Int = 5) =
            policy(names, slots).candidates(listOf(ShopItem(item, 6)))

        val p = policy(listOf("孤行之冠", "稳定结构"))
        assertEquals(listOf(16.0, 20.0), p.project(p.st, 2).knowers.map { it.red })
        assertEquals(0.0, p.st.knowers[0].red)

        assertTrue(actions(emptyList(), "群像").isEmpty())
        assertTrue(actions(listOf("首秀"), "群像").isNotEmpty())
        assertTrue(actions(listOf("首秀"), "群像", slots = 1).isEmpty())

        for (n in listOf("孤行之冠", "稳定结构", "二进之冠")) {
            assertTrue(actions(listOf(n), "辐射").isEmpty())
            assertTrue(actions(listOf("辐射"), n).isEmpty())
            assertTrue(actions(listOf(n), "辐射", slots = 1).isNotEmpty())
        }
        for (k in p.st.knowers) {
            assertEquals(2, ValueShop.refund(k))
            assertNull(ValueShop.refund(k.copy(fated = true)))
        }

        val mischief = ValueShop(GameState(), 30, 3, ValueShop.TARGETS).recFor(ShopItem("好事之徒", 5, "恐惧"))
        assertEquals(70, mischief.blue)
        assertEquals(1.0, mischief.mult)
        val refreshed = MarketPolicy.recordRefresh(GameState(knowers = listOf(mischief)))
        assertEquals(90, refreshed.knowers[0].blue)
        assertEquals(1.1, refreshed.knowers[0].mult)
    }
}
