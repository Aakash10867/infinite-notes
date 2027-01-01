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
import com.aakash.infinitenotes.core.Big
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Something that was worked out about a problem. [job] is a name of [Solver.Job], or ASK for a question. */
class Found(val job: String, val title: String, val x: String, val raw: String, val rows: List<Tex.Row>, val strong: Boolean, var truth: Int = -1, var how: String = "")

/** One problem on a page: where it is, what was read there, and all that was worked out about it. */
class Sum(val frame: Neat.Frame, val at: RectF, var whole: RectF, var kind: String, val rows: ArrayList<Tex.Row>, val found: ArrayList<Found>, var read: Boolean) {
    var busy = false
    val solved get() = found.any { it.job !in setOf("HINT", "EXPLAIN", "ASK", "GRAPH", "PRACTICE") }
    /** Ticks and crosses from the last check, by line. */
    var marks: Map<Int, Int> = emptyMap()
    fun row(n: Int): RectF? { val b = rows.getOrNull(n)?.box ?: return null; return RectF(whole.left + b[1] / 1000f * whole.width(), whole.top + b[0] / 1000f * whole.height(), whole.left + b[3] / 1000f * whole.width(), whole.top + b[2] / 1000f * whole.height()) }
    val text get() = rows.joinToString(" ") { it.text }

    fun pack() = JSONObject().put("at", four(at)).put("all", four(whole)).put("k", kind).put("r", lines(rows)).put("ok", read).put("f", JSONArray().also { a -> for (f in found) a.put(JSONObject().put("j", f.job).put("t", f.title).put("x", f.x).put("a", f.raw).put("r", lines(f.rows)).put("s", f.strong).put("v", f.truth).put("h", f.how)) })
        .also { if (frame.page == null) it.put("o", JSONArray().put(frame.x0.toString()).put(frame.y0.toString()).put(frame.f)) }
    companion object {
        private fun four(r: RectF) = JSONArray().put(r.left.toDouble()).put(r.top.toDouble()).put(r.right.toDouble()).put(r.bottom.toDouble())
        private fun four(a: JSONArray) = RectF(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())
        private fun lines(l: List<Tex.Row>) = JSONArray().also { a -> for (r in l) a.put(JSONObject().put("b", JSONArray(r.box.toList())).put("t", r.text).put("w", r.words).put("d", JSONObject().also { d -> for ((k, v) in r.doubt) d.put(k, JSONArray(v)) })) }
        private fun lines(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.map { o -> val b = o.getJSONArray("b"); val d = o.getJSONObject("d"); Tex.Row(IntArray(4) { b.getInt(it) }, o.getString("t"), d.keys().asSequence().associateWith { k -> d.getJSONArray(k).let { l -> (0 until l.length()).map(l::getString) } }, o.getBoolean("w")) }
        fun of(o: JSONObject, page: Neat.Frame): Sum { val c = o.optJSONArray("o"); val f = if (c == null) page else Neat.Frame(null, Big.parse(c.getString(0)), Big.parse(c.getString(1)), c.getDouble(2), page.dp); val a = o.getJSONArray("f")
            return Sum(f, four(o.getJSONArray("at")), four(o.getJSONArray("all")), o.getString("k"), ArrayList(lines(o.getJSONArray("r"))), ArrayList((0 until a.length()).map { a.getJSONObject(it) }.map { Found(it.getString("j"), it.getString("t"), it.getString("x"), it.getString("a"), lines(it.getJSONArray("r")), it.getBoolean("s"), it.getInt("v"), it.getString("h")) }), o.getBoolean("ok")) }
    }
}

/** Finds the maths on a page and keeps it: tap an outlined problem, or draw around anything. */
class MathsFind(private val v: PageView) {
    private val dp = v.resources.displayMetrics.density; private val solver = Solver(v.context.applicationContext)
    /** The problems of one page. [print] tells whether the page has changed since they were looked for. */
    class Sheet(val key: String, val note: String, var sums: List<Sum>, var print: Int)
    /** ADDING: drawing around one more, while the window waits. */
    enum class State { OFF, LOOKING, READY, EMPTY, TROUBLE, ADDING }
    var state = State.OFF; private set
    var trouble = ""; private set
    var onState: () -> Unit = {}
    var onChosen: (Sum) -> Unit = {}
    var onAll: () -> Unit = {}
    lateinit var store: Store
    private val sheets = HashMap<String, Sheet>(); private var turn = 0; private var since = 0L
    /** The page whose problems are outlined, and the one that is open. */
    var sheet: Sheet? = null; private set
    var on: Sum? = null; private set
    val sums get() = sheet?.sums ?: emptyList()

    private fun toScreen(r: RectF, f: Neat.Frame) = RectF(v.neat.screenX(r.left, f), v.neat.screen(r.top, f), v.neat.screenX(r.right, f), v.neat.screen(r.bottom, f))
    private fun toPage(r: RectF, f: Neat.Frame) = RectF(v.neat.localX(r.left, f), v.neat.local(r.top, f), v.neat.localX(r.right, f), v.neat.local(r.bottom, f))
    private val page get() = v.stack?.let { it.pages[v.current] }
    private val key get() = page?.id ?: "canvas:${v.note}"
    private fun print(): Int { val p = page?.id; return v.scene.items.filter { it.page == p }.sumOf { it.id.hashCode() } }
    /** Whether the outlines belong to the page that is being looked at. */
    val here get() = sheet?.key == key
    val stale get() = sheet.let { it != null && it.sums.isNotEmpty() && here && it.print != print() }

    /** Shows what is known about this page, or looks for it. */
    fun open() {
        val k = key; val note = v.note ?: return; val mine = ++turn; v.finishText(); val had = sheets[k]; if (had != null && had.sums.isNotEmpty()) { offer(had); return }
        state = State.LOOKING; since = SystemClock.uptimeMillis(); on = null; sheet = null; onState(); v.redraw(); val f = v.neat.frame(page?.id)
        store.maths(k) { t -> if (turn != mine) return@maths; val old = runCatching { JSONObject(t!!).let { o -> val a = o.getJSONArray("l"); Sheet(k, note, (0 until a.length()).map { Sum.of(a.getJSONObject(it), f) }, o.getInt("p")) } }.getOrNull()
            if (old != null && old.sums.isNotEmpty()) { sheets[k] = old; offer(old) } else look() }
    }
    private fun offer(s: Sheet) { sheet = s; on = null; since = SystemClock.uptimeMillis(); state = State.READY; onState(); v.redraw() }
    /** Looks at the page anew. Answers of problems that are still there stay. */
    fun look() {
        val k = key; val note = v.note ?: return; val mine = ++turn; val page = page; val f = v.neat.frame(page?.id); val mark = print(); val before = sheets[k]?.sums ?: emptyList(); state = State.LOOKING; since = SystemClock.uptimeMillis(); onState(); v.redraw()
        // The whole page, or what is on the screen when there is no end to it.
        val seen = toPage(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), f)
        val area = if (page == null) seen else RectF(0f, 0f, PAGE_W.toFloat(), page.h.toFloat()).let { if (page.h <= 1700) it else RectF(0f, max(0f, seen.top), PAGE_W.toFloat(), min(page.h.toFloat(), seen.bottom)) }
        val shot = runCatching { v.pictureOf(toScreen(area, f)) }.getOrNull() ?: return
        thread(name = "find maths") { val got = runCatching { solver.find(shot) }.onFailure { android.util.Log.i("AI", "maths: $it") }
            v.post { if (turn != mine || state != State.LOOKING) return@post
                got.onSuccess { l -> val new = l.map { p -> val b = p.box; Sum(f, RectF(area.left + b[1] / 1000f * area.width(), area.top + b[0] / 1000f * area.height(), area.left + b[3] / 1000f * area.width(), area.top + b[2] / 1000f * area.height()).apply { inset(-10f, -8f) }, RectF(area), p.kind, ArrayList(p.rows), ArrayList(), true) }
                        sheet = Sheet(k, note, merge(before, new), mark).also { sheets[k] = it; if (it.sums.isNotEmpty()) save(it) }; on = null; since = SystemClock.uptimeMillis(); state = if (sums.isEmpty()) State.EMPTY else State.READY }
                    .onFailure { trouble = (it as? Trouble)?.message ?: "Couldn't look for maths"; state = State.TROUBLE }
                android.util.Log.i("AI", "maths found ${sums.size}"); onState(); v.redraw() } }
    }
    private fun bare(t: String) = t.filter { !it.isWhitespace() }.lowercase()
    private fun merge(old: List<Sum>, new: List<Sum>): List<Sum> {
        fun same(a: Sum, b: Sum): Float { val r = RectF(); if (!r.setIntersect(a.at, b.at)) return 0f; return r.width() * r.height() / min(a.at.width() * a.at.height(), b.at.width() * b.at.height()).coerceAtLeast(1f) }
        val worth = old.filter { it.found.isNotEmpty() || it.busy }; val used = HashSet<Sum>()
        val out = new.map { n -> val o = worth.filter { it !in used }.maxByOrNull { same(it, n) }?.takeIf { same(it, n) > .5f && (bare(it.text) == bare(n.text) || it.found.any { f -> bare(f.rows.joinToString(" ") { r -> r.text }) == bare(n.text) }) }; if (o != null) { used.add(o); o } else n }
        // Something he drew around himself stays while nothing found lies over it.
        return (out + worth.filter { o -> o !in used && new.none { same(it, o) > .3f } }).sortedBy { it.at.top }
    }
    private val waiting = HashSet<Sheet>()
    /** Something about a problem has changed. */
    fun changed(s: Sum) { v.redraw(); onState(); val t = sheets.values.find { s in it.sums } ?: return; if (waiting.add(t)) v.handler?.postDelayed({ waiting.remove(t); save(t) }, 300) ?: run { waiting.remove(t); save(t) } }
    private fun save(t: Sheet) { store.putMaths(t.key, t.note, JSONObject().put("p", t.print).put("l", JSONArray().also { a -> for (s in t.sums) a.put(s.pack()) }).toString()) }

    /** Where the found problems are on the screen, and what they say. */
    val found get() = sums.map { toScreen(it.at, it.frame) to Tex.Problem(it.kind, it.rows) }
    fun close() { if (state == State.OFF) return; turn++; state = State.OFF; if (on == null) sheet = null; loop.reset(); drawing = false; onState(); v.redraw() }
    /** The window is closed: the outlines go, the answers stay. */
    fun leave() { on = null; sheet = null; close(); v.redraw() }
    fun forget() { leave(); for (t in waiting) save(t); waiting.clear(); sheets.clear() }
    fun focus(s: Sum) { val t = sheets.values.find { s in it.sums } ?: return; if (on === s && sheet === t) return; turn++; state = State.OFF; sheet = t; on = s; onState(); v.redraw() }
    fun add() { state = State.ADDING; onState(); v.redraw() }

    fun choose(s: Sum) { turn++; state = State.OFF; on = s; loop.reset(); drawing = false; onState(); v.redraw(); onChosen(s) }
    fun shot(s: Sum): Bitmap? = runCatching { v.pictureOf(toScreen(s.at, s.frame).apply { inset(-6 * dp, -6 * dp) }) }.getOrNull()
    /** Brings a problem into view when it is not. */
    fun reveal(s: Sum, room: Float) { val r = toScreen(s.at, s.frame); if (r.top < 0 || r.bottom > v.height) v.nudge(r.centerY() - v.height * .4f) }
    /** Part of the screen, drawn around or selected, joins the others. */
    fun take(r: RectF) { val f = v.neat.frame(page?.id); val k = key; val note = v.note ?: return; val at = toPage(r, f); val s = Sum(f, at, RectF(at), "", ArrayList(), ArrayList(), false)
        fun go(t: Sheet) { t.sums = (t.sums + s).sortedBy { it.at.top }; sheets[k] = t; sheet = t; choose(s) }
        val had = sheets[k]; if (had != null) { go(had); return }
        store.maths(k) { t -> go(runCatching { JSONObject(t!!).let { o -> val a = o.getJSONArray("l"); Sheet(k, note, (0 until a.length()).map { Sum.of(a.getJSONObject(it), f) }, o.getInt("p")) } }.getOrNull() ?: Sheet(k, note, emptyList(), print())) } }

    // ---- choosing with the pen or a finger

    private val loop = Path(); private var drawing = false; private val box = RectF(); private var x0 = 0f; private var y0 = 0f; private var tapping = false
    private fun hit(x: Float, y: Float) = sums.filter { toScreen(it.at, it.frame).contains(x, y) }.minByOrNull { it.at.width() * it.at.height() }
    fun touch(e: MotionEvent): Boolean {
        val pen = e.getToolType(e.actionIndex).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }
        // While the window is there the pen writes as always; a finger's tap goes to another problem.
        if (state == State.OFF && (sums.isEmpty() || pen || v.typing)) { tapping = false; return false }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; tapping = true; if (pen) { drawing = true; loop.reset(); loop.moveTo(e.x, e.y); box.set(e.x, e.y, e.x, e.y) } }
            MotionEvent.ACTION_POINTER_DOWN -> tapping = false
            MotionEvent.ACTION_MOVE -> { if (hypot(e.x - x0, e.y - y0) > 12 * dp) tapping = false; if (drawing) { for (h in 0 until e.historySize) loop.lineTo(e.getHistoricalX(h), e.getHistoricalY(h)); loop.lineTo(e.x, e.y); box.union(e.x, e.y); v.redraw() } }
            MotionEvent.ACTION_UP -> { val was = drawing; drawing = false; loop.reset(); v.redraw()
                if (tapping && state != State.ADDING) hit(e.x, e.y)?.let { s -> v.post { choose(s) } } else if (was && box.width() > 24 * dp && box.height() > 14 * dp) { val r = RectF(box); v.post { take(r) } } }
            MotionEvent.ACTION_CANCEL -> { drawing = false; tapping = false; loop.reset(); v.redraw() }
        }
        return pen && state != State.OFF
    }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }; private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = android.graphics.DashPathEffect(floatArrayOf(7 * dp, 5 * dp), 0f); private val box2 = RectF()
    fun draw(g: Canvas) {
        val rise = Ui.EASE.getInterpolation(((SystemClock.uptimeMillis() - since) / 300f).coerceIn(0f, 1f))
        for (s in sums) { val r = toScreen(s.at, s.frame); if (r.bottom < 0 || r.top > v.height) continue; val open = s === on; val choosing = state == State.READY; r.inset(6 * dp * (1 - rise), 6 * dp * (1 - rise))
            if (open || choosing) { fill.color = Neat.BLUE; fill.alpha = ((if (open) 16 else 26) * rise).toInt(); g.drawRoundRect(r, 10 * dp, 10 * dp, fill) }
            line.color = Neat.BLUE; line.alpha = ((if (open) 255 else if (choosing) 230 else 150) * rise).toInt(); line.strokeWidth = (if (open) 2f else 1.5f) * dp; line.pathEffect = if (open) null else dash; g.drawRoundRect(r, 10 * dp, 10 * dp, line); line.pathEffect = null
            if (s.busy || s.solved) { val x = r.right; val y = r.top; fill.color = if (s.busy) Neat.BLUE else 0xFF2FA35A.toInt(); fill.alpha = 255; g.drawCircle(x, y, 9 * dp, fill); line.color = Color.WHITE; line.alpha = 255; line.strokeWidth = 2 * dp
                if (s.busy) { box2.set(x - 4.5f * dp, y - 4.5f * dp, x + 4.5f * dp, y + 4.5f * dp); g.drawArc(box2, SystemClock.uptimeMillis() % 900 * .4f, 250f, false, line); v.redraw() } else { g.drawLine(x - 4 * dp, y, x - 1 * dp, y + 3.2f * dp, line); g.drawLine(x - 1 * dp, y + 3.2f * dp, x + 4.2f * dp, y - 3.2f * dp, line) } } }
        if (sums.isNotEmpty() && rise < 1) v.redraw()
        if (drawing) { line.color = Neat.BLUE; line.alpha = 255; line.strokeWidth = 2.2f * dp; g.drawPath(loop, line) }
        for (k in sums) for ((n, m) in k.marks) { val r = toScreen(k.row(n) ?: continue, k.frame); val tone = when (m) { Solver.Mark.FINE -> 0xFF2FA35A.toInt(); Solver.Mark.WRONG -> 0xFFE5484D.toInt(); else -> 0xFF9A9AA0.toInt() }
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
    private fun chip(t: String, f: () -> Unit) = c.label(t, 14.5f, 0xFFA9C4FF.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = t; setPadding(px(14), 0, px(14), 0); background = Ui.ripple(Ui.round(0xFF33415F.toInt(), 17 * dp), 17 * dp); setOnClickListener { f() } }
    private val c get() = context
    private val all = chip("Solve all") { find.onAll() }; private val anew = chip("Search again") { find.look() }
    init { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xF52A2A2D.toInt(), 24 * dp); elevation = 10 * dp; isClickable = true; visibility = View.GONE; setPadding(px(18), 0, px(5), 0)
        addView(spin, LayoutParams(px(20), px(20)).apply { marginEnd = px(12) }); addView(word); for (b in listOf(anew, all)) addView(b, LayoutParams(-2, px(34)).apply { marginStart = px(12) }); addView(c.iconButton(R.drawable.ic_close, "Stop choosing maths", 0xFFE0E0E4.toInt(), 40, 11) { find.close() }, LayoutParams(px(40), px(48)).apply { marginStart = px(6) }) }
    fun refresh() {
        val s = find.state; spin.visibility = if (s == MathsFind.State.LOOKING) View.VISIBLE else View.GONE
        word.text = when (s) { MathsFind.State.LOOKING -> "Looking…  or draw around it"; MathsFind.State.READY -> "Tap a problem, or draw around one"; MathsFind.State.EMPTY -> "No maths found. Draw around it"; MathsFind.State.ADDING -> "Draw around a problem"; MathsFind.State.TROUBLE -> find.trouble; else -> word.text }
        if (s != MathsFind.State.OFF) { all.visibility = if (s == MathsFind.State.READY && find.sums.count { !it.solved } > 1) View.VISIBLE else View.GONE; anew.visibility = if (s == MathsFind.State.READY && find.stale) View.VISIBLE else View.GONE }
        if (s == MathsFind.State.OFF) { if (visibility == View.VISIBLE) animate().alpha(0f).translationY(20 * dp).setDuration(150).withEndAction { visibility = View.GONE }.start() }
        else if (visibility != View.VISIBLE || alpha < 1) { animate().cancel(); if (visibility != View.VISIBLE) { alpha = 0f; translationY = 20 * dp }; visibility = View.VISIBLE; animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Ui.EASE).withEndAction(null).start() }
    }
}
