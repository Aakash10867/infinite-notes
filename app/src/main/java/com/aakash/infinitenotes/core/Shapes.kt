package com.aakash.infinitenotes.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Turns a rough drawing into the line or shape it was meant to be. */
object Shapes {
    enum class Kind { LINE, ARC, PATH, ELLIPSE, POLYGON }
    class Shape(val kind: Kind, val x: FloatArray, val y: FloatArray)

    private class P(val x: Double, val y: Double)
    private fun P.to(o: P) = hypot(o.x - x, o.y - y)

    /**
     * [held]: the pen was kept still at the end, so the wish is clear and rough drawings are accepted.
     * Otherwise only drawings that are large and unmistakable change. [unit] is one dp in the points' pixels.
     */
    fun find(xs: FloatArray, ys: FloatArray, n: Int, held: Boolean, unit: Float): Shape? {
        if (n < 3) return null
        val raw = ArrayList<P>()
        for (i in 0 until n) { val p = P(xs[i].toDouble(), ys[i].toDouble()); if (raw.isEmpty() || raw.last().to(p) > unit * .3) raw.add(p) }
        if (raw.size < 3) return null
        val pts = even(raw, 128)
        val length = length(raw)
        val w = pts.maxOf { it.x } - pts.minOf { it.x }; val h = pts.maxOf { it.y } - pts.minOf { it.y }
        val size = hypot(w, h)
        if (size < unit * (if (held) 22 else 42)) return null

        val a = pts.first(); val b = pts.last(); val chord = a.to(b)
        val bend = pts.maxOf { off(it, a, b) }
        if (chord > size * .5 && length < chord * (if (held) 1.18 else 1.05) && bend < chord * (if (held) .10 else .03)) {
            if (!held && chord < unit * 70) return null
            val (x, y) = level(a.x, a.y, b.x, b.y)
            return shape(Kind.LINE, listOf(a, P(x, y)), false, unit)
        }
        if (chord < length * (if (held) .24 else .14)) closed(trim(pts), size, held)?.let { return shape(it.first, it.second, true, unit) }
        if (!held) return null

        // Open curves: part of a circle, or a few straight pieces.
        val arc = arc(pts, length)
        val path = reduce(pts, size * .06)
        val e = if (path.size in 3..7) pts.sumOf { d(it, path, false) } / pts.size / size else 9.0
        if (arc != null && arc.second < .02 && arc.second <= e) return shape(Kind.ARC, arc.first, false, unit)
        if (e < .018) return shape(Kind.PATH, path, false, unit)
        return null
    }

    /** The end of a line, made exactly level or upright when it is nearly so. */
    fun level(ax: Double, ay: Double, bx: Double, by: Double): Pair<Double, Double> {
        val dx = abs(bx - ax); val dy = abs(by - ay)
        return if (dy < dx * .06) bx to ay else if (dx < dy * .06) ax to by else bx to by
    }

    /** Points along a line, close enough together for the ink engine and the eraser. */
    fun line(ax: Float, ay: Float, bx: Float, by: Float, unit: Float): Shape =
        shape(Kind.LINE, listOf(P(ax.toDouble(), ay.toDouble()), P(bx.toDouble(), by.toDouble())), false, unit)

    private fun shape(kind: Kind, corners: List<P>, close: Boolean, unit: Float): Shape {
        val all = if (close) corners + corners.first() else corners
        val step = max(unit * 1.5, length(all) / 500)
        val x = ArrayList<Float>(); val y = ArrayList<Float>()
        for (i in 1 until all.size) {
            val p = all[i - 1]; val q = all[i]
            val m = max(1, (p.to(q) / step).toInt())
            for (s in 0 until m) { x.add((p.x + (q.x - p.x) * s / m).toFloat()); y.add((p.y + (q.y - p.y) * s / m).toFloat()) }
        }
        x.add(all.last().x.toFloat()); y.add(all.last().y.toFloat())
        return Shape(kind, x.toFloatArray(), y.toFloatArray())
    }

    // ---------------------------------------------------------------- measuring

    private fun length(p: List<P>): Double { var l = 0.0; for (i in 1 until p.size) l += p[i - 1].to(p[i]); return l }

    private fun even(p: List<P>, n: Int): List<P> {
        val step = length(p) / (n - 1)
        val out = ArrayList<P>(); out.add(p[0])
        var left = step; var at = p[0]; var i = 1
        while (i < p.size && out.size < n - 1) {
            val d = at.to(p[i])
            if (d < left) { left -= d; at = p[i++] } else { at = P(at.x + (p[i].x - at.x) * left / d, at.y + (p[i].y - at.y) * left / d); out.add(at); left = step }
        }
        out.add(p.last())
        return out
    }

    /** Distance from a point to the segment a-b. */
    private fun off(p: P, a: P, b: P): Double {
        val dx = b.x - a.x; val dy = b.y - a.y; val l = dx * dx + dy * dy
        val t = if (l == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / l).coerceIn(0.0, 1.0)
        return hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
    }

    private fun d(p: P, path: List<P>, close: Boolean): Double {
        var best = Double.MAX_VALUE
        for (i in 1 until path.size) best = min(best, off(p, path[i - 1], path[i]))
        if (close) best = min(best, off(p, path.last(), path[0]))
        return best
    }

    /** Keeps only the points where the drawing really turns. */
    private fun reduce(p: List<P>, eps: Double): List<P> {
        if (p.size < 3) return p
        var far = 0; var most = 0.0
        for (i in 1 until p.size - 1) { val d = off(p[i], p.first(), p.last()); if (d > most) { most = d; far = i } }
        if (most < eps) return listOf(p.first(), p.last())
        return reduce(p.subList(0, far + 1), eps).dropLast(1) + reduce(p.subList(far, p.size), eps)
    }

    /** Cuts the overlap where the end runs past the start. */
    private fun trim(p: List<P>): List<P> {
        var from = 0; var to = p.size - 1; var best = Double.MAX_VALUE
        for (i in 0 until p.size / 6) for (j in p.size * 5 / 6 until p.size) {
            val d = p[i].to(p[j]) + (i + p.size - 1 - j) * 1e-3
            if (d < best) { best = d; from = i; to = j }
        }
        return p.subList(from, to + 1)
    }

    // ---------------------------------------------------------------- closed shapes

    private fun closed(p: List<P>, size: Double, held: Boolean): Pair<Kind, List<P>>? {
        val limit = if (held) .045 else .028
        val round = listOf(0.0, tilt(p)).map { ellipse(p, it) }.minByOrNull { it.second }!!
        val flat = polygon(p, size, if (held) 6 else 4)
        if (flat != null && flat.second < limit && flat.second < round.second) return Kind.POLYGON to tidy(flat.first)
        if (round.second < limit * 1.2) return Kind.ELLIPSE to round.first
        return null
    }

    /** Direction of the longest spread. */
    private fun tilt(p: List<P>): Double {
        val mx = p.sumOf { it.x } / p.size; val my = p.sumOf { it.y } / p.size
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (q in p) { xx += (q.x - mx) * (q.x - mx); yy += (q.y - my) * (q.y - my); xy += (q.x - mx) * (q.y - my) }
        val t = atan2(2 * xy, xx - yy) / 2
        val quarter = PI / 2; val near = Math.round(t / quarter) * quarter
        return if (abs(t - near) < .21) near else t
    }

    private fun ellipse(p: List<P>, t: Double): Pair<List<P>, Double> {
        val c = cos(t); val s = sin(t)
        val u = p.map { it.x * c + it.y * s }; val v = p.map { -it.x * s + it.y * c }
        val cu = (u.max() + u.min()) / 2; val cv = (v.max() + v.min()) / 2
        var a = (u.max() - u.min()) / 2; var b = (v.max() - v.min()) / 2
        if (min(a, b) < max(a, b) * .08) return p to 9.0
        // The extremes overshoot a wobbly drawing; settle on the average size.
        val k = u.indices.sumOf { hypot((u[it] - cu) / a, (v[it] - cv) / b) } / u.size
        val err = u.indices.sumOf { abs(hypot((u[it] - cu) / a, (v[it] - cv) / b) - k) } / u.size * sqrt(a * b) / hypot(2 * a, 2 * b)
        a *= k; b *= k
        if (min(a, b) > max(a, b) * .86) { a = (a + b) / 2; b = a }
        // Start where the pen started, so the change looks like the drawing settling into place.
        val from = atan2((v[0] - cv) / b, (u[0] - cu) / a)
        return (0 until 120).map { val q = from + it * 2 * PI / 120; val x = cu + a * cos(q); val y = cv + b * sin(q); P(x * c - y * s, x * s + y * c) } to err
    }

    private fun polygon(p: List<P>, size: Double, most: Int): Pair<List<P>, Double>? {
        val mx = p.sumOf { it.x } / p.size; val my = p.sumOf { it.y } / p.size; val m = P(mx, my)
        val s = p.indices.maxByOrNull { p[it].to(m) }!!
        val loop = p.subList(s, p.size) + p.subList(0, s) + p[s]
        val far = loop.indices.maxByOrNull { loop[it].to(loop[0]) }!!
        var c = reduce(loop.subList(0, far + 1), size * .06).dropLast(1) + reduce(loop.subList(far, loop.size), size * .06).dropLast(1)
        // Drop corners that hardly turn.
        while (c.size > 3) {
            val turns = c.indices.map { i -> val a = c[(i + c.size - 1) % c.size]; val b = c[i]; val d = c[(i + 1) % c.size]
                val q = abs(atan2(d.y - b.y, d.x - b.x) - atan2(b.y - a.y, b.x - a.x)); min(q, 2 * PI - q) }
            val i = turns.indices.minByOrNull { turns[it] }!!
            if (turns[i] > .45) break
            c = c.filterIndexed { n, _ -> n != i }
        }
        if (c.size !in 3..most) return null
        // Fit each side through the middle of its points, then let the sides meet: rounded corners become sharp.
        val at = c.map { q -> loop.indices.minByOrNull { loop[it].to(q) }!! }.sorted()
        val sides = at.indices.map { i ->
            val from = at[i]; val to = if (i + 1 < at.size) at[i + 1] else at[0] + loop.size - 1
            val gap = (to - from) / 6
            fit((from + gap..to - gap).map { loop[it % (loop.size - 1)] })
        }
        val met = sides.indices.map { i -> meet(sides[(i + sides.size - 1) % sides.size], sides[i]) ?: loop[at[i]] }
            .mapIndexed { i, q -> if (q.to(loop[at[i]]) < size * .2) q else loop[at[i]] }
        return met to p.sumOf { d(it, met, true) } / p.size / size
    }

    /** Best line through points: a point on it and its direction. */
    private fun fit(p: List<P>): Pair<P, P> {
        val mx = p.sumOf { it.x } / p.size; val my = p.sumOf { it.y } / p.size
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (q in p) { xx += (q.x - mx) * (q.x - mx); yy += (q.y - my) * (q.y - my); xy += (q.x - mx) * (q.y - my) }
        val t = atan2(2 * xy, xx - yy) / 2
        return P(mx, my) to P(cos(t), sin(t))
    }

    private fun meet(a: Pair<P, P>, b: Pair<P, P>): P? {
        val k = a.second.x * b.second.y - a.second.y * b.second.x
        if (abs(k) < .17) return null
        val t = ((b.first.x - a.first.x) * b.second.y - (b.first.y - a.first.y) * b.second.x) / k
        return P(a.first.x + a.second.x * t, a.first.y + a.second.y * t)
    }

    /** Nearly right angles become right angles, nearly level sides become level, nearly equal sides equal. */
    private fun tidy(c: List<P>): List<P> {
        if (c.size == 4) {
            val turn = (0..3).map { i -> val a = c[(i + 3) % 4]; val b = c[i]; val d = c[(i + 1) % 4]
                abs(((a.x - b.x) * (d.x - b.x) + (a.y - b.y) * (d.y - b.y)) / (b.to(a) * b.to(d))) }
            if (turn.all { it < .3 }) {
                // Average direction, counting every side as if it were turned to match the first.
                var sx = 0.0; var sy = 0.0
                for (i in 0..3) { val a = c[i]; val b = c[(i + 1) % 4]; val q = atan2(b.y - a.y, b.x - a.x) * 4; val l = a.to(b); sx += cos(q) * l; sy += sin(q) * l }
                var t = atan2(sy, sx) / 4
                if (abs(t) < .16) t = 0.0
                val k = cos(t); val s = sin(t)
                val u = c.map { it.x * k + it.y * s }; val v = c.map { -it.x * s + it.y * k }
                val us = u.sorted(); val vs = v.sorted()
                val mu = us.sum() / 4; val mv = vs.sum() / 4
                var a = (us[2] + us[3] - us[0] - us[1]) / 4; var b = (vs[2] + vs[3] - vs[0] - vs[1]) / 4
                if (min(a, b) > max(a, b) * .9) { a = (a + b) / 2; b = a }
                return (0..3).map { i -> val x = mu + if (u[i] < mu) -a else a; val y = mv + if (v[i] < mv) -b else b; P(x * k - y * s, x * s + y * k) }
            }
        }
        val out = c.toMutableList()
        for (i in out.indices) {
            val j = (i + 1) % out.size; val a = out[i]; val b = out[j]
            if (abs(b.y - a.y) < abs(b.x - a.x) * .1) { val y = (a.y + b.y) / 2; out[i] = P(a.x, y); out[j] = P(b.x, y) }
        }
        return out
    }

    /** Part of a circle, by least squares. */
    private fun arc(p: List<P>, length: Double): Pair<List<P>, Double>? {
        val mx = p.sumOf { it.x } / p.size; val my = p.sumOf { it.y } / p.size
        var uu = 0.0; var vv = 0.0; var uv = 0.0; var uz = 0.0; var vz = 0.0; var z0 = 0.0
        for (q in p) z0 += (q.x - mx) * (q.x - mx) + (q.y - my) * (q.y - my)
        z0 /= p.size
        for (q in p) { val u = q.x - mx; val v = q.y - my; val z = u * u + v * v - z0; uu += u * u; vv += v * v; uv += u * v; uz += u * z; vz += v * z }
        val k = uu * vv - uv * uv
        if (abs(k) < 1e-9) return null
        val a = (uz * vv - vz * uv) / k / 2; val b = (vz * uu - uz * uv) / k / 2
        val r = sqrt(a * a + b * b + z0); val m = P(mx + a, my + b)
        if (r > length * 4) return null
        val err = p.sumOf { abs(it.to(m) - r) } / p.size / length * 2
        var sweep = 0.0
        for (i in 1 until p.size) { var q = atan2(p[i].y - m.y, p[i].x - m.x) - atan2(p[i - 1].y - m.y, p[i - 1].x - m.x)
            if (q > PI) q -= 2 * PI; if (q < -PI) q += 2 * PI; sweep += q }
        val from = atan2(p[0].y - m.y, p[0].x - m.x)
        return (0..90).map { P(m.x + r * cos(from + sweep * it / 90), m.y + r * sin(from + sweep * it / 90)) } to err
    }

    // ---------------------------------------------------------------- highlighting text

    /** Where a highlighter line should sit to cover the writing it crosses: centre and thickness. Boxes are l,t,r,b. */
    fun cover(from: Float, to: Float, top: Float, bottom: Float, boxes: List<FloatArray>, unit: Float): Pair<Float, Float>? {
        val m = (top + bottom) / 2
        val hit = boxes.filter { it[2] > from && it[0] < to && it[3] - it[1] < 90 * unit && it[1] < max(bottom, m + 6 * unit) && it[3] > min(top, m - 6 * unit) }
        if (hit.isEmpty()) return null
        val t = hit.minOf { it[1] }; val b = hit.maxOf { it[3] }
        if (b - t > 110 * unit || b - t < 3 * unit) return null
        return (t + b) / 2 to b - t + 5 * unit
    }
}
