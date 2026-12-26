package io.github.silverpalace.auto.core.text

import io.github.silverpalace.auto.core.model.OcrLine

/**
 * Lightweight Traditional-Chinese to Simplified-Chinese OCR text normalizer.
 *
 * Loads OpenCC's `TSCharacters.txt` (Apache-2.0) bundled at `/silverpalace/t2s_chars.txt`
 * and applies targeted multi-character phrase rules first for context-sensitive game terms.
 */
object TraditionalToSimplified {
    private const val DICT_RESOURCE = "/silverpalace/t2s_chars.txt"

    private val PHRASE_REPLACEMENTS: List<Pair<String, String>> = listOf(
        "紅藤盡頭" to "红藤尽头",
        "紅藤儘頭" to "红藤尽头",
        "跳過並退出" to "跳过并退出",
        "點擊空白處繼續" to "点击空白处继续",
        "點擊任意處繼續" to "点击任意处继续",
        "點擊空白處關閉" to "点击空白处关闭",
        "點選空白處繼續" to "点击空白处继续",
        "點選任意處繼續" to "点击任意处继续",
        "點選空白處關閉" to "点击空白处关闭",
        "點選畫面繼續" to "点击屏幕继续",
        "點選畫面關閉" to "点击屏幕关闭",
        "點擊畫面繼續" to "点击屏幕继续",
        "點擊畫面關閉" to "点击屏幕关闭",
        "點選" to "点击",
        "目前可信度" to "当前可信度",
        "目前傳聞" to "当前传闻",
        "目前传闻" to "当前传闻",
        "便獲得" to "获得",
        "煙燻拉格" to "烟熏拉格",
        "無可領取" to "无可领取",
        "重新挑戰" to "重新挑战",
        "覆蓋" to "覆盖",
        "重複" to "重复",
        "重覆" to "重复",
        "恢復" to "恢复",
        "回復" to "恢复",
        "資訊" to "信息",
        "預設" to "默认",
        "螢幕" to "屏幕",
        "儲君" to "储君",
        "臺灣" to "台湾",
    )

    private val charMap: Map<Char, Char> by lazy { loadCharMap() }

    val tableSize: Int get() = charMap.size

    private fun loadCharMap(): Map<Char, Char> {
        val stream = TraditionalToSimplified::class.java.getResourceAsStream(DICT_RESOURCE)
            ?: return emptyMap()
        val out = HashMap<Char, Char>(4_096)
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val key = line.substring(0, tab)
                val firstTarget = line.substring(tab + 1).trimStart().substringBefore(' ')
                if (key.length == 1 && firstTarget.length == 1) {
                    val src = key[0]
                    val dst = firstTarget[0]
                    if (src != dst) {
                        out[src] = dst
                    }
                }
            }
        }
        return out
    }

    fun normalize(text: String): String {
        if (text.isEmpty()) return text
        var working = text
        var changed = false
        for ((from, to) in PHRASE_REPLACEMENTS) {
            if (working.contains(from)) {
                working = working.replace(from, to)
                changed = true
            }
        }
        val map = charMap
        var sb: StringBuilder? = null
        for (i in working.indices) {
            val ch = working[i]
            val mapped = map[ch]
            if (mapped != null) {
                if (sb == null) {
                    sb = StringBuilder(working.length)
                    sb.append(working, 0, i)
                }
                sb.append(mapped)
                changed = true
            } else if (sb != null) {
                sb.append(ch)
            }
        }
        return when {
            sb != null -> sb.toString()
            changed -> working
            else -> text
        }
    }

    fun normalizeLines(lines: List<OcrLine>): List<OcrLine> =
        lines.map { line ->
            val norm = normalize(line.text)
            if (norm == line.text) line else line.copy(text = norm)
        }
}
