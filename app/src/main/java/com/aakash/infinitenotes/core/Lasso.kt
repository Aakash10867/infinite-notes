package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Choosing things by drawing around them, and moving, resizing and turning what was chosen. */
object Lasso {
    /** A closed outline on the screen. */
    class Loop(val x: FloatArray, val y: FloatArray) {
        val l = x.min(); val t = y.min(); val r = x.max(); val b = y.max()
        fun holds(px: Float, py: Float): Boolean {
            if (px < l || px > r || py < t || py > b) return false
            var odd = false; var j = x.size - 1
            for (i in x.indices) {
                if (y[i] > py != y[j] > py && px < (x[j] - x[i]) * (py - y[i]) / (y[j] - y[i]) + x[i]) odd = !odd
                j = i
            }
            return odd
        }
    }

    /**
     * Is [i], drawn at (ox, oy) and [k] times its size, inside the loop? With [partly], touching it is
     * enough; otherwise nearly all of it must be inside.
     */
    fun catches(loop: Loop, i: Item, k: Double, ox: Double, oy: Double, partly: Boolean): Boolean {
        val l = (ox + i.left * k); val t = (oy + i.top * k); val r = (ox + i.right * k); val b = (oy + i.bottom * k)
        if (r < loop.l || l > loop.r || b < loop.t || t > loop.b) return false
        // Too small to see: its middle decides.
        if (max(r - l, b - t) < 3) return loop.holds(((l + r) / 2).toFloat(), ((t + b) / 2).toFloat())
        val xs: FloatArray; val ys: FloatArray
        if (i.pictured) {
            // Circling words written on a picture must not take the picture too: at least half of it has to be inside.
            val p = i.pts; var n = 0
            for (a in 0..8) for (b in 0..8) { val u = (a + .5f) / 9; val v = (b + .5f) / 9
                if (loop.holds((ox + (p.x[0] + (p.x[1] - p.x[0]) * u + (p.x[3] - p.x[0]) * v) * k).toFloat(), (oy + (p.y[0] + (p.y[1] - p.y[0]) * u + (p.y[3] - p.y[0]) * v) * k).toFloat())) n++ }
            return n >= if (partly) 41 else 77
        }
        if (i.typed) {
            // A grid over the box, so a loop around one word in a paragraph counts as touching it.
            xs = FloatArray(45) { (l + (r - l) * (it % 9) / 8).toFloat() }; ys = FloatArray(45) { (t + (b - t) * (it / 9) / 4).toFloat() }
        } else {
            val step = max(1, i.pts.size / 200); val n = (i.pts.size - 1) / step + 1
            xs = FloatArray(n) { (ox + i.pts.x[it * step] * k).toFloat() }; ys = FloatArray(n) { (oy + i.pts.y[it * step] * k).toFloat() }
        }
        val inside = xs.indices.count { loop.holds(xs[it], ys[it]) }
        return if (partly) inside > 0 else inside >= xs.size * .95
    }

    /**
     * A move of everything on a page: points around ([px], [py]) are resized by [f], turned by [angle] and
     * carried to ([nx], [ny]). Exact at any depth, because ink keeps its own size and only its place,
     * scale and direction change. [left] and [top] are where its page starts; [page] gives the new one with its corner.
     */
    class Move(val px: Big, val py: Big, val nx: Big, val ny: Big, val f: Double = 1.0, val angle: Double = 0.0) {
        fun apply(i: Item, left: Double = 0.0, top: Double = 0.0, z: Double = i.z, page: (Item, Big, Big) -> Triple<String?, Double, Double> = { it, _, _ -> Triple(it.page, left, top) }): Item {
            val still = f == 1.0 && angle == 0.0
            val scale = i.scale / f
            val fine = max(scale, i.scale)
            val c = cos(angle) * f; val s = sin(angle) * f
            // Typed text stays upright and turns around its own middle.
            val turn = if (i.typed) 0.0 else angle
            val mx = if (turn != angle) (i.left + i.right) / 2.0 / i.scale else 0.0
            val my = if (turn != angle) (i.top + i.bottom) / 2.0 / i.scale else 0.0
            val dx = (i.x + Big.of(left) + Big.of(mx)).less(px); val dy = (i.y + Big.of(top) + Big.of(my)).less(py)
            val x = if (still) nx + dx else nx + (dx * c).less(dy * s)
            val y = if (still) ny + dy else ny + (dx * s) + (dy * c)
            val ax = x.less(Big.of(mx * f)); val ay = y.less(Big.of(my * f))
            val (id, atX, atY) = page(i, ax, ay)
            val pts = if (turn == 0.0) i.pts else { val a = cos(turn).toFloat(); val b = sin(turn).toFloat(); val p = i.pts
                Points(FloatArray(p.size) { p.x[it] * a - p.y[it] * b }, FloatArray(p.size) { p.x[it] * b + p.y[it] * a }, p.t, p.pressure, p.tilt,
                    FloatArray(p.size) { if (p.orient[it] < 0) p.orient[it] else ((p.orient[it] + turn).mod(2 * Math.PI)).toFloat() }) }
            return i.with(x = ax.less(Big.of(atX)).trim(fine), y = ay.less(Big.of(atY)).trim(fine), scale = scale, z = z, pts = pts, page = id)
        }
    }
}
