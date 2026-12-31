package com.aakash.infinitenotes.core

/** Notes of a lecture, line by line. The service writes one note on each line, "12:30 | # Topic"; assets/live.txt tells it how. */
object Lesson {
    enum class Kind { TOPIC, PART, POINT, DETAIL, TERM, MATHS, ASK, EXAM, TASK, FLOW, GRAPH, PHOTO, TEXT }
    /** One note. A photo with number 0 is a gap: a picture is wanted there. */
    class Line(val at: Long, val kind: Kind, val text: String, val photo: Int = 0) {
        val gap get() = kind == Kind.PHOTO && photo == 0
        override fun equals(other: Any?) = other is Line && other.at == at && other.kind == kind && other.text == text && other.photo == photo
        override fun hashCode() = text.hashCode() * 31 + at.hashCode()
        override fun toString() = write(this)
    }

    /** How far back the live notes may still be rewritten. */
    const val BACK = 10

    private val TIME = Regex("""^\s*(?:\d+>\s*)?\[?((?:\d+:)?\d{1,3}:\d{2})]?\s*\|\s*(.+)$""")
    private val PICTURE = Regex("""^\[\s*photo\s*(\d*)\s*[:|]?\s*(.*?)]?$""", RegexOption.IGNORE_CASE)
    private fun ms(t: String) = t.split(':').fold(0L) { a, x -> a * 60 + x.toLong() } * 1000

    fun read(line: String): Line? {
        val m = TIME.find(line) ?: return null; val at = ms(m.groupValues[1]); val t = m.groupValues[2].trim().replace("**", "")
        fun made(k: Kind, s: String) = s.trim().let { if (it.isEmpty()) null else Line(at, k, it) }
        return when {
            t.startsWith("##") -> made(Kind.PART, t.trimStart('#')); t.startsWith("#") -> made(Kind.TOPIC, t.drop(1))
            t.startsWith("--") -> made(Kind.DETAIL, t.drop(2)); t.startsWith("- ") || t.startsWith("* ") || t.startsWith("• ") -> made(Kind.POINT, t.drop(1))
            t.startsWith("!") -> made(Kind.TERM, t.drop(1)); t.startsWith("?") -> made(Kind.ASK, t.drop(1)); t.startsWith(">") -> made(Kind.EXAM, t.drop(1)); t.startsWith("~") -> made(Kind.TASK, t.drop(1))
            t.startsWith("$") -> made(Kind.MATHS, t.trim('$', ' '))
            t.startsWith("[flow", true) -> made(Kind.FLOW, t.drop(5).removeSuffix("]"))?.takeIf { Flow.of(it.text) != null }
            t.startsWith("[graph", true) -> made(Kind.GRAPH, t.drop(6).removeSuffix("]"))?.takeIf { Plot.of(it.text) != null }
            t.startsWith("[photo", true) -> PICTURE.find(t)?.let { p -> Line(at, Kind.PHOTO, p.groupValues[2].trim(), p.groupValues[1].toIntOrNull() ?: 0) }
            t.startsWith("= ") -> made(Kind.TEXT, t.drop(1))
            t.startsWith("[") && !t.startsWith("[p") && !t.startsWith("[L") && !t.startsWith("[N") -> null
            else -> made(Kind.POINT, t)
        }
    }

    fun write(l: Line): String = Talk.clock(l.at) + " | " + when (l.kind) {
        Kind.TOPIC -> "# ${l.text}"; Kind.PART -> "## ${l.text}"; Kind.POINT -> "- ${l.text}"; Kind.DETAIL -> "-- ${l.text}"; Kind.TERM -> "! ${l.text}"; Kind.MATHS -> "$ ${l.text}"
        Kind.ASK -> "? ${l.text}"; Kind.EXAM -> "> ${l.text}"; Kind.TASK -> "~ ${l.text}"; Kind.FLOW -> "[flow ${l.text}]"; Kind.GRAPH -> "[graph ${l.text}]"; Kind.TEXT -> "= ${l.text}"; Kind.PHOTO -> if (l.photo == 0) "[photo ${l.text}]" else "[photo ${l.photo} ${l.text}]" }

    /** Lines without times, as they come when it is not about a lecture. */
    fun loose(t: String) = t.trim().removePrefix("```").removeSuffix("```").trim().split('\n').filter { it.isNotBlank() && it.trim() != "---" }.mapNotNull { read(if (TIME.containsMatchIn(it)) it else "0:00 | ${it.trim()}") }.filter { !it.gap }
    fun unpack(t: String) = t.split('\n').mapNotNull(::read)
    fun pack(l: List<Line>) = l.joinToString("\n") { write(it) }

    /** What the service is shown of the notes so far: numbered, so that it can say from where to rewrite. */
    fun numbered(l: List<Line>) = if (l.isEmpty()) "(nothing yet)" else l.mapIndexed { n, x -> "${n + 1}> ${write(x)}" }.joinToString("\n")

    /** The notes after an [answer] that starts with NEXT, "FROM 17" or NONE. Null when it makes no sense. */
    fun go(notes: List<Line>, answer: String, from: Long, to: Long): List<Line>? {
        val rows = answer.trim().removePrefix("```").removeSuffix("```").trim().split('\n'); val head = rows.first().trim().uppercase()
        if (head.startsWith("NONE")) return notes
        val fresh = rows.mapNotNull(::read); if (fresh.isEmpty()) return null
        val back = Regex("""^FROM\s+(\d+)""").find(head)?.groupValues?.get(1)?.toInt()
        val keep = if (back == null) notes else notes.take(maxOf(back - 1, notes.size - BACK, 0).coerceAtMost(notes.size))
        // Times outside this part are slips.
        val low = if (back == null) from else keep.lastOrNull()?.at ?: 0L
        return keep + fresh.map { Line(it.at.coerceIn(low, maxOf(low, to)), it.kind, it.text, it.photo) }
    }

    /** Puts photos back that a rewrite lost, and leaves each only once. [have] are the notes as they are now, [known] the numbers that exist. */
    fun settle(notes: List<Line>, have: List<Line>, known: Set<Int>): List<Line> {
        val out = notes.filterTo(ArrayList()) { it.kind != Kind.PHOTO || it.photo == 0 || it.photo in known }
        for (n in known) { val at = out.indexOfLast { it.photo == n }; if (at >= 0) for (k in at - 1 downTo 0) if (out[k].photo == n) out.removeAt(k) }
        for (l in have) if (l.photo > 0 && l.photo in known && out.none { it.photo == l.photo }) place(out, l)
        return out
    }

    /** Puts a line where its time says. */
    fun place(l: MutableList<Line>, line: Line) { l.add(l.indexOfLast { it.at <= line.at } + 1, line) }

    /** A photo was taken: it fills the gap it was meant for, or the one asked for a moment ago, or stands where it was taken. */
    fun photo(notes: List<Line>, n: Int, at: Long, gap: Line? = null): List<Line> {
        val out = ArrayList(notes); val k = if (gap != null) out.indexOf(gap) else out.indexOfLast { it.gap && at - it.at in -5000..240_000 }
        if (k >= 0) out[k] = Line(out[k].at, Kind.PHOTO, out[k].text, n) else place(out, Line(at, Kind.PHOTO, "", n)); return out
    }

    /** The parts in which a long lecture is finished: from paragraph to paragraph, none much longer than [most]. */
    fun <T> parts(l: List<T>, most: Long, at: (T) -> Long): List<List<T>> {
        if (l.isEmpty()) return emptyList(); val long = at(l.last()) - at(l.first()); val n = maxOf(1, Math.ceil(long / most.toDouble()).toInt()); val step = long / n + 1
        return l.groupBy { ((at(it) - at(l.first())) / step).toInt() }.toSortedMap().values.toList()
    }

    /** The first line of the last request, "TITLE ...". */
    fun title(t: String) = Regex("""(?m)^\s*TITLE:?\s+(.+)$""").find(t)?.groupValues?.get(1)?.trim()?.take(80) ?: ""

    /** As plain text, for copying. */
    fun plain(l: List<Line>): String { val b = StringBuilder()
        for (x in l) when (x.kind) {
            Kind.TOPIC -> b.append(if (b.isEmpty()) "" else "\n").append(x.text.uppercase()).append('\n'); Kind.PART -> b.append(x.text).append('\n'); Kind.POINT -> b.append("• ").append(x.text).append('\n'); Kind.DETAIL -> b.append("   – ").append(x.text).append('\n')
            Kind.MATHS -> b.append("\\[").append(x.text).append("\\]\n"); Kind.ASK -> { val (q, a) = ask(x.text); b.append("Q: ").append(q).append('\n'); if (a.isNotEmpty()) b.append("A: ").append(a).append('\n') }
            Kind.TERM, Kind.EXAM, Kind.TEXT -> b.append(x.text).append('\n'); Kind.TASK -> b.append("☐ ").append(x.text).append('\n'); Kind.FLOW -> b.append(x.text.split('|').joinToString("\n") { it.trim().replace("->", "→") }).append('\n')
            Kind.GRAPH -> b.append(x.text.substringBefore('|').trim()).append('\n'); Kind.PHOTO -> if (x.photo > 0 && x.text.isNotEmpty()) b.append("(").append(x.text).append(")\n") }
        return b.toString().trim() }
    fun ask(t: String): Pair<String, String> = t.split("=>", limit = 2).let { it[0].trim() to (it.getOrNull(1)?.trim() ?: "") }
}

/** Boxes and arrows, as they were described. */
class Flow(val title: String, val names: List<String>, val links: List<Triple<Int, Int, String>>) {
    companion object {
        /** "Title | A -> B : how | B -> C". Null when there is nothing to draw. */
        fun of(t: String): Flow? {
            val f = t.split('|').map { it.trim() }; val names = ArrayList<String>(); val links = ArrayList<Triple<Int, Int, String>>()
            fun at(s: String) = names.indexOfFirst { it.equals(s, true) }.let { if (it >= 0) it else { names.add(s); names.size - 1 } }
            for (p in if ("->" in f[0]) f else f.drop(1)) { val s = p.split("->").map { it.trim() }.filter { it.isNotEmpty() }; if (s.size < 2) continue
                val how = s.last().substringAfter(" : ", s.last().substringAfter(": ", "")).trim(); val all = s.dropLast(1) + s.last().substringBefore(" : ").substringBefore(": ").trim()
                for (n in 1 until all.size) { val a = at(all[n - 1]); val b = at(all[n]); if (a != b && links.none { it.first == a && it.second == b }) links.add(Triple(a, b, if (n == all.size - 1) how else "")) } }
            return if (links.isEmpty() || names.size > 14) null else Flow(if ("->" in f[0]) "" else f[0], names, links)
        }
    }
}

/** Curves between two axes. */
class Plot(val title: String, val x: String, val y: String, val curves: List<Curve>) {
    class Curve(val name: String, val pts: List<Pair<Double, Double>>, val dot: Boolean)
    companion object {
        private val PT = Regex("""\(?\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)?""")
        fun of(t: String): Plot? {
            val f = t.split('|').map { it.trim() }; var x = ""; var y = ""; val c = ArrayList<Curve>()
            for (p in f.drop(1)) { val name = p.substringBefore(':').trim(); val rest = p.substringAfter(':', "").trim()
                if (name.equals("x", true)) x = rest else if (name.equals("y", true)) y = rest else { val pts = PT.findAll(rest).map { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }.toList(); val dot = name.startsWith("point ", true)
                    if (pts.size >= 2 && !dot || dot && pts.isNotEmpty()) c.add(Curve(if (dot) name.drop(6).trim() else name, if (dot) pts.take(1) else pts.take(40), dot)) } }
            return if (c.isEmpty()) null else Plot(f[0], x, y, c)
        }
    }
}

/** A drawing made of lines and words, for the panel as well as for the page. */
class Art(val w: Float, val h: Float, val lines: List<Line>, val words: List<Word>) {
    /** [tone] counts colours: 0 ink, 1 blue, 2 orange, 3 green, 4 red, 5 violet, 9 grey. */
    class Line(val x: FloatArray, val y: FloatArray, val tone: Int, val width: Float, val fill: Boolean = false)
    /** [x] and [y] are its top left corner. */
    class Word(val text: String, val x: Float, val y: Float, val size: Float, val tone: Int)

    companion object {
        private const val ROW = 1.24f

        /** [measure] tells how wide words are at a size. */
        fun wrap(t: String, size: Float, most: Float, measure: (String, Float) -> Float): List<String> {
            val out = ArrayList<String>(); var now = ""
            for (w in t.split(' ').filter { it.isNotEmpty() }) { val next = if (now.isEmpty()) w else "$now $w"; if (now.isNotEmpty() && measure(next, size) > most) { out.add(now); now = w } else now = next }
            if (now.isNotEmpty()) out.add(now); return out
        }

        private fun tip(x0: Float, y0: Float, x1: Float, y1: Float, tone: Int, s: Float, w: Float): Line { val d = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(.01f); val ux = (x1 - x0) / d; val uy = (y1 - y0) / d
            return Line(floatArrayOf(x1 - ux * s - uy * s * .55f, x1, x1 - ux * s + uy * s * .55f), floatArrayOf(y1 - uy * s + ux * s * .55f, y1, y1 - uy * s - ux * s * .55f), tone, w) }

        private fun box(l: Float, t: Float, r: Float, b: Float, c: Float): Pair<FloatArray, FloatArray> { val x = ArrayList<Float>(); val y = ArrayList<Float>()
            for ((k, p) in listOf(r - c to t + c, r - c to b - c, l + c to b - c, l + c to t + c).withIndex()) for (n in 0..5) { val a = Math.toRadians(-90.0 + k * 90 + n * 18); x.add(p.first + c * Math.cos(a).toFloat()); y.add(p.second + c * Math.sin(a).toFloat()) }
            x.add(x[0]); y.add(y[0]); return x.toFloatArray() to y.toFloatArray() }

        /** Boxes in rows, each below what leads to it; or in columns when that fits in [most]. */
        fun flow(f: Flow, most: Float, size: Float, measure: (String, Float) -> Float): Art {
            val n = f.names.size
            // Links that would lead back up are turned round for the layout only.
            val out = Array(n) { ArrayList<Int>() }; val back = HashSet<Pair<Int, Int>>(); val state = IntArray(n)
            for ((a, b, _) in f.links) out[a].add(b)
            fun walk(v: Int) { state[v] = 1; for (u in out[v]) if (state[u] == 1) back.add(v to u) else if (state[u] == 0) walk(u); state[v] = 2 }
            for (v in 0 until n) if (state[v] == 0 && f.links.none { it.second == v }) walk(v); for (v in 0 until n) if (state[v] == 0) walk(v)
            val ways = f.links.map { (a, b, how) -> if (a to b in back) Triple(b, a, how) else Triple(a, b, how) }.distinctBy { it.first to it.second }
            val row = IntArray(n); repeat(n) { for ((a, b, _) in ways) if (row[b] < row[a] + 1) row[b] = row[a] + 1 }
            // A box nothing leads to stands just above the first one it leads to.
            for (v in 0 until n) if (ways.none { it.second == v }) row[v] = (ways.filter { it.first == v }.minOfOrNull { row[it.second] } ?: 1) - 1
            val rows = List(row.max() + 1) { ArrayList<Int>() }; val at = ArrayList<Int>(); for (v in 0 until n) { rows[row[v]].add(v); at.add(row[v]) }
            // Long links pass through empty places in the rows between.
            val chains = ways.map { (a, b, how) -> val c = arrayListOf(a); for (r in row[a] + 1 until row[b]) { val d = at.size; at.add(r); rows[r].add(d); c.add(d) }; c.add(b); c to how }
            val near = Array(at.size) { ArrayList<Int>() }; for ((c, _) in chains) for (k in 1 until c.size) { near[c[k]].add(c[k - 1]); near[c[k - 1]].add(c[k]) }
            repeat(6) { pass -> for (r in if (pass % 2 == 0) rows.indices else rows.indices.reversed()) { val side = if (pass % 2 == 0) r - 1 else r + 1; if (side !in rows.indices) continue
                val place = rows[r].associateWith { v -> near[v].filter { at[it] == side }.let { l -> if (l.isEmpty()) rows[r].indexOf(v).toDouble() else l.map { rows[side].indexOf(it) }.average() } }; val s = rows[r].sortedBy { place.getValue(it) }; rows[r].clear(); rows[r].addAll(s) } }

            fun lay(across: Boolean): Art? {
                val pad = size * .7f; val gap = size * 1.3f; val hows = chains.mapNotNull { it.second.ifEmpty { null } }; val widest = rows.maxOf { it.size }
                val step = if (across) size * 2.2f + (hows.maxOfOrNull { h -> wrap(h, size * .8f, size * 8, measure).maxOf { measure(it, size * .8f) } } ?: 0f) else size * (if (hows.isEmpty()) 2.1f else 3.1f)
                val room = if (across) (most - step * (rows.size - 1)) / rows.size else (most - gap * (widest - 1)) / widest; if (across && room < size * 6.5f) return null
                val limit = minOf(room, size * 13) - 2 * pad; val text = Array(at.size) { if (it < n) wrap(f.names[it], size, limit, measure) else emptyList() }
                val bw = FloatArray(at.size) { v -> if (v < n) text[v].maxOf { measure(it, size) } + 2 * pad else size * .5f }; val bh = FloatArray(at.size) { v -> if (v < n) text[v].size * size * ROW + 2 * size * .5f else size * .5f }
                val cx = FloatArray(at.size); val cy = FloatArray(at.size); var down = 0f; var far = 0f
                val span = rows.map { r -> r.sumOf { (if (across) bh[it] else bw[it]).toDouble() }.toFloat() + gap * (r.size - 1) }; val full = span.max()
                for ((k, r) in rows.withIndex()) { val deep = r.maxOf { if (across) bw[it] else bh[it] }; var p = (full - span[k]) / 2
                    for (v in r) { val s = if (across) bh[v] else bw[v]; if (across) { cx[v] = down + deep / 2; cy[v] = p + s / 2 } else { cx[v] = p + s / 2; cy[v] = down + deep / 2 }; p += s + gap }
                    down += deep; far = down; down += step }
                val w = if (across) far else full; val h = if (across) full else far; if (across && w > most + 1) return null
                val lines = ArrayList<Line>(); val words = ArrayList<Word>(); val thin = size * .09f
                val deep = rows.map { r -> r.maxOf { if (across) bw[it] else bh[it] } }; fun side(v: Int) = if (across) cy[v] else cx[v]
                // Links that leave or reach a box on the same side stand beside each other there.
                fun port(v: Int, down: Boolean, k: Int): Float { val l = chains.indices.filter { (if (down) chains[it].first[0] else chains[it].first.last()) == v }.sortedBy { side(if (down) chains[it].first[1] else chains[it].first.let { c -> c[c.size - 2] }) }
                    val room = (if (across) bh[v] else bw[v]) - size * 1.1f; return side(v) + (l.indexOf(k) - (l.size - 1) / 2f) * minOf(size * 1.4f, room / l.size) }
                for ((k, c) in chains.withIndex()) { val ids = c.first; val a = ids[0]; val b = ids.last(); val turned = (ways[k].second to ways[k].first) in back; val s = if (turned) size * .25f else 0f; val t = if (turned) 0f else size * .25f
                    val u = arrayListOf(port(a, true, k)); val d = arrayListOf(if (across) cx[a] + bw[a] / 2 + s else cy[a] + bh[a] / 2 + s)
                    for (v in ids.subList(1, ids.size - 1)) { val m = if (across) cx[v] else cy[v]; u.add(side(v)); d.add(m - deep[at[v]] / 2); u.add(side(v)); d.add(m + deep[at[v]] / 2) }
                    u.add(port(b, false, k)); d.add(if (across) cx[b] - bw[b] / 2 - t else cy[b] - bh[b] / 2 - t)
                    val x = (if (across) d else u).toFloatArray(); val y = (if (across) u else d).toFloatArray(); val e = x.size - 1
                    lines.add(Line(x, y, 9, thin)); lines.add(if (turned) tip(x[1], y[1], x[0], y[0], 9, size * .5f, thin) else tip(x[e - 1], y[e - 1], x[e], y[e], 9, size * .5f, thin))
                    if (c.second.isNotEmpty()) { val z = size * .8f; val l = wrap(c.second, z, if (across) size * 8 else size * 10, measure); val mx = (x[0] + x[1]) / 2; val my = (y[0] + y[1]) / 2; val high = l.size * z * ROW
                        l.forEachIndexed { q, w0 -> val w1 = measure(w0, z); val slope = y[1] - y[0]; val lean = x[1] - x[0]
                            if (across) words.add(Word(w0, if (slope < -size * .3f) mx - w1 - size * .1f else if (slope > size * .3f) mx + size * .1f else mx - w1 / 2, my - high - z * .2f + q * z * ROW, z, 9))
                            else words.add(Word(w0, if (lean < 0) mx - w1 - size * .35f else mx + size * .4f, my - (if (Math.abs(lean) < size * .3f) high / 2 else high * .8f) + q * z * ROW, z, 9)) } } }
                for (v in 0 until n) { val (x, y) = box(cx[v] - bw[v] / 2, cy[v] - bh[v] / 2, cx[v] + bw[v] / 2, cy[v] + bh[v] / 2, size * .5f); lines.add(Line(x, y, 1, size * .1f, true))
                    text[v].forEachIndexed { q, u -> words.add(Word(u, cx[v] - measure(u, size) / 2, cy[v] + (q - text[v].size / 2f) * size * ROW, size, 0)) } }
                // Labels may stand out beyond the boxes.
                val l = minOf(0f, words.minOf { it.x }, lines.minOf { it.x.min() }); val t = minOf(0f, words.minOf { it.y }); val r = maxOf(w, words.maxOf { it.x + measure(it.text, it.size) }); val u = maxOf(h, words.maxOf { it.y + it.size * ROW })
                return Art(r - l, u - t, lines.map { i -> Line(FloatArray(i.x.size) { i.x[it] - l }, FloatArray(i.y.size) { i.y[it] - t }, i.tone, i.width, i.fill) }, words.map { Word(it.text, it.x - l, it.y - t, it.size, it.tone) })
            }
            val wide = lay(true)?.takeIf { it.w <= most }; return wide ?: lay(false)!!
        }

        fun plot(p: Plot, w: Float, size: Float, measure: (String, Float) -> Float): Art {
            val all = p.curves.flatMap { it.pts }; val x0 = minOf(0.0, all.minOf { it.first }); val x1 = all.maxOf { it.first }.let { if (it > x0) it else x0 + 1 }; val y0 = minOf(0.0, all.minOf { it.second }); val y1 = all.maxOf { it.second }.let { if (it > y0) it else y0 + 1 }
            val h = w * .62f; val l = size * .8f; val t = size * 1.7f; val r = w - size * 1.2f; val b = h - size * 1.7f; val lines = ArrayList<Line>(); val words = ArrayList<Word>(); val thin = size * .1f
            fun px(v: Double) = (l + (r - l) * .93 * (v - x0) / (x1 - x0)).toFloat()
            fun py(v: Double) = (b - (b - t) * .9 * (v - y0) / (y1 - y0)).toFloat()
            val ox = px(0.0.coerceAtLeast(x0)); val oy = py(0.0.coerceAtLeast(y0))
            lines.add(Line(floatArrayOf(ox, ox), floatArrayOf(b, t - size * .2f), 9, thin)); lines.add(tip(ox, b, ox, t - size * .2f, 9, size * .5f, thin)); lines.add(Line(floatArrayOf(l, r), floatArrayOf(oy, oy), 9, thin)); lines.add(tip(l, oy, r, oy, 9, size * .5f, thin))
            words.add(Word(p.y, (ox + size * .3f).coerceAtMost(w - measure(p.y, size * .85f)).coerceAtLeast(0f), 0f, size * .85f, 9)); words.add(Word(p.x, (r - measure(p.x, size * .85f)).coerceAtLeast(0f), b + size * .35f, size * .85f, 9))
            val taken = ArrayList<FloatArray>(); var tone = 0; val tones = p.curves.map { if (it.dot) 4 else intArrayOf(1, 2, 3, 5)[tone++ % 4] }
            for ((c, m) in p.curves.zip(tones)) {
                val q = c.pts.map { px(it.first) to py(it.second) }
                if (c.dot) { val (x, y) = q[0]; val k = size * .28f; lines.add(Line(FloatArray(17) { x + k * Math.cos(it * Math.PI / 8).toFloat() }, FloatArray(17) { y + k * Math.sin(it * Math.PI / 8).toFloat() }, m, thin * 1.6f, true)) }
                else { val x = ArrayList<Float>(); val y = ArrayList<Float>()
                    // A smooth curve through the points that never swings past them.
                    for (n in 0 until q.size - 1) { val a = q[n]; val d = q[n + 1]; val e = q.getOrElse(n - 1) { a }; val g = q.getOrElse(n + 2) { d }; val lo = minOf(a.second, d.second); val hi = maxOf(a.second, d.second)
                        for (s in 0 until 24) { val u = s / 24f; val u2 = u * u; val u3 = u2 * u; 
                            fun f(p0: Float, p1: Float, p2: Float, p3: Float) = .5f * (2 * p1 + (p2 - p0) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 + (3 * p1 - p0 - 3 * p2 + p3) * u3)
                            x.add(f(e.first, a.first, d.first, g.first)); y.add(f(e.second, a.second, d.second, g.second).coerceIn(lo, hi)) } }
                    x.add(q.last().first); y.add(q.last().second); lines.add(Line(x.toFloatArray(), y.toFloatArray(), m, thin * 1.8f)) }
            }
            for ((c, m) in p.curves.zip(tones)) {
                if (c.name.isNotEmpty()) { val z = size * .85f; val s = wrap(c.name, z, w * .4f, measure); val wide = s.maxOf { measure(it, z) }; val high = s.size * z * ROW; val (ex, ey) = c.pts.last().let { px(it.first) to py(it.second) }; val g = size * .5f
                    // The free place nearest to the end of the curve.
                    val seen = lines.filter { it.tone != 9 }; fun cost(x: Float, y: Float): Double { val x9 = x + wide; val y9 = y + high; if (x < ox + g * .5f || x9 > w || y < size * 1.2f || y9 > b - g * .3f) return 1e6
                        return seen.sumOf { i -> i.x.indices.count { k -> i.x[k] in x - g * .3f..x9 + g * .3f && i.y[k] in y..y9 } } * 40.0 + taken.count { it[0] < x9 && it[2] > x && it[1] < y9 && it[3] > y } * 900 + Math.hypot((x + wide / 2 - ex).toDouble(), (y + high / 2 - ey).toDouble()) / size }
                    val (x, y) = (0..11).flatMap { n -> listOf(ex - wide * n / 6 - g, ex + g - n * wide / 12).flatMap { x -> (0..6).flatMap { v -> listOf(x to ey - high - g * .6f - v * z * .5f, x to ey + g * .6f + v * z * .5f) } } + (0..3).map { v -> ex + g to ey - high / 2 + (v - 1) * z * .5f } }.minBy { cost(it.first, it.second) }
                    taken.add(floatArrayOf(x, y, x + wide, y + high)); s.forEachIndexed { k, u -> words.add(Word(u, x, y + k * z * ROW, z, m)) } }
            }
            return Art(w, h, lines, words)
        }
    }
}
