package com.aakash.infinitenotes.core

import java.nio.ByteBuffer
import java.util.Base64

/** Text that holds other things, one per line, fields apart by tabs. */
private fun hide(t: String) = t.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t").replace("\r", "")
private fun bare(t: String): String { val b = StringBuilder(); var n = 0
    while (n < t.length) { val c = t[n++]; if (c != '\\' || n == t.length) b.append(c) else b.append(when (val d = t[n++]) { 'n' -> '\n'; 't' -> '\t'; else -> d }) }
    return b.toString() }

/**
 * What is on a sticky note: its colour, its size when open, and everything written on it. All of it is kept inside the one item on the page,
 * so the note moves, copies and comes back with Undo as a whole. Positions count from its corner, in the item's own pixels.
 */
class Memo(val tint: Int, val w: Float, val h: Float, val items: List<Item>) {
    fun with(tint: Int = this.tint, w: Float = this.w, h: Float = this.h, items: List<Item> = this.items) = Memo(tint, w, h, items)
    val words get() = items.filter { it.typed }.joinToString("\n") { it.text ?: "" }
    fun text() = (listOf("$tint\t$w\t$h") + items.map { i -> listOf(i.x - Big.ZERO, i.y - Big.ZERO, i.scale, i.z, i.kind, i.color, i.width, pack(i.pts), i.born, hide(i.text ?: "")).joinToString("\t") }).joinToString("\n")
    companion object {
        /** Samsung's four papers, the icon and its edge a little different from them. */
        val TINTS = intArrayOf(0xFFFFE5AE.toInt(), 0xFFDCF0E3.toInt(), 0xFFF5DDD8.toInt(), 0xFFCFDFF5.toInt())
        fun of(t: String?): Memo { val rows = (t ?: "").split('\n'); val f = rows[0].split('\t'); if (f.size < 3) return Memo(0, 584f, 584f, emptyList())
            return Memo(f[0].toIntOrNull() ?: 0, f[1].toFloat(), f[2].toFloat(), rows.drop(1).mapNotNull { r -> val q = r.split('\t'); if (q.size < 10) null else runCatching {
                Item(java.util.UUID.randomUUID().toString(), Big.of(q[0].toDouble()), Big.of(q[1].toDouble()), q[2].toDouble(), q[3].toDouble(), q[4].toInt(), q[5].toInt(), q[6].toFloat(), unpack(q[7]), null, bare(q[9]).ifEmpty { null }, q[8].toLong()) }.getOrNull() }) }
        private fun pack(p: Points): String { val b = ByteBuffer.allocate(p.size * 24); for (n in 0 until p.size) { b.putFloat(p.x[n]).putFloat(p.y[n]).putInt(p.t[n]).putFloat(p.pressure[n]).putFloat(p.tilt[n]).putFloat(p.orient[n]) }; return Base64.getEncoder().withoutPadding().encodeToString(b.array()) }
        private fun unpack(t: String): Points { val b = ByteBuffer.wrap(Base64.getDecoder().decode(t)); val n = b.remaining() / 24; val p = Points(FloatArray(n), FloatArray(n), IntArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
            for (k in 0 until n) { p.x[k] = b.getFloat(); p.y[k] = b.getFloat(); p.t[k] = b.getInt(); p.pressure[k] = b.getFloat(); p.tilt[k] = b.getFloat(); p.orient[k] = b.getFloat() }; return p }
    }
}

/** A table: how wide its columns and how tall its rows are at least, in the item's own pixels, what the cells say, and how it looks. */
class Grid(val cols: List<Float>, val rows: List<Float>, val cells: List<List<String>>, val look: Look = Look()) {
    /** [edge]: 0 round corners, 1 square, 2 lines between rows, 3 only above and below, 4 dashed. [fill] 0 is see-through. [align] 0 left, 1 middle, 2 right. */
    data class Look(val head: Boolean = false, val first: Boolean = false, val edge: Int = 0, val fill: Int = 0, val bold: Boolean = false, val italic: Boolean = false, val under: Boolean = false, val strike: Boolean = false, val align: Int = 0)
    val wide get() = cols.sum()
    fun with(cols: List<Float> = this.cols, rows: List<Float> = this.rows, cells: List<List<String>> = this.cells, look: Look = this.look) = Grid(cols, rows, cells, look)
    fun say(r: Int, c: Int, t: String) = with(cells = cells.mapIndexed { y, row -> if (y != r) row else row.mapIndexed { x, old -> if (x == c) t else old } })
    fun addRow(at: Int) = with(rows = rows.toMutableList().apply { add(at, rows[(at - 1).coerceAtLeast(0)]) }, cells = cells.toMutableList().apply { add(at, List(cols.size) { "" }) })
    /** A new column takes its room from the others when the table would become wider than [most]. */
    fun addColumn(at: Int, most: Float): Grid { val new = cols.average().toFloat(); val f = if (wide + new > most) most / (wide + new) else 1f
        return with(cols = cols.toMutableList().apply { add(at, new) }.map { it * f }, cells = cells.map { it.toMutableList().apply { add(at, "") } }) }
    fun dropRow(n: Int) = with(rows = rows.filterIndexed { k, _ -> k != n }, cells = cells.filterIndexed { k, _ -> k != n })
    fun dropColumn(n: Int) = with(cols = cols.filterIndexed { k, _ -> k != n }, cells = cells.map { r -> r.filterIndexed { k, _ -> k != n } })
    fun fit(most: Float) = with(cols = cols.map { it * most / wide })
    fun text() = (listOf(cols.joinToString(","), rows.joinToString(","), look.run { listOf(head, first, bold, italic, under, strike).joinToString("") { if (it) "1" else "0" } + "\t$edge\t$fill\t$align" }) + cells.map { r -> r.joinToString("\t", transform = ::hide) }).joinToString("\n")
    val words get() = cells.joinToString("\n") { it.joinToString("\t") }
    companion object {
        fun new(r: Int, c: Int, wide: Float, tall: Float) = Grid(List(c) { wide / c }, List(r) { tall }, List(r) { List(c) { "" } })
        fun of(t: String?): Grid { val l = (t ?: "").split('\n'); if (l.size < 4) return new(1, 1, 300f, 80f); val cols = l[0].split(',').map { it.toFloat() }; val rows = l[1].split(',').map { it.toFloat() }; val f = l[2].split('\t'); val b = f[0].map { it == '1' }
            return Grid(cols, rows, rows.indices.map { r -> (l.getOrNull(3 + r)?.split('\t')?.map(::bare) ?: emptyList()).let { q -> cols.indices.map { q.getOrElse(it) { "" } } } }, Look(b[0], b[1], f[1].toInt(), f[2].toInt(), b[2], b[3], b[4], b[5], f[3].toInt())) }
    }
}

/** What counts as one piece of writing when a finger rests on it: the strokes of a word, found from the one that was hit. */
object Near {
    fun word(hit: Int, l: List<Rows.Mark>): Set<Int> { val out = hashSetOf(hit); var a = l[hit].l; var b = l[hit].r; var t = l[hit].t; var f = l[hit].b; var grew = true
        val tall = l.map { it.b - it.t }.sorted().let { it[it.size / 2] }.coerceAtLeast((f - t) * .5f)
        while (grew) { grew = false; for (n in l.indices) if (n !in out) { val m = l[n]; val gap = maxOf(m.l - b, a - m.r); val over = minOf(m.b, f) - maxOf(m.t, t); val near = m.b > t - tall * .35f && m.t < f + tall * .1f
            if (gap < tall * .42f && (over >= minOf(m.b - m.t, f - t) * .25f || near && gap < tall * .12f && m.b - m.t < tall * .5f)) { out.add(n); a = minOf(a, m.l); b = maxOf(b, m.r); if (m.b - m.t < tall * 1.8f) { t = minOf(t, m.t); f = maxOf(f, m.b) }; grew = true } } }
        return out }
}
