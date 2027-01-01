package com.aakash.infinitenotes.core

/** A lesson to listen to: who says what, by topic. */
object Show {
    /** [who] 0 or 1; [quiet]: a moment to think after it. */
    class Line(val who: Int, val text: String, val topic: String, var quiet: Boolean = false)
    fun read(t: String): List<Line> { val out = ArrayList<Line>(); var topic = ""
        for (row in t.split('\n')) { val r = row.replace("**", "").trim(); if (r.isEmpty() || r.startsWith("```")) continue
            if (r.startsWith("#")) { topic = r.trimStart('#').trim(); continue }; if (Regex("(?i)^\\W*PAUSE\\W*$").matches(r)) { out.lastOrNull()?.quiet = true; continue }
            val m = Regex("^([AB])\\s*:\\s*(.+)$").find(r); val text = (m?.groupValues?.get(2) ?: r).replace(Regex("\\s*\\((?i:pause|laughs)[^)]*\\)|\\[[^\\]]*\\]"), "").trim(); if (text.isNotEmpty()) out.add(Line(if (m?.groupValues?.get(1) == "B") 1 else 0, text, topic)) }
        return out }
    /** Cuts the lesson into pieces of about [most] letters, never inside a line: each is spoken at once. */
    fun pieces(l: List<Line>, most: Int): List<IntRange> { val out = ArrayList<IntRange>(); var from = 0; var n = 0; for (i in l.indices) { if (i > from && n + l[i].text.length > most) { out.add(from until i); from = i; n = 0 }; n += l[i].text.length }; if (from < l.size) out.add(from until l.size); return out }
    /** Which line is heard at [part], 0 to 1, of a piece: by the length of the lines. */
    fun at(l: List<Line>, piece: IntRange, part: Double): Int { val all = piece.sumOf { l[it].text.length + 12 }; var s = 0; for (i in piece) { s += l[i].text.length + 12; if (s >= part * all) return i }; return piece.last }
}

/** The course as a tree that grows to the right. */
class Branch(val id: String, val text: String, val level: Int, val kids: List<Branch> = emptyList()) { var open = false; var x = 0f; var y = 0f; var w = 0f; var h = 0f
    val shown: List<Branch> get() = if (open) kids else emptyList()
    fun all(): List<Branch> = listOf(this) + shown.flatMap { it.all() }
    fun every(): List<Branch> = listOf(this) + kids.flatMap { it.every() }
    /** Places everything that is open: children stacked to the right of their parent, the parent in their middle. Returns the height. [size] gives width and height of a node. */
    fun lay(x0: Float, y0: Float, gapX: Float, gapY: Float, size: (Branch) -> Pair<Float, Float>): Float { val (a, b) = size(this); w = a; h = b; x = x0
        if (shown.isEmpty()) { y = y0 + h / 2; return h }
        var at = y0; for ((n, k) in shown.withIndex()) { if (n > 0) at += gapY; at += k.lay(x0 + w + gapX, at, gapX, gapY, size) }; val tall = at - y0; y = (shown.first().y + shown.last().y) / 2
        // A parent taller than its children pushes them down to its middle.
        if (h > tall) { val by = (h - tall) / 2; for (k in shown) k.all().forEach { it.y += by }; y += by; return h }; return tall }
}
/** Two topics that belong together, and why. */
class Bond(val a: Pair<Int, String>, val b: Pair<Int, String>, val why: String) {
    companion object { fun read(t: String): List<Bond> = Regex("(?im)^\\W*LINK\\W*:\\s*(.+)$").findAll(t).mapNotNull { m -> val f = m.groupValues[1].replace("**", "").split(Regex("\\s*(?:\\||=>)\\s*")).map { it.trim() }; val n = f.getOrNull(0)?.let { Regex("\\d+").find(it)?.value?.toInt() }; val k = f.getOrNull(2)?.let { Regex("\\d+").find(it)?.value?.toInt() }
        if (n == null || k == null || f.size < 5) null else Bond(n to f[1], k to f[3], f.drop(4).joinToString(" ")) }.toList() } }
