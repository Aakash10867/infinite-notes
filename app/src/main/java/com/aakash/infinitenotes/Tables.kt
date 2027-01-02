package com.aakash.infinitenotes

import android.graphics.*
import android.view.MotionEvent
import com.aakash.infinitenotes.core.*
import com.aakash.infinitenotes.core.Grid
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max

/** The table being worked on: its handles, the cell in hand, and typing into it. */
class Tables(private val v: PageView) {
    var on: Item? = null; private set
    var row = 0; private set
    var col = 0; private set
    /** "table", "row" or "column" was tapped, at this place. */
    var onMenu: (String, RectF) -> Unit = { _, _ -> }
    private val dp = v.resources.displayMetrics.density
    private var pull = -1; private var downX = 0f; private var downY = 0f; private var tapped: String? = null; private var typing = false; private var live: Item? = null
    private val now get() = live ?: on
    val grid: Grid? get() = on?.let { Extras.laid(it).grid }
    private fun most(i: Item) = if (v.paged) ((PAGE_W - (i.x - Big.ZERO) - 30) * i.scale).toFloat().coerceAtLeast(200f) else max(Extras.laid(i).lefts.last(), (v.width * .9 / v.camera.scale * i.scale).toFloat())

    fun close() { if (on == null) return; if (typing) v.finishText(); on = null; live = null; v.redraw() }
    fun follow(gone: List<Item>, new: List<Item>) { val i = on ?: return; if (gone.none { it.id == i.id }) return; on = new.firstOrNull { it.table && it.born == i.born }; live = null; on?.let { val g = Extras.laid(it).grid; row = row.coerceIn(g.rows.indices); col = col.coerceIn(g.cols.indices) } }

    fun add(rows: Int, cols: Int) { v.finishText(); v.unpick(); val s = v.unit; val f = if (v.paged) s.toFloat() else (v.width / PAGE_W).toFloat(); val size = if (v.paged) v.textSize * f else v.textSize * .75f * dp; val g = Grid.new(rows, cols, 910f * f, max(78f * f, size * 1.35f + 2 * Extras.padY(size))); val l = Extras.lay(g, size, v.textColor)
        val (x, y, page) = v.roomFor(45f, l.tops.last() / s.toFloat()); val i = Item(UUID.randomUUID().toString(), x, y, s, v.nextLayer(), TABLE, v.textColor, size, Extras.corners(l), page, g.text(), System.currentTimeMillis()).also { it.mesh = l }
        v.trade(emptyList(), listOf(i), false); v.unfold(i); on = i; row = 0; col = 0; v.redraw() }

    /** Another content or look for the table in hand, as one step for Undo. */
    fun change(g: Grid, size: Float? = null, color: Int? = null) { val i = on ?: return; if (g.rows.isEmpty() || g.cols.isEmpty()) { delete(); return }; v.trade(listOf(i), listOf(made(i, g, size ?: i.width, color ?: i.color)), false) }
    private fun made(i: Item, g: Grid, size: Float, color: Int): Item { val l = Extras.lay(g, size, color); return i.with(text = g.text(), width = size, color = color, pts = Extras.corners(l)).also { it.mesh = l } }
    /** The same, only shown; [change] or [show] with null ends it. */
    fun show(g: Grid?, size: Float = 0f, color: Int = 0) { val i = on ?: return; live = if (g == null) null else made(i, g, size, color).also(v.scene::place); v.redraw() }
    fun delete() { val i = on ?: return; v.fold(i); on = null; live = null; v.trade(listOf(i), emptyList(), false) }
    fun addRow(below: Boolean) { grid?.let { change(it.addRow(row + if (below) 1 else 0)) } }
    fun addColumn(right: Boolean) { val i = on ?: return; change(grid!!.addColumn(col + if (right) 1 else 0, most(i))) }
    fun dropRow() { grid?.let { change(it.dropRow(row)) } }
    fun dropColumn() { grid?.let { change(it.dropColumn(col)) } }
    fun fit() { val i = on ?: return; change(grid!!.fit(most(i))) }

    private fun cell(i: Item, x: Float, y: Float): Pair<Int, Int>? { val k = v.scene.k(i); val a = ((x - v.scene.ox(i)) / k).toFloat(); val b = ((y - v.scene.oy(i)) / k).toFloat(); val l = Extras.laid(i); if (a < 0 || b < 0 || a > l.lefts.last() || b > l.tops.last()) return null
        return l.tops.indexOfLast { it <= b }.coerceAtMost(l.grid.rows.size - 1) to l.lefts.indexOfLast { it <= a }.coerceAtMost(l.grid.cols.size - 1) }

    /** A tap on a table: the first one shows its handles, one more types into the cell. With the keyboard in hand it types at once. */
    fun tap(i: Item, x: Float, y: Float) { val c = cell(i, x, y) ?: return; val was = on?.id == i.id; if (!was) { v.finishText(); v.unpick() }; on = i; row = c.first; col = c.second; v.redraw(); if (was || v.tool == Tool.TEXT) write() }
    private fun write() { val i = on ?: return; val l = Extras.laid(i); val r = row; val c = col; val s = i.width; val t = l.texts[r][c]; val line = s * 1.35f; val x = l.lefts[c] + Extras.padX(s); val y = l.tops[r] + (l.tops[r + 1] - l.tops[r] - max(t.height.toFloat(), line)) / 2
        val w = l.grid.cols[c] - 2 * Extras.padX(s); val cell = Item(UUID.randomUUID().toString(), i.x + Big.of(x / i.scale), i.y + Big.of(y / i.scale), i.scale, i.z, TEXT, i.color, s, Points(floatArrayOf(0f, w, 0f), floatArrayOf(0f, t.height.toFloat(), line), IntArray(3), FloatArray(3), FloatArray(3), FloatArray(3)), i.page, l.grid.cells[r][c])
        typing = true; v.typeIn(cell) { text -> typing = false; val g = grid; if (on != null && g != null && r < g.rows.size && c < g.cols.size && g.cells[r][c] != text) change(g.say(r, c, text)) else v.redraw() } }

    private fun spots(i: Item): Triple<RectF, List<PointF>, Pair<PointF, PointF>> { val k = v.scene.k(i).toFloat(); val x = v.scene.ox(i).toFloat(); val y = v.scene.oy(i).toFloat(); val l = Extras.laid(i)
        return Triple(RectF(x, y, x + l.lefts.last() * k, y + l.tops.last() * k), (1 until l.lefts.size).map { PointF(x + l.lefts[it] * k, y - 10.5f * dp) }, PointF(x + (l.lefts[col] + l.lefts[col + 1]) / 2 * k, y - 7.5f * dp) to PointF(x - 7.5f * dp, y + (l.tops[row] + l.tops[row + 1]) / 2 * k)) }

    fun touch(e: MotionEvent): Boolean { val i = on ?: return false; val (b, ends, marks) = spots(i); val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = x; downY = y; tapped = null; pull = -1; fun near(p: PointF, r: Float = 17f) = hypot(x - p.x, y - p.y) < r * dp
                if (y < b.top + 2 * dp) { pull = ends.indices.minByOrNull { hypot(x - ends[it].x, y - ends[it].y) }!!.takeIf { near(ends[it]) } ?: -1 }
                if (pull < 0) tapped = if (near(PointF(b.left - 7 * dp, b.top - 12 * dp), 19f)) "table" else if (y < b.top + 2 * dp && near(marks.first, 19f)) "column" else if (x < b.left + 2 * dp && near(marks.second, 19f)) "row" else null
                if (pull >= 0 || tapped != null) { if (typing) v.finishText(); return true }
                if (cell(i, x, y) == null) close(); return false }
            MotionEvent.ACTION_MOVE -> { if (pull >= 0) { val g = Extras.laid(i).grid; val d = (x - downX) / v.scene.k(i).toFloat(); val least = i.width * 1.6f; val room = most(i) - g.wide; val w = (g.cols[pull] + d).coerceIn(least, max(least, g.cols[pull] + max(0f, room) + if (pull < g.cols.size - 1) g.cols[pull + 1] - least else 0f)); val extra = w - g.cols[pull]
                    // Past the edge of the page the next column gives way.
                    val give = max(0f, extra - max(0f, room)); show(g.with(cols = g.cols.mapIndexed { n, o -> if (n == pull) w else if (n == pull + 1) o - give else o }), i.width, i.color) }
                return pull >= 0 || tapped != null }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val p = pull; val t = tapped; pull = -1; tapped = null; if (p >= 0) { val g = live?.let { Extras.laid(it).grid }; live = null; if (g != null) change(g) else v.redraw(); return true }
                if (t != null) { if (e.actionMasked == MotionEvent.ACTION_UP) { val c = when (t) { "column" -> marks.first; "row" -> marks.second; else -> PointF(b.left - 7 * dp, b.top - 12 * dp) }; onMenu(t, RectF(c.x - 8 * dp, c.y - 8 * dp, c.x + 8 * dp, c.y + 8 * dp)) }; return true }; return false }
        }
        return pull >= 0 || tapped != null }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Whether the page should leave [i] to this, which draws it with its handles. */
    fun holds(i: Item) = on?.id == i.id
    fun draw(c: Canvas) { val i = now ?: return; val k = v.scene.k(i).toFloat(); val x = v.scene.ox(i).toFloat(); val y = v.scene.oy(i).toFloat(); val (b, ends, marks) = spots(i); if (b.bottom < 0 || b.top > v.height) return
        // The handles come once all rows are there.
        val part = v.part(i); if (part < 1f) { Extras.unfold(c, i, x, y, k, part); return }
        Extras.table(c, i, x, y, k, if (typing) row to col else null); if (v.reading) return
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = 0xFF3E7BFA.toInt(); val l = Extras.laid(i); c.drawRoundRect(x + l.lefts[col] * k, y + l.tops[row] * k, x + l.lefts[col + 1] * k, y + l.tops[row + 1] * k, 3 * dp, 3 * dp, p)
        val tone = 0xFFBDB9A6.toInt(); p.strokeWidth = 1.4f * dp; p.color = tone; val gx = b.left - 7 * dp; val gy = b.top - 12 * dp; val r = 5 * dp; c.drawRoundRect(gx - r, gy - r, gx + r, gy + r, 1.6f * dp, 1.6f * dp, p); c.drawLine(gx, gy - r, gx, gy + r, p); c.drawLine(gx - r, gy, gx + r, gy, p)
        p.style = Paint.Style.FILL; for (q in ends) { p.color = 0xFFC9C6BB.toInt(); c.drawRoundRect(q.x - 8 * dp, q.y - 4.5f * dp, q.x + 8 * dp, q.y + 4.5f * dp, 3 * dp, 3 * dp, p); p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = 1.2f * dp; for (d in floatArrayOf(-1f, 1f)) { c.drawLine(q.x + d * 2 * dp, q.y - 2 * dp, q.x + d * 4.2f * dp, q.y, p); c.drawLine(q.x + d * 4.2f * dp, q.y, q.x + d * 2 * dp, q.y + 2 * dp, p) }; p.style = Paint.Style.FILL }
        p.color = tone; marks.first.let { c.drawRoundRect(it.x - 8.5f * dp, it.y - 2.2f * dp, it.x + 8.5f * dp, it.y + 2.2f * dp, 2.2f * dp, 2.2f * dp, p) }; marks.second.let { c.drawRoundRect(it.x - 2.2f * dp, it.y - 8.5f * dp, it.x + 2.2f * dp, it.y + 8.5f * dp, 2.2f * dp, 2.2f * dp, p) } }
}
