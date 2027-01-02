package com.aakash.infinitenotes.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** How a thing on a page travels to another device: everything but its name, its page and whose it is. */
object Wire {
    private const val RAW = 0; private const val FINE = 1
    /** Steps within a pixel. Far finer than the pen itself. */
    private const val GRID = 128f

    fun pack(i: Item): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(DeflaterOutputStream(out)).use { d ->
            d.writeByte(1); d.writeUTF(i.x.toString()); d.writeUTF(i.y.toString()); d.writeDouble(i.scale); d.writeDouble(i.z)
            d.writeInt(i.kind); d.writeInt(i.color); d.writeFloat(i.width); d.writeLong(i.born)
            val t = i.text?.toByteArray(); d.writeInt(t?.size ?: -1); if (t != null) d.write(t)
            val p = i.pts; d.writeInt(p.size)
            // Strokes have thousands of points, whose steps are small numbers. Corners of boxes stay exactly as they are.
            val fine = i.inked && p.x.all { abs(it) < 1e6f } && p.y.all { abs(it) < 1e6f }
            d.writeByte(if (fine) FINE else RAW)
            if (!fine) for (n in 0 until p.size) { d.writeFloat(p.x[n]); d.writeFloat(p.y[n]); d.writeInt(p.t[n]); d.writeFloat(p.pressure[n]); d.writeFloat(p.tilt[n]); d.writeFloat(p.orient[n]) }
            else for (line in listOf(p.x.map { (it * GRID).roundToInt() }, p.y.map { (it * GRID).roundToInt() }, p.t.toList(), p.pressure.map { part(it, 2047f) }, p.tilt.map { part(it, 500f) }, p.orient.map { part(it, 500f) })) {
                var was = 0; for (v in line) { small(d, v - was); was = v } }
        }
        return out.toByteArray()
    }

    /** Below zero means the pen did not say. */
    private fun part(v: Float, f: Float) = if (v < 0) 0 else (v * f).roundToInt() + 1
    private fun whole(v: Int, f: Float) = if (v == 0) -1f else (v - 1) / f
    private fun small(d: DataOutputStream, v: Int) { var z = (v shl 1) xor (v shr 31); while (z and 0x7f.inv() != 0) { d.writeByte(z and 0x7f or 0x80); z = z ushr 7 }; d.writeByte(z) }
    private fun small(d: DataInputStream): Int { var z = 0; var s = 0; while (true) { val b = d.readUnsignedByte(); z = z or ((b and 0x7f) shl s); if (b < 128) break; s += 7; if (s > 28) error("number") }; return (z ushr 1) xor -(z and 1) }

    /** Null when it is not something this version understands. */
    fun open(id: String, page: String?, a: ByteArray): Item? = runCatching {
        DataInputStream(InflaterInputStream(ByteArrayInputStream(a))).use { d ->
            if (d.readByte().toInt() != 1) return null
            val x = Big.parse(d.readUTF()); val y = Big.parse(d.readUTF()); val scale = d.readDouble(); val z = d.readDouble(); val kind = d.readInt(); val color = d.readInt(); val width = d.readFloat(); val born = d.readLong()
            if (!(scale > 0) || scale.isInfinite() || z.isNaN() || !(width >= 0) || width.isInfinite() || kind.tip > TABLE) return null
            val long = d.readInt(); if (long > 8_000_000) return null
            val text = if (long < 0) null else ByteArray(long).also { d.readFully(it) }.toString(Charsets.UTF_8)
            val n = d.readInt(); if (n !in 1..400_000) return null
            val p = Points(FloatArray(n), FloatArray(n), IntArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
            if (d.readByte().toInt() == RAW) for (k in 0 until n) { p.x[k] = d.readFloat(); p.y[k] = d.readFloat(); p.t[k] = d.readInt(); p.pressure[k] = d.readFloat(); p.tilt[k] = d.readFloat(); p.orient[k] = d.readFloat() }
            else { fun line(f: (Int, Int) -> Unit) { var was = 0; for (k in 0 until n) { was += small(d); f(k, was) } }
                line { k, v -> p.x[k] = v / GRID }; line { k, v -> p.y[k] = v / GRID }; line { k, v -> p.t[k] = v }; line { k, v -> p.pressure[k] = whole(v, 2047f) }; line { k, v -> p.tilt[k] = whole(v, 500f) }; line { k, v -> p.orient[k] = whole(v, 500f) } }
            if (p.x.any { !it.isFinite() } || p.y.any { !it.isFinite() }) return null
            Item(id, x, y, scale, z, kind, color, width, p, page, text, born)
        }
    }.getOrNull()
}

/** The order of pages when more than one device changes it. */
object Order {
    /** Numbers that put [ids] in this order, changing as few of the [old] ones as possible. */
    fun assign(ids: List<String>, old: Map<String, Double>): Map<String, Double> {
        // The longest run of pages that already stand right keeps its numbers.
        val have = ids.indices.filter { ids[it] in old }; val best = IntArray(have.size) { 1 }; val from = IntArray(have.size) { -1 }
        val tails = ArrayList<Int>()
        for (k in have.indices) { val v = old.getValue(ids[have[k]]); var lo = 0; var hi = tails.size
            while (lo < hi) { val m = (lo + hi) / 2; if (old.getValue(ids[have[tails[m]]]) < v) lo = m + 1 else hi = m }
            if (lo > 0) from[k] = tails[lo - 1]; best[k] = lo + 1; if (lo == tails.size) tails.add(k) else tails[lo] = k }
        val out = HashMap<String, Double>(); var at = tails.lastOrNull() ?: -1; while (at >= 0) { val id = ids[have[at]]; out[id] = old.getValue(id); at = from[at] }
        var n = 0
        while (n < ids.size) {
            if (ids[n] in out) { n++; continue }
            var end = n; while (end < ids.size && ids[end] !in out) end++
            val a = if (n > 0) out.getValue(ids[n - 1]) else null; val b = if (end < ids.size) out.getValue(ids[end]) else null; val many = end - n
            val step = if (a != null && b != null) (b - a) / (many + 1) else 1.0; val start = a ?: if (b != null) b - many - 1 else 0.0
            // No room is left between two of them: number all anew.
            if (step < 1e-7) return ids.withIndex().associate { (k, id) -> id to k + 1.0 }
            for (k in n until end) out[ids[k]] = start + step * (k - n + 1)
            n = end
        }
        return out
    }

    /**
     * Takes back (or does again) one person's step from [from] to [to], although the pages are [now] different because
     * somebody else has changed them since. What others added stays, what they removed stays away. Pages in [keep] are never removed.
     */
    fun rebase(now: List<Page>, from: List<Page>, to: List<Page>, keep: (String) -> Boolean = { false }): List<Page> {
        val here = now.associateBy { it.id }; val was = from.associateBy { it.id }; val goal = to.associateBy { it.id }
        fun version(p: Page) = if (was[p.id] === p) here[p.id] ?: p else p
        /** Puts [p] behind the one it follows in [order]. */
        fun put(l: ArrayList<Page>, p: Page, order: List<Page>) { var k = order.indexOfFirst { it.id == p.id } - 1; while (k >= 0) { val at = l.indexOfFirst { it.id == order[k].id }; if (at >= 0) { l.add(at + 1, p); return }; k-- }; l.add(0, p) }
        val same = from.filter { it.id in goal }.map { it.id } == to.filter { it.id in was }.map { it.id }
        val out = ArrayList<Page>()
        if (same) {
            for (p in now) { val g = goal[p.id]; if (g != null) out.add(version(g)) else if (p.id !in was || keep(p.id)) out.add(p) }
            for (p in to) if (p.id !in was && p.id !in here) put(out, p, to)
        } else {
            for (p in to) if (p.id in here || p.id !in was) out.add(version(p))
            for (p in now) if (p.id !in goal && (p.id !in was || keep(p.id))) put(out, p, now)
        }
        return out.ifEmpty { now }
    }
}
