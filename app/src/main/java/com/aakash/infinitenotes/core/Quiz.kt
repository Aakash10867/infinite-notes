package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.pow

/** Questions about a course: how they are written down, mixed, marked, and what the answers say about each topic. */
object Quiz {
    enum class Kind { MCQ, SUM, WRITE }
    /** [right] is the correct choice, the number to be found, or a model answer; [wrong] the other choices; [points] what a full answer has to say. */
    class Ask(val id: String, val ses: Int, val topic: String, val kind: Kind, val level: Int, val q: String, val right: String, val wrong: List<String>, val points: List<String>, val why: String, val from: List<Book.Src>, val marks: Int, val links: List<String> = emptyList()) {
        fun at(ses: Int, topic: String, links: List<String>) = Ask(id, ses, topic, kind, level, q, right, wrong, points, why, from, marks, links)
        /** The choices in an order of their own that never changes, and which one is right. */
        fun choices(): Pair<List<String>, Int> { val r = java.util.Random(id.hashCode().toLong() * 31 + q.hashCode()); val l = (listOf(right) + wrong).shuffled(r); return l to l.indexOf(right) }
        fun pack() = "session: $ses\ntopic: $topic\ntype: ${kind.name.lowercase()}\nlevel: $level\nmarks: $marks\nq: ${q.esc()}\na: ${right.esc()}\n" + wrong.joinToString("") { "x: ${it.esc()}\n" } + points.joinToString("") { "p: ${it.esc()}\n" } + "why: ${why.esc()}\nfrom: ${from.joinToString(", ") { if (it.page > 0) "p${it.page}" else if (it.talk > 0) "L${it.talk} ${Talk.clock(it.at)}" else "+" }}" + if (links.isEmpty()) "" else "\nlinks: ${links.joinToString(" ")}"
    }
    private fun String.esc() = trim().replace("\n", "\\n ")
    private fun String.plain() = trim().replace(Regex("\\\\n(?![a-z]) ?"), "\n")

    private val KEY = Regex("^(session|topic|type|level|marks|q|a|x|p|why|from|links)\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE)
    /** One question from its lines; lines without a key go on with the one before. Null when something is missing. */
    fun one(id: String, t: String): Ask? {
        val l = ArrayList<Pair<String, StringBuilder>>()
        for (row in t.split('\n')) { val m = KEY.find(row.trim()); if (m != null) l.add(m.groupValues[1].lowercase() to StringBuilder(m.groupValues[2])) else if (row.isNotBlank() && !row.trim().startsWith("```")) l.lastOrNull()?.second?.append('\n')?.append(row.trim()) }
        fun all(k: String) = l.filter { it.first == k }.map { it.second.toString().plain() }.filter { it.isNotEmpty() }
        fun the(k: String) = all(k).firstOrNull() ?: ""
        val kind = when (the("type").lowercase().take(3)) { "mcq" -> Kind.MCQ; "sum", "num" -> Kind.SUM; "wri", "sho", "lon" -> Kind.WRITE; else -> if (all("x").size >= 2) Kind.MCQ else Kind.WRITE }
        val right = the("a"); val wrong = all("x").filter { !it.equals(right, true) }.distinctBy { it.lowercase() }
        if (the("q").isEmpty() || right.isEmpty() || kind == Kind.MCQ && wrong.size < 2 || kind == Kind.SUM && number(right) == null) return null
        return Ask(id, Regex("\\d+").find(the("session"))?.value?.toIntOrNull() ?: 0, the("topic"), kind, (Regex("[123]").find(the("level"))?.value?.toInt() ?: 2), the("q"), right, wrong.take(3), all("p"), the("why"), Book.row("- x {${the("from").ifEmpty { "+" }}}")?.from ?: emptyList(), (Regex("\\d+").find(the("marks"))?.value?.toInt() ?: if (kind == Kind.WRITE) 5 else 1).coerceIn(1, 20), the("links").split(' ').filter { it.isNotEmpty() })
    }
    /** All questions of an answer, each under its "=== 1". */
    fun read(t: String, id: () -> String): List<Ask> = Book.leaves(t).values.mapNotNull { one(id(), it) }.distinctBy { it.q.lowercase() }

    /** The first number in a text: "Rs 1,50,000" is 150000, "12.5%" is 12.5, "3 x 10^4" is 30000. */
    fun number(t: String): Double? { val s = t.replace(Regex("(?<=\\d),(?=\\d)"), "").replace("−", "-").replace("\\times", "x"); val m = Regex("-?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?").find(s) ?: return null; val v = m.value.toDoubleOrNull() ?: return null
        val p = Regex("^\\s*(?:x|×|\\*)\\s*10\\s*\\^?\\s*\\{?\\s*(-?\\d+)").find(s.substring(m.range.last + 1)); val f = s.substring(m.range.last + 1).trim().lowercase()
        return v * (if (p != null) 10.0.pow(p.groupValues[1].toInt()) else if (Regex("^(crore|cr)\\b").containsMatchIn(f)) 1e7 else if (Regex("^(lakh|lac)s?\\b").containsMatchIn(f)) 1e5 else if (Regex("^million\\b").containsMatchIn(f)) 1e6 else if (Regex("^billion\\b").containsMatchIn(f)) 1e9 else 1.0) }
    /** Whether two numbers are the same but for rounding. */
    fun same(said: String, right: String): Boolean { val a = number(said) ?: return false; val b = number(right) ?: return false; val d = right.substringAfter('.', "").takeWhile { it.isDigit() }.length; return abs(a - b) <= maxOf(abs(b) * .01, .5 * 10.0.pow(-d.toDouble()), 1e-9) || abs(a * 100 - b) <= abs(b) * .01 && "%" in right && "%" !in said }

    /** What a second reader answered: "3: B" or "3: 1250", or "3: BAD the notes don't say". */
    fun checked(t: String): Map<Int, String> = Regex("(?m)^\\W*(\\d+)\\**\\s*[:.)=–-]+\\**\\s*(.+)$").findAll(t).associate { it.groupValues[1].toInt() to it.groupValues[2].replace("**", "").trim() }
    /** Whether the second reader came to the same answer without knowing it. */
    fun agrees(a: Ask, said: String?): Boolean { if (said == null || said.startsWith("BAD", true)) return false; return when (a.kind) { Kind.MCQ -> Regex("^\\(?([A-D])\\b").find(said.uppercase())?.groupValues?.get(1)?.let { it[0] - 'A' == a.choices().second } == true; Kind.SUM -> same(said.substringAfterLast('='), a.right); Kind.WRITE -> true } }

    /** What the marker said about a written answer. [score] is 0 to 1. */
    class Mark(val score: Double, val got: List<String>, val miss: List<String>, val wrong: List<String>, val tip: String, val read: String)
    fun mark(t: String, of: Int): Mark? { val s = Regex("(?im)^\\W*SCORE\\W+(\\d+(?:\\.\\d+)?)(?:\\s*/\\s*(\\d+))?").find(t) ?: return null; val m = s.groupValues[2].toDoubleOrNull()?.takeIf { it > 0 } ?: of.toDouble()
        fun all(k: String) = Regex("(?im)^\\W*$k\\s*:\\s*(.+)$").findAll(t).map { it.groupValues[1].replace("**", "").trim() }.filter { it.isNotEmpty() && !it.equals("none", true) }.toList()
        return Mark((s.groupValues[1].toDouble() / m).coerceIn(0.0, 1.0), all("GOT"), all("MISSING"), all("WRONG"), all("TIP").firstOrNull() ?: "", all("READ").firstOrNull() ?: "") }

    /** How well a topic sits, 0 to 1, from the results so far, the latest last: each counts less than the one after it. Null when it was never asked. */
    fun level(scores: List<Double>): Double? = weighed(scores.map { it to 1.0 })
    /** The same with a weight for each: an exam answer says more than a flashcard. */
    fun weighed(l: List<Pair<Double, Double>>): Double? { if (l.isEmpty()) return null; var w = 1.0; var s = 0.0; var all = 0.0; for ((x, k) in l.reversed().take(14)) { s += x * w * k; all += w * k; w *= 1 - .25 * k.coerceAtMost(1.0) }
        // One lucky answer doesn't make a topic green.
        return (s + .5 * 1.2) / (all + 1.2) }
    enum class Tone { NEW, WEAK, FAIR, GOOD }
    fun tone(l: Double?) = when { l == null -> Tone.NEW; l < .5 -> Tone.WEAK; l < .74 -> Tone.FAIR; else -> Tone.GOOD }

    /** The topic in [all] that is meant by [name]. */
    fun topic(name: String, all: List<String>): String { all.find { it.equals(name, true) }?.let { return it }
        fun words(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        val w = words(name)
        return all.maxByOrNull { val o = words(it); if (o.isEmpty() || w.isEmpty()) 0.0 else o.intersect(w).size.toDouble() / o.union(w).size }?.takeIf { words(it).intersect(w).isNotEmpty() } ?: name }

    /** Marks of a finished test. [cost] is taken off for each wrong choice; nothing for one left open. */
    fun total(l: List<Pair<Ask, Double?>>, cost: Double): Pair<Double, Int> = l.sumOf { (a, s) -> if (s == null) 0.0 else if (a.kind != Kind.WRITE && s == 0.0) -cost * a.marks else s * a.marks } to l.sumOf { it.first.marks }
}
