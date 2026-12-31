package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.aakash.infinitenotes.core.*
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Everything done to handwriting: straightening it, turning it into text, and helping while it is written. */
class Neat(private val v: PageView) {
    private val c = v.context; private val dp = c.resources.displayMetrics.density
    private val work = Executors.newSingleThreadExecutor()

    /** Where strokes are measured: from the page's corner in page units, or from the screen's corner on a canvas. */
    class Frame(val page: Page?, val x0: Big, val y0: Big, val f: Double, val dp: Float) {
        /** Page units per dp of handwriting, to tell writing from specks. */
        val ruled = if (page != null && page.pdf == null) Papers.ruled(page) else null
        val width = if (page != null) PAGE_W.toFloat() - 14 else 1e7f
        fun path(i: Item): Hand.Path { val dx = i.x - x0; val dy = i.y - y0; val n = i.pts.size
            return Hand.Path(FloatArray(n) { ((dx + i.pts.x[it] / i.scale) * f).toFloat() }, FloatArray(n) { ((dy + i.pts.y[it] / i.scale) * f).toFloat() }, (i.width / i.scale * f).toFloat()) }
        fun item(i: Item, p: Hand.Path): Item { val dx = i.x - x0; val dy = i.y - y0; val o = i.pts
            return i.with(width = (p.thick / f * i.scale).toFloat(), pts = Points(FloatArray(o.size) { ((p.x[it] / f - dx) * i.scale).toFloat() }, FloatArray(o.size) { ((p.y[it] / f - dy) * i.scale).toFloat() }, o.t, o.pressure, o.tilt, o.orient)) }
    }
    fun frame(page: String?): Frame { val p = v.stack?.pages?.find { it.id == page }; return if (p != null) Frame(p, Big.ZERO, Big.ZERO, 1.0, dp) else Frame(null, v.camera.x, v.camera.y, v.camera.scale / dp, dp) }
    private fun ink(i: Item) = i.inked && !i.kind.high && !i.kind.pinned && !i.kind.exact
    private fun near(i: Item) = i.page != null || (i.scale / v.camera.scale).let { it in .2..5.0 }

    // ---------------------------------------------------------------- tidying a page or a selection

    enum class Way(val label: String, val icon: Int) { ALIGN("Align", R.drawable.ic_align), SHAPE("Neaten", R.drawable.ic_clean), TEXT("To text", R.drawable.ic_to_text) }

    /** One piece of writing and the text it becomes. */
    class Block(val ink: List<Item>, val l: Float, val r: Float, val foot: Float, val end: Float, val tall: Float, val rows: Int, var text: String = "")

    inner class Sweep(val all: List<Item>, val frame: Frame, val whole: Boolean, var way: Way) {
        val at = all.associateWith { val p = frame.path(it); (p.t + p.b) / 2 }
        var top = all.minOf { frame.path(it).t } - 8; var bottom = all.maxOf { frame.path(it).b } + 8
        val left = all.minOf { frame.path(it).l } - 12; val right = all.maxOf { frame.path(it).r } + 12
        val chosen get() = if (!whole) all else all.filter { at[it]!! in top..bottom }
        var now: Map<Item, Item> = emptyMap(); var blocks: List<Block> = emptyList(); var busy = false; var trouble = false; var turn = 0; var changedAt = 0L
        val text get() = blocks.joinToString("\n") { it.text }.trim()
    }
    var sweep: Sweep? = null
        private set
    var onSweep: () -> Unit = {}
    private var grab = 0

    fun open(way: Way = Way.ALIGN, some: List<Item>? = null): Boolean {
        close(); val page = some?.firstOrNull { ink(it) }?.page ?: v.stack?.pages?.get(v.current)?.id
        val all = (some ?: v.scene.items.filter { it.page == page && (page != null || v.scene.visible(it, v.width.toFloat(), v.height.toFloat())) }).filter { ink(it) && it.page == page && near(it) }
        if (all.isEmpty()) return false
        sweep = Sweep(all, frame(page), some == null, way); redo(); return true
    }
    fun close() { val s = sweep ?: return; s.turn++; sweep = null; v.redraw(); onSweep() }
    fun choose(w: Way) { val s = sweep ?: return; if (s.way == w) return; s.way = w; redo() }

    /** Works out what the chosen lines become, and shows it on the page. */
    private fun redo() {
        val s = sweep ?: return; val turn = ++s.turn; val some = s.chosen; val way = s.way; val f = s.frame
        s.trouble = false; s.busy = some.isNotEmpty()
        if (some.isEmpty() || way == Way.TEXT) { s.now = emptyMap(); s.blocks = emptyList() }
        onSweep(); v.redraw(); if (some.isEmpty()) return
        fun back(g: () -> Unit) = v.post { if (sweep === s && s.turn == turn) { g(); onSweep(); v.redraw() } }
        work.execute { runCatching {
            if (way != Way.TEXT) { val from = some.map(f::path); val to = Hand.tidy(from, f.ruled, f.width, way == Way.SHAPE)
                val new = some.indices.filter { to[it] !== from[it] }.associate { some[it] to f.item(some[it], to[it]).also { i -> Ink.shape(i) } }
                val t = to.minOf { it.t } - 8; val e = to.maxOf { it.b } + 8
                back { new.values.forEach(v.scene::place); s.now = new
                    // The band holds the writing where it stands now, as long as that takes in nothing else.
                    if (s.whole && grab == 0) { val a = min(t, s.top); val z = max(e, s.bottom); if (s.at.values.count { it in a..z } == some.size) { s.top = a; s.bottom = z } }
                    s.busy = false; s.changedAt = SystemClock.uptimeMillis() }
            } else { val b = blocks(some, f)
                // The tablet's own reading is there at once; the better one with formulas replaces it.
                if (!Reader.fetched()) Thread { Reader.fetch() }.start() else runCatching { for (k in b) k.text = Reader.hear(Reader.rows(k.ink.map { f.path(it) }).map { r -> r.map { n -> f.path(k.ink[n]) to k.ink[n].pts.t } }).joinToString("\n") }
                if (b.any { it.text.isNotEmpty() }) back { s.blocks = b }
                val better = runCatching { Reader.read(c.applicationContext, b.map { picture(it, f) }) }.onFailure { android.util.Log.i("AI", "handwriting: $it") }.getOrNull()
                back { s.busy = false; if (better != null && better.size == b.size) { b.forEachIndexed { n, k -> if (better[n].isNotBlank()) k.text = better[n] }; android.util.Log.i("AI", "handwriting read online") } else s.trouble = true; s.blocks = b }
            } }.onFailure { android.util.Log.w("AI", "tidying", it); back { s.busy = false; s.trouble = true } } }
    }

    /** Keeps what is shown. */
    fun keep(): Boolean {
        val s = sweep ?: return false
        if (s.way != Way.TEXT) { val now = s.now; if (now.isEmpty()) { close(); return false }; close(); v.trade(now.keys.toList(), now.values.toList(), glide = false); return true }
        val b = s.blocks.filter { it.text.isNotBlank() }; if (b.isEmpty()) return false; val new = set(b, s.frame); close(); v.trade(b.flatMap { it.ink }, new); return true
    }

    /** Writing cut into pieces with space between them. Drawings are left out. */
    private fun blocks(ink: List<Item>, f: Frame): List<Block> {
        val paths = ink.map(f::path); val lines = Hand.lines(paths).sortedBy { it.base.at(it.mid) }; val sets = ArrayList<ArrayList<Hand.Line>>()
        val steps = lines.zipWithNext { a, b -> b.base.at(b.mid) - a.base.at(a.mid) }.filter { it > 0 }.sorted(); val usual = if (steps.isEmpty()) 1e9f else steps[steps.size / 2]
        for (l in lines) { val y = l.base.at(l.mid)
            val home = sets.lastOrNull { s -> val z = s.last(); val d = y - z.base.at(z.mid); d < max(1.8f * usual, 3.4f * l.base.tall) && min(l.r, s.maxOf { it.r }) - max(l.l, s.minOf { it.l }) > -4 * l.base.tall && (l.solid || z.solid || l.base.tall / z.base.tall in .6f..1.65f) }
            if (home != null) home.add(l) else sets.add(arrayListOf(l)) }
        return sets.map { s -> val on = s.flatMap { it.on }; val first = s.first(); val last = s.last(); val tall = s.map { it.base.tall }.sorted()[s.size / 2]
            Block(on.map { ink[it] }, on.minOf { paths[it].l }, on.maxOf { paths[it].r }, first.base.at(first.mid), last.base.at(last.mid), tall, s.size) }.let { b -> if (b.size <= 10) b else b.sortedByDescending { it.ink.size }.take(10).sortedBy { it.foot } }
    }

    private fun picture(b: Block, f: Frame): Bitmap {
        val p = b.ink.map(f::path); val l = p.minOf { it.l } - 14; val t = p.minOf { it.t } - 14; val w = p.maxOf { it.r } + 14 - l; val h = p.maxOf { it.b } + 14 - t
        val k = min(34f / b.tall, 1700f / max(w, h)).coerceAtLeast(.05f); val m = Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val g = Canvas(m)
        g.drawColor(f.page?.tint ?: v.tint); g.scale(k, k); g.translate(-l, -t)
        Export.ink(g, b.ink, k, { ((it.x - f.x0) * f.f).toFloat() }, { ((it.y - f.y0) * f.f).toFloat() }, { (f.f / it.scale).toFloat() }); return m
    }

    /** Text in the place of handwriting, about as large as it was. */
    private fun set(blocks: List<Block>, f: Frame): List<Item> {
        val q = v.unit; val out = ArrayList<Item>(); val talls = blocks.map { it.tall }.sorted(); val usual = talls[talls.size / 2]; var under = Float.NEGATIVE_INFINITY; val placed = ArrayList<FloatArray>()
        for (b in blocks) {
            // Capitals fill the whole height that small letters only half fill.
            val high0 = b.text.count { it.isUpperCase() } > .6f * b.text.count { it.isLetter() }
            val size = ((if (b.tall / usual in .75f..1.35f) usual else b.tall) / (if (high0) .72f else .54f)).coerceIn(15f, 90f)
            val step = f.ruled?.second?.takeIf { it > 8 }; val line = if (step != null) kotlin.math.ceil(size * 1.18f / step) * step else size * 1.35f
            // Room that was only the space between lines of writing is not an empty line.
            if (b.rows > 1 && line > .7f * (b.end - b.foot) / (b.rows - 1)) b.text = b.text.replace(Regex("\n\\s*\n"), "\n")
            var foot = if (step != null) f.ruled!!.first + max(0, Math.round((b.foot - f.ruled.first) / step)) * step - 5 else b.foot
            val beside: Float? = blocks.filter { it !== b && it.l > b.r && it.foot < b.end + b.tall && it.end > b.foot - b.tall }.minOfOrNull { it.l }
            val wide: Float = if (beside != null) beside - b.l - 12 else if (f.page != null) PAGE_W.toFloat() - 36 - b.l else max((b.r - b.l) * 1.1f, 260f)
            val px = (size * q / f.f).toFloat(); val rise = Type.rise(px) / q.toFloat() * f.f.toFloat()
            // Text that needs more room than the writing did pushes the next piece down.
            for (o in placed) if (o[0] < b.l + wide && o[2] > b.l && foot - rise < o[3]) foot = if (step != null) foot + kotlin.math.ceil((o[3] - foot + rise) / step) * step else o[3] + rise
            val w = (wide * q / f.f).toFloat().coerceAtLeast(px); val high = (line * q / f.f).toFloat(); val tall = Type.tall(b.text, px, w, high)
            out.add(v.typed(b.text, f.x0 + Big.of(b.l / f.f), f.y0 + Big.of((foot - rise) / f.f), q, px, w, high, f.page?.id, tall).with(color = tone(b.ink)).also(Ink::shape))
            placed.add(floatArrayOf(b.l, foot - rise, b.l + wide, foot - rise + (tall / q * f.f).toFloat()))
        }
        return out
    }
    private fun tone(ink: List<Item>) = ink.groupingBy { it.color or (255 shl 24) }.eachCount().maxBy { it.value }.key

    // ---- the part of the page that is chosen

    fun screen(y: Float, f: Frame) = (((f.y0 - v.camera.y) + y / f.f + v.topOf(f.page?.id)) * v.camera.scale).toFloat()
    fun screenX(x: Float, f: Frame) = (((f.x0 - v.camera.x) + x / f.f + v.leftOf(f.page?.id)) * v.camera.scale).toFloat()
    fun localX(x: Float, f: Frame) = ((x / v.camera.scale - (f.x0 - v.camera.x) - v.leftOf(f.page?.id)) * f.f).toFloat()
    fun local(y: Float, f: Frame) = ((y / v.camera.scale - (f.y0 - v.camera.y) - v.topOf(f.page?.id)) * f.f).toFloat()

    /** The band's two handles, and the pen drawn down over some lines. True when the touch is used up. */
    fun touch(e: MotionEvent): Boolean {
        val s = sweep ?: return false; val pen = e.getToolType(e.actionIndex).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { grab = 0; if (s.whole) { val t = screen(s.top, s.frame); val b = screen(s.bottom, s.frame); val r = 30 * dp
                grab = if (abs(e.y - b) < r && abs(e.y - b) <= abs(e.y - t)) 2 else if (abs(e.y - t) < r) 1 else if (pen) 3 else 0
                if (grab == 3) { s.top = local(e.y, s.frame); s.bottom = s.top } }; return grab != 0 || pen }
            MotionEvent.ACTION_MOVE -> { if (grab == 0) return pen; val y = local(e.y, s.frame)
                if (grab == 1) s.top = min(y, s.bottom - 10) else if (grab == 2) s.bottom = max(y, s.top + 10) else { if (y < s.top || y - s.top < s.bottom - y && y < s.bottom) s.top = y else s.bottom = y }
                v.redraw(); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (grab == 0) return pen; grab = 0; redo(); return true }
        }
        return pen
    }

    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE }
    fun draw(g: Canvas) {
        sweep?.let { s -> val f = s.frame; val t = screen(s.top, f); val b = screen(s.bottom, f)
            val l = if (s.whole && f.page != null) max(0f, screenX(0f, f)) else screenX(s.left, f); val r = if (s.whole && f.page != null) min(v.width.toFloat(), screenX(PAGE_W.toFloat(), f)) else screenX(s.right, f)
            fill.color = BLUE; fill.alpha = 20; g.drawRoundRect(l, t, r, b, 6 * dp, 6 * dp, fill); fill.alpha = 255; edge.color = BLUE; edge.strokeWidth = 1.6f * dp
            if (!s.whole) { g.drawRoundRect(l, t, r, b, 6 * dp, 6 * dp, edge); return@let }
            for ((z, up) in listOf(t to true, b to false)) { g.drawLine(l, z, r, z, edge); val y = z + (if (up) -11 else 11) * dp; val x = (l + r) / 2; fill.color = BLUE; g.drawRoundRect(x - 24 * dp, y - 11 * dp, x + 24 * dp, y + 11 * dp, 11 * dp, 11 * dp, fill)
                edge.color = Color.WHITE; edge.strokeWidth = 2 * dp; val q = if (up) -1 else 1; g.drawLine(x - 5 * dp, y - 2.4f * dp * q, x, y + 2.4f * dp * q, edge); g.drawLine(x, y + 2.4f * dp * q, x + 5 * dp, y - 2.4f * dp * q, edge); edge.color = BLUE; edge.strokeWidth = 1.6f * dp } }
        val n = now; if (n != null && guide && live) { val age = SystemClock.uptimeMillis() - guideAt; if (age < STAY) { val f = here ?: return; val y = screen(n.foot + 1.5f, f)
            edge.color = BLUE; edge.alpha = (150 * min(1f, min(age / 200f, (STAY - age) / 600f)).coerceAtLeast(0f)).toInt(); edge.strokeWidth = 1.4f * dp; edge.pathEffect = dash
            g.drawLine(screenX(n.l - n.tall, f), y, if (f.page != null) screenX(PAGE_W.toFloat() - 24, f) else v.width.toFloat(), y, edge); edge.pathEffect = null; edge.alpha = 255; if (age < 200 || age > STAY - 600) v.redraw() else v.postDelayed(again, STAY - 590 - age) } }
    }
    private val again = Runnable { v.redraw() }
    private val dash = android.graphics.DashPathEffect(floatArrayOf(7 * dp, 6 * dp), 0f)

    // ---------------------------------------------------------------- while writing

    var guide = false; var align = false; var shape = false
    /** S Pen to text: what is written becomes typed text by itself. */
    var text = false; set(b) { if (field != b) { field = b; calm(); if (b) Thread { if (!Reader.fetched()) { v.post { v.inform("Getting the handwriting reader, 20 MB, only once") }; Reader.fetch() } }.start() } }
    private val live get() = guide || align || shape
    private val fresh = ArrayList<Item>()
    private var now: Hand.Now? = null; private var here: Frame? = null; private var guideAt = 0L; private var step = 0f
    private var last: Item? = null; private var lastEnd = 0f
    private val pause = Runnable { if (text) hear() else settle() }

    fun penDown() { v.removeCallbacks(pause) }
    fun wrote(i: Item) { if (!live && !text || !ink(i)) return; fresh.add(i); v.removeCallbacks(pause) }
    fun penUp() { if (fresh.isNotEmpty()) v.postDelayed(pause, if (text) 850 else 520) }
    fun calm() { v.removeCallbacks(pause); fresh.clear(); now = null; last = null; step = 0f }

    private fun taken(): Pair<List<Item>, Frame>? { val there = v.scene.items.toHashSet(); val ink = fresh.filter { it in there }; fresh.clear(); val page = ink.lastOrNull()?.page ?: if (ink.isEmpty()) return null else null; return ink.filter { it.page == page } to frame(page) }

    private fun settle() {
        if (v.busy) { v.postDelayed(pause, 200); return }
        val (ink, f) = taken() ?: return; val old = here
        if (old == null || old.page?.id != f.page?.id) { now = null; step = 0f }
        // On a canvas, places are measured from where the screen was when the line began.
        val at = if (now != null && f.page == null && old != null && abs(old.f / f.f - 1) < .02) old else { if (f.page == null) now = null; f }
        here = at; val all = ink.map(at::path); val gone = ArrayList<Item>(); val new = ArrayList<Item>()
        for (row in Hand.lines(all).sortedBy { it.on.min() }) {
            if (row.solid || row.base.tall !in 5f..130f) continue
            val p = row.on.map { all[it] }; var was = now; if (was != null && !Hand.follows(was, p)) { val y = row.base.at(row.mid) - was.foot
                now = null; if (at.ruled == null && align && step > 0 && abs(y - step) < .5f * was.tall) now = Hand.Now(was.foot + step, was.tall, row.l, row.l); if (y in was.tall * 1.2f..was.tall * 7) step = if (now != null) step else y else step = 0f; was = now }
            val (to, n) = Hand.settle(p, was, if (align) at.ruled else null, align, shape) ?: continue; now = n; guideAt = SystemClock.uptimeMillis()
            if (align || shape) row.on.forEachIndexed { k, q -> if (to[k] !== p[k]) { gone.add(ink[q]); new.add(at.item(ink[q], to[k]).also { Ink.shape(it) }) } }
        }
        if (gone.isNotEmpty()) v.trade(gone, new); v.redraw()
    }

    /** Reads what was just written and types it there. */
    private fun hear() {
        val (ink, f) = taken() ?: return; val note = v.note; val before = last?.text ?: ""
        work.execute {
            val paths = ink.map(f::path); val rows = Hand.lines(paths).filter { it.base.tall in 5f..160f && it.on.isNotEmpty() }.sortedBy { it.on.min() }
            val said = rows.map { r -> runCatching { Reader.hear(listOf(r.on.sorted().map { paths[it] to ink[it].pts.t }), before).firstOrNull() }.getOrNull()?.trim() }
            v.post { if (v.note != note || !text) return@post; val there = v.scene.items.toHashSet()
                rows.forEachIndexed { n, r -> val t = said[n]; val on = r.on.map { ink[it] }; if (!t.isNullOrBlank() && on.all { it in there }) type(t, on, r, f) } }
        }
    }
    private fun type(t: String, ink: List<Item>, r: Hand.Line, f: Frame) {
        val foot = r.base.at(r.mid); val now = r.r; val was = last?.takeIf { l -> l.page == f.page?.id && v.scene.items.any { it === l } }
        if (was != null) { val k = f.f / was.scale; val line = (was.pts.y[2] * k).toFloat(); val x = ((was.x - f.x0) * f.f).toFloat(); val rows = Type.lay(was).lineCount
            val end = ((was.y - f.y0) * f.f + (Type.rise(was.width) + (rows - 1) * was.pts.y[2]) * k).toFloat(); val d = foot - end
            val on = r.l > lastEnd - r.base.tall; val join = if (abs(d) < .62f * line && on) " " else if (d in -.1f * line..1.7f * line && !on && abs(r.l - x) < 80) "\n" else null
            if (join != null) { val s = was.text + join + t; val new = v.typed(s, was.x, was.y, was.scale, was.width, was.pts.x[1], was.pts.y[2], was.page, Type.tall(s, was.width, was.pts.x[1], was.pts.y[2])).with(color = was.color).also(Ink::shape); last = new; lastEnd = now; v.trade(ink + was, listOf(new)); return } }
        val new = v.typedAt(t, screenX(r.l, f), screen(foot, f)).with(color = tone(ink)).also(Ink::shape); last = new; lastEnd = now; v.trade(ink, listOf(new))
    }

    companion object { const val BLUE = 0xFF3E7BFA.toInt(); private const val STAY = 3500L }
}

/** The card at the bottom while handwriting is tidied: three ways, the text it becomes, and done. */
@SuppressLint("ViewConstructor")
class NeatBar(c: android.content.Context, private val neat: Neat, private val said: (String) -> Unit) : LinearLayout(c) {
    private val tabs = LinearLayout(c); private val spin = ProgressBar(c).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFF8DB1FF.toInt()) }
    private val words: TextView = c.label("", 16f).apply { contentDescription = "Handwriting as text"; setTextIsSelectable(true); setLineSpacing(0f, 1.2f) }
    private val copy = c.iconButton(R.drawable.ic_copy, "Copy handwriting text", 0xFFC8C8CC.toInt(), 40, 10) { neat.sweep?.text?.takeIf { it.isNotEmpty() }?.let { t -> c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("handwriting", t)); said("Copied") } }
    private val scroll = object : ScrollView(c) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(px(190), MeasureSpec.AT_MOST)) }
    private val preview = LinearLayout(c).apply { setPadding(px(20), px(14), px(8), 0); addView(scroll.apply { addView(words) }, LayoutParams(0, -2, 1f)); addView(copy, LayoutParams(px(40), px(40))) }
    private val done = c.iconButton(R.drawable.ic_check, "Keep tidied writing", Color.WHITE, 40, 10) { if (neat.keep()) said("") else if (neat.sweep != null) said("Nothing to change yet") }.apply { background = Ui.ripple(Ui.oval(Neat.BLUE), px(20).toFloat()) }
    private var shown: Neat.Way? = null

    init { orientation = VERTICAL; background = Ui.round(0xF52A2A2D.toInt(), 28 * dp); elevation = 10 * dp; isClickable = true; visibility = View.GONE; contentDescription = "Tidy handwriting"
        addView(preview, LayoutParams(px(560), -2))
        addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), px(8), px(8), px(8)); addView(c.iconButton(R.drawable.ic_close, "Leave writing as it is", 0xFFE0E0E4.toInt(), 40, 11) { neat.close() }, LayoutParams(px(40), px(40)))
            addView(tabs, LayoutParams(0, px(40), 1f).apply { marginStart = px(8); marginEnd = px(8) }); addView(FrameLayout(c).apply { addView(done, FrameLayout.LayoutParams(px(40), px(40))); addView(spin, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER)) }, LayoutParams(px(40), px(40))) }, LayoutParams(px(560), -2)) }

    fun refresh() {
        val s = neat.sweep
        if (s == null) { if (visibility == View.VISIBLE) { shown = null; animate().cancel(); animate().alpha(0f).translationY(24 * dp).setDuration(160).withEndAction { visibility = View.GONE }.start() }; return }
        if (shown != s.way) { shown = s.way; tabs.removeAllViews()
            for (w in Neat.Way.entries) tabs.addView(LinearLayout(context).apply { gravity = Gravity.CENTER; contentDescription = w.label + " handwriting"; background = Ui.ripple(if (w == s.way) Ui.round(0xFF505056.toInt(), 20 * dp) else null, px(20).toFloat())
                addView(android.widget.ImageView(context).apply { setImageResource(w.icon); setColorFilter(if (w == s.way) Color.WHITE else 0xFFB0B0B5.toInt()) }, LayoutParams(px(20), px(20)).apply { marginEnd = px(8) }); addView(context.label(w.label, 14.5f, if (w == s.way) Color.WHITE else 0xFFB0B0B5.toInt(), true)); setOnClickListener { neat.choose(w) } }, LayoutParams(0, -1, 1f)) }
        val t = s.text; val text = s.way == Neat.Way.TEXT
        preview.visibility = if (text) View.VISIBLE else View.GONE; copy.visibility = if (t.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (text) { words.text = if (t.isNotEmpty()) Maths.rich(t, words.textSize, Ui.TEXT, px(480).toFloat()) else if (s.busy) "Reading…" else if (s.trouble) "Can't read it without internet yet" else "No writing found"; words.alpha = if (t.isEmpty()) .6f else 1f }
        val ready = if (text) t.isNotEmpty() else !s.busy; done.visibility = if (ready) View.VISIBLE else View.INVISIBLE; spin.visibility = if (s.busy && !(ready && !text)) View.VISIBLE else View.GONE
        // Text that is already there can be kept while the better reading is still on its way.
        if (ready && s.busy) { done.alpha = .55f } else done.alpha = 1f
        if (visibility != View.VISIBLE || alpha < 1f) { animate().cancel(); if (visibility != View.VISIBLE) { alpha = 0f; translationY = 24 * dp }; visibility = View.VISIBLE; animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(Ui.EASE).withEndAction(null).start() }
    }
}
