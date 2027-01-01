package com.aakash.infinitenotes.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** When a flashcard should come back: FSRS 5 with its published weights, aiming at nine out of ten remembered. */
object Fsrs {
    private val W = doubleArrayOf(.40255, 1.18385, 3.173, 15.69105, 7.1949, .5345, 1.4604, .0046, 1.54575, .1192, 1.01925, 1.9395, .11, .29605, 2.2698, .2315, 2.9898, .51655, .6621)
    const val DAY = 86_400_000L
    /** [s] days until nine of ten would still know it, [d] how hard it is from 1 to 10. [reps] 0: never seen. */
    class State(val s: Double = 0.0, val d: Double = 0.0, val reps: Int = 0, val lapses: Int = 0, val last: Long = 0, val due: Long = 0)
    /** How likely it is still known after [days]. */
    fun known(s: Double, days: Double) = (1 + 19.0 / 81 * days / s).pow(-.5)
    private fun hard0(g: Int) = (W[4] - exp(W[5] * (g - 1)) + 1).coerceIn(1.0, 10.0)
    /** [g]: 1 again, 2 hard, 3 good, 4 easy. */
    fun next(c: State, g: Int, now: Long): State {
        val s: Double; val d: Double
        if (c.reps == 0) { s = W[g - 1]; d = hard0(g) } else { val days = max(0.0, (now - c.last) / DAY.toDouble()); val r = known(c.s, days)
            val by = -W[6] * (g - 3); d = (W[7] * hard0(4) + (1 - W[7]) * (c.d + by * (10 - c.d) / 9)).coerceIn(1.0, 10.0)
            s = if (days < .5) c.s * exp(W[17] * (g - 3 + W[18])).let { if (g >= 3) max(1.0, it) else it } else if (g == 1) min(c.s, W[11] * c.d.pow(-W[12]) * ((c.s + 1).pow(W[13]) - 1) * exp(W[14] * (1 - r)))
                else c.s * (1 + exp(W[8]) * (11 - c.d) * c.s.pow(-W[9]) * (exp(W[10] * (1 - r)) - 1) * (if (g == 2) W[15] else 1.0) * (if (g == 4) W[16] else 1.0)) }
        val t = s.coerceIn(.01, 3650.0); return State(t, d, c.reps + 1, c.lapses + if (g == 1 && c.reps > 0) 1 else 0, now, now + if (g == 1) 10 * 60_000L else max(1, t.roundToInt()) * DAY) }
    /** "10 min", "3 d", "2 mo". */
    fun wait(ms: Long): String { val d = (ms / DAY.toDouble()).roundToInt(); return if (ms < DAY / 2) "${max(1, ms / 60_000)} min" else if (d < 31) "$d d" else if (d < 365) "${(d / 30.4).roundToInt()} mo" else "${(d / 36.5).roundToInt() / 10.0} y" }
}

/** Flashcards, covered words and weak spots, as the service writes them. */
object Recall {
    class Card(val ses: Int, val topic: String, val front: String, val back: String, val from: List<Book.Src>)
    fun cards(t: String): List<Card> = Book.leaves(t).values.mapNotNull { x -> val l = ArrayList<Pair<String, StringBuilder>>(); for (r in x.split('\n')) { val m = Regex("^(session|topic|front|back|from)\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE).find(r.trim()); if (m != null) l.add(m.groupValues[1].lowercase() to StringBuilder(m.groupValues[2])) else if (r.isNotBlank()) l.lastOrNull()?.second?.append('\n')?.append(r.trim()) }
        fun f(k: String) = l.find { it.first == k }?.second?.toString()?.replace("**", "")?.trim() ?: ""
        if (f("front").isEmpty() || f("back").isEmpty()) null else Card(Regex("\\d+").find(f("session"))?.value?.toIntOrNull() ?: 0, f("topic"), f("front"), f("back"), Book.row("- x {${f("from").ifEmpty { "+" }}}")?.from ?: emptyList()) }.distinctBy { it.front.lowercase() }

    /** Lines "12: words | more words" with words that stand in line 12 of [lines]; as places in that line. "12: *" is all of it. Formulas are never cut. */
    fun veils(t: String, lines: List<String>): Map<Int, List<IntRange>> { val out = LinkedHashMap<Int, List<IntRange>>(); val maths = Regex("\\\\\\(.*?\\\\\\)|\\\\\\[.*?\\\\]", RegexOption.DOT_MATCHES_ALL)
        for (m in Regex("(?m)^\\W*(\\d+)\\s*[:.]\\s*(.+)$").findAll(t)) { val n = m.groupValues[1].toInt() - 1; val line = lines.getOrNull(n) ?: continue; if (m.groupValues[2].trim() == "*") { out[n] = listOf(line.indices); continue }; val l = ArrayList<IntRange>()
            for (w in m.groupValues[2].split(" | ")) { val q = w.trim().trim('"', '“', '”'); if (q.length < 2 && q.none { it.isDigit() }) continue; var at = line.indexOf(q); if (at < 0) at = line.indexOf(q, ignoreCase = true); if (at < 0) continue; var r = at until at + q.length
                for (f in maths.findAll(line)) if (f.range.first <= r.last && f.range.last >= r.first) r = min(r.first, f.range.first)..max(r.last, f.range.last)
                if (l.none { it.first <= r.last && it.last >= r.first }) l.add(r) }
            if (l.isNotEmpty()) out[n] = ((out[n] ?: emptyList()) + l).distinct().sortedBy { it.first } }
        return out }

    /** Something he gets wrong, and what is right. */
    class Spot(val ses: Int, val topic: String, val his: String, val right: String)
    /** "SPOT: 3 | Fees | thinks the customer pays | the shop pays". The worst stands first. */
    fun spots(t: String): List<Spot> = Regex("(?im)^\\W*SPOT\\W*:\\s*(.+)$").findAll(t).mapNotNull { m -> val f = m.groupValues[1].replace("**", "").split('|').map { it.trim() }; val n = Regex("\\d+").find(f[0])?.value?.toIntOrNull(); if (n == null || f.size < 4) null else Spot(n, f[1], f[2], f.drop(3).joinToString(" | ")) }.toList()
}
