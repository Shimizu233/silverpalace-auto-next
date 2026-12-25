package io.github.silverpalace.auto.core.text

/**
 * Exact Ratcliff/Obershelp Gestalt ratio port matching Python
 * `difflib.SequenceMatcher(None, a, b, autojunk=False).ratio()`.
 */
object SequenceMatcher {
    private data class Match(val aStart: Int, val bStart: Int, val size: Int)
    private data class Range4(val alo: Int, val ahi: Int, val blo: Int, val bhi: Int)

    fun ratio(a: String, b: String): Double {
        val total = a.length + b.length
        if (total == 0) return 1.0
        val b2j = HashMap<Char, MutableList<Int>>()
        for (j in b.indices) {
            b2j.getOrPut(b[j]) { ArrayList() }.add(j)
        }
        val queue = ArrayDeque<Range4>()
        queue.addLast(Range4(0, a.length, 0, b.length))
        var matched = 0
        while (queue.isNotEmpty()) {
            val (alo, ahi, blo, bhi) = queue.removeLast()
            val m = findLongestMatch(a, b2j, alo, ahi, blo, bhi)
            if (m.size > 0) {
                matched += m.size
                if (alo < m.aStart && blo < m.bStart) {
                    queue.addLast(Range4(alo, m.aStart, blo, m.bStart))
                }
                if (m.aStart + m.size < ahi && m.bStart + m.size < bhi) {
                    queue.addLast(Range4(m.aStart + m.size, ahi, m.bStart + m.size, bhi))
                }
            }
        }
        return (2.0 * matched) / total.toDouble()
    }

    private fun findLongestMatch(
        a: String,
        b2j: Map<Char, List<Int>>,
        alo: Int,
        ahi: Int,
        blo: Int,
        bhi: Int,
    ): Match {
        var bestI = alo
        var bestJ = blo
        var bestSize = 0
        var j2len = HashMap<Int, Int>()
        for (i in alo until ahi) {
            val newJ2Len = HashMap<Int, Int>()
            val positions = b2j[a[i]]
            if (positions != null) {
                for (j in positions) {
                    if (j < blo) continue
                    if (j >= bhi) break
                    val k = (j2len[j - 1] ?: 0) + 1
                    newJ2Len[j] = k
                    if (k > bestSize) {
                        bestI = i - k + 1
                        bestJ = j - k + 1
                        bestSize = k
                    }
                }
            }
            j2len = newJ2Len
        }
        return Match(bestI, bestJ, bestSize)
    }
}
