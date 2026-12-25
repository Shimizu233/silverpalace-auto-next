package io.github.silverpalace.auto.core.engine

import io.github.silverpalace.auto.core.model.Card
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.HandLevel
import io.github.silverpalace.auto.core.model.HandType
import io.github.silverpalace.auto.core.model.Knower
import io.github.silverpalace.auto.core.model.LayoutProfile
import io.github.silverpalace.auto.core.model.MoveKind
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Suit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HandEvaluatorAndStrategyTest {
    private val pcLayout = LayoutProfile.PC_1080P_REFERENCE

    @Test
    fun scorePyRecordedHands() {
        val lv = mapOf(HandType.TWO_PAIR to (60 to 4))
        val cases = listOf(
            Triple("AM KM QM JM 9M", emptyList<String>(), 600),
            Triple("AR KR QR JR 10R", emptyList(), 1510),
            Triple("AM AR KM KR", listOf("pair", "moon"), 4050),
            Triple("AM AR KM KR", listOf("moon", "pair"), 4860),
            Triple("10M 3M JR KS 8S", listOf("moon", "pair"), 330),
            Triple("JF 10F 9F 8R 7M", listOf("moon", "pair"), 2142),
        )
        for ((hand, order, expected) in cases) {
            val res = HandEvaluator.evaluateCrowns(Card.parseHand(hand), order, lv)
            assertEquals(expected, res.score, "$hand $order -> $res")
        }
        val best = Card.parseHand("AM KM QM JM 10M 9M 8M 7M")
        val solved = HandEvaluator.solve(
            best,
            GameState(levels = mapOf(HandType.TWO_PAIR to HandLevel(60, 4))),
        )
        assertEquals(1510, solved[0].score)
    }

    @Test
    fun roseViiiAllianceFlushPair() {
        val st = GameState(
            offlineEval = true,
            levels = mapOf(HandType.FLUSH to HandLevel(125, 21)),
            knowers = listOf(
                Knower(id = "named", name = "节俭", joy = 1.5),
                Knower(id = "alliance", name = "同盟"),
                Knower(id = "named", name = "饱和集", red = 32.0),
                Knower(id = "named", name = "孪生之冠"),
                Knower(id = "named", name = "二进之冠"),
            ),
        )
        val cases = listOf(
            Triple(32.0, "QF TF 7S 3S 2F", 15660),
            Triple(36.0, "AS AF KS 6F 4F", 20878),
            Triple(40.0, "AM 8M 8R 5M 2R", 21442),
        )
        for ((red, hand, expected) in cases) {
            val ks = st.knowers.toMutableList()
            ks[2] = ks[2].copy(red = red)
            val result = HandEvaluator.evaluate(Card.parseHand(hand), st.copy(knowers = ks), discards = 3)
            assertEquals(HandType.FLUSH, result.handType)
            assertEquals(expected, result.score)
        }
    }

    @Test
    fun afuIiiFractionalScore() {
        val offline = GameState(
            offlineEval = true,
            levels = mapOf(HandType.FLUSH to HandLevel(80, 12)),
            knowers = listOf(
                Knower(id = "named", name = "血蔷之冠", joy = 1.5),
                Knower(id = "named", name = "孪生之冠"),
                Knower(id = "named", name = "饱和集", red = 20.0),
            ),
        )
        val cards = Card.parseHand("JR 6R 5R 4R 2R")
        val offRes = HandEvaluator.evaluate(cards, offline, discards = 0)
        assertEquals(6901.5, offRes.blue * offRes.red)
        assertEquals(18988 - 12087, offRes.score)
        val liveRes = HandEvaluator.evaluate(cards, offline.copy(offlineEval = false), discards = 0)
        assertEquals(6902, liveRes.score)
    }

    @Test
    fun lateShopWithThreeEmptySlots() {
        val st = GameState(
            offlineEval = true,
            curRound = "11/14",
            slots = 6,
            knowers = listOf(Knower(name = "a"), Knower(name = "b"), Knower(name = "c")),
        )
        assertTrue(MarketPolicy.shouldReroll(st, 16, 2))
        assertFalse(MarketPolicy.shouldReroll(st, 16, 2, refreshed = true))
        assertFalse(MarketPolicy.shouldReroll(st, 16, 2, countKnown = false))
        assertFalse(MarketPolicy.shouldReroll(st, 14, 2))
        assertFalse(MarketPolicy.shouldReroll(st, 16, 3))
        assertFalse(MarketPolicy.shouldReroll(st.copy(slots = 5), 16, 2))
        assertFalse(MarketPolicy.shouldReroll(st.copy(curRound = "10/14"), 16, 2))
        assertTrue(MarketPolicy.shouldReroll(st.copy(curRound = "1/14"), 23, 0))
    }

    @Test
    fun takeGuaranteedWin() {
        val st = GameState(
            knowers = listOf(Knower(id = "double", name = "双射之冠", red = 16.0)),
            plays = 2,
            disc = 0,
        )
        val move = ClassicStrategy.plan(Card.parseHand("AS 9M 8M AM JM 7M 3R 9R"), st, 2090)
        assertEquals(MoveKind.PLAY, move.kind)
        assertEquals(2090, move.eval.score)
    }

    @Test
    fun stageFour() {
        val st = GameState(curRound = "3/14", disc = 2, plays = 4)
        val offers = listOf(
            OcrLine("二进之冠", 1186, 309),
            OcrLine("溢流", 646, 531),
            OcrLine("升格", 1186, 531),
        )
        val rows = MarketPolicy.offers(st, offers, pcLayout)
        assertEquals(listOf("二进之冠"), rows.map { it.name })
        val cards = Card.parseHand("AR AF KM KR QM 6S 5R 5F")
        assertEquals(MoveKind.DISCARD, ClassicStrategy.plan(cards, st, 1100).kind)
        val withKnower = st.copy(knowers = listOf(rows[0].knower!!))
        assertEquals(884, ClassicStrategy.plan(cards, withKnower, 1100).eval.score)
    }

    @Test
    fun roundSevenModifierOrder() {
        val st = GameState(
            knowers = listOf(
                Knower(name = "上流阶层"),
                Knower(name = "加冕"),
                Knower(name = "饱和集", red = 4.0),
                Knower(name = "首秀", joy = 1.5),
            ),
        )
        assertEquals(900, HandEvaluator.evaluate(Card.parseHand("QS"), st).score)
    }

    @Test
    fun lagerAtFullCapacity() {
        val st = GameState(
            curRound = "7/14",
            slots = 1,
            played = mapOf(HandType.HIGH_CARD to 10),
        )
        val rows = MarketPolicy.offers(
            st,
            listOf(OcrLine("孤独拉格", 646, 309), OcrLine("提升散证等级", 646, 365)),
            pcLayout,
        )
        assertEquals("孤独拉格", rows[0].name)
        assertNull(rows[0].knower)
    }

    @Test
    fun lastDiscard() {
        val st = GameState(
            knowers = listOf(Knower(id = "double", name = "双射之冠", red = 16.0)),
            plays = 1,
            disc = 1,
        )
        val move = ClassicStrategy.plan(Card.parseHand("AS AM AR 9M 9R 7M 3R 2F"), st, 50000)
        assertEquals(MoveKind.DISCARD, move.kind)
        assertTrue(move.positions.size in 1..5)
        assertTrue(move.positions.all { it in 1..8 })
    }

    @Test
    fun twoPlayLastStandSavesFullHouse() {
        val cards = Card.parseHand("AS AM AR KS KF 8M 6R 3F")
        val st = GameState(offlineEval = true, knowers = listOf(Knower(name = "最后一战")), disc = 0, plays = 2)
        val snapshot = st.copy()
        val first = ClassicStrategy.plan(cards, st, 1100)
        assertEquals(MoveKind.PLAY, first.kind)
        assertTrue(first.positions.none { it in setOf(1, 2, 3, 4, 5) })
        assertEquals(snapshot, st)
        val firstSet = first.positions.toSet()
        val left = cards.filterIndexed { i, _ -> (i + 1) !in firstSet }
        val second = HandEvaluator.solve(left, st.copy(lastPlay = true, plays = 1), discards = 0)[0]
        assertTrue(first.eval.score + second.score >= 1100)
        assertEquals(2034, second.score)
    }

    @Test
    fun twoPlayNoReuseAndWinNow() {
        val st = GameState(
            knowers = listOf(Knower(name = "双射之冠"), Knower(name = "饱和集")),
            disc = 0,
            plays = 2,
        )
        val hand = Card.parseHand("AS AM KS KM 8F 7F 3S 2R")
        val choices = HandEvaluator.solve(hand, st, discards = 0)
        assertNull(ClassicStrategy.twoPlayFinish(choices, st, 999999, choices[0]))

        val lsSt = GameState(offlineEval = true, knowers = listOf(Knower(name = "最后一战")), disc = 0, plays = 2)
        val lsCards = Card.parseHand("AS AM AR KS KF 8M 6R 3F")
        val winNow = ClassicStrategy.plan(lsCards, lsSt, 678)
        assertEquals(MoveKind.PLAY, winNow.kind)
        assertEquals(678, winNow.eval.score)
    }

    @Test
    fun kuratiPoolFirstHandAndFlushPlans() {
        val st = GameState(moonFeather = true)
        val pool = RolloutCore.unseen(emptyList(), st)
        assertEquals(mapOf(Suit.MOON to 26, Suit.FEATHER to 26), pool.groupingBy { it.suit }.eachCount())
        assertEquals(setOf(2), pool.groupingBy { it }.eachCount().values.toSet())
        val left = RolloutCore.unseen(Card.parseHand("7M 7F"), st.copy(seen = Card.parseHand("7M")))
        assertEquals(49, left.size)
        assertEquals(0, left.count { it == Card.parse("7M") })
        assertEquals(1, left.count { it == Card.parse("7F") })
        assertEquals(52, RolloutCore.unseen(emptyList(), GameState()).toSet().size)

        val firstHand = Card.parseHand("KF QF 7M 7M 7F 6F 5M 2M")
        val firstMove = ClassicStrategy.plan(firstHand, GameState(moonFeather = true, plays = 4, disc = 4), 150)
        assertEquals(MoveKind.PLAY, firstMove.kind)
        assertEquals(listOf(3, 4, 5), firstMove.positions)
        assertEquals(183, firstMove.eval.score)
        assertEquals(1, RolloutCore.without(firstHand, Card.parseHand("7M")).count { it == Card.parse("7M") })
        assertEquals(0, RolloutCore.without(firstHand, Card.parseHand("7M 7M")).count { it == Card.parse("7M") })

        val openCards = Card.parseHand("AF KM KF TM 9F 8M 4F 3M")
        var openSt = GameState(
            levels = mapOf(HandType.THREE_OF_A_KIND to HandLevel(60, 5)),
            knowers = listOf(Knower(name = "孪生之冠")),
            plays = 4,
            disc = 4,
        )
        assertEquals(MoveKind.PLAY, ClassicStrategy.plan(openCards, openSt, 225).kind)
        openSt = openSt.copy(moonFeather = true)
        assertEquals(MoveKind.PLAY, ClassicStrategy.plan(openCards, openSt, 225).kind)
        openSt = openSt.copy(preferFlush = true)
        for (planner in listOf(ClassicStrategy::plan, EsPlayEngine::choose)) {
            val move = planner(openCards, openSt, 225)
            assertEquals(MoveKind.DISCARD, move.kind)
            assertEquals(listOf(2, 4, 6, 8), move.positions)
            assertEquals(MoveKind.PLAY, planner(openCards, openSt, 200).kind)
        }
        assertEquals(MoveKind.PLAY, ClassicStrategy.plan(openCards, openSt.copy(disc = 0), 225).kind)
        val withGoldMoon = openSt.copy(knowers = openSt.knowers + Knower(name = "金月之冠"))
        assertEquals(listOf(1, 3, 5, 7), ClassicStrategy.plan(openCards, withGoldMoon, 1000).positions)

        val flushPairSt = GameState(
            moonFeather = true,
            levels = mapOf(HandType.FLUSH to HandLevel(65, 9)),
            knowers = listOf(Knower(name = "孪生之冠")),
            plays = 4,
            disc = 4,
        )
        val flushPairCards = Card.parseHand("QM JM JF 9M 8M 8M 8F 5F")
        val fpMove = ClassicStrategy.plan(flushPairCards, flushPairSt, 1650)
        assertEquals(MoveKind.PLAY, fpMove.kind)
        assertEquals(listOf(1, 2, 4, 5, 6), fpMove.positions)
        assertEquals(1440, fpMove.eval.score)
        assertEquals(990, HandEvaluator.evaluate(fpMove.eval.playedCards, flushPairSt.copy(moonFeather = false)).score)

        val improveCards = Card.parseHand("AM KM QM 8M 4M 7F 5F 2F")
        val improveSt = GameState(moonFeather = true, preferFlush = true, plays = 4, disc = 4)
        for (planner in listOf(ClassicStrategy::plan, EsPlayEngine::choose)) {
            val m = planner(improveCards, improveSt, 570)
            assertEquals(MoveKind.DISCARD, m.kind)
            assertEquals(listOf(6, 7, 8), m.positions)
            assertEquals(MoveKind.PLAY, planner(improveCards, improveSt, 558).kind)
        }
        val kuxiuSt = improveSt.copy(disc = 3, knowers = listOf(Knower(id = "kuxiu", name = "苦修")))
        assertEquals(MoveKind.PLAY, ClassicStrategy.plan(improveCards, kuxiuSt, 570).kind)

        val twoSuitHands = ValueShop.probeHands(8, 4, 4, 16, noFace = false, moonFeather = true)
        assertEquals(setOf(Suit.MOON, Suit.FEATHER), twoSuitHands.flatten().map { it.suit }.toSet())
        val fourSuitHands = ValueShop.probeHands(8, 4, 4, 16, noFace = false, moonFeather = false)
        assertEquals(Suit.entries.toSet(), fourSuitHands.flatten().map { it.suit }.toSet())

        val shopSlots = pcLayout.shopSlots!!
        val shopLines = listOf(
            OcrLine("同心拉格", shopSlots.buyButtons[0].x + shopSlots.titleOffsetX, shopSlots.buyButtons[0].y + shopSlots.titleOffsetY),
            OcrLine("提升同族等级", shopSlots.buyButtons[0].x - 100, shopSlots.buyButtons[0].y - 100),
            OcrLine("同盟", shopSlots.buyButtons[1].x + shopSlots.titleOffsetX, shopSlots.buyButtons[1].y + shopSlots.titleOffsetY),
        )
        val kuratiShop = GameState(moonFeather = true)
        assertEquals(listOf("同盟"), MarketPolicy.offers(kuratiShop, shopLines, pcLayout).map { it.name })
        assertEquals(
            listOf("同心拉格"),
            MarketPolicy.offers(kuratiShop.copy(focusShop = true), shopLines, pcLayout).map { it.name },
        )
    }
}
