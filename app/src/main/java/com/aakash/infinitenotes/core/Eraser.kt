package com.aakash.infinitenotes.core

import kotlin.math.hypot

object Eraser {
    private fun dist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0f, 1f)
        return hypot(px - ax - t * dx, py - ay - t * dy)
    }

    private fun crosses(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Boolean {
        fun side(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float) =
            (qx - px) * (ry - py) - (qy - py) * (rx - px)
        return side(ax, ay, bx, by, cx, cy) * side(ax, ay, bx, by, dx, dy) < 0 &&
            side(cx, cy, dx, dy, ax, ay) * side(cx, cy, dx, dy, bx, by) < 0
    }

    private fun near(p: Points, i: Int, j: Int, ax: Float, ay: Float, bx: Float, by: Float, r: Float) =
        dist(p.x[i], p.y[i], ax, ay, bx, by) <= r || dist(p.x[j], p.y[j], ax, ay, bx, by) <= r ||
            dist(ax, ay, p.x[i], p.y[i], p.x[j], p.y[j]) <= r || dist(bx, by, p.x[i], p.y[i], p.x[j], p.y[j]) <= r ||
            crosses(ax, ay, bx, by, p.x[i], p.y[i], p.x[j], p.y[j])

    /** Does an eraser of radius [r] moving from a to b touch the stroke? All in stroke pixels. */
    fun hits(p: Points, ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        if (p.size == 1) return near(p, 0, 0, ax, ay, bx, by, r)
        for (i in 1 until p.size) if (near(p, i - 1, i, ax, ay, bx, by, r)) return true
        return false
    }

    /** The pieces left after rubbing from a to b, or null if nothing was touched. */
    fun cut(p: Points, ax: Float, ay: Float, bx: Float, by: Float, r: Float): List<Points>? {
        if (!hits(p, ax, ay, bx, by, r)) return null
        val out = ArrayList<Points>()
        var run = ArrayList<FloatArray>()
        fun flush() { if (run.size > 1) out.add(build(run)); run = ArrayList() }
        fun at(i: Int, j: Int, f: Float): FloatArray {
            fun m(a: Float, b: Float) = a + (b - a) * f
            return floatArrayOf(m(p.x[i], p.x[j]), m(p.y[i], p.y[j]), m(p.t[i].toFloat(), p.t[j].toFloat()),
                m(p.pressure[i], p.pressure[j]), p.tilt[i], p.orient[i])
        }
        fun gone(q: FloatArray) = dist(q[0], q[1], ax, ay, bx, by) <= r
        var prev = at(0, 0, 0f)
        if (!gone(prev)) run.add(prev)
        for (i in 1 until p.size) {
            val end = at(i, i, 0f)
            if (near(p, i - 1, i, ax, ay, bx, by, r)) {
                val steps = (hypot(end[0] - prev[0], end[1] - prev[1]) / (r / 4)).toInt().coerceIn(1, 64)
                var last = prev
                for (s in 1..steps) {
                    val q = if (s == steps) end else at(i - 1, i, s.toFloat() / steps)
                    val was = gone(last); val now = gone(q)
                    if (!was && now) { if (run.isEmpty() || run.last() !== last) run.add(last); flush() }
                    if (was && !now) run.add(q)
                    last = q
                }
            }
            if (!gone(end) && (run.isEmpty() || run.last() !== end)) run.add(end)
            prev = end
        }
        flush()
        return out
    }

    private fun build(run: List<FloatArray>): Points {
        val t0 = run[0][2]
        return Points(
            FloatArray(run.size) { run[it][0] }, FloatArray(run.size) { run[it][1] },
            IntArray(run.size) { (run[it][2] - t0).toInt() },
            FloatArray(run.size) { run[it][3] }, FloatArray(run.size) { run[it][4] }, FloatArray(run.size) { run[it][5] })
    }
}
