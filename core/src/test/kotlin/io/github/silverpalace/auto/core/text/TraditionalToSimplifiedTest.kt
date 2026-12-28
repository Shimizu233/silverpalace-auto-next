package io.github.silverpalace.auto.core.text

import io.github.silverpalace.auto.core.flow.CampaignEngine
import io.github.silverpalace.auto.core.flow.ClockAndSleep
import io.github.silverpalace.auto.core.flow.HandReaderPort
import io.github.silverpalace.auto.core.flow.InputPort
import io.github.silverpalace.auto.core.flow.NormalizingScreenOcrPort
import io.github.silverpalace.auto.core.flow.PilotEngine
import io.github.silverpalace.auto.core.flow.RunConfig
import io.github.silverpalace.auto.core.flow.RunLogger
import io.github.silverpalace.auto.core.flow.ScreenOcrPort
import io.github.silverpalace.auto.core.flow.StateStorePort
import io.github.silverpalace.auto.core.flow.StopSignal
import io.github.silverpalace.auto.core.model.CharacterRules
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.LayoutProfile
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Point
import io.github.silverpalace.auto.core.model.RecognizedCard
import io.github.silverpalace.auto.core.model.Rect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TraditionalToSimplifiedTest {
    @Test
    fun dictionaryLoadsSubstantialOpenCcMappings() {
        assertTrue(TraditionalToSimplified.tableSize > 2_500, "Expected >2500 mappings, got ${TraditionalToSimplified.tableSize}")
    }

    @Test
    fun normalizesScarletGambitTraditionalTerms() {
        val pairs = listOf(
            "挑戰" to "挑战",
            "開始競秘" to "开始竞秘",
            "棄牌" to "弃牌",
            "桌邊服務" to "桌边服务",
            "更換" to "更换",
            "購買" to "购买",
            "跳過並退出" to "跳过并退出",
            "領取獎勵" to "领取奖励",
            "紅藤盡頭" to "红藤尽头",
            "紅藤儘頭" to "红藤尽头",
            "競秘成功" to "竞秘成功",
            "已通關3/3" to "已通关3/3",
            "庫拉蒂" to "库拉蒂",
            "26張月亮牌和26張羽毛牌" to "26张月亮牌和26张羽毛牌",
            "雙射之冠" to "双射之冠",
            "孿生之冠" to "孪生之冠",
            "飽和集" to "饱和集",
            "白銀生長" to "白银生长",
            "煙燻拉格" to "烟熏拉格",
            "雙發" to "双发",
            "連環" to "连环",
            "三二互證" to "三二互证",
            "點擊空白處關閉" to "点击空白处关闭",
            "點擊空白處繼續" to "点击空白处继续",
            "點選空白處繼續" to "点击空白处继续",
            "點選空白處關閉" to "点击空白处关闭",
            "點選畫面繼續" to "点击屏幕继续",
            "競祕成功" to "竞秘成功",
            "窺祕度+140" to "窥秘度+140",
            "每有1名知情者，這名知情者便獲得+3可信度目前可信度+15" to "每有1名知情者，这名知情者获得+3可信度当前可信度+15",
            "無可領取的競秘獎勵" to "无可领取的竞秘奖励",
            "重新挑戰" to "重新挑战",
            "穩定結構" to "稳定结构",
            "眾者之冠" to "众者之冠",
            "羣像" to "群像",
        )
        for ((trad, simp) in pairs) {
            assertEquals(simp, TraditionalToSimplified.normalize(trad), "Mismatch for $trad")
        }
    }

    @Test
    fun traditionalCampaignAndShopFlowMatchesEndToEnd() {
        val mob = LayoutProfile.ANDROID_2688x1216
        val shopSlots = mob.shopSlots!!
        val slot1 = shopSlots.buyButtons[1]
        val refs = NameChecker().refs

        val rawShopLines = listOf(
            OcrLine("雙射之冠", slot1.x + shopSlots.titleOffsetX, slot1.y + shopSlots.titleOffsetY),
            OcrLine(
                refs.getValue("双射之冠").replace("双", "雙").replace("发", "發").replace("计", "計").replace("传", "傳").replace("闻", "聞").replace("信", "信").replace("获", "獲").replace("得", "得").replace("可", "可").replace("度", "度"),
                slot1.x - 100,
                slot1.y - 120,
            ),
            OcrLine("5", slot1.x + shopSlots.displayedPriceSeparateOffsetX, slot1.y),
            OcrLine("購買", slot1.x + 30, slot1.y),
        )

        val kurati = listOf(
            OcrLine("06 庫拉蒂", 500, 500),
            OcrLine("開局時，牌組中有26張月亮牌和26張羽毛牌", 600, 620),
            OcrLine("挑戰", 2285, 1065),
            OcrLine("已通關0/3", 2285, 1140),
        )
        val frames = ArrayDeque(
            listOf(
                listOf(
                    OcrLine("競祕成功", 1344, 260),
                    OcrLine("燭照之台 14/14", 1344, 400),
                    OcrLine("窺祕度 +140", 1344, 440),
                    OcrLine("點選空白處繼續", 1344, 1080),
                ),
                listOf(
                    OcrLine("競秘成功", 1344, 240),
                    OcrLine("20/20", 1344, 702),
                    OcrLine("消耗：100", 1701, 1041),
                    OcrLine("111/300", 2420, 72),
                    OcrLine("跳過", 865, 1118),
                    OcrLine("領取獎勵", 1701, 1118),
                ),
                listOf(
                    OcrLine("獲得道具", 1344, 300),
                    OcrLine("點選空白處關閉", 1344, 960),
                ),
                listOf(
                    OcrLine("競秘成功", 1344, 240),
                    OcrLine("無可領取的競秘獎勵", 1344, 660),
                    OcrLine("退出", 1344, 1118),
                ),
                listOf(
                    OcrLine("05 爾閣", 500, 500),
                    OcrLine("挑戰", 2285, 1065),
                    OcrLine("已通關3/3", 2285, 1140),
                ),
                kurati,
                kurati,
                listOf(
                    OcrLine("難度I", 2200, 260),
                    OcrLine("開始競秘", 2285, 1118),
                ),
            ),
        )

        var stopNow = false
        val taps = ArrayList<Point>()
        val store = object : StateStorePort {
            var state = GameState()
            var rules: CharacterRules? = null
            override fun load(): GameState = state
            override fun save(state: GameState) { this.state = state }
            override fun saveCharacterRules(rules: CharacterRules) { this.rules = rules }
            override fun loadCharacterRules(): CharacterRules? = rules
        }
        val baseOcr = object : ScreenOcrPort {
            override fun readFullScreen(): List<OcrLine> = frames.removeFirst()
            override fun readRegion(region: Rect, upscale: Int): List<OcrLine> = emptyList()
            override fun readNumber(region: Rect, freshFrame: Boolean): Int? = null
            override fun readMoney(freshFrame: Boolean): Int? = 20
            override fun readShopPrice(slotCenter: Point): Int? = 5
            override fun readSellPrice(sellBtnCenter: Point): Int? = null
        }
        val ocr = NormalizingScreenOcrPort(baseOcr)
        val hand = object : HandReaderPort {
            override fun readHand(waitStable: Boolean): List<RecognizedCard> = emptyList()
            override fun verifySelection(desired: List<Int>, before: List<RecognizedCard>): Set<Int>? = null
        }
        val input = object : InputPort {
            override fun tap(x: Int, y: Int, holdMs: Long) {
                taps.add(Point(x, y))
                if (x == 2285 && y == 1118) stopNow = true
            }
        }
        val clock = object : ClockAndSleep {
            var t = 0L
            override fun nowMs(): Long = t
            override fun sleepMs(ms: Long) { t += ms }
        }
        val logs = ArrayList<String>()
        val logger = object : RunLogger {
            override fun rawLog(scrubbedMessage: String) { logs.add(scrubbedMessage) }
        }
        val stop = object : StopSignal {
            override fun isStopRequested(): Boolean = stopNow
        }

        val pilot = PilotEngine(mob, ocr, hand, input, store, stop, clock, logger)
        val shopItem = pilot.parseShopSlot(TraditionalToSimplified.normalizeLines(rawShopLines), slot1)
        assertEquals("双射之冠", shopItem?.name)
        assertEquals(5, shopItem?.price)

        val campaign = CampaignEngine(mob, ocr, pilot, input, store, stop, clock, logger, RunConfig(claimRewards = true))
        campaign.run()

        assertEquals(
            listOf(
                Point(1344, 600),  // 點選空白處繼續
                Point(1701, 1118), // 領取獎勵
                Point(1344, 600),  // 點選空白處關閉
                Point(1344, 1118), // 退出
                Point(2535, 608),  // right arrow
                Point(2285, 1065), // 挑戰
                Point(2285, 1118), // 開始競秘
            ),
            taps,
        )
        assertTrue(store.rules?.moonFeather == true)
        assertTrue(store.state.moonFeather)
        assertTrue(logs.any { "识别到库拉蒂" in it })
    }

    @Test
    fun heldNameMatchesTraditionalConspiratorDescription() {
        val result = NameChecker().heldName(
            "同謀",
            "每有1名知情者，這名知情者便獲得+3可信度目前可信度+15",
            listOf("同谋", "金月之冠"),
        )
        assertEquals("同谋", result.name, result.reason)
    }
}
