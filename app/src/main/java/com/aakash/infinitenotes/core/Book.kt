package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The AI notes of a subject: what each page says, which session it belongs to, and notes with the places they came from. */
object Book {
    /** A picture worth keeping on a page, in thousandths of its width and height. */
    class Fig(val l: Int, val t: Int, val r: Int, val b: Int, val what: String)
    /** What one page says, as the service wrote it down. */
    class Leaf(val kind: String, val session: Int, val title: String, val figs: List<Fig>, val text: String)

    private val HEAD = Regex("""(?m)^\s*={2,}\s*(\d+)\s*=*\s*$""")
    /** Cuts an answer about several pages, each under its "=== 12", into pages. */
    fun leaves(answer: String): Map<Int, String> {
        val at = HEAD.findAll(answer).toList(); val out = LinkedHashMap<Int, String>()
        at.forEachIndexed { n, m -> val to = if (n + 1 < at.size) at[n + 1].range.first else answer.length; out[m.groupValues[1].toInt()] = answer.substring(m.range.last + 1, to).trim().removeSuffix("```").trim() }
        return out.filterValues { it.isNotEmpty() }
    }
    /** The same for the pages [asked]; when it counted them in its own way, their order decides. */
    fun leaves(answer: String, asked: List<Int>): Map<Int, String> { val m = leaves(answer); return if (m.keys.any { it in asked } || m.size != asked.size) m.filterKeys { it in asked } else asked.zip(m.values).toMap() }

    fun leaf(t: String): Leaf {
        var kind = "page"; var session = 0; var title = ""; val figs = ArrayList<Fig>(); val rows = t.split('\n'); var n = 0
        while (n < rows.size) { val r = rows[n].trim(); val key = r.substringBefore(':').trim().lowercase(); val v = r.substringAfter(':', "").trim()
            when { r.isEmpty() -> Unit
                key == "kind" -> kind = v.lowercase().substringBefore(' ').ifEmpty { "page" }; key == "session" -> session = Regex("\\d+").find(v)?.value?.toIntOrNull()?.takeIf { it in 1..200 } ?: 0
                key == "title" -> title = v; key == "figure" -> fig(v)?.let(figs::add)
                key == "text" -> { val rest = (listOf(v) + rows.drop(n + 1)).joinToString("\n").trim(); return Leaf(kind, session, title, figs, rest) }
                else -> return Leaf(kind, session, title, figs, rows.drop(n).joinToString("\n").trim()) }
            n++ }
        return Leaf(kind, session, title, figs, "")
    }

    private fun fig(v: String): Fig? {
        val f = v.split('|', limit = 2); val q = Regex("-?\\d+").findAll(f[0]).map { it.value.toInt().coerceIn(0, 1000) }.toList(); if (q.size < 4) return null
        val l = min(q[1], q[3]); val r = max(q[1], q[3]); val t = min(q[0], q[2]); val b = max(q[0], q[2])
        return if (r - l < 60 || b - t < 50) null else Fig(l, t, r, b, f.getOrElse(1) { "" }.trim())
    }

    /** "12-46, 60" for {12..46, 60}, and back. */
    fun ranges(l: Collection<Int>): String { val s = l.toSortedSet().toList(); val out = ArrayList<String>(); var n = 0
        while (n < s.size) { var m = n; while (m + 1 < s.size && s[m + 1] == s[m] + 1) m++; out.add(if (m == n) "${s[n]}" else "${s[n]}-${s[m]}"); n = m + 1 }; return out.joinToString(", ") }
    fun numbers(t: String): Set<Int> = Regex("(\\d+)(?:\\s*[-–—]\\s*(\\d+))?").findAll(t).flatMap { m -> val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull() ?: a; if (b - a in 0..3000) a..b else a..a }.toSet()

    class Session(val n: Int, val title: String, val pages: Set<Int>, val talks: Set<Int>)
    /** "SESSION 3 | Digital payments | pages 12-46 | L2, L3" and "OTHER | pages 1-8". */
    fun sorted(answer: String): List<Session> = answer.split('\n').mapNotNull { row ->
        val f = row.replace("**", "").trim().trimStart('-', '*', ' ').split('|').map { it.trim() }; val head = f[0].uppercase()
        val n = if (head.startsWith("OTHER")) 0 else Regex("^SESSION\\s+(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
        val rest = f.drop(1); val title = if (n == 0) "" else rest.firstOrNull()?.takeIf { !it.startsWith("pages", true) } ?: ""
        val pages = HashSet<Int>(); val talks = HashSet<Int>()
        for (p in rest.drop(if (title.isEmpty()) 0 else 1)) { if (p.startsWith("page", true)) pages += numbers(p); else Regex("L(\\d+)").findAll(p).forEach { talks += it.groupValues[1].toInt() } }
        Session(n, title, pages, talks) }

    /**
     * Gives every page a session: what was decided before stays, then what the answer says, and a page nobody mentioned goes with the one before it in the same [deck].
     * [had] is null for a page that is new.
     */
    fun settle(had: List<Int?>, deck: List<String>, said: List<Session>): List<Int> {
        val by = HashMap<Int, Int>(); for (s in said) for (p in s.pages) by.putIfAbsent(p, s.n); val out = ArrayList<Int>()
        for (n in had.indices) out.add(had[n] ?: by[n + 1] ?: -1)
        for (n in out.indices) if (out[n] < 0 && n > 0 && deck[n] == deck[n - 1]) out[n] = out[n - 1]
        for (n in out.indices.reversed()) if (out[n] < 0 && n + 1 < out.size && deck[n] == deck[n + 1]) out[n] = out[n + 1]
        return out.map { it.coerceAtLeast(0) }
    }

    // ---- notes with their sources

    /** Where a line comes from: page [page] of the note, or moment [at] of lecture [talk]; with neither it is the AI's own. */
    data class Src(val page: Int = 0, val talk: Int = 0, val at: Long = 0) { val own get() = page == 0 && talk == 0 }
    class Row(val line: Lesson.Line, val from: List<Src>)

    private val TAIL = Regex("""\s*\{\s*((?:\+|p\s*\d+|L\s*\d+(?:\s+[\d:]+)?)(?:\s*[,;]\s*(?:\+|p?\s*\d+|L\s*\d+(?:\s+[\d:]+)?))*)\s*\}\s*""", RegexOption.IGNORE_CASE)
    private fun ms(t: String) = t.split(':').fold(0L) { a, x -> a * 60 + (x.toLongOrNull() ?: 0) } * 1000

    fun row(line: String): Row? {
        val from = LinkedHashSet<Src>(); val bare = TAIL.replace(line) { m -> for (p in m.groupValues[1].split(',', ';')) { val q = p.trim()
            when { q == "+" -> from.add(Src()); q.startsWith("L", true) -> { val f = q.drop(1).trim().split(Regex("\\s+")); from.add(Src(talk = f[0].toIntOrNull() ?: 0, at = ms(f.getOrElse(1) { "0" }))) }
                else -> Regex("\\d+").find(q)?.let { from.add(Src(page = it.value.toInt())) } } }
            if (m.range.last >= line.length - 1) "" else " " }.trimEnd()
        // The mark may stand inside a flow's bracket or after it; both are taken out above.
        if (bare.isBlank() || bare.trim().startsWith("```") || bare.trim() == "---") return null
        val l = Lesson.loose(bare).firstOrNull() ?: return null; return Row(l, from.toList())
    }
    fun rows(t: String): List<Row> = t.split('\n').mapNotNull(::row)
    fun pack(l: List<Row>) = l.joinToString("\n") { r -> Lesson.write(r.line).substringAfter(" | ") + mark(r.from) }
    private fun mark(l: List<Src>) = if (l.isEmpty()) "" else l.joinToString(", ", " {", "}") { if (it.page > 0) "p${it.page}" else if (it.talk > 0) "L${it.talk} ${Talk.clock(it.at)}" else "+" }

    // ---- cutting pictures out cleanly

    /**
     * Moves the edges of a box to where the page is empty. [dark] says how different a pixel is from the page around it, 0 to 255, in a picture [w] by [h].
     * An edge that cuts through something moves out, at most [far] of the page; one standing in empty space moves in until it meets something.
     */
    fun snap(f: Fig, w: Int, h: Int, far: Double = .05, dark: (Int, Int) -> Int): Fig {
        var l = f.l * w / 1000; var r = (f.r * w / 1000).coerceAtMost(w - 1); var t = f.t * h / 1000; var b = (f.b * h / 1000).coerceAtMost(h - 1)
        fun row(y: Int, a: Int, z: Int) = (a..z).any { dark(it, y) > 40 }
        fun col(x: Int, a: Int, z: Int) = (a..z).any { dark(x, it) > 40 }
        val dx = (w * far).toInt(); val dy = (h * far).toInt()
        fun edge(from: Int, out: Int, most: Int, inner: Int, busy: (Int) -> Boolean): Int {
            if (busy(from)) { for (k in 1..most) { val p = from + out * k; if (!inside(p, out, w, h)) return from + out * (k - 1); if (!busy(p)) return p }; return from }
            var p = from; var k = 0; while (k++ < inner && !busy(p - out)) p -= out; return p
        }
        t = edge(t, -1, dy, (b - t) / 3) { y -> y in 0 until h && row(y, l, r) }; b = edge(b, 1, dy, (b - t) / 3) { y -> y in 0 until h && row(y, l, r) }
        l = edge(l, -1, dx, (r - l) / 3) { x -> x in 0 until w && col(x, t, b) }; r = edge(r, 1, dx, (r - l) / 3) { x -> x in 0 until w && col(x, t, b) }
        // Axis labels, a legend or a caption stand close by, with a little empty space between: a thin band like that belongs to the picture. A paragraph doesn't.
        fun band(from: Int, out: Int, size: Int, busy: (Int) -> Boolean): Int { val gap = size * 35 / 1000; val most = size * 65 / 1000; var p = from; var k = 0
            while (k++ <= gap && p in 0 until size && !busy(p)) p += out; if (p !in 0 until size || k > gap + 1) return from
            val start = p; while (p in 0 until size && busy(p)) { p += out; if (abs(p - start) > most) return from }; return p.coerceIn(0, size - 1) }
        b = band(b, 1, h) { y -> row(y, l, r) }; t = band(t, -1, h) { y -> row(y, l, r) }; l = band(l, -1, w) { x -> col(x, t, b) }; r = band(r, 1, w) { x -> col(x, t, b) }
        // A little air around it, as far as it is empty.
        val m = max(2, w / 160)
        for (k in 1..m) { if (t > 0 && !row(t - 1, l, r)) t--; if (b < h - 1 && !row(b + 1, l, r)) b++; if (l > 0 && !col(l - 1, t, b)) l--; if (r < w - 1 && !col(r + 1, t, b)) r++ }
        return Fig(l * 1000 / w, t * 1000 / h, ((r + 1).coerceAtMost(w)) * 1000 / w, ((b + 1).coerceAtMost(h)) * 1000 / h, f.what)
    }
    private fun inside(p: Int, out: Int, w: Int, h: Int) = p >= 0 && p < max(w, h)

    /** How many pages are read at a time. */
    fun <T> batches(l: List<T>, size: Int): List<List<T>> = l.chunked(size)

    /** A page's old and new [far] sums: what the notes of a session were made of. */
    fun sum(parts: List<String>): String { var h = 1125899906842597L; for (p in parts.sorted()) for (c in "$p;") h = 31 * h + c.code; return java.lang.Long.toHexString(h) }
}
