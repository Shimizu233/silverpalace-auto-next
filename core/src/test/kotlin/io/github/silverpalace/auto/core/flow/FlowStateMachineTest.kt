package io.github.silverpalace.auto.core.flow

import io.github.silverpalace.auto.core.model.CharacterRules
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.Knower
import io.github.silverpalace.auto.core.model.LayoutNotCalibratedException
import io.github.silverpalace.auto.core.model.LayoutProfile
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Point
import io.github.silverpalace.auto.core.model.RecognizedCard
import io.github.silverpalace.auto.core.model.Rect
import io.github.silverpalace.auto.core.text.NameChecker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlowStateMachineTest {
    private val pcLayout = LayoutProfile.PC_1080P_REFERENCE
    private val refs = NameChecker().refs

    private class FakeClock : ClockAndSleep {
        var time = 0L
        override fun nowMs(): Long = time
        override fun sleepMs(ms: Long) {
            time += ms
        }
    }

    private class FakeStore(var state: GameState = GameState()) : StateStorePort {
        var rules: CharacterRules? = null
        override fun load(): GameState = state
        override fun save(state: GameState) {
            this.state = state
        }
        override fun saveCharacterRules(rules: CharacterRules) {
            this.rules = rules
        }
        override fun loadCharacterRules(): CharacterRules? = rules
    }

    private class FakeOcr(
        private val frames: ArrayDeque<List<OcrLine>> = ArrayDeque(),
        private val moneyValue: Int? = 14,
        private val sellPriceValue: Int? = null,
        private val shopPriceValue: Int? = 6,
        private val rereadCallback: (Rect, Int) -> List<OcrLine> = { _, _ -> emptyList() },
    ) : ScreenOcrPort {
        val rereadRegions = ArrayList<Rect>()
        override fun readFullScreen(): List<OcrLine> = frames.removeFirst()
        override fun readRegion(region: Rect, upscale: Int): List<OcrLine> {
            rereadRegions.add(region)
            return rereadCallback(region, upscale)
        }
        override fun readNumber(region: Rect, freshFrame: Boolean): Int? = null
        override fun readMoney(freshFrame: Boolean): Int? = moneyValue
        override fun readShopPrice(slotCenter: Point): Int? = shopPriceValue
        override fun readSellPrice(sellBtnCenter: Point): Int? = sellPriceValue
    }

    private val unusedHand = object : HandReaderPort {
        override fun readHand(waitStable: Boolean): List<RecognizedCard> = emptyList()
        override fun verifySelection(desired: List<Int>, before: List<RecognizedCard>): Set<Int>? = null
    }

    private val noStop = object : StopSignal {
        override fun isStopRequested(): Boolean = false
    }

    private class RecordingLogger : RunLogger {
        val lines = ArrayList<String>()
        override fun rawLog(scrubbedMessage: String) {
            lines.add(scrubbedMessage)
        }
    }

    private class RecordingInput : InputPort {
        val taps = ArrayList<Point>()
        override fun tap(x: Int, y: Int, holdMs: Long) {
            taps.add(Point(x, y))
        }
    }

    @Test
    fun characterRulesRecognizeKuratiAndNoFace() {
        for (label in listOf("库拉蒂", "开局时，牌组中有26张月亮牌|和26张羽毛牌")) {
            assertTrue(CampaignEngine.characterRules(label).moonFeather)
        }
        val noFace = CampaignEngine.characterRules("没有人物牌")
        assertTrue(noFace.noFace)
        assertFalse(noFace.moonFeather)
    }

    @Test
    fun duplicateWinPageDoesNotGrowKuxiuTwice() {
        val store = FakeStore(
            GameState(curRound = "10/12", disc = 4, knowers = listOf(Knower(name = "苦修"))),
        )
        val page = listOf(OcrLine("剩余出牌次数", 960, 250))
        val ocr = FakeOcr(ArrayDeque(listOf(page, page, listOf(OcrLine("结算", 699, 969)))))
        val pilot = PilotEngine(pcLayout, ocr, unusedHand, RecordingInput(), store, noStop, FakeClock(), RecordingLogger())
        pilot.runUntilMenu(store.state)
        assertEquals(1.3, store.state.knowers[0].mult)
    }

    @Test
    fun stopAtThreeClearedWithOneCharacterFlag() {
        val store = FakeStore()
        val input = RecordingInput()
        val ocr = FakeOcr(ArrayDeque(listOf(listOf(OcrLine("挑战", 1680, 950), OcrLine("已通关3/3", 1680, 800)))))
        val clock = FakeClock()
        val logger = RecordingLogger()
        val pilot = PilotEngine(pcLayout, ocr, unusedHand, input, store, noStop, clock, logger)
        val campaign = CampaignEngine(
            pcLayout,
            ocr,
            pilot,
            input,
            store,
            noStop,
            clock,
            logger,
            RunConfig(oneCharacter = true),
        )
        campaign.run()
        assertTrue(input.taps.isEmpty())
    }

    @Test
    fun saleButtonChecksNameLineAndDescription() {
        val pop = listOf(
            OcrLine("出售", 511, 493),
            OcrLine("加冕", 548, 536),
            OcrLine("计分时，K与Qx2可信度", 533, 590),
            OcrLine("流淌之冠", 640, 596),
        )
        val held = listOf("加冕", "流淌之冠")
        val pilot = PilotEngine(pcLayout, FakeOcr(), unusedHand, RecordingInput(), FakeStore(), noStop, FakeClock(), RecordingLogger())
        assertNull(pilot.saleButton(pop, 495, "流淌之冠", held))
        assertNull(pilot.saleButton(pop, 440, "加冕", held))
        assertNull(pilot.saleButton(pop + OcrLine("宿命", 510, 600), 495, "加冕", held))
        assertEquals(pop[0], pilot.saleButton(pop, 495, "加冕", held))

        val neighbourPop = listOf(
            OcrLine("出售", 511, 330),
            OcrLine("普通", 547, 396),
            OcrLine(refs.getValue("双射之冠"), 533, 424),
            OcrLine("双子之冠", 600, 300),
        )
        assertNull(pilot.saleButton(neighbourPop, 330, "双子之冠", listOf("双射之冠", "双子之冠", "饱和集")))
    }

    @Test
    fun wrongSlotThenCorrectPopupSellsVerifiedKnower() {
        val ks = listOf("苦修", "储君之冠", "加冕", "流淌之冠", "安可").map {
            Knower(name = it, paid = 8, fated = false)
        }
        val stateRef = PilotEngine.MutableStateRef(GameState(knowers = ks))
        val shop = listOf(OcrLine("知情者5/6", 340, 232), OcrLine("桌边服务", 300, 150), OcrLine("下一回合", 1203, 967))
        val descs = mapOf("加冕" to "计分时，K与Qx2可信度", "流淌之冠" to "打出的传闻包含连环类型+12可信度")
        fun popup(y: Int, name: String) = listOf(
            OcrLine("出售", 511, y),
            OcrLine("4", 442, y),
            OcrLine(name, 548, y + 43),
            OcrLine(descs.getValue(name), 533, y + 95),
        )
        val frames = ArrayDeque(listOf(shop, popup(469, "加冕"), shop, popup(406, "流淌之冠"), listOf(OcrLine("知情者4/6", 340, 232))))
        val input = RecordingInput()
        val pilot = PilotEngine(pcLayout, FakeOcr(frames, moneyValue = 14), unusedHand, input, FakeStore(stateRef.value), noStop, FakeClock(), RecordingLogger())
        assertTrue(pilot.sellKnower(stateRef, 3, 10, 8))
        assertEquals(listOf(Point(340, 469), Point(1700, 160), Point(340, 406), Point(511, 406)), input.taps)
        assertEquals(listOf("苦修", "储君之冠", "加冕", "安可"), stateRef.value.knowers.map { it.name })
    }

    @Test
    fun unreadableOrWrongSellPriceRefusesSale() {
        val shop = listOf(OcrLine("知情者1/6", 340, 232), OcrLine("桌边服务", 300, 150), OcrLine("下一回合", 1203, 967))
        for (badPrice in listOf(null, 2)) {
            val stateRef = PilotEngine.MutableStateRef(GameState(knowers = listOf(Knower(name = "安可", paid = 6, fated = false))))
            val pop = listOf(OcrLine("出售", 511, 280), OcrLine("安可", 547, 323), OcrLine("计分时，人物传闻将额外触发1次", 533, 375))
            val input = RecordingInput()
            val pilot = PilotEngine(pcLayout, FakeOcr(ArrayDeque(listOf(shop, pop, shop)), sellPriceValue = badPrice), unusedHand, input, FakeStore(stateRef.value), noStop, FakeClock(), RecordingLogger())
            assertFalse(pilot.sellKnower(stateRef, 0, 8, 6))
            assertEquals(listOf(Point(340, 280), Point(1700, 160)), input.taps)
        }
    }

    @Test
    fun shopRereadsPartialNamesAndPitchMatchesCalibration() {
        val slot0 = pcLayout.shopSlots!!.buyButtons[0]
        for ((title, reread, expectName, expectReread) in listOf(
            Quad("双", "双射之冠", "双射之冠", true),
            Quad("双射", "双射之冠", "双射之冠", true),
            Quad("双", "", null, true),
            Quad("双射之冠", "", "双射之冠", false),
        )) {
            val ocr = FakeOcr(shopPriceValue = 6, rereadCallback = { _, _ ->
                if (reread.isEmpty()) emptyList() else listOf(OcrLine(reread, slot0.x - 211, slot0.y - 167))
            })
            val pilot = PilotEngine(pcLayout, ocr, unusedHand, RecordingInput(), FakeStore(), noStop, FakeClock(), RecordingLogger())
            val lines = listOf(
                OcrLine(title, slot0.x - 211, slot0.y - 167),
                OcrLine(refs.getValue("双射之冠"), slot0.x - 120, slot0.y - 100),
            )
            val parsed = pilot.parseShopSlot(lines, slot0)
            assertEquals(expectReread, ocr.rereadRegions.isNotEmpty())
            assertEquals(expectName, parsed?.name)
        }
        val pilot = PilotEngine(pcLayout, FakeOcr(), unusedHand, RecordingInput(), FakeStore(), noStop, FakeClock(), RecordingLogger())
        assertEquals(listOf(63, 63, 55, 55), listOf(1, 5, 6, 7).map { pilot.knowerPitch(it) })
    }

    @Test
    fun unconfiguredLayoutFailsFastInsteadOfClickingZero() {
        val input = RecordingInput()
        val ocr = FakeOcr(ArrayDeque(listOf(listOf(OcrLine("开始竞秘", 500, 500)))))
        val store = FakeStore()
        val clock = FakeClock()
        val logger = RecordingLogger()
        val pilot = PilotEngine(LayoutProfile.UNCONFIGURED, ocr, unusedHand, input, store, noStop, clock, logger)
        val campaign = CampaignEngine(LayoutProfile.UNCONFIGURED, ocr, pilot, input, store, noStop, clock, logger)
        assertThrows(LayoutNotCalibratedException::class.java) { campaign.run() }
        assertTrue(input.taps.isEmpty())
    }

    @Test
    fun clearedEightOfEightAndOneOfThreeHandledCorrectly() {
        assertTrue(CampaignEngine.isCharacterCleared("已通关8/8"))
        assertTrue(CampaignEngine.isCharacterCleared("已通18/18"))
        assertTrue(CampaignEngine.isCharacterCleared("已通关3/3"))
        assertFalse(CampaignEngine.isCharacterCleared("已通关1/3"))
        assertFalse(CampaignEngine.isCharacterCleared("已通关0/3"))

        val store = FakeStore()
        val input = RecordingInput()
        val ocr = FakeOcr(ArrayDeque(listOf(listOf(OcrLine("挑战", 2285, 1065), OcrLine("已通关8/8", 2285, 1140)))))
        val clock = FakeClock()
        val logger = RecordingLogger()
        val mob = LayoutProfile.ANDROID_2688x1216
        val pilot = PilotEngine(mob, ocr, unusedHand, input, store, noStop, clock, logger)
        val campaign = CampaignEngine(mob, ocr, pilot, input, store, noStop, clock, logger, RunConfig(oneCharacter = true))
        campaign.run()
        assertTrue(input.taps.isEmpty())
    }

    @Test
    fun skipAndExitButtonSkipsRewardWithoutClaiming() {
        val store = FakeStore()
        val input = RecordingInput()
        val rewardBtn = OcrLine("领取奖励", 1820, 1118)
        val skipExitBtn = OcrLine("跳过并退出", 865, 1118)
        val retryBtn = OcrLine("重新挑战", 1344, 1118)
        val ocr = FakeOcr(ArrayDeque(listOf(listOf(rewardBtn, skipExitBtn, retryBtn, OcrLine("11/300", 2420, 72)))))
        val clock = FakeClock()
        val logger = RecordingLogger()
        val mob = LayoutProfile.ANDROID_2688x1216
        val pilot = PilotEngine(mob, ocr, unusedHand, input, store, noStop, clock, logger)
        val campaign = CampaignEngine(mob, ocr, pilot, input, store, noStop, clock, logger, RunConfig(claimRewards = false, oneRun = true))
        campaign.run()
        assertEquals(listOf(Point(865, 1118)), input.taps)
    }

    @Test
    fun pilotHandsOffOnMobileEndSummaryScreen() {
        val store = FakeStore()
        val input = RecordingInput()
        val ocr = FakeOcr(ArrayDeque(listOf(listOf(OcrLine("竞秘成功", 1344, 250), OcrLine("窥秘度+100", 1344, 440)))))
        val pilot = PilotEngine(LayoutProfile.ANDROID_2688x1216, ocr, unusedHand, input, store, noStop, FakeClock(), RecordingLogger())
        pilot.runUntilMenu(store.state)
        assertTrue(input.taps.isEmpty())
        assertTrue(pilot.lastLog.contains("结算"))
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
