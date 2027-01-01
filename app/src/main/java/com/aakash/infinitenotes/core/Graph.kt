package com.aakash.infinitenotes.core

import kotlin.math.*

/** Curves with letters that can be changed, as they are described by the model and worked out on the tablet. */
class Graph(val title: String, val xName: String, val yName: String, val sliders: List<Slide>, val curves: List<Curve>, val dots: List<Dot>, val from: Double, val to: Double, val low: Double?, val high: Double?) {
    class Slide(val name: String, val start: Double, val from: Double, val to: Double, val what: String) { var now = start }
    enum class Way { PLAIN, HIDDEN, MOVING }
    /** y = a(x); or the places where a(x, y) is zero; or x = a(t), y = b(t). */
    class Curve(val name: String, val way: Way, val a: Calc.Fn, val b: Calc.Fn?, val from: Double = 0.0, val to: Double = 1.0)
    class Dot(val name: String, val x: Calc.Fn, val y: Calc.Fn)
    class Mark(val x: Double, val y: Double, val what: String)

    private val v get() = DoubleArray(NAMES + sliders.size + Calc.SPARE).also { for ((n, s) in sliders.withIndex()) it[NAMES + n] = s.now }
    fun y(c: Curve, x: Double): Double { val e = v; e[0] = x; return c.a.at(e) }
    fun at(d: Dot): Pair<Double, Double> { val e = v; return d.x.at(e) to d.y.at(e) }

    /** The curve as strings of points between [x0]..[x1]; gaps and jumps begin a new one. */
    fun trace(c: Curve, x0: Double, x1: Double, y0: Double, y1: Double, steps: Int = 420): List<DoubleArray> {
        val out = ArrayList<DoubleArray>(); var now = ArrayList<Double>(); val e = v; val tall = y1 - y0
        fun end() { if (now.size >= 4) out.add(now.toDoubleArray()); now = ArrayList() }
        if (c.way == Way.HIDDEN) return hidden(c, x0, x1, y0, y1)
        var was = Double.NaN
        for (n in 0..steps) { val px: Double; val py: Double
            if (c.way == Way.PLAIN) { px = x0 + (x1 - x0) * n / steps; e[0] = px; py = c.a.at(e) } else { e[2] = c.from + (c.to - c.from) * n / steps; px = c.a.at(e); py = c.b!!.at(e) }
            if (!px.isFinite() || !py.isFinite() || abs(py) > 1e12) { end(); was = Double.NaN; continue }
            // A leap from far above to far below is a pole, not a line.
            if (c.way == Way.PLAIN && !was.isNaN() && abs(py - was) > tall * .6) { e[0] = px - (x1 - x0) / steps / 2; val m = c.a.at(e); if (!m.isFinite() || m < min(py, was) - tall * .01 || m > max(py, was) + tall * .01 || (was > y1 && py < y0 || was < y0 && py > y1)) end() }
            now.add(px); now.add(py.coerceIn(y0 - tall * 3, y1 + tall * 3)); was = py }
        end(); return out
    }
    /** Marches over a grid of squares and joins where the sign changes. */
    private fun hidden(c: Curve, x0: Double, x1: Double, y0: Double, y1: Double): List<DoubleArray> { val n = 110; val e = v; val g = Array(n + 1) { i -> DoubleArray(n + 1) { j -> e[0] = x0 + (x1 - x0) * i / n; e[1] = y0 + (y1 - y0) * j / n; c.a.at(e) } }
        val out = ArrayList<DoubleArray>(); val w = (x1 - x0) / n; val h = (y1 - y0) / n
        for (i in 0 until n) for (j in 0 until n) { val a = g[i][j]; val b = g[i + 1][j]; val d = g[i + 1][j + 1]; val f = g[i][j + 1]; if (!(a + b + d + f).isFinite()) continue; val p = ArrayList<Double>(8); val x = x0 + i * w; val y = y0 + j * h
            fun cut(p0: Double, p1: Double) = p0 / (p0 - p1)
            if (a < 0 != b < 0) { p.add(x + w * cut(a, b)); p.add(y) }; if (b < 0 != d < 0) { p.add(x + w); p.add(y + h * cut(b, d)) }; if (f < 0 != d < 0) { p.add(x + w * cut(f, d)); p.add(y + h) }; if (a < 0 != f < 0) { p.add(x); p.add(y + h * cut(a, f)) }
            if (p.size >= 4) out.add(doubleArrayOf(p[0], p[1], p[2], p[3])); if (p.size == 8) out.add(doubleArrayOf(p[4], p[5], p[6], p[7])) }
        return out }

    /** Zeros, highest and lowest places and crossings that can be seen. */
    fun marks(x0: Double, x1: Double, y0: Double, y1: Double): List<Mark> { val out = ArrayList<Mark>(); val plain = curves.filter { it.way == Way.PLAIN }; val n = 300; val d = (x1 - x0) / n
        fun add(x: Double, y: Double, t: String) { if (x.isFinite() && y.isFinite() && y in y0..y1 && out.none { abs(it.x - x) < d * 2 && abs(it.y - y) < (y1 - y0) / 60 }) out.add(Mark(x, y, t)) }
        fun root(f: (Double) -> Double, found: (Double) -> Unit) { var a = x0; var fa = f(a); for (k in 1..n) { val b = x0 + d * k; val fb = f(b); if (fa == 0.0) found(a) else if (fa.isFinite() && fb.isFinite() && fa < 0 != fb < 0 && fb != 0.0) { var l = a; var r = b; var fl = fa; repeat(48) { val m = (l + r) / 2; val fm = f(m); if (fm < 0 == fl < 0) { l = m; fl = fm } else r = m }; if (abs(f(l)) <= abs(fa) + abs(fb) && abs(f(l) - f(r)) < (y1 - y0) * .01) found((l + r) / 2) }; a = b; fa = fb } }
        for (c in plain) { val f = { x: Double -> y(c, x) }; root(f) { add(it, 0.0, "zero") }; val s = d / 50; root({ x -> f(x + s) - f(x - s) }) { x -> val q = f(x); if (f(x - d) < q && f(x + d) < q) add(x, q, "highest") else if (f(x - d) > q && f(x + d) > q) add(x, q, "lowest") } }
        for (a in plain.indices) for (b in a + 1 until plain.size) root({ x -> y(plain[a], x) - y(plain[b], x) }) { add(it, y(plain[a], it), "crossing") }
        return out.take(24) }

    /** A range for y that shows what matters, when none was given. */
    fun tall(x0: Double, x1: Double): Pair<Double, Double> { if (low != null && high != null && high > low) return low to high
        val all = ArrayList<Double>(); for (c in curves) if (c.way == Way.PLAIN) { for (n in 0..240) y(c, x0 + (x1 - x0) * n / 240).let { if (it.isFinite()) all.add(it) } } else if (c.way == Way.MOVING) { val e = v; for (n in 0..240) { e[2] = c.from + (c.to - c.from) * n / 240; c.b!!.at(e).let { if (it.isFinite()) all.add(it) } } }
        for (d in dots) at(d).second.let { if (it.isFinite()) all.add(it) }
        if (all.isEmpty()) return x0 to x1; all.sort(); var a = all[0]; var b = all[all.size - 1]; val p = all[all.size / 20]; val q = all[all.size - 1 - all.size / 20]
        // Poles would flatten everything else.
        if (b - a > 6 * (q - p) && q > p) { a = p - (q - p) * .3; b = q + (q - p) * .3 }; if (a > 0 && a < b * .35) a = 0.0; if (b < 0 && b > a * .35) b = 0.0
        if (b - a < 1e-9) { a -= 1; b += 1 }; val m = (b - a) * .1; return (if (a == 0.0) -m * .6 else a - m) to b + m }

    companion object {
        private const val NAMES = 3
        fun ticks(a: Double, b: Double, most: Int): List<Double> { val raw = (b - a) / most; if (raw <= 0 || !raw.isFinite()) return emptyList(); val p = 10.0.pow(floor(log10(raw))); val s = listOf(1.0, 2.0, 5.0, 10.0).first { it * p >= raw * .999 } * p; val out = ArrayList<Double>(); var k = ceil(a / s); while (k * s <= b) { out.add(k * s); k++ }; return out }
        fun say(x: Double, near: Double = abs(x)): String { if (x == 0.0 || abs(x) < near * 1e-9) return "0"; val a = abs(x); if (a >= 1e6 || a < 1e-3) { val e = floor(log10(a)).toInt(); val m = x / 10.0.pow(e); return "${round(m * 100) / 100}".removeSuffix(".0") + "e$e" }
            val d = (3 - floor(log10(max(near, a))).toInt()).coerceIn(0, 6); return String.format(java.util.Locale.US, "%.${d}f", x).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }.let { if (it == "-0") "0" else it } }

        /** The model's description, or null with nothing in it that can be drawn. */
        fun of(t: String): Graph? {
            val lines = t.lines().map { it.trim().trimStart('-', '*', ' ') }.mapNotNull { l -> val m = Regex("""^([A-Z]+)\s*:\s*(.*)$""").find(l) ?: return@mapNotNull null; m.groupValues[1] to m.groupValues[2].split('|').map { it.trim().trim('`') } }
            fun num(x: String?) = x?.let { runCatching { Calc.of(it, emptyList()).at(DoubleArray(Calc.SPARE)) }.getOrNull() }?.takeIf { it.isFinite() }
            val sl = lines.filter { it.first == "SLIDER" }.mapNotNull { (_, f) -> val n = f[0].substringBefore('=').trim(); val s = num(f[0].substringAfter('=', "").trim()) ?: 1.0; var a = num(f.getOrNull(1)) ?: (s - 5); var b = num(f.getOrNull(2)) ?: (s + 5); if (a > b) { val q = a; a = b; b = q }; if (!Regex("[A-Za-z][A-Za-z0-9_]*").matches(n) || n in setOf("x", "y", "t") || a == b) null else Slide(n, s, min(a, s), max(b, s), f.getOrElse(3) { "" }) }.distinctBy { it.name }.take(6)
            val names = listOf("x", "y", "t") + sl.map { it.name }; fun fn(s: String?) = s?.let { runCatching { Calc.of(it.substringAfter("=").trim(), names) }.getOrNull() }
            val cs = lines.mapNotNull { (k, f) -> when (k) { "CURVE" -> fn(f.getOrNull(1))?.let { Curve(f[0], Way.PLAIN, it, null) }; "IMPLICIT" -> runCatching { val e = f[1]; Calc.of(if ('=' in e) "(${e.substringBefore('=')})-(${e.substringAfter('=')})" else e, names) }.getOrNull()?.let { Curve(f[0], Way.HIDDEN, it, null) }
                "PARAMETRIC" -> { val a = fn(f.getOrNull(1)); val b = fn(f.getOrNull(2)); if (a == null || b == null) null else Curve(f[0], Way.MOVING, a, b, num(f.getOrNull(3)) ?: 0.0, num(f.getOrNull(4)) ?: (2 * PI)) }; else -> null } }.take(6)
            val ds = lines.filter { it.first == "POINT" }.mapNotNull { (_, f) -> val a = fn(f.getOrNull(1)); val b = fn(f.getOrNull(2)); if (a == null || b == null) null else Dot(f[0], a, b) }.take(8)
            if (cs.isEmpty() && ds.isEmpty()) return null
            val x = lines.find { it.first == "X" }?.second; val y = lines.find { it.first == "Y" }?.second; var a = num(x?.getOrNull(1)) ?: -5.0; var b = num(x?.getOrNull(2)) ?: 5.0; if (a >= b) { a = -5.0; b = 5.0 }
            return Graph(lines.find { it.first == "TITLE" }?.second?.joinToString(" ") ?: "", x?.getOrNull(0) ?: "x", y?.getOrNull(0) ?: "y", sl, cs, ds, a, b, num(y?.getOrNull(1)), num(y?.getOrNull(2)))
        }
    }
}
