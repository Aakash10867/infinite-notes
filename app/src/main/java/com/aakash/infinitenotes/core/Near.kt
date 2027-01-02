package com.aakash.infinitenotes.core

import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A few pen samples on their way to somebody who is watching the line grow. */
object Piece {
    private const val GRID = 32f
    fun pack(x: FloatArray, y: FloatArray, t: IntArray, pressure: FloatArray, tilt: FloatArray, from: Int, to: Int): ByteArray { val out = ByteArrayOutputStream(); val was = IntArray(5)
        for (n in from until to) { val v = intArrayOf((x[n] * GRID).roundToInt(), (y[n] * GRID).roundToInt(), t[n], if (pressure[n] < 0) 0 else (pressure[n] * 1023).roundToInt() + 1, if (tilt[n] < 0) 0 else (tilt[n] * 200).roundToInt() + 1)
            for (k in 0..4) { val d = v[k] - was[k]; was[k] = v[k]; var z = (d shl 1) xor (d shr 31); while (z and 0x7f.inv() != 0) { out.write(z and 0x7f or 0x80); z = z ushr 7 }; out.write(z) } }
        return out.toByteArray() }
    /** Null when it is damaged. */
    fun open(a: ByteArray): Points? { val l = ArrayList<IntArray>(); val was = IntArray(5); var at = 0
        while (at < a.size) { for (k in 0..4) { var z = 0; var s = 0; while (true) { if (at >= a.size || s > 28) return null; val b = a[at++].toInt() and 0xff; z = z or ((b and 0x7f) shl s); if (b < 128) break; s += 7 }; was[k] += (z ushr 1) xor -(z and 1) }; l.add(was.copyOf()); if (l.size > 5000) return null }
        return Points(FloatArray(l.size) { l[it][0] / GRID }, FloatArray(l.size) { l[it][1] / GRID }, IntArray(l.size) { l[it][2] }, FloatArray(l.size) { if (l[it][3] == 0) -1f else (l[it][3] - 1) / 1023f }, FloatArray(l.size) { if (l[it][4] == 0) -1f else (l[it][4] - 1) / 200f }, FloatArray(l.size) { -1f }) }
}

/**
 * How far a line that comes in pieces is drawn by now. It runs a moment behind the newest piece, a little slower when that
 * moment gets short and faster when it gets long, so that it flows although the pieces come unevenly.
 */
class Play { var head = 0.0; private set; private var last = -1L; private var newest = 0; private var ended = false
    fun grew(t: Int) { newest = max(newest, t) }
    fun end() { ended = true }
    val done get() = ended && head >= newest
    val rests get() = head >= newest
    fun at(now: Long): Double { val dt = if (last < 0) 0.0 else min(100.0, (now - last).toDouble()); last = now; val gap = newest - head
        head = min(newest.toDouble(), head + dt * (if (gap > 1500) min(9.0, gap / 350) else max(if (ended) 1.0 else .45, 1 + (gap - LAG) / LAG * .5))); return head }
    companion object { const val LAG = 110.0 }
}

/** Marks that somebody made while one was away, put together as they belong: a word, not its strokes. */
class Batch(val page: Int, val top: Double, val left: Double, val bottom: Double, val right: Double, val ids: List<String>) {
    companion object {
        class Mark(val id: String, val page: Int, val left: Double, val top: Double, val right: Double, val bottom: Double, val born: Long)
        /** [near] is how close together things on a page may lie to count as one. */
        fun of(l: List<Mark>, near: Double): List<Batch> { val out = ArrayList<ArrayList<Mark>>()
            for (m in l.sortedBy { it.born }) { val on = out.lastOrNull { g -> val a = g.last(); a.page == m.page && m.born - a.born < 60_000 && g.any { it.left - near < m.right && it.right + near > m.left && it.top - near < m.bottom && it.bottom + near > m.top } }; if (on != null) on.add(m) else out.add(arrayListOf(m)) }
            return out.map { g -> Batch(g[0].page, g.minOf { it.top }, g.minOf { it.left }, g.maxOf { it.bottom }, g.maxOf { it.right }, g.map { it.id }) }.sortedWith(compareBy({ it.page }, { it.top }, { it.left })) }
    }
}
