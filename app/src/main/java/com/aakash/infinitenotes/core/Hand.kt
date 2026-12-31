package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tidies handwriting without replacing it: every stroke stays, only moved, levelled and smoothed. */
object Hand {
    /** One stroke in page units. */
    class Path(val x: FloatArray, val y: FloatArray, val thick: Float = 1f) {
        val l = x.min(); val r = x.max(); val t = y.min(); val b = y.max()
        val mark get() = Rows.Mark(l, t, r, b)
    }
    /** What a line of writing stands on, y = [m] x + [c], and how tall its small letters are. */
    class Base(val m: Float, val c: Float, val tall: Float) { fun at(x: Float) = m * x + c }
    class Word(val on: List<Int>, var l: Float, var r: Float)
    class Line(val on: List<Int>, val base: Base, val words: List<Word>, val l: Float, val r: Float) {
        /** Fractions, matrices and drawings: moved as one piece. */
        var solid = false
        val mid get() = (l + r) / 2
    }

    // ---- finding out how it was written

    /** Where strokes turn: the feet or the tops of letters. */
    private fun turns(p: Path, feet: Boolean, out: MutableList<FloatArray>) {
        val n = p.x.size; val s = if (feet) 1f else -1f; val least = max(.8f, (p.b - p.t) * .12f)
        // A turn counts once the pen has come back from it a little.
        var bestAt = 0; var low = p.y[0] * s; var rising = true
        for (i in 1 until n) { val y = p.y[i] * s
            if (rising) { if (y > p.y[bestAt] * s) bestAt = i else if (p.y[bestAt] * s - y > least) { out.add(floatArrayOf(p.x[bestAt], p.y[bestAt])); rising = false; low = y } }
            else if (y < low) low = y else if (y - low > least) { rising = true; bestAt = i } }
        if (rising) out.add(floatArrayOf(p.x[bestAt], p.y[bestAt]))
    }

    /** The middle of the closest group of values, each group [wide] across; or null without any. */
    private fun crowd(v: List<Float>, wide: Float, near: Float? = null): Float? {
        if (v.isEmpty()) return null
        val s = v.sorted(); var best = -1f; var at = 0f; var i = 0
        for (j in s.indices) { while (s[j] - s[i] > wide) i++
            val mid = s[(i + j) / 2]; val w = (j - i + 1) - if (near == null) 0f else abs(mid - near) / wide * .6f
            if (w > best) { best = w; at = mid } }
        return at
    }

    fun base(paths: List<Path>): Base {
        val feet = ArrayList<FloatArray>(); val tops = ArrayList<FloatArray>(); for (p in paths) { turns(p, true, feet); turns(p, false, tops) }
        val l = paths.minOf { it.l }; val r = paths.maxOf { it.r }
        val high = paths.map { it.b - it.t }.sorted().let { it[(it.size * .7f).toInt().coerceAtMost(it.size - 1)] }.coerceAtLeast(1f); val wide = high * .22f
        // A short word says little about its slope.
        val most = ((r - l) / high / 12).coerceIn(0f, 1f) * .4f
        var m = 0f; var best = -1f; val steps = 40
        for (k in -steps..steps) { val q = most * k / steps; val s = feet.map { it[1] - q * it[0] }.sorted(); var i = 0; var n = 0
            for (j in s.indices) { while (s[j] - s[i] > wide) i++; n = max(n, j - i + 1) }
            val w = n - abs(q) * 3; if (w > best + 1e-4f) { best = w; m = q } }
        var c = crowd(feet.map { it[1] - m * it[0] }, wide) ?: 0f
        repeat(3) { val near = feet.filter { abs(it[1] - m * it[0] - c) < wide }
            if (most > .05f && near.size >= 5) { val ax = near.map { it[0] }.average().toFloat(); val ay = near.map { it[1] }.average().toFloat(); var a = 0f; var b = 0f
                for (f in near) { a += (f[0] - ax) * (f[1] - ay); b += (f[0] - ax) * (f[0] - ax) }; if (b > 0) m = (a / b).coerceIn(-most, most); c = ay - m * ax }
            else if (near.isNotEmpty()) c = near.map { it[1] - m * it[0] }.sorted()[near.size / 2] }
        val up = tops.map { c - (it[1] - m * it[0]) }.filter { it > high * .18f }
        return Base(m, c, (crowd(up, high * .2f) ?: (high * .6f)).coerceIn(high * .2f, high * 1.1f))
    }

    /** Strokes of a line sorted into words, by the gaps between them. */
    fun words(paths: List<Path>, on: List<Int>, tall: Float): List<Word> {
        val out = ArrayList<Word>(); val by = on.sortedBy { paths[it].l }; val gaps = ArrayList<Float>(); var r = -Float.MAX_VALUE
        for (n in by) { if (r > -Float.MAX_VALUE && paths[n].l > r) gaps.add((paths[n].l - r) / tall); r = max(r, paths[n].r) }
        // Letters stand close and words apart: the cut goes where the two kinds of gaps differ most.
        val s = gaps.map { min(it, 3f) }.sorted(); var cut = .7f; var most = -1f
        for (i in 1 until s.size) { val at = (s[i] + s[i - 1]) / 2; if (at !in .4f..1.1f) continue; val d = s[i] - s[i - 1]; if (d > most) { most = d; cut = at } }
        var now = ArrayList<Int>(); var l = 0f; r = -Float.MAX_VALUE
        for (n in by) { if (now.isNotEmpty() && paths[n].l - r > cut * tall) { out.add(Word(now, l, r)); now = ArrayList() }; if (now.isEmpty()) { l = paths[n].l; r = paths[n].r }; now.add(n); r = max(r, paths[n].r) }
        if (now.isNotEmpty()) out.add(Word(now, l, r)); return out
    }

    /** Where a line stands at one of its ends. */
    private fun foot(paths: List<Path>, l: Line, end: Boolean): Float { val w = if (end) l.words.last() else l.words.first(); val f = ArrayList<FloatArray>(); for (i in w.on) turns(paths[i], true, f)
        return crowd(f.map { it[1] }, .3f * l.base.tall, l.base.at((w.l + w.r) / 2)) ?: l.base.at(l.mid) }

    /** How far a word floats above or below its line, and its own slope if it is long enough to have one. */
    private fun stand(ps: List<Path>, b: Base, mid: Float): Pair<Float, Float> { val feet = ArrayList<FloatArray>(); for (p in ps) turns(p, true, feet)
        val wide = ps.maxOf { it.r } - ps.minOf { it.l }; var m = b.m
        if (wide > 3.2f * b.tall && feet.size >= 6) { val own = base(ps); if (own.tall in .6f * b.tall..1.6f * b.tall) m = own.m }
        // What has no feet, such as a dash, goes along with the line.
        return (crowd(feet.map { it[1] - b.at(mid) - m * (it[0] - mid) }.filter { abs(it) < 1.15f * b.tall }, .3f * b.tall, 0f) ?: 0f) to m }

    /** All lines of writing from the top. What is not writing is in none of them. */
    fun lines(paths: List<Path>): List<Line> {
        fun line(on: List<Int>): Line { val b = base(on.map { paths[it] }); return Line(on, b, words(paths, on, b.tall), on.minOf { paths[it].l }, on.maxOf { paths[it].r }) }
        val out = Rows.of(paths.map { it.mark }).filter { it.isNotEmpty() }.map(::line).toMutableList()
        // A line whose end climbed or sank a lot was taken for two.
        var again = true
        while (again) { again = false
            search@ for (a in out) for (b in out) if (a !== b && a.r < b.l + .3f * a.base.tall) { val tall = max(a.base.tall, b.base.tall); if (b.l - a.r > 6 * tall) continue
                if (abs(foot(paths, a, true) - foot(paths, b, false)) < 1.05f * tall) { out[out.indexOf(a)] = line(a.on + b.on); out.remove(b); again = true; break@search } } }
        for (a in out) for (b in out) if (a !== b) { val l = max(a.l, b.l); val r = min(a.r, b.r); if (r - l < min(a.r - a.l, b.r - b.l) * .3f) continue
            val x = (l + r) / 2; if (abs(a.base.at(x) - b.base.at(x)) < 1.25f * max(a.base.tall, b.base.tall)) { a.solid = true; b.solid = true } }
        return out
    }

    // ---- putting it straight

    private class Spot(var turn: Float, var px: Float, var py: Float, var dx: Float, var dy: Float, var size: Float = 1f, var lean: Float = 0f)

    /**
     * Straight lines, words on the same height, even gaps and a common left edge.
     * [ruled] is the paper's first line and the distance to the next. With [shape], letters are also evened out in size and slant, and smoothed.
     */
    fun tidy(paths: List<Path>, ruled: Pair<Float, Float>?, width: Float, shape: Boolean): List<Path> {
        val lines = lines(paths); if (lines.isEmpty()) return paths
        val talls = lines.filter { !it.solid && it.on.size > 3 }.map { it.base.tall }.sorted(); val usual = if (talls.isEmpty()) lines[0].base.tall else talls[talls.size / 2]
        val foot = feet(lines, ruled, usual); val left = lefts(lines, usual); val to = arrayOfNulls<Spot>(paths.size)
        val lean = if (shape) slant(lines.filter { !it.solid }.flatMap { l -> l.on.map { paths[it] } }) else 0f
        for ((n, line) in lines.withIndex()) {
            val b = line.base; val y = foot[n]
            if (line.solid) { for (i in line.on) to[i] = Spot(0f, 0f, 0f, left[n], y - b.at(line.mid)); continue }
            val gaps = line.words.zipWithNext { p, q -> q.l - p.r }; val near = gaps.filter { it < 2.4f * b.tall }.sorted()
            val usualGap = if (near.isEmpty()) b.tall else near[near.size / 2].coerceIn(.6f * b.tall, 1.6f * b.tall)
            val grow = if (shape && line.on.size > 3 && usual / b.tall in .78f..1.28f) usual / b.tall else 1f
            fun place(even: Boolean): Pair<List<Spot>, Float> { var x = line.l + left[n]; val spots = ArrayList<Spot>(); var end = x
                for ((k, w) in line.words.withIndex()) {
                    if (k > 0) { val g = gaps[k - 1]
                        // A wide gap is there on purpose, like in a table: the word stays where it is.
                        x = if (g >= 2.4f * b.tall) max(w.l + left[n], end + .8f * b.tall) else end + if (even) g.coerceIn(.85f * usualGap, 1.2f * usualGap) * grow else g }
                    val ps = w.on.map { paths[it] }; val mid = (w.l + w.r) / 2; val at = b.at(mid)
                    val tops = ArrayList<FloatArray>(); for (p in ps) turns(p, false, tops); val (off, m) = stand(ps, b, mid)
                    val s = Spot(-atan2(m, 1f), mid, at + off, 0f, 0f, grow)
                    if (shape) { val up = tops.map { at + off - it[1] + m * (it[0] - mid) }.filter { it in .55f * b.tall..1.5f * b.tall }
                        if (up.size >= 4) s.size = grow * (b.tall / (crowd(up, .25f * b.tall, b.tall) ?: b.tall)).coerceIn(.82f, 1.2f).let { 1 + (it - 1) * .7f }
                        if (ps.size > 1 || ps[0].r - ps[0].l > b.tall) s.lean = ((slant(ps) - lean) * .7f).coerceIn(-.25f, .25f) }
                    var l = Float.MAX_VALUE; var r = -l; s.dy = y - s.py; for (p in ps) { val q = put(p, s); l = min(l, q.l); r = max(r, q.r) }
                    s.dx = x - l; end = x + (r - l); spots.add(s) }
                return spots to end }
            var (spots, end) = place(true); if (end > width && end > line.r + 1) { val p = place(false); if (p.second < end) spots = p.first }
            for ((k, w) in line.words.withIndex()) for (i in w.on) to[i] = spots[k]
        }
        // Underlines and boxes go along with the writing they belong to.
        for ((i, p) in paths.withIndex()) if (to[i] == null) { val w = p.r - p.l
            val n = lines.indices.filter { val l = lines[it]; !l.solid && min(l.r, p.r) - max(l.l, p.l) > .5f * w && (p.t + p.b) / 2 - l.base.at((p.l + p.r) / 2) in -.6f * l.base.tall..1.6f * l.base.tall }.minByOrNull { abs((p.t + p.b) / 2 - lines[it].base.at((p.l + p.r) / 2)) } ?: continue
            if (p.b - p.t > 1.2f * lines[n].base.tall || w < 1.5f * lines[n].base.tall) continue
            val l = lines[n]; val over = l.words.indices.filter { min(l.words[it].r, p.r) - max(l.words[it].l, p.l) > 0 }; val dx = if (over.isEmpty()) left[n] else over.map { to[l.words[it].on[0]]!!.dx }.average().toFloat()
            to[i] = Spot(-atan2(l.base.m, 1f), (p.l + p.r) / 2, l.base.at((p.l + p.r) / 2), dx, foot[n] - l.base.at((p.l + p.r) / 2)) }
        return paths.mapIndexed { i, p -> val s = to[i]; if (s == null) p else put(if (shape) smooth(p, usual) else p, s) }
    }

    private fun put(p: Path, s: Spot): Path { val c = kotlin.math.cos(s.turn); val q = kotlin.math.sin(s.turn); val n = p.x.size; val x = FloatArray(n); val y = FloatArray(n)
        for (i in 0 until n) { val a = p.x[i] - s.px; val b = p.y[i] - s.py; val v = (a * q + b * c) * s.size; x[i] = s.px + s.dx + (a * c - b * q) * s.size + v * s.lean; y[i] = s.py + s.dy + v }
        return Path(x, y, p.thick * s.size) }

    /** The height each line should stand at. */
    private fun feet(lines: List<Line>, ruled: Pair<Float, Float>?, tall: Float): FloatArray {
        val now = FloatArray(lines.size) { lines[it].base.at(lines[it].mid) }; val out = now.copyOf()
        if (ruled != null && ruled.second > tall * 1.35f) { val (first, step) = ruled
            for (i in lines.indices) if (!lines[i].solid) { val k = ((now[i] - first) / step).roundToInt(); val y = first + max(0, k) * step - 1
                // Two lines never end up on top of each other.
                if (abs(y - now[i]) < step * .75f && (0 until i).none { !lines[it].solid && abs(out[it] - y) < step * .5f && min(lines[it].r, lines[i].r) - max(lines[it].l, lines[i].l) > -tall }) out[i] = y }
            return out }
        val flow = lines.indices.filter { !lines[it].solid }.sortedBy { now[it] }; val rows = ArrayList<ArrayList<Int>>()
        for (i in flow) { val last = rows.lastOrNull(); if (last != null && now[i] - now[last[0]] < .7f * tall) last.add(i) else rows.add(arrayListOf(i)) }
        val at = rows.map { r -> r.map { now[it] }.average().toFloat() }; for ((k, r) in rows.withIndex()) for (i in r) out[i] = at[k]
        // Lines that follow each other closely get the same distance.
        var a = 0; while (a < rows.size) { var b = a; val d = ArrayList<Float>()
            while (b + 1 < rows.size) { val g = at[b + 1] - at[b]; val m = if (d.isEmpty()) g else d.average().toFloat(); if (g > 6 * tall || g / m !in .62f..1.6f) break; d.add(g); b++ }
            if (b - a >= 2) { val step = (at[b] - at[a]) / (b - a); for (k in a..b) for (i in rows[k]) out[i] = at[a] + (k - a) * step }
            a = max(b, a + 1) }
        return out
    }

    /** How far each line moves sideways, so that lines which begin at about the same place begin at the same place. */
    private fun lefts(lines: List<Line>, tall: Float): FloatArray { val out = FloatArray(lines.size); val by = lines.indices.sortedBy { lines[it].l }; var i = 0
        while (i < by.size) { var j = i; while (j + 1 < by.size && lines[by[j + 1]].l - lines[by[i]].l < 1.6f * tall) j++
            if (j > i) { val at = lines[by[(i + j) / 2]].l; for (k in i..j) out[by[k]] = at - lines[by[k]].l }; i = j + 1 }
        return out }

    /** How much writing leans, sideways per step up: positive leans right. */
    private fun slant(ps: List<Path>): Float { val v = ArrayList<Pair<Float, Float>>()
        for (p in ps) { val tall = p.b - p.t; var i = 0; for (j in 1 until p.x.size) { val d = hypot(p.x[j] - p.x[i], p.y[j] - p.y[i]); if (d < tall * .12f || d == 0f) continue
            val dy = p.y[j] - p.y[i]; val dx = p.x[j] - p.x[i]; if (abs(dy) > abs(dx)) v.add(-dx / dy to abs(dy)); i = j } }
        if (v.isEmpty()) return 0f; v.sortBy { it.first }; val half = v.sumOf { it.second.toDouble() } / 2; var s = 0.0; for ((a, w) in v) { s += w; if (s >= half) return a }; return 0f }

    /** Takes the tremble out of a stroke. Corners and ends keep their place. */
    fun smooth(p: Path, tall: Float): Path {
        val n = p.x.size; if (n < 5) return p
        val at = FloatArray(n); for (i in 1 until n) at[i] = at[i - 1] + hypot(p.x[i] - p.x[i - 1], p.y[i] - p.y[i - 1]); val long = at[n - 1]; if (long < tall * .4f) return p
        val s = min(tall * .085f, long * .06f); val x = p.x.copyOf(); val y = p.y.copyOf()
        fun walk(i: Int, by: Int): FloatArray { var j = i; while (j + by in 0 until n && abs(at[j] - at[i]) < 2.2f * s) j += by; return floatArrayOf(p.x[j] - p.x[i], p.y[j] - p.y[i]) }
        val sharp = BooleanArray(n) { i -> if (i == 0 || i == n - 1) true else { val a = walk(i, -1); val b = walk(i, 1); val la = hypot(a[0], a[1]); val lb = hypot(b[0], b[1]); la > 0 && lb > 0 && (a[0] * b[0] + a[1] * b[1]) / (la * lb) > -.1f } }
        for (i in 1 until n - 1) { if (sharp[i]) continue; var sx = 0f; var sy = 0f; var w = 0f
            var j = i; while (j >= 0 && at[i] - at[j] < 2.5f * s) { val g = exp(-(at[i] - at[j]).let { it * it } / (2 * s * s)); sx += g * p.x[j]; sy += g * p.y[j]; w += g; if (sharp[j] && j != i) break; j-- }
            j = i + 1; while (j < n && at[j] - at[i] < 2.5f * s) { val g = exp(-(at[j] - at[i]).let { it * it } / (2 * s * s)); sx += g * p.x[j]; sy += g * p.y[j]; w += g; if (sharp[j]) break; j++ }
            x[i] = sx / w; y[i] = sy / w }
        return Path(x, y, p.thick)
    }

    // ---- while writing

    /** The line being written: what the next words are measured against. */
    class Now(val foot: Float, val tall: Float, val l: Float, var r: Float)

    /** Whether these strokes go on with [now] instead of starting another line. */
    fun follows(now: Now, p: List<Path>): Boolean { val b = base(p); val y = b.at((p.minOf { it.l } + p.maxOf { it.r }) / 2); val x = p.minOf { it.l }; return abs(y - now.foot) < 1.1f * now.tall && x > now.l - now.tall && x < now.r + 9 * now.tall }

    /** Sets the words just written on their line. They keep their place from left to right, so the hand can go on. */
    fun settle(p: List<Path>, now: Now?, ruled: Pair<Float, Float>?, align: Boolean, shape: Boolean): Pair<List<Path>, Now>? {
        val rows = lines(p); val main = rows.maxByOrNull { it.on.size } ?: return null; if (main.solid || rows.size > 1 && main.on.size < p.size * .6f) return null
        val b = main.base; val here = b.at(main.mid); val tall = now?.tall ?: b.tall
        val foot = now?.foot ?: ruled?.takeIf { it.second > tall * 1.35f }?.let { (f, s) -> (f + max(0, ((here - f) / s).roundToInt()) * s - 1).takeIf { y -> abs(y - here) < s * .6f } } ?: here
        val out = p.toMutableList(); val lean = if (shape) slant(main.on.map { p[it] }) else 0f
        for (w in main.words) { val ps = w.on.map { p[it] }; val mid = (w.l + w.r) / 2; val (off, m) = stand(ps, b, mid)
            val s = Spot(if (align) -atan2(m, 1f) else 0f, mid, b.at(mid) + off, 0f, if (align) foot - b.at(mid) - off else 0f)
            if (shape) { if (now != null && w.on.size > 1) s.size = (now.tall / b.tall).coerceIn(.85f, 1.18f).let { 1 + (it - 1) * .6f }; if (ps.size > 1) s.lean = ((slant(ps) - lean) * .7f).coerceIn(-.2f, .2f) }
            for (i in w.on) out[i] = put(if (shape) smooth(p[i], tall) else p[i], s) }
        val l = main.on.minOf { out[it].l }; val r = main.on.maxOf { out[it].r }
        return out to Now(foot, tall, min(now?.l ?: l, l), max(now?.r ?: r, r))
    }
}
