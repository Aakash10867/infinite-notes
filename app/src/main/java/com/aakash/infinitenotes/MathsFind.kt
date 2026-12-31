package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.aakash.infinitenotes.core.PAGE_W
import com.aakash.infinitenotes.core.Tex
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Finds the maths on a page and lets you choose what to work on: tap an outlined problem, or draw around anything. */
class MathsFind(private val v: PageView) {
    private val dp = v.resources.displayMetrics.density; private val solver = Solver(v.context.applicationContext)
    /** Something on the page: where it is in the page's own measure, and what was read there. */
    class Spot(val frame: Neat.Frame, val at: RectF, val read: Tex.Problem?) { fun row(n: Int): RectF? { val b = read?.rows?.getOrNull(n)?.box ?: return null; val w = whole ?: return null; return RectF(w.left + b[1] / 1000f * w.width(), w.top + b[0] / 1000f * w.height(), w.left + b[3] / 1000f * w.width(), w.top + b[2] / 1000f * w.height()) }; var whole: RectF? = null }
    enum class State { OFF, LOOKING, READY, EMPTY, TROUBLE }
    var state = State.OFF; private set
    var trouble = ""; private set
    var onState: () -> Unit = {}
    var onChosen: (Spot, Bitmap) -> Unit = { _, _ -> }
    private var spots: List<Spot> = emptyList(); private var turn = 0; private var since = 0L
    /** What the open panel is about, with ticks and crosses beside its lines. */
    var kept: Spot? = null; set(s) { field = s; marks = emptyMap(); v.redraw() }
    var marks: Map<Int, Int> = emptyMap(); set(m) { field = m; v.redraw() }

    private fun toScreen(r: RectF, f: Neat.Frame) = RectF(v.neat.screenX(r.left, f), v.neat.screen(r.top, f), v.neat.screenX(r.right, f), v.neat.screen(r.bottom, f))
    private fun toPage(r: RectF, f: Neat.Frame) = RectF(v.neat.localX(r.left, f), v.neat.local(r.top, f), v.neat.localX(r.right, f), v.neat.local(r.bottom, f))

    fun open() {
        val mine = ++turn; val page = v.stack?.let { it.pages[v.current] }; val f = v.neat.frame(page?.id); spots = emptyList(); state = State.LOOKING; since = SystemClock.uptimeMillis(); onState(); v.redraw()
        // The whole page, or what is on the screen when there is no end to it.
        val seen = toPage(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), f)
        val area = if (page == null) seen else RectF(0f, 0f, PAGE_W.toFloat(), page.h.toFloat()).let { if (page.h <= 1700) it else RectF(0f, max(0f, seen.top), PAGE_W.toFloat(), min(page.h.toFloat(), seen.bottom)) }
        val shot = runCatching { v.pictureOf(toScreen(area, f)) }.getOrNull() ?: return
        thread(name = "find maths") { val got = runCatching { solver.find(shot) }.onFailure { android.util.Log.i("AI", "maths: $it") }
            v.post { if (turn != mine || state != State.LOOKING) return@post
                got.onSuccess { l -> spots = l.map { p -> val b = p.box; Spot(f, RectF(area.left + b[1] / 1000f * area.width(), area.top + b[0] / 1000f * area.height(), area.left + b[3] / 1000f * area.width(), area.top + b[2] / 1000f * area.height()).apply { inset(-10f, -8f) }, p).also { it.whole = area } }; since = SystemClock.uptimeMillis(); state = if (spots.isEmpty()) State.EMPTY else State.READY }
                    .onFailure { trouble = (it as? Trouble)?.message ?: "Couldn't look for maths"; state = State.TROUBLE }
                android.util.Log.i("AI", "maths found ${spots.size}"); onState(); v.redraw() } }
    }
    /** Where the found problems are on the screen, and what they say. */
    val found get() = spots.map { toScreen(it.at, it.frame) to it.read }
    fun close() { if (state == State.OFF) return; turn++; state = State.OFF; spots = emptyList(); loop.reset(); drawing = false; onState(); v.redraw() }

    private fun take(s: Spot) { val shot = v.pictureOf(toScreen(s.at, s.frame).apply { inset(-6 * dp, -6 * dp) }); close(); kept = s; onChosen(s, shot) }
    /** Part of the screen, drawn around or selected. */
    fun take(r: RectF) { val f = v.neat.frame(v.stack?.let { st -> st.pages[v.current].id }); val shot = v.pictureOf(r); close(); val s = Spot(f, toPage(r, f), null); kept = s; onChosen(s, shot) }

    // ---- choosing with the pen or a finger

    private val loop = Path(); private var drawing = false; private val box = RectF(); private var x0 = 0f; private var y0 = 0f; private var tapping = false
    private fun hit(x: Float, y: Float) = spots.filter { toScreen(it.at, it.frame).contains(x, y) }.minByOrNull { it.at.width() * it.at.height() }
    fun touch(e: MotionEvent): Boolean {
        if (state == State.OFF) return false; val pen = e.getToolType(e.actionIndex).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; tapping = true; if (pen) { drawing = true; loop.reset(); loop.moveTo(e.x, e.y); box.set(e.x, e.y, e.x, e.y) } }
            MotionEvent.ACTION_POINTER_DOWN -> tapping = false
            MotionEvent.ACTION_MOVE -> { if (hypot(e.x - x0, e.y - y0) > 12 * dp) tapping = false; if (drawing) { for (h in 0 until e.historySize) loop.lineTo(e.getHistoricalX(h), e.getHistoricalY(h)); loop.lineTo(e.x, e.y); box.union(e.x, e.y); v.redraw() } }
            MotionEvent.ACTION_UP -> { val was = drawing; drawing = false; loop.reset(); v.redraw()
                if (tapping) hit(e.x, e.y)?.let { s -> v.post { take(s) } } else if (was && box.width() > 24 * dp && box.height() > 14 * dp) { val r = RectF(box); v.post { take(r) } } }
            MotionEvent.ACTION_CANCEL -> { drawing = false; tapping = false; loop.reset(); v.redraw() }
        }
        return pen
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }; private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(g: Canvas) {
        val rise = Ui.EASE.getInterpolation(((SystemClock.uptimeMillis() - since) / 300f).coerceIn(0f, 1f))
        for (s in spots) { val r = toScreen(s.at, s.frame); r.inset(6 * dp * (1 - rise), 6 * dp * (1 - rise)); fill.color = Neat.BLUE; fill.alpha = (26 * rise).toInt(); g.drawRoundRect(r, 10 * dp, 10 * dp, fill); line.color = Neat.BLUE; line.alpha = (255 * rise).toInt(); line.strokeWidth = 1.8f * dp; g.drawRoundRect(r, 10 * dp, 10 * dp, line) }
        if (spots.isNotEmpty() && rise < 1) v.redraw()
        if (drawing) { line.color = Neat.BLUE; line.alpha = 255; line.strokeWidth = 2.2f * dp; g.drawPath(loop, line) }
        val k = kept ?: return; if (state != State.OFF) return
        toScreen(k.at, k.frame).let { r -> line.color = Neat.BLUE; line.alpha = 110; line.strokeWidth = 1.4f * dp; g.drawRoundRect(r, 10 * dp, 10 * dp, line) }
        for ((n, m) in marks) { val r = toScreen(k.row(n) ?: continue, k.frame); val tone = when (m) { Solver.Mark.FINE -> 0xFF2FA35A.toInt(); Solver.Mark.WRONG -> 0xFFE5484D.toInt(); else -> 0xFF9A9AA0.toInt() }
            if (m == Solver.Mark.WRONG) { fill.color = tone; fill.alpha = 24; r.inset(-5 * dp, -4 * dp); g.drawRoundRect(r, 7 * dp, 7 * dp, fill); line.color = tone; line.alpha = 255; line.strokeWidth = 1.8f * dp; g.drawRoundRect(r, 7 * dp, 7 * dp, line); r.inset(5 * dp, 4 * dp) }
            val x = min(r.right + 20 * dp, v.width - 14 * dp); val y = r.centerY(); fill.color = tone; fill.alpha = 255; g.drawCircle(x, y, 9 * dp, fill); line.color = Color.WHITE; line.alpha = 255; line.strokeWidth = 2 * dp
            when (m) { Solver.Mark.FINE -> { g.drawLine(x - 4 * dp, y, x - 1 * dp, y + 3.2f * dp, line); g.drawLine(x - 1 * dp, y + 3.2f * dp, x + 4.2f * dp, y - 3.2f * dp, line) }
                Solver.Mark.WRONG -> { g.drawLine(x - 3.2f * dp, y - 3.2f * dp, x + 3.2f * dp, y + 3.2f * dp, line); g.drawLine(x + 3.2f * dp, y - 3.2f * dp, x - 3.2f * dp, y + 3.2f * dp, line) }
                else -> g.drawLine(x - 3.6f * dp, y, x + 3.6f * dp, y, line) } }
    }
}

/** Says what to do while choosing. */
@SuppressLint("ViewConstructor")
class FindBar(c: android.content.Context, private val find: MathsFind) : LinearLayout(c) {
    private val word = c.label("", 15f, bold = true); private val spin = ProgressBar(c).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFF8DB1FF.toInt()) }
    init { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xF52A2A2D.toInt(), 24 * dp); elevation = 10 * dp; isClickable = true; visibility = View.GONE; setPadding(px(18), 0, px(5), 0)
        addView(spin, LayoutParams(px(20), px(20)).apply { marginEnd = px(12) }); addView(word); addView(c.iconButton(R.drawable.ic_close, "Stop choosing maths", 0xFFE0E0E4.toInt(), 40, 11) { find.close() }, LayoutParams(px(40), px(48)).apply { marginStart = px(8) }) }
    fun refresh() {
        spin.visibility = if (find.state == MathsFind.State.LOOKING) View.VISIBLE else View.GONE
        word.text = when (find.state) { MathsFind.State.LOOKING -> "Looking…  or draw around it"; MathsFind.State.READY -> "Tap a problem, or draw around one"; MathsFind.State.EMPTY -> "No maths found. Draw around it"; MathsFind.State.TROUBLE -> find.trouble; else -> word.text }
        if (find.state == MathsFind.State.OFF) { if (visibility == View.VISIBLE) animate().alpha(0f).translationY(20 * dp).setDuration(150).withEndAction { visibility = View.GONE }.start() }
        else if (visibility != View.VISIBLE || alpha < 1) { animate().cancel(); if (visibility != View.VISIBLE) { alpha = 0f; translationY = 20 * dp }; visibility = View.VISIBLE; animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Ui.EASE).withEndAction(null).start() }
    }
}
