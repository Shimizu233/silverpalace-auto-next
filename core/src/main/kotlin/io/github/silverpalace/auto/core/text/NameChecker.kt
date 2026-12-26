package io.github.silverpalace.auto.core.text

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer
import java.util.Locale

data class NameCheckResult(val name: String?, val reason: String)

/**
 * Exact port of upstream `name_check.py`.
 * Cross-checks OCR card names against reference descriptions (`ref_desc.json`).
 */
class NameChecker(refDescriptions: Map<String, String> = loadDefaultRefs()) {
    val refs: Map<String, String> = refDescriptions.mapValues { (_, v) -> core(v) }

    fun score(name: String, text: String): Double? {
        val ref = refs[name] ?: return null
        return SequenceMatcher.ratio(ref, core(text))
    }

    fun byDescription(text: String, cands: Collection<String>): NameCheckResult {
        val scored = cands.mapNotNull { n -> score(n, text)?.let { it to n } }
            .sortedWith(compareByDescending<Pair<Double, String>> { it.first }.thenByDescending { it.second })
        if (scored.isEmpty()) return NameCheckResult(null, "no reference description")
        val (bestScore, bestName) = scored[0]
        val nextScore = if (scored.size > 1) scored[1].first else 0.0
        return if (bestScore >= 0.92 && bestScore - nextScore >= 0.06) {
            NameCheckResult(bestName, String.format(Locale.ROOT, "desc %s %.2f (next %.2f)", bestName, bestScore, nextScore))
        } else {
            NameCheckResult(null, String.format(Locale.ROOT, "desc unsure %s %.2f (next %.2f)", bestName, bestScore, nextScore))
        }
    }

    fun shopName(title: String, desc: String, known: Collection<String>): NameCheckResult {
        val raw = hanzi(title)
        val t = ALIAS[raw] ?: raw
        if (t.isEmpty()) return NameCheckResult(null, "no name line")
        val near = similar(t, known)
        if (near.isEmpty()) return NameCheckResult(null, "$t: unknown")
        val (got, why) = byDescription(desc, near)
        if (got != null) {
            return NameCheckResult(got, if (got == t) why else "$t->$got $why")
        }
        if (t in known && near.none { it != t && it in refs }) {
            return NameCheckResult(t, "$t: nothing similar")
        }
        return NameCheckResult(null, "$t: unconfirmed, $why")
    }

    fun heldName(title: String, desc: String, held: Collection<String>): NameCheckResult {
        val raw = hanzi(title)
        val t = ALIAS[raw] ?: raw
        if (t.isEmpty()) return NameCheckResult(null, "no name line")
        val exact = held.firstOrNull { it == t }
        val name: String
        val how: String
        if (exact != null) {
            name = exact
            how = "exact"
        } else {
            val ranked = held.map { editDistance(t, it) to it }
                .sortedWith(compareBy<Pair<Int, String>> { it.first }.thenBy { it.second })
            val uniqueOneChar = ranked.isNotEmpty() &&
                ranked[0].first == 1 &&
                ranked[0].second.length >= 3 &&
                (ranked.size == 1 || ranked[1].first > 1)
            if (!uniqueOneChar) return NameCheckResult(null, "$t: no unique held name")
            name = ranked[0].second
            how = "$t->$name"
        }
        if (name !in refs) {
            return if (how == "exact") {
                NameCheckResult(name, "$how, no reference")
            } else {
                NameCheckResult(null, "$how, no reference")
            }
        }
        val (got, why) = byDescription(desc, held)
        return if (got == name) {
            NameCheckResult(name, "$how $why")
        } else {
            NameCheckResult(null, "$how but $why")
        }
    }

    companion object {
        val ALIAS: Map<String, String> = mapOf(
            "李生之冠" to "孪生之冠",
            "烟中拉格" to "烟熏拉格",
        )
        private val EDITION_REGEX = Regex("(?:宿命|恐惧|狡猾|愉悦|怵悦|狂热|节俭|镀银)[:：]")
        private val WHITESPACE_REGEX = Regex("\\s")
        private val NON_HANZI_REGEX = Regex("[^一-鿿]")

        fun core(text: String?): String {
            val simplified = TraditionalToSimplified.normalize(text.orEmpty())
            val normalized = Normalizer.normalize(WHITESPACE_REGEX.replace(simplified, ""), Normalizer.Form.NFKC)
            return normalized.split(EDITION_REGEX, limit = 2)[0]
        }

        fun hanzi(text: String?): String =
            NON_HANZI_REGEX.replace(TraditionalToSimplified.normalize(text.orEmpty()), "")

        fun editDistance(a: String, b: String): Int {
            val d = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val ca = a[i]
                var prev = d[0]
                d[0] = i + 1
                for (j in b.indices) {
                    val temp = d[j + 1]
                    val cost = if (ca == b[j]) 0 else 1
                    d[j + 1] = minOf(d[j + 1] + 1, d[j] + 1, prev + cost)
                    prev = temp
                }
            }
            return d[b.length]
        }

        fun similar(name: String, names: Collection<String>): List<String> =
            names.filter { n ->
                val limit = if (minOf(n.length, name.length) <= 2) 1 else 2
                editDistance(name, n) <= limit
            }

        fun loadDefaultRefs(): Map<String, String> {
            val stream = NameChecker::class.java.getResourceAsStream("/silverpalace/ref_desc.json")
                ?: return emptyMap()
            return stream.bufferedReader(Charsets.UTF_8).use { reader ->
                val obj = Json.parseToJsonElement(reader.readText()).jsonObject
                obj.mapValues { (_, v) -> v.jsonPrimitive.content }
            }
        }
    }
}
