package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The AI notes of a subject: what each page says, which session it belongs to, and notes with the places they came from. */
object Book {
    /** A picture worth keeping on a page, in thousandths of its width and height. */
    class Fig(val l: Int, val t: Int, val r: Int, val b: Int, val what: String)
    /** What one page says, as the service wrote it down. */
    class Leaf(val kind: String, val session: Int, val title: String, val figs: List<Fig>, val text: String, val chapter: String = "")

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
        var kind = "page"; var session = 0; var title = ""; var chapter = ""; val figs = ArrayList<Fig>(); val rows = t.split('\n'); var n = 0
        while (n < rows.size) { val r = rows[n].trim(); val key = r.substringBefore(':').trim().lowercase(); val v = r.substringAfter(':', "").trim()
            when { r.isEmpty() -> Unit
                key == "kind" -> kind = v.lowercase().substringBefore(' ').ifEmpty { "page" }.let { if (it == "unread") "empty" else it }; key == "session" -> session = Regex("\\d+").find(v)?.value?.toIntOrNull()?.takeIf { it in 1..200 } ?: 0
                key == "title" -> title = v; key == "chapter" -> chapter = v; key == "figure" -> fig(v)?.let(figs::add)
                key == "text" -> { val rest = (listOf(v) + rows.drop(n + 1)).joinToString("\n").trim(); return Leaf(kind, session, title, figs, rest, chapter) }
                else -> return Leaf(kind, session, title, figs, rows.drop(n).joinToString("\n").trim(), chapter) }
            n++ }
        return Leaf(kind, session, title, figs, "", chapter)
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

    /** Sessions whose number nobody knows are counted from here on; the number is never shown. */
    const val LOOSE = 1000
    /** Session [n] of the course, 0 for what belongs to none, or -1 for one without a number. [doubt]: the place is only a guess. */
    class Session(val n: Int, val title: String, val pages: Set<Int>, val talks: Set<Int>, val guest: Boolean = false, val doubt: Boolean = false)
    /** "SESSION 3 | Digital payments | pages 12-46 | L2, L3", "SESSION ? | Lending | pages 50-60", "GUEST ? | A banker's view | L4 | unsure" and "OTHER | pages 1-8". */
    fun sorted(answer: String): List<Session> = answer.split('\n').mapNotNull { row ->
        val f = row.replace("**", "").trim().trimStart('-', '*', ' ').split('|').map { it.trim() }; val head = f[0].uppercase(); val guest = head.startsWith("GUEST")
        val n = if (head.startsWith("OTHER")) 0 else if (!guest && !head.startsWith("SESSION")) return@mapNotNull null else Regex("^\\w+\\s+(\\d+)").find(head)?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 } ?: -1
        val rest = f.drop(1)
        fun data(t: String) = t.startsWith("page", true) || Regex("^(L\\d+[ ,]*)+$").matches(t) || t.equals("unsure", true)
        val title = if (n == 0) "" else rest.firstOrNull()?.takeIf { !data(it) } ?: ""
        val pages = HashSet<Int>(); val talks = HashSet<Int>()
        for (p in rest.drop(if (title.isEmpty()) 0 else 1)) { if (p.startsWith("page", true)) pages += numbers(p); else Regex("L(\\d+)").findAll(p).forEach { talks += it.groupValues[1].toInt() } }
        Session(n, title, pages, talks, guest, rest.any { it.equals("unsure", true) }) }

    /** The session or lecture number in a file's name: "AoFS L7", "Session-12 slides", "lec_03". Null when there is none to be sure of. */
    fun numbered(name: String): Int? = Regex("(?i)(?<![a-z])(?:session|sess|lecture|lect|lec|class|s|l)[ _.#-]*0*(\\d{1,2})(?![\\d.])(?!\\s*[-–&+]\\s*\\d)").findAll(name).map { it.groupValues[1].toInt() }.toList().singleOrNull()?.takeIf { it in 1..60 }

    /** A chapter of a book: its number, 0 for none, and the page it begins on. */
    class Chapter(val n: Int, val title: String, val from: Int)
    private val WORDS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
    /** A chapter's number, however it is written: "3", "VI", "Seven". 0 when there is none. */
    fun figure(t: String): Int { val w = t.trim().lowercase().replace(Regex("^(chapter|part|ch\\.)\\s+"), "").split(Regex("[^\\p{L}\\p{N}]+")).firstOrNull { it.isNotEmpty() } ?: return 0; w.toIntOrNull()?.let { return it }; WORDS.indexOf(w).let { if (it >= 0) return it + 1 }
        if (!Regex("(?=.)(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})").matches(w)) return 0; val v = w.map { when (it) { 'i' -> 1; 'v' -> 5; 'x' -> 10; 'l' -> 50; else -> 100 } }; return v.indices.sumOf { k -> if (k + 1 < v.size && v[k] < v[k + 1]) -v[k] else v[k] } }
    /** "3 | The rule of three" when a page's own text begins a chapter, "" otherwise. */
    fun begins(text: String): String { val l = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(4); val n = l.indexOfFirst { Regex("(?i)^chapter\\s+\\w+\\b.{0,80}$").matches(it) && figure(it) > 0 }; if (n < 0) return ""
        val rest = l[n].replace(Regex("(?i)^chapter\\s+\\w+[\\s.:–-]*"), ""); return "${figure(l[n])} | ${rest.ifEmpty { l.getOrNull(n + 1)?.take(70) ?: "" }}" }
    /** A printed line: its text, and where it begins and how tall it is, as parts of its page. */
    class Print(val text: String, val top: Float, val h: Float)
    /**
     * The numbered chapters whose headings are printed on [pages], given with their number. A heading may run over several large lines,
     * stand alone at the foot of a page with its name on the next one, or only be called "Chapter Six (THEORY)".
     */
    fun headings(pages: List<Pair<Int, List<Print>>>): List<Chapter> { val out = ArrayList<Chapter>(); val start = Regex("(?i)^(?:chapter|ch\\.)\\s+(\\w+)\\b\\s*(\\([^)]*\\))?\\s*[:.–—-]*\\s*(.*)$")
        pages.forEachIndexed { at, (n, l) -> val usual = l.map { it.h }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }; val hits = l.indices.filter { k -> start.find(l[k].text.trim())?.let { figure(it.groupValues[1]) in 1..99 } == true }
            // A page with many of them is the table of contents.
            if (hits.size > 2) return@forEachIndexed
            for (k in hits) { val m = start.find(l[k].text.trim())!!; val large = l[k].h > usual * 1.22f; val rest = m.groupValues[3].trim(); if (!large && rest.isNotEmpty() && (rest[0].isLowerCase() || rest.length > 70 || l.size > 6 && k > 2)) continue
                val name = ArrayList<String>(); if (rest.isNotEmpty()) name.add(rest); var q = k + 1; if (large) while (q < l.size && name.size < 5 && l[q].h > l[k].h * .72f && l[q].h > usual * 1.12f) name.add(l[q++].text.trim())
                // Nothing follows on this page: the chapter and its name are on the next one.
                val next = pages.getOrNull(at + 1); val alone = l.size - k <= 1 && next != null
                if (name.isEmpty()) { val o = if (alone) next!!.second else l.drop(k + 1); val mid = (if (alone) next!!.second else l).map { it.h }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }; val big = o.take(3).firstOrNull { it.h > mid * 1.22f }; if (big != null) { val f = o.indexOf(big); var z = f; while (z < o.size && name.size < 4 && o[z].h > big.h * .8f) name.add(o[z++].text.trim()) } }
                val t = name.joinToString(" ").replace(Regex("(?<=\\p{L})- (?=\\p{L})"), "-").ifEmpty { m.groupValues[2].trim('(', ')', ' ').lowercase().replaceFirstChar { it.uppercase() } }
                out.add(Chapter(figure(m.groupValues[1]), t, if (alone && k > 0) next!!.first else n)) } }
        // Numbers only go up: the longest row that does is kept.
        if (out.isEmpty()) return out; val best = IntArray(out.size) { 1 }; val from = IntArray(out.size) { -1 }
        for (i in out.indices) for (j in 0 until i) if (out[j].n < out[i].n && out[j].from < out[i].from && best[j] + 1 > best[i]) { best[i] = best[j] + 1; from[i] = j }
        var i = best.indices.maxByOrNull { best[it] }!!; val row = ArrayList<Chapter>(); while (i >= 0) { row.add(0, out[i]); i = from[i] }; return row }
    /** Chapters found by asking, set right by the printed headings in [sure]. Without those, numbers that go down are no chapters. */
    fun straight(found: List<Chapter>, sure: List<Chapter>): List<Chapter> { if (sure.size > 1) return (sure + found.filter { f -> f.n == 0 && (f.from < sure[0].from || f.from > sure.last().from + 1) }).sortedBy { it.from }
        val out = ArrayList<Chapter>(); for ((k, c) in found.withIndex()) if (c.n == 0 || found.drop(k + 1).none { it.n in 1 until c.n } && out.none { it.n >= c.n }) out.add(c); return out }

    /** "CHAPTER <number> | <name> | page 23" and "OTHER | pages 1-4". The second is what belongs to no chapter. */
    fun chapters(t: String): Pair<List<Chapter>, Set<Int>> { val out = ArrayList<Chapter>(); val rest = HashSet<Int>()
        for (row in t.split('\n')) { val f = row.replace("**", "").trim().trimStart('-', '*', ' ').split('|').map { it.trim() }; if (f.size < 2) continue; if (f[0].startsWith("OTHER", true)) { rest += numbers(f.drop(1).joinToString(", ")); continue }
            if (!f[0].startsWith("CHAPTER", true) || f.size < 3) continue; val at = numbers(f.last()).minOrNull() ?: continue; out.add(Chapter(figure(f[0]), f.subList(1, f.size - 1).joinToString(" | ").replace(Regex("(?i)^chapter\\s+\\w+\\s*[:.–-]\\s*"), ""), at)) }
        return out.distinctBy { it.from }.sortedBy { it.from } to rest }

    /** What the outline plans: its sessions, and how the course is examined. */
    class Plan(val sessions: List<Planned>, val tests: List<Test>) { fun of(n: Int) = sessions.find { it.n == n } }
    /** The planned session with practically this title, if only one has it. Sometimes a topic is taken from the plan, but not its number. */
    fun meant(title: String, l: List<Planned>): Planned? { fun words(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        val w = words(title); if (w.isEmpty()) return null
        return l.filter { p -> val o = words(p.title); o.isNotEmpty() && o.intersect(w).size >= .7 * o.union(w).size }.singleOrNull() }
    class Planned(val n: Int, val title: String, val guest: Boolean)
    /** [from] and [to] are the sessions it covers, 0 when that isn't said. */
    class Test(val name: String, val weight: String, val from: Int, val to: Int, val minutes: Int, val about: String)
    fun plan(t: String): Plan { val s = ArrayList<Planned>(); val x = ArrayList<Test>()
        for (row in t.split('\n')) { // Also "SESSION | 3 | Title", "SESSION 3: Title", "3 | Title" and "3. Title".
            val f = row.replace("**", "").trim().trimStart('-', '*', '|', ' ').replace(Regex("(?i)^(SESSION|GUEST)\\s*\\|\\s*(\\d+)"), "$1 $2").replace(Regex("(?i)^(SESSION|GUEST)\\s+(\\d+)\\s*[:.–-]\\s*"), "$1 $2 | ").replace(Regex("^(\\d+)\\s*[|:.)]\\s*"), "SESSION $1 | ").split('|').map { it.trim() }; val n = Regex("\\d+").find(f[0])?.value?.toIntOrNull()
            if (f[0].startsWith("SESSION", true) || f[0].startsWith("GUEST", true)) { if (n != null && n in 1..200 && f.size > 1 && f[1].isNotEmpty()) s.add(Planned(n, f[1], f[0].startsWith("GUEST", true))) }
            else if (f[0].startsWith("TEST", true) && f.size > 1) { val r = f.drop(2).firstNotNullOfOrNull { Regex("^sessions?\\s*(\\d+)(?:\\s*(?:-|–|to)\\s*(\\d+))?", RegexOption.IGNORE_CASE).find(it) }; val a = r?.groupValues?.get(1)?.toInt() ?: 0
                // A test "after session 4" covers what was before it.
                val after = if (r == null) f.drop(2).firstNotNullOfOrNull { Regex("(?i)after (?:the )?(?:session (\\d+)|(\\d+)(?:st|nd|rd|th)? session)").find(it) }?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.toInt() } else null
                x.add(Test(f[1], f.getOrElse(2) { "" }.takeIf { Regex("\\d").containsMatchIn(it) } ?: "", if (after != null) 1 else a, after ?: r?.groupValues?.get(2)?.toIntOrNull() ?: a, f.firstNotNullOfOrNull { Regex("(\\d+)\\s*min", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.toInt() } ?: 0, f.getOrElse(5) { "" })) } }
        return Plan(s.distinctBy { it.n }.sortedBy { it.n }, x) }

    /** Lines "1002 = 5": sessions without a number that turned out to be planned ones. */
    fun matched(t: String): Map<Int, Int> = Regex("(?m)^\\W*(\\d{4,})\\s*=\\s*(\\d+)\\b").findAll(t).associate { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

    /**
     * Gives every page a session: what was decided before stays, then what the answer says, and a page nobody mentioned goes with the one before it in the same [deck].
     * [had] is null for a page that is new. The numbers in [said] must be settled before.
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
        if (bare.isBlank() || bare.startsWith("@@") || bare.trim().startsWith("```") || bare.trim() == "---") return null
        val l = Lesson.loose(bare).firstOrNull() ?: return null; return Row(l, from.toList())
    }
    /** Page numbers move when pages are added, so behind the notes stands which page each number meant: "@@ p12=id, L1=id". */
    fun where(l: List<Row>, id: (Src) -> String?): String = l.flatMap { it.from }.filter { !it.own }.map { Src(it.page, it.talk) }.distinct().mapNotNull { s -> id(s)?.let { "${name(s)}=$it" } }.let { if (it.isEmpty()) "" else "\n@@ " + it.joinToString(", ") }
    private fun name(s: Src) = if (s.page > 0) "p${s.page}" else "L${s.talk}"
    /** The notes, each line with the ids of the pages and lectures it came from: "p:id" or "s:id:ms". Notes without that list ask [now]. */
    fun sourced(t: String, now: (Src) -> String?): List<Pair<Row, List<String>>> { val out = ArrayList<Pair<Row, List<String>>>(); val wait = ArrayList<Row>()
        fun flush(m: Map<String, String>?) { for (r in wait) out.add(r to r.from.filter { !it.own }.mapNotNull { s -> (if (m != null) m[name(s)] else now(s))?.let { if (s.page > 0) "p:$it" else "s:$it:${s.at}" } }); wait.clear() }
        for (x in t.split('\n')) if (x.startsWith("@@")) flush(x.drop(2).split(',').mapNotNull { p -> p.trim().split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()) else row(x)?.let(wait::add)
        flush(null); return out }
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
