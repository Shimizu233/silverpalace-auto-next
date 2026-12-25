package io.github.silverpalace.auto.core.flow

import io.github.silverpalace.auto.core.model.CharacterRules
import io.github.silverpalace.auto.core.model.GameState
import io.github.silverpalace.auto.core.model.LayoutNotCalibratedException
import io.github.silverpalace.auto.core.model.LayoutProfile
import io.github.silverpalace.auto.core.model.OcrLine
import io.github.silverpalace.auto.core.model.Point

/**
 * Outer campaign menu state machine ported from upstream `campaign.py`.
 */
class CampaignEngine(
    private val layout: LayoutProfile,
    private val ocr: ScreenOcrPort,
    private val pilot: PilotEngine,
    private val input: InputPort,
    private val store: StateStorePort,
    private val stopSignal: StopSignal,
    private val clock: ClockAndSleep,
    private val logger: RunLogger,
    private val config: RunConfig = RunConfig(),
) {
    var moves: Int = 0
        private set

    private fun compactText(lines: List<OcrLine>): String =
        lines.joinToString("|") { it.text.replace(" ", "") }

    private fun findButton(lines: List<OcrLine>, name: String): OcrLine? =
        lines.firstOrNull { it.text.replace(" ", "") == name }

    private fun click(point: Point, waitUnits: Int = 4) {
        if (stopSignal.isStopRequested()) throw StopRequestedException()
        input.tap(point.x, point.y)
        moves++
        clock.sleepMs((waitUnits * 550L))
    }

    fun stamina(lines: List<OcrLine>): Int? {
        val minX = layout.requireValue(layout.staminaMinX, "staminaMinX")
        val maxY = layout.requireValue(layout.staminaMaxY, "staminaMaxY")
        for (item in lines) {
            if (item.cx < minX || item.cy > maxY) continue
            val match = STAMINA_REGEX.find(item.text.replace(" ", "")) ?: continue
            val value = match.groupValues[1].toInt()
            if (value <= 300) return value
        }
        return null
    }

    fun newRun(): GameState {
        val old = store.load()
        val rules = store.loadCharacterRules()
        var st = GameState(
            maxDisc = old.maxDisc,
            maxPlays = old.maxPlays,
            slots = old.slots,
            targets = old.targets,
            noFace = rules?.noFace ?: false,
            moonFeather = rules?.moonFeather ?: false,
        )
        if (st.moonFeather) {
            st = st.copy(preferFlush = config.kuratiFlush)
        }
        store.save(st)
        return st
    }

    fun run() {
        var losses = 0
        var errors = 0
        var lastOutcome: String? = null
        var stuck = 0
        var mark = -1
        var seenActions = -1
        var movedAt = clock.nowMs()
        var triedRefillOrReward = false
        logger.log("自动推关开始")

        while (true) {
            if (stopSignal.isStopRequested()) {
                logger.log("停止信号触发")
                return
            }
            val totalActions = moves + pilot.clicks
            if (totalActions != mark) {
                mark = totalActions
                movedAt = clock.nowMs()
            }
            try {
                val lines = ocr.readFullScreen()
                val text = compactText(lines)

                if (REFILL_KEYWORDS.any { it in text } || (triedRefillOrReward && "购买" in text)) {
                    val cancel = findButton(lines, "取消") ?: run {
                        logger.log("STOP 未识别取消，不购买")
                        return
                    }
                    triedRefillOrReward = true
                    click(Point(cancel.cx, cancel.cy), 2)
                    logger.log("取消补充，不购买")
                    continue
                }
                if ("红藤尽头" in text && findButton(lines, "结算") != null) {
                    logger.log("通关，点结算")
                    lastOutcome = "win"
                    losses = 0
                    click(layout.requirePoint(layout.menuSettleButton, "menuSettleButton"), 5)
                    continue
                }
                if (("点击空白处继续" in text || "点击任意处继续" in text) && "回合" !in text) {
                    click(layout.requirePoint(layout.menuContinuePoint, "menuContinuePoint"), 3)
                    continue
                }
                if ("领取奖励" in text) {
                    val reward = findButton(lines, "领取奖励")
                    val retry = findButton(lines, "重新挑战")
                    val skip = findButton(lines, "跳过") ?: findButton(lines, "跳过并退出")
                    if (reward == null || (retry == null && skip == null)) {
                        logger.log("STOP 结算按钮未确认")
                        return
                    }
                    val lost = "失败" in text || (retry != null && skip == null && lastOutcome != "win")
                    if (lost) lastOutcome = "loss"
                    val energy = stamina(lines)
                    if (config.claimRewards && !triedRefillOrReward && (energy == null || energy >= 5)) {
                        triedRefillOrReward = true
                        logger.log("尝试领取奖励，行程 $energy")
                        click(Point(reward.cx, reward.cy), 5)
                        continue
                    }
                    if (config.oneRun && lost) {
                        logger.log("单局结束，失败")
                        return
                    }
                    if (lost) {
                        losses++
                        if (losses >= 5) {
                            logger.log("STOP 连续失败 $losses")
                            return
                        }
                        if (retry == null) {
                            logger.log("STOP 未识别重新挑战")
                            return
                        }
                        newRun()
                        triedRefillOrReward = false
                        logger.log("失败，重新挑战")
                        click(Point(retry.cx, retry.cy), 5)
                        continue
                    }
                    if (skip == null) {
                        logger.log("STOP 未识别跳过，保留结算页")
                        return
                    }
                    logger.log("跳过领奖")
                    click(Point(skip.cx, skip.cy), 4)
                    if (config.oneRun) {
                        logger.log("单局结束")
                        return
                    }
                    continue
                }
                val retryBtn = findButton(lines, "重新挑战")
                val exitBtn = findButton(lines, "退出")
                if (retryBtn != null && exitBtn != null) {
                    if (config.oneRun) {
                        logger.log("单局结束")
                        return
                    }
                    triedRefillOrReward = false
                    val targetBtn = if (lastOutcome == "loss") {
                        newRun()
                        retryBtn
                    } else {
                        exitBtn
                    }
                    logger.log("点 ${targetBtn.text}")
                    click(Point(targetBtn.cx, targetBtn.cy), 5)
                    continue
                }
                if ("开始竞秘" in text) {
                    triedRefillOrReward = false
                    lastOutcome = null
                    newRun()
                    logger.log("开新局")
                    click(layout.requirePoint(layout.menuStartButton, "menuStartButton"), 6)
                    continue
                }
                if (findButton(lines, "挑战") != null) {
                    if (isCharacterCleared(text)) {
                        if (config.oneCharacter) {
                            logger.log("角色全通，停止")
                            return
                        }
                        val rightArrow = layout.requirePoint(layout.menuRightArrow, "menuRightArrow")
                        var advanced = false
                        for (hop in 0 until 8) {
                            click(rightArrow, 3)
                            var lines2: List<OcrLine> = emptyList()
                            var text2 = ""
                            for (retry in 0 until 3) {
                                lines2 = ocr.readFullScreen()
                                text2 = compactText(lines2)
                                if (findButton(lines2, "挑战") != null || LOCKED_REGEX.containsMatchIn(text2)) break
                                clock.sleepMs(1500L)
                            }
                            if (LOCKED_REGEX.containsMatchIn(text2)) {
                                logger.log("STOP 下一个角色未解锁，全部角色已打完")
                                return
                            }
                            if (findButton(lines2, "挑战") != null && !isCharacterCleared(text2)) {
                                logger.log("角色全通，切到下一个角色")
                                advanced = true
                                break
                            }
                        }
                        if (!advanced) {
                            logger.log("STOP 切换下一个角色失败")
                            return
                        }
                        continue
                    }
                    val rules = characterRules(text)
                    store.saveCharacterRules(rules)
                    if (rules.moonFeather) {
                        logger.log("识别到库拉蒂，启用月亮羽毛牌组")
                    }
                    logger.log("点挑战")
                    click(layout.requirePoint(layout.menuChallengeButton, "menuChallengeButton"), 5)
                    continue
                }

                val before = moves + pilot.clicks
                if (before != seenActions) stuck = 0
                pilot.runUntilMenu()
                errors = 0
                seenActions = moves + pilot.clicks
                stuck = if (seenActions == before) stuck + 1 else 0
                if (stuck >= 5 && clock.nowMs() - movedAt > 90_000L) {
                    logger.log("STOP 页面一直没有进展，最后：${pilot.lastLog.take(120)}")
                    return
                }
            } catch (e: LayoutNotCalibratedException) {
                throw e
            } catch (e: StopRequestedException) {
                logger.log("停止信号触发")
                return
            } catch (e: PilotAbortException) {
                errors++
                logger.log("出错，重试 $errors ${e.message}")
                if (errors >= 6) {
                    logger.log("STOP ${e.message}")
                    return
                }
                clock.sleepMs(2000L)
            } catch (e: Exception) {
                errors++
                logger.log("异常，重试 $errors ${e::class.simpleName}: ${e.message}")
                if (errors >= 6) {
                    logger.log("STOP 异常过多")
                    return
                }
                clock.sleepMs(2000L)
            }
        }
    }

    companion object {
        private val REFILL_KEYWORDS = listOf("补充", "行程不足", "购买铁币", "铁币不足")
        private val STAMINA_REGEX = Regex("(?<!\\d)(\\d{1,3})[/／]300(?!\\d)")
        private val CLEARED_ALL_REGEX = Regex("已通[^0-9]{0,2}(\\d+)[/／](\\d+)")
        private val LOCKED_REGEX = Regex("未解锁|解锁条件")

        fun isCharacterCleared(text: String): Boolean {
            val match = CLEARED_ALL_REGEX.find(text) ?: return false
            val cleared = match.groupValues[1].toIntOrNull() ?: return false
            val total = match.groupValues[2].toIntOrNull() ?: return false
            return total > 0 && cleared >= total
        }

        fun characterRules(text: String): CharacterRules =
            CharacterRules(
                noFace = "没有人物" in text,
                moonFeather = "库拉蒂" in text || ("26张月亮" in text && "26张羽毛" in text),
            )
    }
}
