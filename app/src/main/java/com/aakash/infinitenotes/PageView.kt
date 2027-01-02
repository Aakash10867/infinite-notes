package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.aakash.infinitenotes.core.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** How long the pen must rest before a stroke is straightened. */
private const val HOLD = 600L
private const val EXACT = 64
/** How much of the finger's movement a pull follows. */
private const val GIVE = 0.7f
/** The speed of a hand: it starts at once and slows towards the end. */
private val INKING = android.view.animation.PathInterpolator(.3f, .2f, .5f, 1f)
private const val MIN_ZOOM = 0.75
private const val MAX_ZOOM = 6.0

enum class Tool { PEN, HIGHLIGHTER, ERASER, LASER, LASSO, STYLE, TEXT, TAPE }

/** An open note: one infinite page, or a stack of sheets. The pen writes, fingers move and zoom. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, private val store: Store) :
    FrameLayout(context), InProgressStrokesFinishedListener {

    var tool = Tool.PEN
        set(t) { if (t != field) { if (field == Tool.LASSO) unpick(); if (field == Tool.TEXT) finishText(); field = t } }
    /** What the pen or highlighter in hand writes with; see [kindOf]. */
    var kind = PEN
    var color = Color.BLACK
    var thickness = 4f
    /** Every stroke becomes a straight line. */
    var straight = false
    /** Highlighter lines cover the writing they cross, exactly. */
    var fitText = false
    /** Rough circles, boxes, triangles and lines are tidied when the pen lifts. */
    var fixShapes = false
    /** Fingers neither move nor zoom the page. */
    var locked = false
    var eraserRadius = 20f
    var eraseWhole = false
    var eraseHighlighterOnly = false
    /** Reading: the pen moves the page instead of writing. */
    var reading = false
    var onChange: () -> Unit = {}
    /** What tidies handwriting and turns it into text. */
    val neat by lazy { Neat(this) }
    /** Finds problems on the page for AI Maths. */
    val maths by lazy { MathsFind(this) }

    /** The sticky note that is open, the table in hand, and words that are selected. */
    val memos by lazy { Memos(this) }
    val tables by lazy { Tables(this) }
    val words by lazy { TextPick(this) }

    var scene = Scene()
        private set
    /** The open note. */
    var note = ""
        private set
    var camera = Camera.HOME
        private set

    private val dp = resources.displayMetrics.density
    private val dry = Dry(context)
    /** Lines that somebody else is drawing right now. */
    private val near = NearView(context)
    private val wet = InProgressStrokesView(context).apply { textureBitmapStore = Ink.textures }
    val laser = Laser(context)
    private val predictor by lazy { MotionEventPredictor.newInstance(this) }
    private var nextZ = 1.0
    var loaded = false
        private set

    // ---------------------------------------------------------------- sheets

    /** Null on an infinite page. */
    var stack: Stack? = null
        private set
    var paper = Papers.DOTS
        private set
    var tint = -1
        private set
    var pdfs = newPdfs()
        private set
    private fun newPdfs() = Pdfs(context) { dry.invalidate(); onPicture() }
    var onPicture: () -> Unit = {}
    /** Read and written by more than one person. In a [strict] one, a book, everybody changes only what he made himself. */
    var shared = false
    var strict = false
    val paged get() = stack != null
    /** Zoom at which a sheet fills the width. */
    private val fitScale get() = stack?.fit(width.toDouble(), height.toDouble()) ?: (width / PAGE_W)
    /** Zoom at which a pen writes as thick as its number says. Sideways the whole page is on screen, and lines shrink with it. */
    private val inkScale get() = if (stack?.side == true) min(width, height) / PAGE_W else fitScale
    private val wx get() = camera.x - Big.ZERO
    private val wy get() = camera.y - Big.ZERO
    val current: Int get() = stack?.let { it.at(wx + width / 2.0 / camera.scale, wy + height / 2.0 / camera.scale) } ?: 0

    /** How the sheets of this note follow each other: [DOWN], [SIDE] or [PAIR]. */
    var view = DOWN
        private set
    private val side get() = stack?.side == true
    /** Pages touch, without the grey strip between them. */
    var hideStrip = false
        set(v) { if (v == field) return; field = v; stack?.let { val n = current; lay(it.pages); look(camera); if (loaded) jump(n) } }
    var hideBar = false

    /** Sideways with a long page: how far down each page hangs, and where on a long page you last were. */
    private val shifts = HashMap<String, Double>()
    private val rests = HashMap<String, Double>()

    private fun lay(pages: List<Page>) {
        val st = Stack(pages, if (view == ENDLESS || hideStrip) 0.0 else GAP, view, shifts)
        stack = st
        if (st.uneven) level() else { shifts.clear(); rests.clear(); if (st.side) stack = Stack(pages, st.gap, view) }
        scene.setPages(stack!!.map())
    }

    /**
     * Sideways, a long page scrolls by itself. The pages beside it are hung at the height of the screen,
     * so they come in where they should be and nothing jumps on the way.
     */
    private fun level() {
        val st = stack ?: return; if (!st.uneven || width == 0) return
        val c = current; val k = st.lead(c); val s = camera.scale; val v = usable.toDouble()
        rests[st.pages[k].id] = wy - st.shift(c); val new = HashMap<String, Double>(); val step = if (view == PAIR) 2 else 1
        for (n in st.pages.indices step step) { val id = st.pages[n].id
            new[id] = if (n == k) st.shift(n) else wy - st.rest(n, if (st.extent(n) > TALL) rests[id] ?: 0.0 else 0.0, v, s) }
        shifts.clear(); shifts.putAll(new)
        stack = Stack(st.pages, st.gap, view, shifts); scene.setPages(stack!!.map())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w == 0 || h == 0) return
        if (ow == 0) { if (note.isNotEmpty()) read() } else stack?.let {
            // Turning the tablet keeps the same place in the same page.
            val was = it.fit(ow.toDouble(), oh.toDouble())
            val page = it.at(wx + ow / 2.0 / camera.scale, wy + (if (it.side) oh / 2.0 / camera.scale else 0.0)); val into = wy - it.tops[page]
            lay(it.pages)
            val s = camera.scale / was * fitScale
            look(Camera(if (it.side) Big.of(it.stop(page, w.toDouble(), s)) else camera.x, Big.of(stack!!.tops[page] + into), s))
        }
    }

    init {
        setBackgroundColor(Color.WHITE)
        addView(dry, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(near, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(laser, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        wet.addFinishedStrokesListener(this)
        wet.eagerInit()
        Photos.ready = { dry.invalidate(); onPicture() }
    }

    /**
     * Shows another note in this same view. The live pen surface is never torn down between notes:
     * Android can crash if that happens while it is still drawing.
     */
    /** What labels on this note lead to, by the label's item. */
    var links: Map<String, String> = emptyMap()
    var onLink: (String) -> Unit = {}
    /** Reads the note again after something else has changed it, and stays at the same page. */
    fun reload() { val id = note; val at = stack?.pages?.getOrNull(current)?.id; val into = stack?.let { (camera.y - Big.ZERO) - it.tops[current] } ?: 0.0; val zoomed = camera.scale; val had = links; note = ""; open(id); links = had
        loadedOnce = { val n = stack?.pages?.indexOfFirst { it.id == at } ?: -1; if (n >= 0) { if (side) jump(n) else look(Camera(camera.x, Big.of(stack!!.tops[n] + into), zoomed)) } } }
    private var loadedOnce: () -> Unit = {}
    fun open(id: String) {
        if (id == note) return
        loadedOnce = {}; links = emptyMap(); memos.drop(); tables.close(); words.close(); peeled.clear(); bareTape = false; strip = null
        finishText(); unpick(); closePad(); opening?.end(); neat.close(); neat.calm(); maths.forget(); glides.clear()
        stopMotion(); removeCallbacks(sharpen); removeCallbacks(advance); removeCallbacks(held)
        wet.cancelUnfinishedStrokes(); pending.clear()
        inkId = null; erasing = false; penTap = -1; fingers = 0; pull = 0f
        dropGuide(); removeCallbacks(stillness); laser.clear(); lasing = false
        pdfs.close(); pdfs = newPdfs()
        note = id; loaded = false; covers = emptyList(); glows = emptyList(); glowOn = -1; found = null; scene = Scene(); stack = null; view = DOWN; shifts.clear(); rests.clear(); lastSize = null; nextZ = 1.0
        paper = Papers.DOTS; tint = -1; shared = false; strict = false; coming.clear(); leaving.clear(); late.clear(); removeCallbacks(catchUp); growing.clear(); lit = null; stop = null; stopFade = 0f; near.invalidate(); Item.eye = Item.BOTH; showMine = 1f; showHers = 1f; fresh.clear(); shining.clear(); reach = 0; removeCallbacks(looking); counted()
        undos.clear(); redos.clear(); trail.clear()
        look(Camera.HOME)
        if (width > 0) read()
    }

    private fun read() { val id = note; load(id) { f -> post { if (note == id) f() } } }

    private fun load(id: String, post: (() -> Unit) -> Unit) = store.load(id,
        head = { h -> post {
            paper = h.paper; tint = h.tint; shared = h.shared > 0; strict = h.shared == 1
            if (h.kind == PAGED) {
                view = h.view
                lay(h.pages.ifEmpty { listOf(Page(UUID.randomUUID().toString())) })
                look(Camera(h.camera?.x ?: Big.ZERO, h.camera?.y ?: Big.ZERO, fitScale))
                if (side) jump(current)
            } else h.camera?.let(::look)
        } },
        batch = { list ->
            list.forEach { Ink.shape(it) }
            post { list.forEach { if (shared && stack?.pages?.none { p -> p.id == it.page } == true) return@forEach; scene.add(it); nextZ = max(nextZ, it.z + 1) }; look(camera) }
        },
        done = { post { if (view == ENDLESS) join(); loaded = true; grow(); askFresh(); loadedOnce(); loadedOnce = {}; onChange(); found?.let { found = null; show(it) } } })

    private fun look(c: Camera) {
        val was = camera
        camera = stack?.bound(c, width.toDouble(), usable.toDouble()) ?: c
        scene.look(camera)
        if (paged && (if (side) was.x - camera.x else was.y - camera.y) != 0.0) barAt = SystemClock.uptimeMillis()
        dry.invalidate(); if (growing.isNotEmpty() || lit != null || stop != null) near.invalidate()
        if (fresh.isNotEmpty() || current > reach) { removeCallbacks(looking); postDelayed(looking, 350) }
        placeBox()
        if (picked.isNotEmpty() && grip == NONE) tell()
        if (paged) { removeCallbacks(sharpen); postDelayed(sharpen, 130) }
        onChange()
    }

    private val sharpen = Runnable {
        val st = stack ?: return@Runnable
        if (camera.scale * PAGE_W <= dry.pdfWidth * 1.05) return@Runnable
        val s = camera.scale
        pdfs.sharpen(st.among(wx, wy, wx + width / s, wy + height / s).filter { st.pages[it].pdf != null }.mapNotNull { n ->
            val x = wx - st.lefts[n]; val y = wy - st.tops[n]
            val area = RectF(max(0.0, x).toFloat(), max(0.0, y).toFloat(), min(PAGE_W, x + width / s).toFloat(), min(st.pages[n].h, y + height / s).toFloat())
            if (area.height() > 0 && area.width() > 0) st.pages[n] to area else null
        }, s)
    }

    /** Every change to the sheets goes through here, so all of it can be undone. */
    private fun setPages(pages: List<Page>, removed: List<Item> = emptyList(), added: List<Item> = emptyList()) {
        finishText(); unpick()
        // In a shared book the PDF stays whole, and nobody's marks are touched by somebody else.
        if (strict) { val ids = pages.mapTo(HashSet()) { it.id }
            val no = if (stack!!.pages.any { it.pdf != null && !Styles.own(it.pdf) && it.id !in ids }) "The pages of a shared book stay" else if (removed.any { it.held }) "Somebody else has written here" else null
            if (no != null) { inform(no); return } }
        val e = Edit(removed, added, stack!!.pages, tidy(pages, removed, added))
        swap(e.removed, e.added, e.after)
        remember(e)
    }
    /** Only the last page can be infinite. One that gets something after it ends below its writing, or goes away if nothing is on it. */
    private fun tidy(pages: List<Page>, removed: List<Item>, added: List<Item>): List<Page> = pages.mapIndexedNotNull { n, p ->
        if (n == pages.size - 1 || p.grow != GROWS) return@mapIndexedNotNull p
        val gone = removed.toHashSet(); val ink = scene.items.filter { it.page == p.id && it !in gone } + added.filter { it.page == p.id }
        if (ink.isEmpty()) null else Papers.ended(p, ink.maxOf { it.foot })
    }
    private fun whereIs(p: Page) = stack!!.pages.indexOfFirst { it.id == p.id }.coerceAtLeast(0)

    /** Changes how the sheets follow each other, staying on the same one. */
    fun setView(v: Int) {
        val st = stack ?: return; if (v == view) return
        finishText(); unpick(); closePad(); stopMotion(); opening?.end(); val n = current
        view = v; store.saveView(note, v); shifts.clear(); rests.clear(); lay(st.pages)
        look(Camera(Big.ZERO, Big.ZERO, fitScale)); jump(n)
        dry.alpha = 0f; dry.animate().alpha(1f).setDuration(220).start()
    }
    /** Puts page [n] on screen at once. */
    private fun jump(n: Int) { level(); val st = stack ?: return; look(Camera(if (st.side) Big.of(st.stop(n, width.toDouble(), camera.scale)) else camera.x, Big.of(if (st.side) wy else st.tops[n]), camera.scale)) }

    /** Gives sheets another size, in millimetres. Writing that would fall off the bottom is made smaller to fit; a long page is cut into sheets instead. */
    fun setSize(w: Double, tall: Double, all: Boolean) {
        val now = current
        // Trying one size after another always starts from the page as it was, and is one step for Undo.
        if (lastSize != null && undos.lastOrNull() === lastSize && lastSizeFor == (if (all) -1 else now)) { undo(); redos.clear() }
        val st = stack ?: return; val h = PaperSize.height(w, tall); val gone = ArrayList<Item>(); val new = ArrayList<Item>()
        val pages = st.pages.flatMapIndexed { n, p ->
            if (p.pdf != null || !all && n != now || p.grow != GROWS && abs(p.h - h) < .01 && abs(p.mm - w) < .01) return@flatMapIndexed listOf(p)
            val ink = inkOn(p.id); val end = ink.maxOfOrNull { it.foot } ?: 0.0; val first = p.with(h = h, mm = w, grow = 0)
            if (end > h && p.grow != 0) {
                val cuts = Cuts.of(end, h, ink.map { it.head to it.foot }); val sheets = cuts.indices.map { if (it == 0) first else Page(UUID.randomUUID().toString(), h, p.paper, p.tint, mm = w) }
                for (i in ink) { val k = Cuts.sheet(cuts, i.head); if (k > 0) { gone.add(i); new.add(i.with(y = i.y + Big.of(-cuts[k]), page = sheets[k].id).also(Ink::shape)) } }
                return@flatMapIndexed sheets
            }
            if (end > h && h < p.h) { val m = Lasso.Move(Big.ZERO, Big.ZERO, Big.ZERO, Big.ZERO, (h - 12) / end); gone.addAll(ink); ink.mapTo(new) { m.apply(it).also(Ink::shape) } }
            listOf(first)
        }
        if (pages.size == st.pages.size && pages.indices.all { pages[it] === st.pages[it] }) { lastSize = null; look(Camera(camera.x, camera.y, fitScale)); jump(now); return }
        setPages(pages, removed = gone, added = new); lastSize = undos.last(); lastSizeFor = if (all) -1 else now
        look(Camera(camera.x, camera.y, fitScale)); jump(min(now, stack!!.pages.size - 1))
    }
    private var lastSize: Edit? = null
    private var lastSizeFor = -1

    // ---- the infinite page: a last page that grows while you write

    private val last get() = stack?.pages?.last()
    private fun footOf(page: String) = scene.items.maxOfOrNull { if (it.page == page) it.foot else 0.0 } ?: 0.0
    /** There is always a good stretch of empty paper under the last writing. */
    private fun grow() {
        val st = stack ?: return; val p = last!!; if (p.grow != GROWS || !loaded) return
        val need = max(2 * A4_H, footOf(p.id) + 1500); if (need <= p.h) return
        lay(st.pages.dropLast(1) + p.with(h = need + 1500)); store.savePages(note, stack!!.pages); look(camera)
    }
    /** The last page can be ended here and now, or made infinite again. */
    val canEnd get() = last?.grow == GROWS && current == stack!!.pages.size - 1
    val canContinue get() = last?.grow == ENDED && current == stack!!.pages.size - 1

    /** Cuts the infinite page below its last writing, and shows where. */
    fun endPage() {
        val p = last ?: return; if (p.grow != GROWS) return; closePad()
        setPages(stack!!.pages.dropLast(1) + Papers.ended(p, footOf(p.id)))
        level(); val st = stack!!; val n = st.pages.size - 1; val s = camera.scale
        val y = max(st.tops[n], st.tops[n] + st.pages[n].h + (if (side) 0.0 else st.gap) - usable / s)
        flyTo(st.bound(Camera(camera.x, Big.of(y), s), width.toDouble(), usable.toDouble()), keep = false)
    }

    /** Makes the last page infinite. After pages of a PDF a new one is added. */
    fun makeInfinite() {
        val st = stack ?: return; val p = last!!; if (p.grow == GROWS) return; val was = current; closePad()
        if (lastSize != null && undos.lastOrNull() === lastSize) { undo(); redos.clear(); lastSize = null; makeInfinite(); return }
        if (p.pdf != null) { val new = Page(UUID.randomUUID().toString(), 2 * A4_H, Papers.LINED, p.tint, grow = GROWS); setPages(st.pages + new); goTo(whereIs(new)); return }
        setPages(st.pages.dropLast(1) + p.with(h = max(p.h, 2 * A4_H), grow = GROWS)); lastSize = null
        look(Camera(camera.x, camera.y, fitScale)); if (was != stack!!.pages.size - 1 || side) goTo(stack!!.pages.size - 1)
    }

    /** Notes from 2.5.3 had many seamless sheets. Those become one page, with all writing where it was. */
    private fun join() {
        val st = stack ?: return; val gone = ArrayList<Item>(); val new = ArrayList<Item>(); val pages = ArrayList<Page>(); var n = 0
        while (n < st.pages.size) {
            val p = st.pages[n]; if (p.pdf != null) { pages.add(p); n++; continue }
            var off = 0.0; var foot = 0.0; val from = n
            while (n < st.pages.size && st.pages[n].pdf == null) {
                for (i in inkOn(st.pages[n].id)) { foot = max(foot, off + i.foot); if (n > from) { gone.add(i); new.add(i.with(y = i.y + Big.of(off), page = p.id).also(Ink::shape)) } }
                off += st.pages[n].h; n++
            }
            pages.add(if (n == st.pages.size) p.with(h = max(2 * A4_H, foot + 1500), grow = GROWS) else Papers.ended(p, foot))
        }
        view = DOWN; swap(gone, new, pages); store.saveView(note, DOWN)
    }

    /** Adds a sheet so that it becomes page number [at] (from 0), on the same paper as the one before it. */
    fun addPage(at: Int) {
        val st = stack ?: return
        val new = another(at)
        setPages(st.pages.toMutableList().apply { add(at, new) })
        goTo(whereIs(new))
    }

    fun copyPage(at: Int) {
        val st = stack ?: return
        val p = st.pages[at]
        val new = Page(UUID.randomUUID().toString(), p.h, p.paper, p.tint, p.pdf, p.pdfPage, p.mm, p.grow)
        val ink = inkOn(p.id).map {
            it.with(z = nextZ++, page = new.id).also(Ink::shape)
        }
        setPages(st.pages.toMutableList().apply { add(at + 1, new) }, added = ink)
    }

    /** A page with everything on it, kept for pasting into this or another note. */
    val canPasteSheet get() = sheetClip != null
    fun copySheet(at: Int) { val p = stack?.pages?.getOrNull(at) ?: return; finishText(); sheetClip = p to inkOn(p.id) }
    fun pasteSheet(at: Int) { val st = stack ?: return; val (p, ink) = sheetClip ?: return; val new = Page(UUID.randomUUID().toString(), p.h, p.paper, p.tint, p.pdf, p.pdfPage, p.mm, if (p.grow == 0) 0 else ENDED)
        setPages(st.pages.toMutableList().apply { add(at.coerceIn(0, size), new) }, added = ink.map { it.with(z = nextZ++, page = new.id).also(Ink::shape) }); goTo(whereIs(new)) }
    /** Whole pages with what is on them, at the end: a PDF that was only being read. */
    fun take(sheets: List<Page>, ink: List<Item>) { val st = stack ?: return; if (sheets.isEmpty()) return; val n = nextZ; setPages(st.pages + sheets, added = ink.map { it.with(z = it.z + n).also(Ink::shape) }); nextZ = (scene.items.maxOfOrNull { it.z } ?: 0.0) + 1; goTo(whereIs(sheets[0])) }
    /** One finger writes and two move the page. */
    var fingerDraw = false
    private var byFinger = false
    private var stylusAt = 0L
    fun removePage(at: Int) {
        val st = stack ?: return
        if (st.pages.size < 2) return
        setPages(st.pages.toMutableList().apply { removeAt(at) }, removed = inkOn(st.pages[at].id))
    }

    fun movePage(from: Int, to: Int) {
        val st = stack ?: return
        if (from != to) setPages(st.pages.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun inkOn(page: String) = scene.items.filter { it.page == page }

    /** Changes the paper of the current sheet, of all sheets, or of the infinite page. */
    fun setPaper(paper: Int, tint: Int, all: Boolean) {
        val st = stack
        if (st == null) {
            this.paper = paper; this.tint = tint
            store.savePaper(note, paper, tint); dry.invalidate()
        } else { val now = current; setPages(st.pages.mapIndexed { n, p -> if (p.pdf == null && (all || n == now)) p.with(paper, tint) else p }) }
    }

    /** What a page looks like: a paper, or a page of one of your own style files. */
    class Style(val paper: Int, val pdf: String? = null, val pdfPage: Int = 0, val h: Double = A4_H)
    /** Pages of an imported PDF keep their look; all others can change. */
    private fun free(p: Page) = p.pdf == null || Styles.own(p.pdf)

    fun setStyle(s: Style, all: Boolean) {
        val st = stack ?: run { setPaper(s.paper, tint, false); return }; val now = current
        // A picture has one size, so it can't be the paper of a page that is longer.
        fun long(p: Page) = s.pdf != null && p.grow != 0 && footOf(p.id) > s.h
        if (st.pages.filterIndexed { n, p -> free(p) && (all || n == now) }.let { it.isNotEmpty() && it.all(::long) }) { inform("This style only fits pages with an end"); return }
        setPages(st.pages.mapIndexed { n, p -> if (free(p) && (all || n == now) && !long(p)) Page(p.id, if (s.pdf != null) s.h else if (p.pdf != null) A4_H else p.h, s.paper, p.tint, s.pdf, s.pdfPage, if (s.pdf != null || p.pdf != null) A4_MM else p.mm, if (s.pdf != null) 0 else p.grow) else p })
    }
    var inform: (String) -> Unit = {}
    fun setTint(tint: Int, all: Boolean) {
        val st = stack ?: run { setPaper(paper, tint, false); return }; val now = current
        setPages(st.pages.mapIndexed { n, p -> if (all || n == now) p.with(tint = tint) else p })
    }

    fun goTo(page: Int) {
        level()
        val st = stack ?: return
        flyTo(st.bound(Camera(if (st.side) Big.of(st.stop(page, width.toDouble(), camera.scale)) else camera.x, if (st.side) camera.y else Big.of(st.tops[page]), camera.scale), width.toDouble(), usable.toDouble()), keep = false)
    }

    // ---------------------------------------------------------------- undo

    private class Edit(val removed: List<Item>, val added: List<Item>, val before: List<Page>? = null, val after: List<Page>? = null)
    private val undos = ArrayDeque<Edit>()
    private val redos = ArrayDeque<Edit>()
    val canUndo get() = undos.isNotEmpty()
    /** Grows with every change: tells whether anything was done since. */
    var edits = 0; private set
    val canRedo get() = redos.isNotEmpty()

    private fun swap(removed: List<Item>, added: List<Item>, pages: List<Page>?) {
        removed.forEach(scene::remove)
        if (pages != null) { lay(pages); store.savePages(note, pages) }
        added.forEach(scene::add)
        if (removed.isNotEmpty() || added.isNotEmpty()) store.apply(note, removed, added)
        memos.follow(removed, added); tables.follow(removed, added)
        look(camera); grow()
    }

    /** Replaces things as one step. What only moved glides to its new place. */
    fun trade(old: List<Item>, new: List<Item>, glide: Boolean = true) { glides.clear(); if (glide && old.size == new.size) for (n in old.indices) glides[new[n]] = floatArrayOf(old[n].pts.x.average().toFloat() - new[n].pts.x.average().toFloat(), old[n].pts.y.average().toFloat() - new[n].pts.y.average().toFloat())
        glideAt = SystemClock.uptimeMillis(); val e = Edit(old, new); swap(e.removed, e.added, null); remember(e); dry.invalidate() }
    private val glides = HashMap<Item, FloatArray>(); private var glideAt = 0L
    fun redraw() = dry.invalidate()
    /** Page units become the size text is laid out at. */
    val unit get() = if (paged) fitScale else camera.scale
    fun topOf(page: String?) = cornerOf(page).second
    fun leftOf(page: String?) = cornerOf(page).first
    /** Text whose first line stands at this height on the screen. */
    fun typedAt(t: String, x: Float, foot: Float): Item { val size = if (paged) textSize.toFloat() * camera.scale.toFloat() else textSize * .75f * dp; val line = size * 1.35f
        val s = spot(x, if (paged && stack!!.pages[stack!!.at(wx + x / camera.scale, wy + foot / camera.scale)].let { it.pdf == null && Papers.ruled(it) != null }) foot - (Papers.ruled(stack!!.pages[stack!!.at(wx + x / camera.scale, wy + foot / camera.scale)])!!.second * .5f * camera.scale).toFloat() else foot - Type.rise(size) + line * .6f)
        return typed(t, s.x, s.y, s.scale, s.size, s.wide, s.line, s.page?.id, Type.tall(t, s.size, s.wide, s.line)) }

    private fun remember(e: Edit) {
        edits++; undos.addLast(e)
        if (undos.size > 300) undos.removeFirst()
        redos.clear(); grow()
        onChange()
    }

    fun undo() { finishText(); unpick(); neat.close(); neat.calm(); glides.clear(); val e = undos.removeLastOrNull() ?: return; edits++; redos.addLast(e); swap(e.added, e.removed, between(e.after, e.before)) }
    fun redo() { finishText(); unpick(); neat.close(); neat.calm(); glides.clear(); val e = redos.removeLastOrNull() ?: return; edits++; undos.addLast(e); swap(e.removed, e.added, between(e.before, e.after)) }

    /** The pages after a step is taken back or done again. In a shared book others may have changed them since. */
    private fun between(from: List<Page>?, to: List<Page>?): List<Page>? { if (!shared || from == null || to == null) return to
        return Order.rebase(stack!!.pages, from, to) { id -> scene.items.any { it.page == id && it.held } } }

    // ---- what comes from others

    private val late = ArrayList<Store.News>()
    private val catchUp = Runnable { while (late.isNotEmpty()) { if (drawing) { again(); break }; merge(late.removeAt(0)) } }
    private fun again() { removeCallbacks(catchUp); postDelayed(catchUp, 250) }
    /** A hand is on the page. */
    private val drawing get() = inkId != null || pending.isNotEmpty() || erasing || styling || guide != null || strip != null || choosing && grip != NONE || fingers > 1
    /** Changes from other devices. They wait while something is being drawn, and are no steps for Undo. */
    fun arrived(n: Store.News) { if (n.note != note || !loaded) return; late.add(n); if (drawing || late.size > 1) again() else catchUp.run() }
    private fun merge(n: Store.News) {
        if (picked.any { it.id in n.gone }) unpick()
        for (i in scene.items.filter { it.id in n.gone }) { if (memos.open?.id == i.id) memos.close(); if (tables.on?.id == i.id) tables.close(); scene.remove(i); leave(i) }
        if (n.pages != null && n.pages.isNotEmpty() && stack != null) {
            // The same place on the same page stays on screen.
            val at = stack!!.pages[current].id; val x = camera.x - Big.ZERO - stack!!.lefts[current]; val into = camera.y - Big.ZERO - stack!!.tops[current]; val had = stack!!.pages.mapTo(HashSet()) { it.id }
            opening?.end(); lay(n.pages); val k = stack!!.pages.indexOfFirst { it.id == at }
            if (k >= 0) look(Camera(if (side) Big.of(stack!!.lefts[k] + x) else camera.x, Big.of(stack!!.tops[k] + into), camera.scale)) else jump(min(current, stack!!.pages.size - 1))
            // A new page opens up between the others, like one of one's own.
            val new = stack!!.pages.indices.filter { stack!!.pages[it].id !in had }; if (new.size == 1 && k >= 0 && new[0] > k && new[0] <= k + 2) part(new[0], 0f)
        }
        for (id in n.gone) { growing.remove(id); fresh.remove(id) }
        val have = scene.items.mapTo(HashSet()) { it.id }; val on = stack?.pages?.mapTo(HashSet()) { it.id }; val came = ArrayList<Item>()
        for (i in n.added) { if (i.id in have || on != null && i.page !in on) continue; i.held = strict && i.by != null; if (i.mesh == null) Ink.shape(i); scene.add(i); nextZ = max(nextZ, i.z + 1); came.add(i) }
        // What was watched while it was drawn takes the place of the line; only the rest is written now.
        for (i in came) growing[i.id]?.let { it.real = true; near.invalidate() }; for (g in growing.values.toList()) if (g.over && !g.real && came.any { it.by == g.head.by && it.born > g.head.born && it.id !in growing }) g.fade()
        write(came.filter { it.id !in growing && !it.veiled }); look(camera); grow(); if (came.any { it.by != null }) { for (i in came) if (i.by != null && loaded && tracks) { if (onScreen(i)) store.seen(listOf(i.id)) else fresh.add(i.id) }; counted() }
    }

    // ---- lines that grow under the hand of somebody else

    private inner class Growing(var head: Item) { val play = Play(); val x = ArrayList<Float>(); val y = ArrayList<Float>(); val t = ArrayList<Int>(); val p = ArrayList<Float>(); val tilt = ArrayList<Float>(); var used = 0; var over = false; var overAt = 0L; var real = false; var restedAt = 0L
        val ink = androidx.ink.strokes.InProgressStroke(); var begun = false; var clean: Item? = null; var was: Item? = null; var cleanAt = 0L; var alpha = 1f; private var fading = false
        fun fade() { if (fading) return; fading = true; android.animation.ValueAnimator.ofFloat(1f, 0f).apply { duration = 200; addUpdateListener { alpha = it.animatedValue as Float; near.invalidate() }; addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { if (growing[head.id] === this@Growing) growing.remove(head.id); near.invalidate(); dry.invalidate() } }); start() } }
        fun lift() { if (!over) { over = true; overAt = SystemClock.uptimeMillis(); play.end() } } }
    private val growing = LinkedHashMap<String, Growing>()
    /** A piece of a line from somebody who is here. */
    fun watched(who: String, j: org.json.JSONObject) { if (!loaded || !shared) return; val id = j.optString("i"); if (id.length !in 8..80) return
        if (j.optInt("c") == 1) { growing[id]?.let { it.lift(); it.fade() }; return }
        fun item(key: String) = j.optString(key).takeIf { it.length in 1..400_000 }?.let { b -> runCatching { Wire.open(id, j.optString("p").ifEmpty { null }, android.util.Base64.decode(b, android.util.Base64.DEFAULT)) }.getOrNull() }?.takeIf { it.inked && (stack == null) == (it.page == null) }?.also { it.by = who }
        var g = growing[id]; if (g == null) { if (growing.size > 40 || scene.items.any { it.id == id }) return; g = Growing(item("b") ?: item("a") ?: return); growing[id] = g }
        item("a")?.let { i -> Ink.shape(i); g.was = g.clean; g.clean = i; g.cleanAt = SystemClock.uptimeMillis(); g.head = i }
        j.optString("q").takeIf { it.length in 1..60_000 }?.let { b -> runCatching { Piece.open(android.util.Base64.decode(b, android.util.Base64.DEFAULT)) }.getOrNull() }?.let { q -> for (n in 0 until q.size) { if (g.t.isNotEmpty() && q.t[n] < g.t.last() || !q.x[n].isFinite()) continue; g.x.add(q.x[n]); g.y.add(q.y[n]); g.t.add(q.t[n]); g.p.add(q.pressure[n]); g.tilt.add(q.tilt[n]) }; g.t.lastOrNull()?.let { g.play.grew(it) } }
        if (j.optInt("e") == 1) g.lift(); near.invalidate() }

    /** Lies over the page and is drawn anew with every frame while a line grows, which leaves the page itself in peace. */
    private inner class NearView(context: Context) : View(context) { private val renderer by lazy { CanvasStrokeRenderer.create(Ink.textures) }; private val matrix = Matrix(); private val none by lazy { androidx.ink.strokes.MutableStrokeInputBatch() }
        private val light = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val spot = RectF(); private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.2f * dp; color = 0xFF8E8E94.toInt(); pathEffect = android.graphics.DashPathEffect(floatArrayOf(.1f, 6.5f * dp), 0f) }; private val line = android.graphics.Path()
        private fun drawCloud(canvas: Canvas, o: Look, a: Float) { val f = lookFrame(o) ?: return; if (o.all.width() * f[2] > 6 * width || o.all.width() * f[2] < 2) return; val b = cloud(o, f[2]); spot.set(f[0] + (o.all.left - o.edge) * f[2], f[1] + (o.all.top - o.edge) * f[2], 0f, 0f); spot.right = spot.left + b.width / o.fine * f[2]; spot.bottom = spot.top + b.height / o.fine * f[2]
            val dark = Papers.dark(if (o.page == null) this@PageView.tint else stack!!.pages.first { it.id == o.page }.let { if (it.pdf != null) -1 else it.tint }); light.color = Face.colour(o.who); light.alpha = (a.coerceIn(0f, 1f) * 255).toInt(); light.blendMode = if (dark) android.graphics.BlendMode.SCREEN else android.graphics.BlendMode.MULTIPLY; canvas.drawBitmap(b, null, spot, light) }
        private fun drawLook(canvas: Canvas) { val o = lit ?: return; val now = SystemClock.uptimeMillis(); val t = (now - o.since).coerceAtLeast(0); val inside = lookInSight()
            if (inside && o.seen == 0L && t > 0) { o.seen = now; post { onLook() } }
            val done = if (o.left > 0 && o.seen > 0) max(o.left, o.seen) + LINGER else Long.MAX_VALUE / 2; if (now > done + 700) { lit = null; post { onLook() }; return }
            // It rises, breathes twice so that the eye finds it, and then stays calm.
            val rise = Ui.EASE.getInterpolation((t / 380f).coerceAtMost(1f)); val breath = if (t < 3200) .24f * kotlin.math.sin(t / 1600f * 2 * Math.PI).toFloat() * (1 - t / 3200f) else 0f; val a = (.6f + breath) * rise * (if (now > done) 1 - (now - done) / 700f else 1f)
            val m = ((now - changed) / 150f).coerceAtMost(1f); val b = paler; if (b != null && m < 1) { drawCloud(canvas, b, a * (1 - m)); drawCloud(canvas, o, a * m) } else { paler = null; drawCloud(canvas, o, a) }
            if (t < 3200 || m < 1 || now > done) postInvalidateOnAnimation() else if (o.left > 0) postInvalidateDelayed(120) }
        private fun drawStop(canvas: Canvas) { if (stopFade <= .01f) return; val p = stopAt() ?: return; if (p.y < -4 * dp || p.y > height + 4 * dp) return; val l = max(0f, ((stack!!.lefts[stopPage] - wx) * camera.scale).toFloat()) + 14 * dp; val end = p.x - 52 * dp; if (end <= l) return; line.reset(); line.moveTo(end, p.y); line.lineTo(end - (end - l) * stopFade, p.y); dots.alpha = (255 * stopFade).toInt(); canvas.drawPath(line, dots) }
        override fun onDraw(canvas: Canvas) { drawLook(canvas); drawStop(canvas); if (growing.isEmpty() || showHers <= .01f) { if (growing.isNotEmpty()) tidyUp(); return }; val st = stack; var moving = false
            for (g in growing.values) { val i = g.head; scene.place(i); val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); val a = g.alpha * showHers; canvas.save()
                if (st != null) { val n = st.pages.indexOfFirst { it.id == i.page }; if (n < 0) { canvas.restore(); continue }; val s = camera.scale; val l = ((st.lefts[n] - wx) * s).toFloat(); val u = ((st.tops[n] - wy) * s).toFloat(); canvas.clipRect(l, u, l + (PAGE_W * s).toFloat(), u + (st.pages[n].h * s).toFloat()) }
                if (a < 1) canvas.saveLayerAlpha(null, (a * 255).toInt()); matrix.setScale(k, k); matrix.postTranslate(x, y); canvas.concat(matrix)
                val c = g.clean
                if (c != null) { val f = ((SystemClock.uptimeMillis() - g.cleanAt) / 80f).coerceAtMost(1f); val w = g.was
                    // Between two states of a shape it moves, as it does under the hand that draws it.
                    val now = if (w != null && f < 1 && w.pts.size == c.pts.size) c.with(pts = Points(FloatArray(c.pts.size) { w.pts.x[it] + (c.pts.x[it] - w.pts.x[it]) * f }, FloatArray(c.pts.size) { w.pts.y[it] + (c.pts.y[it] - w.pts.y[it]) * f }, c.pts.t, c.pts.pressure, c.pts.tilt, c.pts.orient)).also { Ink.shape(it) } else c
                    (now.mesh as? Stroke)?.let { renderer.draw(canvas, it, matrix) }; if (f < 1) moving = true }
                else runCatching { if (!g.begun) { g.ink.start(Ink.brush(i.kind, i.color, i.width)); g.begun = true }; val head = g.play.at(SystemClock.uptimeMillis()); val more = androidx.ink.strokes.MutableStrokeInputBatch(); val press = g.p.firstOrNull()?.let { it >= 0 } == true; val lean = g.tilt.firstOrNull()?.let { it >= 0 } == true
                    while (g.used < g.t.size && g.t[g.used] <= head) { val n = g.used++; more.add(androidx.ink.brush.InputToolType.STYLUS, g.x[n], g.y[n], g.t[n].toLong(), pressure = if (press) g.p[n].coerceIn(0f, 1f) else androidx.ink.strokes.StrokeInput.NO_PRESSURE, tiltRadians = if (lean) g.tilt[n].coerceIn(0f, 1.57f) else androidx.ink.strokes.StrokeInput.NO_TILT, orientationRadians = androidx.ink.strokes.StrokeInput.NO_ORIENTATION) }
                    if (more.size > 0) { g.ink.enqueueInputs(more, none); drawnPieces++ }; g.ink.updateShape(head.toLong()); renderer.draw(canvas, g.ink, matrix); if (!g.play.rests) moving = true }.onFailure { android.util.Log.w("LIVE", "line: $it"); g.lift(); g.fade() }
                if (a < 1) canvas.restore(); canvas.restore() }
            tidyUp(); if (moving) postInvalidateOnAnimation() else if (growing.isNotEmpty()) postInvalidateDelayed(300) }
        /** A line that is done gives way to the real thing. If that never comes, it fades. */
        private fun tidyUp() { val l = growing.values.iterator(); while (l.hasNext()) { val g = l.next(); val rests = g.clean != null && SystemClock.uptimeMillis() - g.cleanAt > 80 || g.play.done || showHers <= .01f
            if (g.real && rests) { l.remove(); dry.invalidate() } else if (!g.real && g.over && SystemClock.uptimeMillis() - g.overAt > 7000) g.fade() else if (!g.over && g.t.isNotEmpty() && g.play.rests) { if (g.restedAt == 0L) g.restedAt = SystemClock.uptimeMillis() else if (SystemClock.uptimeMillis() - g.restedAt > 20_000) g.lift() } else g.restedAt = 0L } }
    }
    /** How many times a growing line was seen to grow, for the tests. */
    internal var drawnPieces = 0
    internal val watching get() = growing.size

    // ---- where one is, and going where somebody else is

    /** The middle of the screen. */
    fun spot(): Live.Spot? { if (!loaded || width == 0) return null; val s = camera.scale; val st = stack ?: return Live.Spot("", camera.x.plus(width / 2.0 / s, s), camera.y.plus(height / 2.0 / s, s), s / width); val n = current
        return Live.Spot(st.pages[n].id, Big.of(wx + width / 2.0 / s - st.lefts[n]), Big.of(wy + usable / 2.0 / s - st.tops[n]), s / width) }
    /** Until then the page moves because of somebody else. */
    private var ledUntil = 0L
    val led get() = SystemClock.uptimeMillis() < ledUntil
    private fun aim(o: Live.Spot, across: Boolean = false): Camera? { val st = stack; val s = camera.scale
        if (st == null) { if (o.page.isNotEmpty()) return null; val z = o.scale * width; return Camera(o.x.plus(-width / 2.0 / z, z), o.y.plus(-height / 2.0 / z, z), z) }
        val n = st.pages.indexOfFirst { it.id == o.page }; if (n < 0) return null
        return st.bound(Camera(if (st.side) Big.of(st.stop(n, width.toDouble(), s)) else if (across && PAGE_W * s > width * 1.02) Big.of(o.x - Big.ZERO - width / 2.0 / s) else camera.x, Big.of(st.tops[n] + (o.y - Big.ZERO) - usable / 2.0 / s), s), width.toDouble(), usable.toDouble()) }
    /** Whether that place can be seen from here. */
    fun inSight(o: Live.Spot): Boolean { val st = stack; val s = camera.scale
        if (st == null) { if (o.page.isNotEmpty()) return true; val z = o.scale * width / s; val x = (o.x - camera.x) * s / width; val y = (o.y - camera.y) * s / height; return z in 0.4..2.5 && x in 0.1..0.9 && y in 0.1..0.9 }
        val n = st.pages.indexOfFirst { it.id == o.page }; if (n < 0) return true; if (st.side) return n == current || view == PAIR && n / 2 == current / 2
        return abs(st.tops[n] + (o.y - Big.ZERO) - (wy + usable / 2.0 / s)) < usable / s * .42 }
    private var chasing: Camera? = null
    /** Draws a page of a PDF ahead of time, because somebody is there and one may go and see. */
    fun prepare(n: Int) { stack?.pages?.getOrNull(n)?.let { if (it.pdf != null) pdfs.page(it, dry.pdfWidth) } }
    /** Glides to where somebody else is. Called again on the way, it just goes on to the new place, without a jerk. */
    fun goSee(o: Live.Spot, across: Boolean = false) { if (!loaded) return; val to = aim(o, across) ?: return; ledUntil = SystemClock.uptimeMillis() + 1500
        if (stack == null) { flyTo(to); return }
        if (chasing != null) { chasing = to; return }
        // Over many pages only the last stretch is seen.
        val down = (to.y - camera.y) * camera.scale; val over = (to.x - camera.x) * camera.scale; val far = 1.6 * height; val wide = 1.6 * width
        if (abs(down) > far * 1.5 || abs(over) > wide * 1.5) { look(Camera(to.x.plus(-over.coerceIn(-wide, wide) / camera.scale, camera.scale), to.y.plus(-down.coerceIn(-far, far) / camera.scale, camera.scale), camera.scale)); dry.alpha = .25f; dry.animate().alpha(1f).setDuration(320).start() }
        var was = 0.0; animate { t -> val a = chasing ?: return@animate false; val f = 1 - exp(-(t - was) * 8.5); was = t; ledUntil = SystemClock.uptimeMillis() + 700; val dx = a.x - camera.x; val dy = a.y - camera.y
            if (max(abs(dx), abs(dy)) * camera.scale < .7) { look(Camera(a.x, a.y, camera.scale)); chasing = null; false } else { look(Camera(camera.x.plus(dx * f, camera.scale), camera.y.plus(dy * f, camera.scale), camera.scale)); true } }
        chasing = to }
    /** A hand is on the page, or was a moment ago. */
    val busyHere get() = drawing || fingers > 0 || padOpen || typing || SystemClock.uptimeMillis() - handledAt < 1300
    /** Who else is in this note, and on which page. */
    var guests: List<Pair<Person, String>> = emptyList()

    // ---- what somebody points at

    var onPoint: (List<RectF>, Boolean) -> Unit = { _, _ -> }
    /** Something on the page that somebody points at. Its parts are counted from a place on the page, or anywhere on an infinite canvas. */
    class Look(val who: String, val page: String?, val x: Big, val y: Big, val scale: Double, val parts: List<RectF>, val round: Boolean, val text: String) {
        val all = RectF(parts[0]).apply { parts.forEach { union(it) } }; var since = SystemClock.uptimeMillis(); var seen = 0L; var left = 0L; var cloud: android.graphics.Bitmap? = null; var fine = 0f; var edge = 0f }
    var lit: Look? = null; private set
    private var paler: Look? = null; private var changed = 0L
    /** Something to point at has come, was seen or is over. */
    var onLook: () -> Unit = {}
    /** These places on the screen, as the others can find them. */
    fun pointAt(l: List<RectF>, on: String?, j: org.json.JSONObject) { val st = stack; val k = camera.scale; val a = org.json.JSONArray(); val n = st?.pages?.indexOfFirst { it.id == on } ?: -1
        val x = if (st == null) 0.0 else st.lefts[maxOf(0, n)] - wx; val y = if (st == null) 0.0 else st.tops[maxOf(0, n)] - wy; val s = if (st == null) 1.0 else k
        for (r in l.take(150)) for (v in floatArrayOf(r.left, r.top, r.right, r.bottom).withIndex()) a.put(Math.round((v.value / s - (if (st == null) 0.0 else if (v.index % 2 == 0) x else y)) * 10) / 10.0)
        j.put("p", if (st == null) "" else st.pages[maxOf(0, n)].id).put("x", (if (st == null) camera.x else Big.ZERO).toString()).put("y", (if (st == null) camera.y else Big.ZERO).toString()).put("s", if (st == null) k else 1.0).put("r", a) }
    fun pageAt(r: RectF) = stack?.let { st -> st.pages[st.at(wx + r.centerX() / camera.scale, wy + r.centerY() / camera.scale)].id }
    fun shownTo(who: String, j: org.json.JSONObject) { if (!loaded) return
        if (j.optInt("g") == 1) { lit?.let { if (it.who == who && it.left == 0L) { it.left = SystemClock.uptimeMillis(); near.invalidate() } }; return }
        val a = j.optJSONArray("r") ?: return; if (a.length() !in 4..600) return; val l = (0 until a.length() / 4).map { n -> RectF(a.optDouble(n * 4).toFloat(), a.optDouble(n * 4 + 1).toFloat(), a.optDouble(n * 4 + 2).toFloat(), a.optDouble(n * 4 + 3).toFloat()) }.filter { it.left.isFinite() && it.top.isFinite() && it.right.isFinite() && it.bottom.isFinite() && it.width() > 0 && it.height() > 0 }; if (l.isEmpty()) return
        val p = j.optString("p").ifEmpty { null }; if ((p == null) != (stack == null) || p != null && stack!!.pages.none { it.id == p }) return; val s = j.optDouble("s", 1.0); if (!(s > 0) || !s.isFinite()) return
        val new = runCatching { Look(who, p, Big.parse(j.getString("x")), Big.parse(j.getString("y")), s, l, j.optInt("c") == 1, j.optString("t").take(60)) }.getOrNull() ?: return; if (j.optInt("o") == 1) new.left = new.since
        // Stretched: it goes on glowing and only changes its shape.
        val was = lit; if (was != null && was.who == who && was.page == p && was.left == 0L && RectF.intersects(was.all, new.all)) { new.since = was.since; new.seen = was.seen; paler = was } else paler = null; changed = SystemClock.uptimeMillis(); lit = new; near.invalidate(); lookPage().let { if (it >= 0 && it != current) prepare(it) }; onLook() }
    fun lookOver() { lit = null; near.invalidate(); onLook() }
    private fun lookFrame(o: Look): FloatArray? { val st = stack; if (o.page == null) { if (st != null) return null; val k = camera.scale / o.scale; return if (k in 1e-6..1e6) floatArrayOf(((o.x - camera.x) * camera.scale).toFloat(), ((o.y - camera.y) * camera.scale).toFloat(), k.toFloat()) else null }
        val n = st?.pages?.indexOfFirst { it.id == o.page } ?: -1; if (n < 0) return null; return floatArrayOf(((st!!.lefts[n] - wx) * camera.scale).toFloat(), ((st.tops[n] - wy) * camera.scale).toFloat(), camera.scale.toFloat()) }
    private fun lookAt(o: Look): RectF? { val f = lookFrame(o) ?: return null; return RectF(f[0] + o.all.left * f[2], f[1] + o.all.top * f[2], f[0] + o.all.right * f[2], f[1] + o.all.bottom * f[2]) }
    /** The eye can't miss it. */
    fun lookInSight(): Boolean { val r = lit?.let(::lookAt) ?: return false; val first = minOf(r.height(), 60 * dp); return r.top + first > 8 * dp && r.bottom - first < usable - 8 * dp && r.centerX() > 0 && r.centerX() < width && (stack != null || r.width() in 6 * dp..4f * width) }
    /** Which way it lies: 0 is up, turning clockwise. */
    fun lookWay(): Float { val o = lit ?: return 0f; val st = stack; if (st != null) { val n = st.pages.indexOfFirst { it.id == o.page }; val up = if (st.side) n < current else st.tops[maxOf(0, n)] + o.all.centerY() < wy + usable / 2 / camera.scale; return if (st.side) (if (up) 270f else 90f) else if (up) 0f else 180f }
        val r = lookAt(o) ?: return 0f; return Math.toDegrees(Math.atan2((r.centerX() - width / 2f).toDouble(), (usable / 2 - r.centerY()).toDouble())).toFloat() }
    fun lookPage() = lit?.page?.let { p -> stack?.pages?.indexOfFirst { it.id == p } } ?: -1
    /** Brings it to the middle of the screen, where it lights up again. */
    fun goLook() { val o = lit ?: return; val now = SystemClock.uptimeMillis(); o.since = now + 250; o.seen = 0; if (o.left > 0) o.left = now; val x = o.all.centerX().toDouble(); val y = o.all.centerY().toDouble()
        goSee(if (o.page != null) Live.Spot(o.page, Big.of(x), Big.of(y), 1.0) else Live.Spot("", o.x + Big.of(x / o.scale), o.y + Big.of(y / o.scale), o.scale / width), true); near.invalidate() }

    /** A soft cloud of light in the shape of the words, without any edge. */
    private fun cloud(o: Look, k: Float): android.graphics.Bitmap { o.cloud?.let { if (k / 3 < o.fine * 2.2f || o.fine * o.all.width() > 500) return it }
        val line = if (o.round) o.all.height() * .5f else o.parts.minOf { it.height() }.coerceAtLeast(4f / k); o.edge = line * 2.1f; o.fine = min(k / 3, 560f / (o.all.width() + 2 * o.edge)).coerceAtMost(560f / (o.all.height() + 2 * o.edge)); val f = o.fine
        val b = android.graphics.Bitmap.createBitmap(((o.all.width() + 2 * o.edge) * f).toInt().coerceIn(4, 700), ((o.all.height() + 2 * o.edge) * f).toInt().coerceIn(4, 700), android.graphics.Bitmap.Config.ALPHA_8); val c = Canvas(b); val p = android.graphics.Path(); c.scale(f, f); c.translate(o.edge - o.all.left, o.edge - o.all.top)
        if (o.round) p.addCircle(o.all.centerX(), o.all.centerY(), o.all.height() * .36f, android.graphics.Path.Direction.CW) else for (r in o.parts) { val g = line * .05f; p.addRoundRect(r.left - g, r.top - g, r.right + g, r.bottom + g, line * .5f, line * .5f, android.graphics.Path.Direction.CW) }
        c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = android.graphics.BlurMaskFilter((line * (if (o.round) .55f else .85f)).coerceAtLeast(1f / f), android.graphics.BlurMaskFilter.Blur.NORMAL) }); o.cloud = b; return b }

    // ---- where both stopped

    /** The dotted line at the place where the two last were together, and how much of it can be seen. */
    var stop: Store.Stop? = null; set(v) { field = v; near.invalidate() }
    private var stopFade = 0f; private var stopGoal = 0f
    fun showStop(on: Boolean) { val to = if (on) 1f else 0f; if (stopGoal == to && (stopFade == to || stopFade > 0 && stopFade < 1)) return; stopGoal = to; android.animation.ValueAnimator.ofFloat(stopFade, to).apply { duration = 280; interpolator = Ui.EASE; addUpdateListener { if (stopGoal == to) { stopFade = it.animatedValue as Float; near.invalidate() } } }.start() }
    val stopPage get() = stop?.let { s -> stack?.pages?.indexOfFirst { it.id == s.page } } ?: -1
    /** Where the line meets the right edge of its page, on the screen. */
    fun stopAt(): android.graphics.PointF? { val s = stop ?: return null; val st = stack ?: return null; val n = stopPage; if (n < 0) return null; val k = camera.scale; return android.graphics.PointF(min(width.toFloat(), ((st.lefts[n] + PAGE_W - wx) * k).toFloat()), ((st.tops[n] + s.y.coerceIn(0.0, st.pages[n].h) - wy) * k).toFloat()) }
    /** The page and the height on it at this height of the screen. */
    fun placeAt(y: Float): Pair<String, Double>? { val st = stack ?: return null; val n = if (st.side) current else st.at(wx + width / 2.0 / camera.scale, wy + y / camera.scale); return st.pages[n].id to (wy + y / camera.scale - st.tops[n]).coerceIn(STOP_TOP, st.pages[n].h - 4) }
    fun goStop() { val s = stop ?: return; goSee(Live.Spot(s.page, Big.of(PAGE_W / 2), Big.of(if (s.y <= STOP_TOP) usable / 2.0 / camera.scale - 24 else s.y), 1.0)) }

    // ---- the eye

    private var showMine = 1f; private var showHers = 1f
    val anyTheirs get() = scene.items.any { it.by != null }
    /** Shows everybody's writing, only one's own, or only that of others. */
    fun setEye(v: Int) { if (v == Item.eye) return; unpick(); finishText(); memos.close(); tables.close(); Item.eye = v; val m = showMine; val h = showHers; val toM = if (v == Item.HERS) 0f else 1f; val toH = if (v == Item.MINE) 0f else 1f
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 240; interpolator = Ui.EASE; addUpdateListener { val f = it.animatedValue as Float; if (Item.eye == v) { showMine = m + (toM - m) * f; showHers = h + (toH - h) * f; dry.invalidate(); near.invalidate() } }; start() }; removeCallbacks(looking); postDelayed(looking, 350); onEye() }
    var onEye: () -> Unit = {}

    // ---- what is new since the last visit

    private val fresh = HashSet<String>(); private val shining = LinkedHashMap<Item, Long>(); private var reach = 0
    /** Shared with somebody, so there can be something new. */
    private val tracks get() = shared
    private fun onScreen(i: Item) = isShown && hasWindowFocus() && !i.veiled && scene.k(i) > .02 && scene.visible(i, width.toFloat(), usable, -8 * dp)
    override fun onWindowFocusChanged(on: Boolean) { super.onWindowFocusChanged(on); if (on && fresh.isNotEmpty()) { removeCallbacks(looking); postDelayed(looking, 300) } }
    private fun askFresh() { if (!shared) return; val id = note; store.unseen(id) { u -> if (note != id) return@unseen; fresh.addAll(u.ids); reach = max(reach, u.reach); counted(); removeCallbacks(looking); postDelayed(looking, 420) } }
    private val looking: Runnable = Runnable { if (!loaded || !shared) return@Runnable; if (current > reach) { reach = current; store.reached(note, reach); counted() }; if (fresh.isEmpty()) return@Runnable
        val now = scene.items.filter { it.id in fresh && onScreen(it) }; if (now.isEmpty()) return@Runnable; val at = SystemClock.uptimeMillis(); now.sortedBy { it.born }.forEachIndexed { n, i -> shining[i] = at + min(600, n * 18); fresh.remove(i.id) }; store.seen(now.map { it.id }); dry.invalidate(); counted() }
    /** New writing that can be visited, and how much there is on pages that were never reached. */
    var news: List<Batch> = emptyList(); private set
    var ahead = 0; private set
    var onFresh: () -> Unit = {}
    private fun counted() { if (fresh.isEmpty() && news.isEmpty() && ahead == 0) return; val at = HashMap<String?, Int>(); stack?.pages?.forEachIndexed { n, p -> at[p.id] = n }; val st = stack
        val l = Batch.of(scene.items.filter { it.id in fresh && !it.veiled }.map { i -> Batch.Companion.Mark(i.id, at[i.page] ?: 0, i.rx + i.left / i.scale, i.ry + i.top / i.scale, i.rx + i.right / i.scale, i.ry + i.bottom / i.scale, i.born) }, if (st != null) 45.0 else 60.0 * dp / (scene.items.firstOrNull { it.id in fresh }?.scale ?: 1.0))
        news = l.filter { st == null || it.page <= reach }; ahead = l.size - news.size; onFresh() }
    /** Whether the next new thing lies further up. */
    fun newsAbove(): Boolean { val b = nextNews() ?: return false; return stack != null && b.page < current }
    private fun nextNews(): Batch? { val n = current; return news.firstOrNull { it.page >= n } ?: news.firstOrNull() }
    fun visitNews() { val b = nextNews() ?: return; val st = stack; val set = b.ids.toHashSet(); val l = scene.items.filter { it.id in set }; if (l.isEmpty()) return
        if (st == null) { flyTo(scene.fit(l, width.toDouble(), height.toDouble())); return }
        val n = st.pages.indexOfFirst { it.id == l[0].page }; if (n < 0) return; goSee(Live.Spot(st.pages[n].id, Big.ZERO, Big.of((b.top + b.bottom) / 2 - st.tops[n]), 1.0)); ledUntil = 0 }

    // ---- things that come in and go away

    /** What is just arriving and how much of it can be seen, and what is fading out. */
    private val coming = HashMap<Item, FloatArray>()
    private val leaving = LinkedHashMap<Item, FloatArray>()
    private fun run(map: HashMap<Item, FloatArray>, i: Item, wait: Long, time: Long, curve: android.animation.TimeInterpolator, then: () -> Unit = {}) { val at = floatArrayOf(0f); map[i] = at
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply { startDelay = wait; duration = time; interpolator = curve; addUpdateListener { at[0] = it.animatedValue as Float; dry.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { if (map[i] === at) map.remove(i); then(); dry.invalidate() } }); start() } }
    /** Writing of others is written, stroke after stroke in the order it was made; a lot of it at once goes quickly. */
    private fun write(l: List<Item>) { if (l.isEmpty() || !isShown) return; val seen = l.filter { scene.visible(it, width.toFloat(), height.toFloat()) }.sortedBy { it.born }; val step = min(110L, 900L / max(1, seen.size))
        seen.forEachIndexed { n, i -> val long = if (i.inked) ((i.right - i.left + i.bottom - i.top) * scene.k(i) / dp).toFloat() else 0f; run(coming, i, n * step, if (i.inked) (200 + long * .7f).toLong().coerceIn(200, 620) else 300, if (i.inked) INKING else Spring.MOVE) } }
    private fun leave(i: Item) { if (isShown && scene.visible(i, width.toFloat(), height.toFloat())) run(leaving, i, 0, 220, Ui.EASE) }
    /** A new table unfolds, one row after the other. */
    fun unfold(i: Item) = run(coming, i, 0, 420, Ui.EASE)
    fun fold(i: Item) = leave(i)
    fun part(i: Item): Float = coming[i]?.get(0) ?: 1f
    private val reveal = android.graphics.Path(); private val trail1 = android.graphics.Path(); private val wide = Paint().apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    /** The place on the screen that a stroke covers once [part] of it is written. */
    private fun written(i: Item, part: Float): android.graphics.Path { val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); val n = i.pts.size; var all = 0f; for (q in 1 until n) all += hypot(i.pts.x[q] - i.pts.x[q - 1], i.pts.y[q] - i.pts.y[q - 1])
        trail1.reset(); trail1.moveTo(x + i.pts.x[0] * k, y + i.pts.y[0] * k); trail1.rLineTo(.1f, 0f); var left = all * part
        for (q in 1 until n) { val d = hypot(i.pts.x[q] - i.pts.x[q - 1], i.pts.y[q] - i.pts.y[q - 1]); if (d <= 0f) continue; if (left <= 0) break; val f = min(1f, left / d); trail1.lineTo(x + (i.pts.x[q - 1] + (i.pts.x[q] - i.pts.x[q - 1]) * f) * k, y + (i.pts.y[q - 1] + (i.pts.y[q] - i.pts.y[q - 1]) * f) * k); left -= d }
        wide.strokeWidth = max(i.width * k * 2.4f, 6 * dp); reveal.reset(); wide.getFillPath(trail1, reveal); return reveal }

    // ---------------------------------------------------------------- touch routing

    /** Everything is ours except touches inside the box being typed in. */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        val b = box ?: return true
        return !(ev.x in b.x..b.x + b.width * b.scaleX && ev.y in b.y..b.y + b.height * b.scaleY)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (neat.sweep != null && neat.touch(ev)) return true
        if (maths.touch(ev)) return true
        if (words.touch(ev)) return true
        val type = ev.getToolType(ev.actionIndex)
        val real = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER; if (real) stylusAt = ev.eventTime
        // A finger writes only while it is alone, and never just after the pen: that is the hand.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) byFinger = fingerDraw && !real && ev.eventTime - stylusAt > 1000
        else if (byFinger && ev.pointerCount > 1) { byFinger = false; if (!eaten && !barring && boxing == NONE && !choosing) { MotionEvent.obtain(ev).let { c -> c.action = MotionEvent.ACTION_CANCEL; pen(c); c.recycle() }; penUpAt = 0; MotionEvent.obtain(ev).let { c -> c.action = MotionEvent.ACTION_DOWN; finger(c); c.recycle() } } }
        val stylus = !reading && (real || byFinger)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            opening?.end()
            padding = false; eaten = false; boxing = NONE; barring = false
            if (!stylus && SystemClock.uptimeMillis() - barAt < 1300) bar()?.let { it.inset(-14 * dp, -14 * dp); if (it.contains(ev.x, ev.y)) { barring = true; barY = if (side) ev.x else ev.y; stopMotion(); fingers = 0 } }
            pad?.let {
                val b = padBox()
                if (ev.y >= padTop && ev.y <= padTop + padH) {
                    if (stylus && tool != Tool.LASSO && tool != Tool.TEXT) { padding = true; removeCallbacks(advance); padMotion?.end() } else eaten = true
                } else if (hypot(ev.x - b.right, ev.y - b.bottom) < 24 * dp) boxing = SIZE
                else if (ev.x > b.left - 8 * dp && ev.x < b.right + 8 * dp && ev.y > b.top - 6 * dp && ev.y < b.bottom + 6 * dp) boxing = DRAG
            }
            if (boxing != NONE) { stopMotion(); removeCallbacks(advance); padMotion?.end(); fingers = 0 }
        }
        if (!eaten && !padding && !barring && boxing == NONE) {
            if (memos.touch(ev, stylus && (tool == Tool.PEN || tool == Tool.HIGHLIGHTER) && !wantsErase(ev), stylus && wantsErase(ev))) { penUpAt = if (real) ev.eventTime else penUpAt; fingers = 0; return true }
            // The pen opens a sticky note with a touch, whatever it is about to do otherwise.
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && stylus && memos.open == null && !wantsErase(ev)) stickyAt(ev.x, ev.y)?.let { eaten = true; performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); memos.open(it); return true }
            if (!reading && tables.touch(ev)) { if (real) penUpAt = ev.eventTime; fingers = 0; return true }
            if (stylus && tool == Tool.TAPE && (strip != null || ev.actionMasked == MotionEvent.ACTION_DOWN && !wantsErase(ev))) { stick(ev); return true }
        }
        if (eaten) return true
        if (barring) { slideBar(ev); return true }
        if (boxing != NONE) { dragBox(ev); return true }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) choosing = !padding && !reading && tool == Tool.LASSO && !(stylus && wantsErase(ev)) && (stylus || picked.isNotEmpty() && gripAt(ev.x, ev.y) != NONE)
        if (choosing) choose(ev)
        // With the keyboard tool the pen taps and scrolls like a finger.
        else if (stylus && (tool != Tool.TEXT || erasing || ev.actionMasked == MotionEvent.ACTION_DOWN && wantsErase(ev))) pen(ev) else finger(ev)
        return true
    }

    // ---------------------------------------------------------------- pen

    private class Pending(val camera: Camera, val page: Page?, val left: Double, val top: Double, val kind: Int, val color: Int, val width: Float, val pad: Boolean = false) { /** The name of what becomes of it, which whoever watches knows from the start. */ val id: String = UUID.randomUUID().toString() }
    private var lasing = false

    // ---- tape

    var tapeColor = 0xFFFF7D8A.toInt(); var tapePattern = -1; var tapeWidth = 20f; var tapeStraight = false; var tapeFit = false
    /** The strip being drawn. */
    private var strip: ArrayList<FloatArray>? = null
    /** Tape that was lifted to see what is under it. It lies down again when the note is opened anew. */
    private val peeled = HashSet<String>()
    /** All tape is lifted. */
    var bareTape = false; set(v) { field = v; peeled.clear(); dry.invalidate() }
    val anyTape get() = scene.items.any { it.taped }
    fun removeTape() { val l = scene.items.filter { it.taped && !it.fixed }; if (l.isNotEmpty()) { finishText(); unpick(); trade(l, emptyList(), false) } }
    private fun tapeAt(x: Float, y: Float) = scene.items.lastOrNull { i -> i.taped && !i.veiled && scene.k(i).let { k -> val a = ((x - scene.ox(i)) / k).toFloat(); val b = ((y - scene.oy(i)) / k).toFloat(); k > .005 && Eraser.hits(i.pts, a, b, a, b, i.width / 2) } }
    private fun peel(i: Item) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); if (!peeled.add(i.id)) peeled.remove(i.id); dry.invalidate() }
    private fun lifted(i: Item) = bareTape != (i.id in peeled)
    private fun stick(ev: MotionEvent) {
        penUpAt = ev.eventTime
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { finishText(); unpick(); stopMotion(); fingers = 0; strip = arrayListOf(floatArrayOf(ev.x, ev.y)) }
            MotionEvent.ACTION_MOVE -> { val l = strip ?: return; fun to(x: Float, y: Float) { val o = l.last(); if (hypot(x - o[0], y - o[1]) > 2.5f * dp) l.add(floatArrayOf(o[0] + (x - o[0]) * .7f, o[1] + (y - o[1]) * .7f)) }
                for (h in 0 until ev.historySize) to(ev.getHistoricalX(h), ev.getHistoricalY(h)); to(ev.x, ev.y); dry.invalidate() }
            MotionEvent.ACTION_CANCEL -> { strip = null; dry.invalidate() }
            MotionEvent.ACTION_UP -> { val l = strip ?: return; l.add(floatArrayOf(ev.x, ev.y)); val made = taping(); strip = null; dry.invalidate()
                if (l.maxOf { hypot(it[0] - l[0][0], it[1] - l[0][1]) } < 7 * dp) { tapeAt(ev.x, ev.y)?.let(::peel); return }
                made?.let { trade(emptyList(), listOf(it), false) } }
        }
    }
    /** The strip as it will lie on the page. */
    private fun taping(): Item? {
        val l = strip ?: return null; if (l.size < 2) return null; val st = stack; val n = st?.at(wx + l[0][0] / camera.scale, wy + l[0][1] / camera.scale) ?: 0; val page = st?.pages?.get(n)
        var xs = FloatArray(l.size) { l[it][0] }; var ys = FloatArray(l.size) { l[it][1] }; var w = tapeWidth * dp * (if (st == null) 1f else (camera.scale / inkScale).toFloat())
        if (tapeStraight || tapeFit && ys.max() - ys.min() < max(24 * dp, (xs.max() - xs.min()) * .3f)) {
            val (a, b) = Shapes.level(xs[0].toDouble(), ys[0].toDouble(), xs.last().toDouble(), ys.last().toDouble()); xs = floatArrayOf(xs[0], a.toFloat()); ys = floatArrayOf(ys[0], b.toFloat())
            if (tapeFit) Shapes.cover(xs.min(), xs.max(), ys.min(), ys.max(), lines(page?.id), dp)?.let { (y, h) -> ys = floatArrayOf(y, y); w = h }
        }
        return Item(UUID.randomUUID().toString(), camera.x.plus(Big.of(-(st?.lefts?.get(n) ?: 0.0))), camera.y.plus(Big.of(-(st?.tops?.get(n) ?: 0.0))), camera.scale, nextZ++, TAPE, tapeColor, w, Points(xs, ys, IntArray(xs.size), FloatArray(xs.size) { -1f }, FloatArray(xs.size) { -1f }, FloatArray(xs.size) { -1f }), page?.id, if (tapePattern >= 0) "p$tapePattern" else "", System.currentTimeMillis())
    }
    /** Lines of writing, typing and print on a page, on the screen: left, top, right, bottom. */
    private fun lines(on: String?): List<FloatArray> { val out = ArrayList<FloatArray>()
        for (i in scene.items) if (i.page == on && !i.kind.high && (i.inked || i.typed)) { val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); val w = if (i.inked) i.width / 2 else 0f
            val l = i.mesh as? android.text.StaticLayout; if (l == null) out.add(floatArrayOf(x + (i.left + w) * k, y + (i.top + w) * k, x + (i.right - w) * k, y + (i.bottom - w) * k)) else for (r in 0 until l.lineCount) out.add(floatArrayOf(x + l.getLineLeft(r) * k, y + (l.getLineBaseline(r) - i.width * .8f) * k, x + l.getLineRight(r) * k, y + (l.getLineBaseline(r) + i.width * .2f) * k)) }
        val p = stack?.pages?.find { it.id == on }; if (p?.pdf != null) { val n = stack!!.pages.indexOf(p); val s = camera.scale; val x = ((stack!!.lefts[n] - wx) * s).toFloat(); val y = ((stack!!.tops[n] - wy) * s).toFloat(); store.print("${p.pdf}#${p.pdfPage}")?.forEach { q -> out.add(floatArrayOf((x + q.at.left * PAGE_W * s).toFloat(), (y + q.at.top * p.h * s).toFloat(), (x + q.at.right * PAGE_W * s).toFloat(), (y + q.at.bottom * p.h * s).toFloat())) } }
        return out }

    // ---- sticky notes and tables

    private fun stickyAt(x: Float, y: Float) = scene.items.lastOrNull { i -> i.sticky && !i.veiled && scene.k(i).let { k -> val m = 6 * dp / k; k > .05 && (x - scene.ox(i)) / k in i.left - m..i.right + m && (y - scene.oy(i)) / k in i.top - m..i.bottom + m } }
    private fun tableAt(x: Float, y: Float) = scene.items.lastOrNull { i -> i.table && !i.fixed && scene.k(i).let { k -> k > .05 && (x - scene.ox(i)) / k in i.left.toDouble()..i.right.toDouble() && (y - scene.oy(i)) / k in i.top.toDouble()..i.bottom.toDouble() } }
    fun nextLayer() = nextZ++
    /** The place on a page for something [side] wide and tall, in page units, whose corner is to be at this point of the screen. */
    fun placeAt(x: Float, y: Float, side: Double): Triple<Big, Big, String?> { val st = stack ?: return Triple(worldX(x), worldY(y), null); val a = wx + x / camera.scale; val b = wy + y / camera.scale; val n = st.at(a + side / 2, b + side / 2); val p = st.pages[n]
        return Triple(Big.of((a - st.lefts[n]).coerceIn(0.0, PAGE_W - side)), Big.of((b - st.tops[n]).coerceIn(0.0, max(0.0, p.h - side))), p.id) }
    /** Room for something this tall on the page being looked at: below what is written in view, or at the top of the view. */
    fun roomFor(left: Float, tall: Float): Triple<Big, Big, String?> { val st = stack ?: return Triple(worldX(width * .05f), worldY(height * .2f), null); val n = current; val p = st.pages[n]; val top = max(0.0, wy - st.tops[n]); val end = min(p.h, top + usable / camera.scale); val ruled = if (p.pdf == null) Papers.ruled(p) else null
        val foot = inkOn(p.id).filter { it.foot > top && it.foot < end }.maxOfOrNull { it.foot } ?: (top + 10); var y = if (foot + tall + 40 < end) foot + 36 else top + 40; if (ruled != null) y = ruled.first + ceil((y - ruled.first) / ruled.second) * ruled.second + ruled.second * .45
        return Triple(Big.of(left.toDouble()), Big.of(y.coerceIn(0.0, max(0.0, p.h - tall - 10))), p.id) }
    private var sink: ((String) -> Unit)? = null
    /** Types into something that is no text of its own on the page; what was typed is handed over at the end. */
    fun typeIn(i: Item, done: (String) -> Unit) { finishText(); begin(i); sink = done }
    private val pending = HashMap<InProgressStrokeId, Pending>()
    private var inkId: InProgressStrokeId? = null
    /** Live ink not yet handed over to the page. */
    val busy get() = pending.isNotEmpty() || guide != null
    private var erasing = false
    private var penUpAt = 0L
    private var penTap = -1
    private var penDown: MotionEvent? = null

    private fun wantsErase(ev: MotionEvent) = tool == Tool.ERASER ||
        ev.getToolType(ev.actionIndex) == MotionEvent.TOOL_TYPE_ERASER ||
        ev.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0

    private fun pen(ev: MotionEvent) {
        val i = ev.actionIndex
        val id = ev.getPointerId(i)
        val rested = ev.eventTime - penUpAt; penUpAt = ev.eventTime
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) neat.penDown() else if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) post { neat.penUp() }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopMotion()
                fingers = 0
                // Ask for samples as they happen instead of once per screen refresh.
                requestUnbufferedDispatch(ev)
                predictor.record(ev)
                penTap = if (padding || rested < 700) -1 else gapAt(ev.x, ev.y, 0f)
                if (penTap >= 0) { penDown?.recycle(); penDown = MotionEvent.obtain(ev); return }
                if (wantsErase(ev)) startErase(ev)
                else if (tool == Tool.STYLE) { styling = true; goneIds.clear(); newIds.clear(); eraseX = mapX(ev.x); eraseY = mapY(ev.y); touchUp(eraseX, eraseY) }
                else if (tool == Tool.LASER) { lasing = true; laser.down(ev.x, ev.y) }
                else startInk(ev, id)
            }
            MotionEvent.ACTION_MOVE -> {
                if (penTap >= 0) {
                    // Writing that happens to start on a plus is writing.
                    val from = penDown ?: return; if (hypot(ev.x - from.x, ev.y - from.y) < 5 * dp || !onPlus(penTap, from.x, from.y)) return
                    penTap = -1; if (wantsErase(from)) startErase(from) else if (tool != Tool.STYLE && tool != Tool.LASER) startInk(from, id) else return
                }
                if (lasing) { for (h in 0 until ev.historySize) laser.move(ev.getHistoricalX(h), ev.getHistoricalY(h)); laser.move(ev.x, ev.y); return }
                guide?.let { it.to(ev.x, ev.y); return }
                if (styling) { for (h in 0 until ev.historySize) touchUp(mapX(ev.getHistoricalX(h)), mapY(ev.getHistoricalY(h))); touchUp(mapX(ev.x), mapY(ev.y)); return }
                predictor.record(ev)
                val erase = wantsErase(ev)
                // The S Pen button can be pressed in the middle of a stroke. Once it has made the pen
                // an eraser it stays one until the pen lifts, even if the button is let go.
                if (erase && inkId != null) { finishInk(ev, id); startErase(ev) }
                else if (erasing) moveErase(ev)
                else inkId?.let {
                    follow(ev); pending[it]?.let { p -> feed(ev, p.id) }
                    val guess = predictor.predict()
                    wet.addToStroke(ev, id, it, guess)
                    guess?.recycle()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (penTap >= 0) { if (gapAt(ev.x, ev.y, 0f) == penTap) insertPage(penTap + 1); penTap = -1 }
                else if (lasing) { lasing = false; laser.up() }
                else if (guide != null) guide!!.finish()
                else if (styling) { styling = false; endErase() }
                else if (erasing) { moveErase(ev); endErase() } else finishInk(ev, id)
            }
            MotionEvent.ACTION_CANCEL -> {
                penTap = -1; trace("cancel $inkId")
                removeCallbacks(stillness)
                if (lasing) { lasing = false; laser.up() }
                dropGuide()
                if (erasing || styling) { styling = false; endErase() }
                inkId?.let { pending.remove(it)?.let { p -> Live.cancel(p.id) }; wet.cancelStroke(it, ev) }
                inkId = null
            }
        }
    }

    /** One line per stroke stage in the system log, to prove that nothing written is ever lost. */
    private fun trace(what: String) { android.util.Log.d("INK", what) }

    private fun startInk(ev: MotionEvent, id: Int) {
        val st = stack; val camera = if (padding) padCamera() else camera
        val n = st?.at((camera.x - Big.ZERO) + ev.x / camera.scale, (camera.y - Big.ZERO) + ev.y / camera.scale) ?: 0
        // On sheets a line has a real thickness, so it looks thicker when zoomed in, as on paper.
        // In the writing pad it is as thick as the page there is magnified.
        val grow = if (st == null) (camera.scale / this.camera.scale).toFloat() else (camera.scale / inkScale).toFloat()
        val p = Pending(camera, st?.pages?.get(n), st?.lefts?.get(n) ?: 0.0, st?.tops?.get(n) ?: 0.0, kind, color, thickness * grow, padding)
        if (Item.eye == Item.HERS) setEye(Item.BOTH)
        if (straight) { guide = Line(p, ev.x, ev.y, ev.pressure); return }
        if (told) { penAt = ev.downTime; Live.begin(item(p, p.kind, Points(floatArrayOf(ev.x), floatArrayOf(ev.y), intArrayOf(0), floatArrayOf(ev.pressure), floatArrayOf(-1f), floatArrayOf(-1f)), id = p.id)); feed(ev, p.id) }
        inkId = wet.startStroke(ev, id, Ink.brush(p.kind, p.color, p.width)).also { pending[it] = p }
        trace("start ${pending.size}")
        traceX.clear(); traceY.clear(); press = ev.pressure
        restX = ev.x; restY = ev.y
        follow(ev)
        if (!kind.high) postDelayed(stillness, HOLD)
    }

    private fun finishInk(ev: MotionEvent, id: Int) {
        removeCallbacks(stillness)
        trace("lift $inkId"); pending[inkId]?.let { feed(ev, it.id); Live.lift(it.id) }
        inkId?.let { wet.finishStroke(ev, id, it) }
        inkId = null
    }

    /** Somebody is here to watch the line grow. Writing on a sticky note is not shown until it is done. */
    private val told get() = shared && Live.someone && memos.open == null
    private var penAt = 0L
    private fun feed(ev: MotionEvent, id: String) { if (!Live.someone) return; val tilt = ev.getAxisValue(MotionEvent.AXIS_TILT)
        for (h in 0 until ev.historySize) Live.more(id, ev.getHistoricalX(h), ev.getHistoricalY(h), (ev.getHistoricalEventTime(h) - penAt).toInt(), ev.getHistoricalPressure(h).coerceIn(0f, 1f), tilt); Live.more(id, ev.x, ev.y, (ev.eventTime - penAt).toInt(), ev.pressure.coerceIn(0f, 1f), tilt) }
    private fun item(p: Pending, kind: Int, pts: Points, width: Float = p.width, id: String = p.id) =
        Item(id, if (p.page == null) p.camera.x else p.camera.x.plus(-p.left, p.camera.scale), if (p.page == null) p.camera.y else p.camera.y.plus(-p.top, p.camera.scale),
            p.camera.scale, nextZ++, kind, p.color, width, pts, p.page?.id, null, System.currentTimeMillis() - (pts.t.lastOrNull() ?: 0).coerceIn(0, 60_000))

    /** Live ink is done: hand it to the page in the same frame, so nothing flickers. */
    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        for ((id, s) in strokes) {
            val p = pending.remove(id)
            trace("done known=${p != null} points=${s.inputs.size}")
            if (p == null || s.inputs.size == 0) continue
            val item = item(p, p.kind, Ink.points(s.inputs))
            item.mesh = s; item.detail = 0
            if (memos.open != null) { memos.take(item); continue }
            if (p.pad && item.pts.x.max() > width * MARK) { removeCallbacks(advance); postDelayed(advance, 450) }
            val covered = if (fitText && p.kind.high && !p.pad) cover(p, item.pts) else null
            if (covered != null) { commit(covered); continue }
            commit(item); if (inkId == null) { neat.wrote(item); neat.penUp() } else neat.wrote(item)
            if (fixShapes && !p.kind.high) Shapes.find(item.pts.x, item.pts.y, item.pts.size, false, dp)?.let {
                // A step of its own, so Undo gives the rough drawing back.
                val e = Edit(listOf(item), listOf(item(p, p.kind or EXACT, outline(it, press), id = UUID.randomUUID().toString()).also(Ink::shape)))
                swap(e.removed, e.added, null); remember(e)
            }
        }
        dry.invalidate()
        wet.removeFinishedStrokes(strokes.keys)
    }

    private fun commit(item: Item) {
        if (memos.open != null) { memos.take(item); return }
        if (item.mesh == null) Ink.shape(item)
        scene.add(item); trace("kept ${scene.items.size}")
        store.apply(note, emptyList(), listOf(item))
        remember(Edit(emptyList(), listOf(item)))
    }

    /** A highlighter line moved and sized to cover the writing under it, or null if there is none. */
    private fun cover(p: Pending, pts: Points): Item? {
        val l = pts.x.min(); val r = pts.x.max(); val t = pts.y.min(); val b = pts.y.max()
        if (r - l < 12 * dp || b - t > (r - l) * .5f && b - t > 24 * dp) return null
        val boxes = scene.items.filter { !it.kind.high && it.inked && it.page == p.page?.id }.map { i ->
            val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); val w = i.width / 2
            floatArrayOf(x + (i.left + w) * k, y + (i.top + w) * k, x + (i.right - w) * k, y + (i.bottom - w) * k)
        }
        val (y, w) = Shapes.cover(l, r, t, b, boxes, dp) ?: return null
        return item(p, p.kind or EXACT, outline(Shapes.line(l, y, r, y, dp), .5f), w)
    }

    // ---------------------------------------------------------------- straight lines and shapes

    private fun outline(s: Shapes.Shape, pressure: Float): Points {
        val n = s.x.size
        return Points(s.x, s.y, IntArray(n) { it * 5 }, FloatArray(n) { pressure.coerceIn(.3f, .8f) }, FloatArray(n) { -1f }, FloatArray(n) { -1f })
    }

    private val traceX = ArrayList<Float>()
    private val traceY = ArrayList<Float>()
    private var press = .5f
    private var restX = 0f
    private var restY = 0f

    /** Remembers the stroke so far, and notices when the pen is held still. */
    private fun follow(ev: MotionEvent) {
        for (h in 0 until ev.historySize) { traceX.add(ev.getHistoricalX(h)); traceY.add(ev.getHistoricalY(h)) }
        traceX.add(ev.x); traceY.add(ev.y)
        press += (ev.pressure - press) * .1f
        if (hypot(ev.x - restX, ev.y - restY) < 3.5f * dp) return
        restX = ev.x; restY = ev.y
        if (!kind.high) { removeCallbacks(stillness); postDelayed(stillness, HOLD) }
    }

    /** Held still: the rough stroke becomes a clean line or shape, which then follows the pen until it lifts. */
    private val stillness = Runnable {
        val id = inkId ?: return@Runnable
        val p = pending[id] ?: return@Runnable
        val s = Shapes.find(traceX.toFloatArray(), traceY.toFloatArray(), traceX.size, true, dp) ?: return@Runnable
        pending.remove(id); inkId = null
        trace("held ${s.kind} left=${pending.size}")
        wet.cancelStroke(id)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        guide = if (s.kind == Shapes.Kind.LINE) Line(p, s.x[0], s.y[0], press).also { it.to(s.x.last(), s.y.last()) }
            else Sized(p, s, restX, restY, press)
    }

    /** A line or shape still under the pen, drawn as it will be when the pen lifts. */
    private abstract inner class Guide(val p: Pending, val pressure: Float) {
        var ghost: Item? = null
        abstract fun to(x: Float, y: Float)
        fun show(s: Shapes.Shape) {
            ghost = item(p, p.kind or EXACT, outline(s, pressure)).also { Ink.shape(it); scene.place(it); if (told) Live.whole(it) }
            dry.invalidate()
        }
        fun finish() { guide = null; Live.lift(p.id); ghost?.let { g -> commit(if (p.kind.high && fitText && !p.pad) cover(p, g.pts) ?: g else g) }; dry.invalidate() }
    }
    private inner class Line(p: Pending, val x0: Float, val y0: Float, pressure: Float) : Guide(p, pressure) {
        override fun to(x: Float, y: Float) {
            if (hypot(x - x0, y - y0) < 2 * dp) return
            val (a, b) = Shapes.level(x0.toDouble(), y0.toDouble(), x.toDouble(), y.toDouble())
            show(Shapes.line(x0, y0, a.toFloat(), b.toFloat(), dp))
        }
    }
    private inner class Sized(p: Pending, val s: Shapes.Shape, x: Float, y: Float, pressure: Float) : Guide(p, pressure) {
        private val cx = (s.x.min() + s.x.max()) / 2; private val cy = (s.y.min() + s.y.max()) / 2
        private val reach = max(hypot(x - cx, y - cy), 12 * dp); private val hx = x; private val hy = y
        init { show(s) }
        override fun to(x: Float, y: Float) {
            // Small trembles do not count; pulling away or towards the middle resizes.
            val f = if (hypot(x - hx, y - hy) < 6 * dp) 1f else max(hypot(x - cx, y - cy) / reach, .1f)
            show(Shapes.Shape(s.kind, FloatArray(s.x.size) { cx + (s.x[it] - cx) * f }, FloatArray(s.y.size) { cy + (s.y[it] - cy) * f }))
        }
    }
    private var guide: Guide? = null
    private fun dropGuide() { guide?.let { Live.cancel(it.p.id); guide = null; dry.invalidate() } }

    // ---------------------------------------------------------------- eraser

    private var eraseX = 0f
    private var eraseY = 0f
    private val goneIds = LinkedHashMap<String, Item>()
    private val newIds = LinkedHashMap<String, Item>()

    private fun startErase(ev: MotionEvent) {
        finishText(); unpick()
        erasing = true
        goneIds.clear(); newIds.clear()
        rawX = ev.x; rawY = ev.y; eraseX = mapX(ev.x); eraseY = mapY(ev.y)
        rub(eraseX, eraseY)
    }

    private fun moveErase(ev: MotionEvent) {
        for (h in 0 until ev.historySize) rub(mapX(ev.getHistoricalX(h)), mapY(ev.getHistoricalY(h)))
        rawX = ev.x; rawY = ev.y; rub(mapX(ev.x), mapY(ev.y))
    }

    private var rawX = 0f
    private var rawY = 0f
    var eraseTapeOnly = false
    private fun rub(x: Float, y: Float) {
        val eraserRadius = if (padding) (eraserRadius * camera.scale / padScale).toFloat() else eraserRadius
        for (i in scene.items.toTypedArray()) {
            if (!i.inked && !i.taped || i.fixed || eraseTapeOnly && !i.taped || eraseHighlighterOnly && !eraseTapeOnly && !i.kind.high) continue
            val k = scene.k(i)
            // Leave alone ink from far deeper or far shallower levels: you cannot see it here.
            if (k < 0.02 || k > 400 || !scene.visible(i, width.toFloat(), height.toFloat(), eraserRadius)) continue
            val ox = scene.ox(i); val oy = scene.oy(i)
            val ax = ((eraseX - ox) / k).toFloat(); val ay = ((eraseY - oy) / k).toFloat()
            val bx = ((x - ox) / k).toFloat(); val by = ((y - oy) / k).toFloat()
            val r = (eraserRadius / k).toFloat() + i.width * 0.4f
            if (max(ax, bx) < i.left - r || min(ax, bx) > i.right + r ||
                max(ay, by) < i.top - r || min(ay, by) > i.bottom + r) continue
            val pieces = if (eraseWhole || i.taped) { if (Eraser.hits(i.pts, ax, ay, bx, by, r)) emptyList() else null }
                else Eraser.cut(i.pts, ax, ay, bx, by, r)
            if (pieces == null) continue
            scene.remove(i)
            if (newIds.remove(i.id) == null) goneIds[i.id] = i
            pieces.forEachIndexed { n, p ->
                val piece = Item(UUID.randomUUID().toString(), i.x, i.y, i.scale, i.z + n * 1e-6, i.kind, i.color, i.width, p, i.page, null, i.born)
                Ink.shape(piece)
                newIds[piece.id] = piece
                scene.add(piece)
            }
        }
        eraseX = x; eraseY = y
        dry.invalidate()
    }

    /** Clears the ink on this page, or on the whole infinite page. Undo brings it back. */
    fun eraseAll() {
        finishText(); unpick()
        val on = stack?.let { it.pages[current].id }
        val gone = scene.items.filter { it.page == on && !it.fixed && (if (eraseTapeOnly) it.taped else it.inked && (!eraseHighlighterOnly || it.kind.high)) }
        if (gone.isEmpty()) return
        val e = Edit(gone, emptyList())
        swap(e.removed, e.added, null); remember(e)
    }

    private fun endErase() {
        erasing = false
        dry.invalidate()
        if (goneIds.isEmpty()) return
        val e = Edit(goneIds.values.toList(), newIds.values.toList())
        store.apply(note, e.removed, e.added)
        remember(e)
    }

    // ---------------------------------------------------------------- selecting

    var lassoBox = false
    var lassoPartly = true
    /** What is selected. It is drawn above the page, with handles. */
    var picked: Set<Item> = emptySet()
        private set
    /** The selection changed or moved: where it is now, or null while it is being dragged or there is none. */
    var onPick: (RectF?) -> Unit = {}
    /** The lasso was tapped on empty paper. */
    var onBlank: (Float, Float) -> Unit = { _, _ -> }
    private var choosing = false
    private val loopX = ArrayList<Float>()
    private val loopY = ArrayList<Float>()
    private val live = Matrix()
    private var grip = NONE
    private var gx = 0f
    private var gy = 0f
    private var turned = 0f
    private var sized = 1f

    fun bounds(): RectF {
        val b = RectF(1e9f, 1e9f, -1e9f, -1e9f)
        for (i in picked) { val k = scene.k(i); val x = scene.ox(i); val y = scene.oy(i)
            b.left = min(b.left, (x + i.left * k).toFloat()); b.top = min(b.top, (y + i.top * k).toFloat()); b.right = max(b.right, (x + i.right * k).toFloat()); b.bottom = max(b.bottom, (y + i.bottom * k).toFloat()) }
        return b
    }

    private fun pick(items: Collection<Item>) { keepStyle(); picked = LinkedHashSet(items); live.reset(); dry.invalidate(); tell() }
    fun unpick() { words.close(); if (area != null) { area = null; dry.invalidate(); onPick(null) }; if (picked.isEmpty() && loopX.isEmpty()) return; keepStyle(); picked = emptySet(); loopX.clear(); loopY.clear(); live.reset(); grip = NONE; dry.invalidate(); onPick(null) }
    private fun tell() = onPick(if (picked.isEmpty() || grip != NONE) null else bounds())

    private var area: RectF? = null
    var onArea: (RectF) -> Unit = {}
    private fun somethingIn(r: RectF): Boolean {
        if (scene.items.any { it.pictured && scene.k(it).let { k -> scene.ox(it) + it.right * k > r.left && scene.ox(it) + it.left * k < r.right && scene.oy(it) + it.bottom * k > r.top && scene.oy(it) + it.top * k < r.bottom } }) return true
        val st = stack ?: return false
        return !free(st.pages[st.at(wx + r.centerX() / camera.scale, wy + r.centerY() / camera.scale)])
    }

    /** What is in this part of the screen as a sharp picture: the page and all on it, or only what is selected. */
    fun pictureOf(r: RectF, onlyPicked: Boolean = false): android.graphics.Bitmap {
        val f = min(3f, 2600f / max(r.width(), r.height()))
        val b = android.graphics.Bitmap.createBitmap((r.width() * f).toInt().coerceAtLeast(1), (r.height() * f).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(f, f); c.translate(-r.left, -r.top)
        fun ink(l: List<Item>) = Export.ink(c, l.filter { scene.k(it) < 400 }, f, { scene.ox(it).toFloat() }, { scene.oy(it).toFloat() }, { scene.k(it).toFloat() })
        val st = stack
        if (onlyPicked) { c.drawColor(Color.WHITE); ink(picked.sortedBy { it.z }) }
        else if (st == null) { c.drawColor(tint); ink(scene.items.toList()) }
        else {
            c.drawColor(Color.WHITE); val s = camera.scale; val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            for (n in st.among(wx + r.left / s, wy + r.top / s, wx + r.right / s, wy + r.bottom / s)) {
                val p = st.pages[n]; val x = ((st.lefts[n] - wx) * s).toFloat(); val y = ((st.tops[n] - wy) * s).toFloat()
                c.save(); c.clipRect(x, y, x + (PAGE_W * s).toFloat(), y + (p.h * s).toFloat())
                Papers.draw(c, p, x, y, s.toFloat(), paint)
                val part = RectF(max(0f, (r.left - x) / s.toFloat()), max(0f, (r.top - y) / s.toFloat()), min(PAGE_W.toFloat(), (r.right - x) / s.toFloat()), min(p.h.toFloat(), (r.bottom - y) / s.toFloat()))
                if (p.pdf != null && part.width() > 1 && part.height() > 1) runCatching { android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(Pdfs.file(context, p.pdf), android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use {
                    c.drawBitmap(Pdfs.draw(it, p.pdfPage, part, s * f), null, RectF(x + part.left * s.toFloat(), y + part.top * s.toFloat(), x + part.right * s.toFloat(), y + part.bottom * s.toFloat()), paint) } }
                ink(inkOn(p.id)); c.restore()
            }
        }
        return b
    }

    /** Keeps part of the page as a picture that can be pasted anywhere. */
    fun copyArea(r: RectF) {
        val pic = Photos.keep(pictureOf(r), sharp = true)
        clipAt = System.currentTimeMillis(); clip = Clip(listOf(picture(pic, worldX(r.left), worldY(r.top), camera.scale, r.width(), r.height())), worldX(r.centerX()), worldY(r.centerY()), camera.scale, paged)
    }

    private fun picture(p: Photos.Pic, x: Big, y: Big, scale: Double, w: Float, h: Float) = Item(UUID.randomUUID().toString(), x, y, scale, nextZ++, IMAGE, 0, 0f, Photos.corners(w, h), null, Photo(p.id).text(), System.currentTimeMillis())

    /** Puts pictures in the middle of what is on screen, selected; or one below the other. */
    fun addPictures(pics: List<Photos.Pic>, column: Boolean = false) {
        finishText(); unpick()
        val s = if (paged) fitScale else camera.scale; val made = ArrayList<Item>()
        var top = usable * .08f
        pics.forEachIndexed { n, p ->
            val f = if (column) width * .72f / p.w else if (paged) min((min(600f / p.w, 640f / p.h) * s).toFloat(), usable * .62f / p.h) else min(width * .5f / p.w, usable * .55f / p.h)
            val w = p.w * f; val h = p.h * f; val shift = if (column) 0f else n * 34 * dp
            val x = worldX(width / 2f) + Big.of((shift - w / 2) / s)
            val y = if (column) worldY(top).also { top += h + 24 * dp } else worldY(usable / 2) + Big.of((shift - h / 2) / s)
            val i = picture(p, x, y, s, w, h); val (id, atX, atY) = home(i, x, y); val st = stack
            made.add((if (st == null) i else {
                val on = st.pages.first { it.id == id }
                i.with(x = Big.of((x - Big.ZERO - atX).coerceIn(0.0, max(0.0, PAGE_W - w / s))), y = Big.of((y - Big.ZERO - atY).coerceIn(0.0, max(0.0, on.h - h / s))), page = id)
            }).also(Ink::shape))
        }
        change(emptyList(), made)
    }

    /** Adds the pages of a PDF after the one being looked at. */
    fun addSheets(sheets: List<Page>, at: Int = current + 1) {
        val st = stack ?: return
        setPages(st.pages.toMutableList().apply { addAll(at, sheets) }); goTo(whereIs(sheets[0]))
    }

    // ---------------------------------------------------------------- text that was read or found

    /** Puts text on the page: under [under] on the screen when it fits there, otherwise on new pages after [after]. */
    fun addText(text: String, under: RectF?, after: Int = current) {
        finishText(); unpick(); val st = stack
        if (st == null) {
            val size = textSize * .75f * dp; val line = size * 1.35f; val w = max(under?.width() ?: 0f, 380 * dp)
            change(emptyList(), listOf(typed(text, worldX(under?.left ?: (width - w) / 2), worldY((under?.bottom ?: (height * .2f)) + 14 * dp), camera.scale, size, w, line, null, Type.tall(text, size, w, line)).also(Ink::shape))); return
        }
        val s = fitScale; val size = (textSize * s).toFloat()
        fun make(t: String, p: Page, x: Double, y: Double, w: Float, line: Float) = typed(t, Big.of(x), Big.of(y), s, size, w, line, p.id, Type.tall(t, size, w, line)).also(Ink::shape)
        if (under != null) {
            val n = st.at(wx + under.centerX() / camera.scale, wy + (under.bottom - 1) / camera.scale); val p = st.pages[n]
            val x = (wx + under.left / camera.scale - st.lefts[n]).coerceIn(30.0, PAGE_W - 460); val y = wy + under.bottom / camera.scale - st.tops[n] + 14
            val i = make(text, p, x, y, (max(under.width() / camera.scale, 420.0).coerceAtMost(PAGE_W - 30 - x) * s).toFloat(), size * 1.35f)
            val free = inkOn(p.id).none { it.foot > y && it.head < i.foot && (it.x - Big.ZERO) + it.left / it.scale < x + i.right / s && (it.x - Big.ZERO) + it.right / it.scale > x }
            if (free && (p.grow == GROWS || i.foot < p.h - 20)) { change(emptyList(), listOf(i)); return }
        }
        val pages = ArrayList<Page>(); val items = ArrayList<Item>(); var from = 0
        val first = another(after + 1).let { if (it.grow == GROWS) it else Page(it.id, it.h, it.paper, it.tint, mm = it.mm) }; var p = first
        val ruled = Papers.ruled(first); val line = if (ruled != null) ceil(textSize * 1.22f / ruled.second) * ruled.second else textSize * 1.35f
        val left = Papers.margin(first.paper).toDouble(); val top = if (ruled != null) ruled.first + (if (ruled.first < 90) ceil((90 - ruled.first) / ruled.second) * ruled.second else 0f) - 5 - Type.rise(size) / s else 80.0
        val w = ((PAGE_W - 40 - left) * s).toFloat(); val all = Type.lay(text, size, textColor, w, (line * s).toFloat())
        val rows = if (first.grow == GROWS) all.lineCount else ((first.h - top - 50) / line).toInt().coerceAtLeast(1)
        while (from < all.lineCount) {
            var to = from + 1; while (to < all.lineCount && (first.grow == GROWS || all.getLineBottom(to) - all.getLineTop(from) <= rows * line * s + 3)) to++
            val t = text.substring(all.getLineStart(from), all.getLineEnd(to - 1)).trimEnd()
            if (t.isNotBlank()) { pages.add(p); items.add(make(t, p, left, top.toDouble(), w, (line * s).toFloat())); p = Page(UUID.randomUUID().toString(), first.h, first.paper, first.tint, mm = first.mm) }
            from = to
        }
        if (pages.isEmpty()) return
        setPages(st.pages.toMutableList().apply { addAll(after + 1, pages) }, added = items); goTo(whereIs(pages[0]))
    }

    /** The kind of page lecture notes are set on: like the note's own, or always the one chosen in the settings. */
    private fun lecturePage(): Page {
        val set = Prefs.get(context); val id = UUID.randomUUID().toString(); val like = stack!!.pages.lastOrNull(::free)
        if (set.lecturePaper >= 0) return Page(id, if (like == null || like.grow != 0) A4_H else like.h, set.lecturePaper, like?.tint ?: set.tint, mm = like?.mm ?: A4_MM)
        if (like == null) return Page(id, A4_H, set.paper, set.tint)
        return Page(id, if (like.grow != 0) A4_H else like.h, like.paper, like.tint, like.pdf, like.pdfPage, like.mm)
    }

    /**
     * Sets the notes of a lecture at the end: on new pages, on the infinite page below the writing, or on a canvas below everything.
     * [old] notes of the same lecture make room, but only if nobody has touched them since. The screen stays where it is.
     */
    fun addLesson(title: String, day: String, lines: List<Lesson.Line>, shots: Map<Int, Photos.Pic>, old: List<Store.Placing> = emptyList()): Store.Placing {
        finishText(); unpick(); val st = stack; val have = scene.items.associateBy { it.id }
        val gone = old.filter { o -> o.items.isNotEmpty() && o.items.all { it in have } && scene.items.none { it.page in o.pages && it.id !in o.items } && (st == null || o.pages.size < st.pages.size) }
        val out = gone.flatMap { o -> o.items.mapNotNull { have[it] } }; val left = scene.items.filter { it !in out.toHashSet() }
        if (st == null) {
            // As large as most of the writing there.
            val size = left.map { it.scale }.sorted().let { if (it.isEmpty()) camera.scale else it[it.size / 2] }; val k = width * .7 / PAGE_W; val r = left.firstOrNull()
            val x0 = if (r == null) worldX(width * .07f) else r.x + Big.of(left.minOf { (it.x - r.x) + it.left / it.scale }); val y0 = if (r == null) worldY(height * .1f) else r.y + Big.of(left.maxOf { (it.y - r.y) + it.bottom / it.scale } + 60 * dp / size)
            val c = Compose(Page("", tint = tint), textSize.toFloat(), k, size, { x, y -> x0 + Big.of(x * k / size) to y0 + Big.of(y * k / size) }, false, nextZ).build(title, day, lines, shots); nextZ += c.items.size
            val e = Edit(out, c.items); swap(e.removed, e.added, null); remember(e)
            return Store.Placing(emptyList(), c.items.map { it.id }.toSet(), "$x0|$y0|$size")
        }
        val end = last!!
        if (end.grow == GROWS) {
            val foot = left.maxOfOrNull { if (it.page == end.id) it.foot else 0.0 } ?: 0.0
            val c = Compose(end, textSize.toFloat(), fitScale, fitScale, { x, y -> Big.of(x) to Big.of(y) }, true, nextZ, foot).build(title, day, lines, shots); nextZ += c.items.size
            val e = Edit(out, c.items); swap(e.removed, e.added, null); remember(e)
            return Store.Placing(emptyList(), c.items.map { it.id }.toSet(), "${end.id}|${c.items.minOf { it.head }}")
        }
        val c = Compose(lecturePage(), textSize.toFloat(), fitScale, fitScale, { x, y -> Big.of(x) to Big.of(y) }, true, nextZ).build(title, day, lines, shots); nextZ += c.items.size
        val drop = gone.flatMap { it.pages }.toSet(); val at = camera; setPages(st.pages.filter { it.id !in drop } + c.pages, out, c.items); if (drop.isEmpty()) look(at)
        return Store.Placing(c.pages.map { it.id }, c.items.map { it.id }.toSet(), c.pages[0].id)
    }

    /** Whether notes put there are still in this note. */
    fun holds(p: Store.Placing) = if (p.pages.isNotEmpty()) stack?.pages?.any { it.id == p.pages[0] } == true else scene.items.any { it.id in p.items }
    /** Moves the page by so many pixels, as far as there is page. */
    fun nudge(dy: Float) { val to = Camera(camera.x, camera.y + Big.of(dy / camera.scale), camera.scale); flyTo(stack?.bound(to, width.toDouble(), usable.toDouble()) ?: to, keep = false) }
    fun goTo(p: Store.Placing) {
        val f = p.spot.split('|'); val st = stack
        if (st == null) { if (f.size == 3) flyTo(Camera(Big.parse(f[0]) + Big.of(-width * .07 / f[2].toDouble()), Big.parse(f[1]) + Big.of(-height * .06 / f[2].toDouble()), f[2].toDouble())); return }
        val n = st.pages.indexOfFirst { it.id == f[0] }; if (n < 0) return
        if (st.side || f.size < 2) goTo(n) else { level(); flyTo(st.bound(Camera(camera.x, Big.of(st.tops[n] + max(0.0, f[1].toDouble() - 70)), camera.scale), width.toDouble(), usable.toDouble()), keep = false) }
    }

    /** Takes notes out again. A page that has been written on since stays, with that writing. */
    fun takeBack(p: Store.Placing) {
        finishText(); unpick(); val out = scene.items.filter { it.id in p.items }; val st = stack
        val drop = p.pages.filter { id -> scene.items.none { it.page == id && it.id !in p.items } }
        if (st != null && drop.isNotEmpty() && drop.size < st.pages.size) setPages(st.pages.filter { it.id !in drop }, out)
        else if (out.isNotEmpty()) { val e = Edit(out, emptyList()); swap(e.removed, e.added, null); remember(e) }
    }

    /** Gives text boxes new words, each where it is. */
    fun retype(new: Map<String, String>, renamed: (String, String) -> Unit = { _, _ -> }): Boolean {
        finishText(); unpick(); val old = scene.items.filter { it.typed && !it.held && it.id in new && it.text != new[it.id] }; if (old.isEmpty()) return false
        val e = Edit(old, old.map { i -> val t = new.getValue(i.id); val p = i.pts; i.with(text = t, pts = Points(p.x, floatArrayOf(0f, Type.tall(t, i.width, p.x[1], p.y[2]), p.y[2]), p.t, p.pressure, p.tilt, p.orient)).also(Ink::shape) }); swap(e.removed, e.added, null); remember(e); e.removed.zip(e.added).forEach { (a, b) -> renamed(a.id, b.id) }; return true
    }
    /** Puts text in the place of [old] things, in one step. */
    fun replace(old: List<Item>, text: String): Boolean {
        finishText(); unpick(); val ids = old.map { it.id }.toSet(); val out = scene.items.filter { it.id in ids && !it.held }; if (out.isEmpty()) return false
        out.singleOrNull()?.takeIf { it.typed }?.let { return retype(mapOf(it.id to text)) }
        val s = if (paged) fitScale else camera.scale; val l = out.minOf { scene.ox(it) + it.left * scene.k(it) }; val t = out.minOf { scene.oy(it) + it.top * scene.k(it) }; val r = out.maxOf { scene.ox(it) + it.right * scene.k(it) }
        val like = out.firstOrNull { it.typed }; val size = if (like != null) (like.width * s / like.scale).toFloat() else if (paged) (textSize * s).toFloat() else textSize * .75f * dp; val line = size * 1.35f; val x = worldX(l.toFloat()); val y = worldY(t.toFloat())
        val (id, atX, atY) = home(typed(text, x, y, s, size, 10f, line, null), x, y); val left = if (stack == null) 0.0 else (x - Big.ZERO - atX).coerceIn(0.0, PAGE_W - 320); var wide = max((r - l) / camera.scale * s, 380.0 * if (paged) s else dp.toDouble()); if (stack != null) wide = min(wide, (PAGE_W - 30 - left) * s)
        val i = typed(text, if (stack == null) x else Big.of(left), if (stack == null) y else Big.of(max(0.0, y - Big.ZERO - atY)), s, size, wide.toFloat(), line, id, Type.tall(text, size, wide.toFloat(), line)).let { if (like != null) it.with(color = like.color) else it }.also(Ink::shape)
        val e = Edit(out, listOf(i)); swap(e.removed, e.added, null); remember(e); return true
    }

    private var handledAt = 0L
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { handledAt = android.os.SystemClock.uptimeMillis(); return super.dispatchTouchEvent(e) }
    /** Nobody is in the middle of anything, so something may be added at the end. */
    val calm get() = loaded && width > 0 && !busy && !typing && picked.isEmpty() && pad == null && memos.open == null && tables.on == null && android.os.SystemClock.uptimeMillis() - handledAt > 3000

    private var glows: List<Store.Hit> = emptyList()
    private var found: List<Store.Hit>? = null
    private var glowAt = 0L
    /** While searching inside the note the marks stay, and this one is the current. */
    private var glowOn = -1
    fun unmark() { glows = emptyList(); glowOn = -1; dry.invalidate() }

    /** Goes to the first place where something was found and marks all of them for a while. */
    fun show(hits: List<Store.Hit>, on: Int = -1, go: Boolean = true, under: Int = 0) {
        if (!loaded) { found = hits; return }
        glows = hits; glowOn = on; dry.invalidate(); val aim = hits.getOrNull(on) ?: hits.firstOrNull { glow(it) != null } ?: return; if (!go) return; val r = glow(aim) ?: return; glowAt = SystemClock.uptimeMillis(); val st = stack
        val to = if (st == null) scene.items.filter { it.id == aim.item || it.id in aim.ink }.ifEmpty { return }.let { scene.fit(it, width.toDouble(), (height - under).toDouble()) }
            else if (st.side) Camera(Big.of(st.stop(st.at(wx + r.centerX() / camera.scale, wy + r.centerY() / camera.scale), width.toDouble(), camera.scale)), camera.y, camera.scale)
            else camera.pan(0.0, ((height - under) * .38 - r.centerY()))
        flyTo(st?.bound(to, width.toDouble(), usable.toDouble()) ?: to, keep = st == null); dry.invalidate()
    }

    /** A found place on screen now. */
    private fun glow(h: Store.Hit): RectF? {
        val r = h.at
        if (h.page != null) { val st = stack ?: return null; val n = st.pages.indexOfFirst { it.id == h.page }; if (n < 0) return null
            val s = camera.scale; val x = (st.lefts[n] - wx) * s; val y = (st.tops[n] - wy) * s; val p = st.pages[n]
            return RectF((x + r.left * PAGE_W * s).toFloat(), (y + r.top * p.h * s).toFloat(), (x + r.right * PAGE_W * s).toFloat(), (y + r.bottom * p.h * s).toFloat()) }
        if (h.ink.isNotEmpty()) { val o = RectF(1e9f, 1e9f, -1e9f, -1e9f)
            for (i in scene.items) if (i.id in h.ink) { val k = scene.k(i); val x = scene.ox(i); val y = scene.oy(i); o.left = min(o.left, (x + i.left * k).toFloat()); o.top = min(o.top, (y + i.top * k).toFloat()); o.right = max(o.right, (x + i.right * k).toFloat()); o.bottom = max(o.bottom, (y + i.bottom * k).toFloat()) }
            return if (o.right < o.left) null else o }
        val i = scene.items.find { it.id == h.item } ?: return null; val k = scene.k(i); val ox = scene.ox(i); val oy = scene.oy(i)
        // In typed text only the words themselves are marked.
        if (i.typed) (i.mesh as? android.text.StaticLayout)?.let { l -> val t = i.text ?: ""
            h.words.firstOrNull { t.contains(it, true) }?.let { w -> val a = t.indexOf(w, ignoreCase = true); val p = android.graphics.Path(); l.getSelectionPath(a, a + w.length, p); val o = RectF(); p.computeBounds(o, true)
                // A tall formula beside the words does not make their mark taller.
                val line = l.getLineForOffset(a); if (l.getLineForOffset(a + w.length - 1) == line) { val foot = l.getLineBaseline(line).toFloat(); o.top = foot - i.width; o.bottom = foot + i.width * .28f }
                if (!o.isEmpty) return RectF((ox + o.left * k).toFloat(), (oy + o.top * k).toFloat(), (ox + o.right * k).toFloat(), (oy + o.bottom * k).toFloat()) } }
        if (!i.pictured) return RectF((ox + i.left * k).toFloat(), (oy + i.top * k).toFloat(), (ox + i.right * k).toFloat(), (oy + i.bottom * k).toFloat())
        val c = Photo.of(i).crop; val p = i.pts; val o = RectF(1e9f, 1e9f, -1e9f, -1e9f)
        for (u in floatArrayOf(r.left, r.right)) for (v in floatArrayOf(r.top, r.bottom)) {
            val a = (u - c.left) / c.width(); val b = (v - c.top) / c.height()
            val x = (ox + (p.x[0] + (p.x[1] - p.x[0]) * a + (p.x[3] - p.x[0]) * b) * k).toFloat(); val y = (oy + (p.y[0] + (p.y[1] - p.y[0]) * a + (p.y[3] - p.y[0]) * b) * k).toFloat()
            o.left = min(o.left, x); o.top = min(o.top, y); o.right = max(o.right, x); o.bottom = max(o.bottom, y)
        }
        return o
    }

    fun crop(r: RectF) { val i = picked.singleOrNull { it.pictured } ?: return; change(listOf(i), listOf(Photos.trim(i, r).also(Ink::shape))) }

    private fun gripAt(x: Float, y: Float): Int {
        val b = bounds(); val r = 20 * dp
        if (hypot(x - b.centerX(), y - (b.top - 28 * dp)) < r) return TURN
        for (n in 0..3) if (hypot(x - (if (n % 2 == 0) b.left else b.right), y - (if (n < 2) b.top else b.bottom)) < r) return SIZE + n
        b.inset(-8 * dp, -8 * dp)
        return if (b.contains(x, y)) DRAG else NONE
    }

    private fun choose(ev: MotionEvent) {
        val x = ev.x; val y = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopMotion(); fingers = 0
                grip = if (picked.isEmpty()) NONE else gripAt(x, y)
                gx = x; gy = y; turned = 0f; sized = 1f; penUpAt = ev.eventTime
                if (grip == NONE) { unpick(); onPick(null); grip = LOOP; loopX.add(x); loopY.add(y); removeCallbacks(rested); postDelayed(rested, 450) } else onPick(null)
            }
            MotionEvent.ACTION_MOVE -> {
                if (grip == LOOP) { for (h in 0 until ev.historySize) { loopX.add(ev.getHistoricalX(h)); loopY.add(ev.getHistoricalY(h)) }; loopX.add(x); loopY.add(y) }
                else if (grip == DRAG) live.setTranslate(x - gx, y - gy)
                else if (grip == TURN) {
                    val b = bounds(); val cx = b.centerX(); val cy = b.centerY()
                    var a = Math.toDegrees((kotlin.math.atan2(y - cy, x - cx) - kotlin.math.atan2(gy - cy, gx - cx)).toDouble()).toFloat()
                    val near = Math.round(a / 45) * 45f; if (abs(a - near) < 3.5f) a = near
                    turned = a; live.setRotate(a, cx, cy)
                } else if (grip >= SIZE) {
                    val b = bounds(); val n = grip - SIZE
                    val fx = if (n % 2 == 0) b.right else b.left; val fy = if (n < 2) b.bottom else b.top
                    sized = (hypot(x - fx, y - fy) / max(hypot(gx - fx, gy - fy), 1f)).coerceIn(.05f, 30f); live.setScale(sized, sized, fx, fy)
                }
                dry.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(rested); grip = NONE; choosing = false; loopX.clear(); loopY.clear(); live.reset(); dry.invalidate(); tell() }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(rested)
                val g = grip; grip = NONE; choosing = false; penUpAt = ev.eventTime
                if (g == LOOP) {
                    val far = loopX.indices.maxOf { hypot(loopX[it] - gx, loopY[it] - gy) }
                    val xs = if (lassoBox) floatArrayOf(gx, x, x, gx) else loopX.toFloatArray(); val ys = if (lassoBox) floatArrayOf(gy, gy, y, y) else loopY.toFloatArray()
                    loopX.clear(); loopY.clear(); dry.invalidate()
                    if (far < 6 * dp) { tapPick(x, y); return }
                    val loop = Lasso.Loop(xs, ys)
                    pick(scene.items.filter { !it.fixed && Lasso.catches(loop, it, scene.k(it), scene.ox(it), scene.oy(it), lassoPartly) })
                    if (picked.isNotEmpty()) Unit
                    // A loop around part of a PDF or picture can be taken as a picture itself.
                    else if (loop.r - loop.l > 24 * dp && loop.b - loop.t > 16 * dp) { area = RectF(loop.l.coerceAtLeast(0f), loop.t.coerceAtLeast(0f), loop.r.coerceAtMost(width.toFloat()), loop.b.coerceAtMost(height.toFloat())); if (somethingIn(area!!)) onArea(area!!) else area = null }
                    if (picked.isNotEmpty()) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    return
                }
                val b = bounds()
                if (g == DRAG) { if (hypot(x - gx, y - gy) > 2) shift(b.centerX(), b.centerY(), b.centerX() + x - gx, b.centerY() + y - gy, 1.0, 0.0) else live.reset() }
                else if (g == TURN) shift(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 1.0, Math.toRadians(turned.toDouble()))
                else { val n = g - SIZE; val fx = if (n % 2 == 0) b.right else b.left; val fy = if (n < 2) b.bottom else b.top; shift(fx, fy, fx, fy, sized.toDouble(), 0.0) }
                dry.invalidate(); tell()
            }
        }
    }

    private fun tapPick(x: Float, y: Float) {
        val r = 11 * dp
        // Writing on a picture comes before the picture itself.
        val hit = scene.items.lastOrNull { i ->
            if (i.pictured || i.fixed) return@lastOrNull false
            val k = scene.k(i); val lx = ((x - scene.ox(i)) / k).toFloat(); val ly = ((y - scene.oy(i)) / k).toFloat()
            k > .02 && if (i.block) lx in i.left..i.right && ly in i.top..i.bottom else Eraser.hits(i.pts, lx, ly, lx, ly, (r / k).toFloat() + i.width / 2)
        }
            ?: pictureAt(x, y)
        // On empty paper a tap only lets go of what was selected. Everything else is behind a long press.
        if (hit != null) pick(listOf(hit)) else { unpick(); onPick(null) }
    }

    private fun pictureAt(x: Float, y: Float, locked: Boolean = false) = scene.items.lastOrNull { i -> i.pictured && !i.held && i.kind.pinned == locked && scene.k(i).let { k -> k > .005 && Lasso.Loop(FloatArray(4) { (scene.ox(i) + i.pts.x[it] * k).toFloat() }, FloatArray(4) { (scene.oy(i) + i.pts.y[it] * k).toFloat() }).holds(x, y) } }

    // ---- locking

    /** Locked things ignore every touch but a long press, which offers to unlock them: a finger on a picture with any tool, or the lasso on anything. */
    private fun pinnedAt(x: Float, y: Float) = scene.items.lastOrNull { i -> !i.pictured && !i.held && i.kind.pinned && scene.k(i).let { k ->
        val a = ((x - scene.ox(i)) / k).toFloat(); val b = ((y - scene.oy(i)) / k).toFloat()
        k > .02 && if (i.block) a in i.left..i.right && b in i.top..i.bottom else Eraser.hits(i.pts, a, b, a, b, (14 * dp / k).toFloat() + i.width / 2) } } ?: pictureAt(x, y, locked = true)
    var onPinned: (RectF, Item) -> Unit = { _, _ -> }
    private fun offerUnlock(i: Item) {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); unpick()
        val k = scene.k(i); val x = scene.ox(i); val y = scene.oy(i)
        onHold(); area = RectF((x + i.left * k).toFloat(), (y + i.top * k).toFloat(), (x + i.right * k).toFloat(), (y + i.bottom * k).toFloat()); dry.invalidate(); onPinned(area!!, i)
    }
    private val rested = Runnable { if (grip == LOOP && loopX.indices.all { hypot(loopX[it] - gx, loopY[it] - gy) < 8 * dp }) { grip = NONE; choosing = false; eaten = true; loopX.clear(); loopY.clear(); press(gx, gy) } }
    private fun pinned(i: Item, on: Boolean) = i.with(kind = if (on) i.kind or PINNED else i.kind and PINNED.inv()).also { it.mesh = i.mesh; it.detail = i.detail }
    fun lockPicked() { keepStyle(); val old = picked.toList(); change(old, old.map { pinned(it, true) }); unpick() }
    fun unlock(i: Item) { unpick(); change(listOf(i), listOf(pinned(i, false))) }
    private val lockedHere get() = stack.let { st -> val on = st?.pages?.get(current)?.id; scene.items.filter { !it.held && it.kind.pinned && it.page == on } }
    val anyLocked get() = lockedHere.isNotEmpty()
    fun unlockAll() { val old = lockedHere; if (old.isEmpty()) return; change(old, old.map { pinned(it, false) }); unpick() }

    /** A finger rested on a picture while some other tool was in hand. */
    var onHold: () -> Unit = {}
    private val held = Runnable { if (fingers == 1 && !moved && memos.open == null) { fingers = 0; press(downX, downY) } }

    /**
     * A long press, by finger or pen, does the same with every tool: what is under it gets selected, words as words and anything else as a thing.
     * Only empty paper offers what can be put there.
     */
    private fun press(x: Float, y: Float) {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); finishText(); unpick()
        fun rect(l: Collection<Item>) = l.map { i -> val k = scene.k(i); val ox = scene.ox(i); val oy = scene.oy(i); RectF((ox + i.left * k).toFloat(), (oy + i.top * k).toFloat(), (ox + i.right * k).toFloat(), (oy + i.bottom * k).toFloat()) }
        // Resting on something without words points at it, too.
        fun hint(l: Collection<Item>) = onPoint(listOf(RectF().apply { set(rect(l).first()); rect(l).forEach { union(it) } }), false)
        fun blank() { val r = 34 * dp; onPoint(listOf(RectF(x - r, y - r, x + r, y + r)), true); if (!reading) onBlank(x, y) }
        val st = stack; val page = st?.let { it.pages[it.at(wx + x / camera.scale, wy + y / camera.scale)] }
        fun print() { if (page?.pdf == null || Styles.own(page.pdf)) { blank(); return }; val n = st.pages.indexOf(page); words.start(page, android.graphics.PointF(((wx + x / camera.scale - st.lefts[n]) / PAGE_W).toFloat(), ((wy + y / camera.scale - st.tops[n]) / page.h).toFloat())) { blank() } }
        fun inside(i: Item) = scene.k(i).let { k -> k > .02 && (x - scene.ox(i)) / k in i.left.toDouble()..i.right.toDouble() && (y - scene.oy(i)) / k in i.top.toDouble()..i.bottom.toDouble() }
        val typed = scene.items.lastOrNull { it.typed && it !== hidden && inside(it) }
        theirs(x, y)?.let { i -> val k = scene.k(i); val ox = scene.ox(i); val oy = scene.oy(i); onWho(RectF((ox + i.left * k).toFloat(), (oy + i.top * k).toFloat(), (ox + i.right * k).toFloat(), (oy + i.bottom * k).toFloat()), i); hint(listOf(i)); return }
        if (reading) { if (typed != null) words.start(typed, x, y) else print(); return }
        pinnedAt(x, y)?.let { offerUnlock(it); return }
        (stickyAt(x, y) ?: tapeAt(x, y))?.let { onHold(); pick(listOf(it)); return }
        val ink = scene.items.filter { it.inked && !it.fixed && scene.k(it) in .02..400.0 && scene.visible(it, width.toFloat(), height.toFloat()) }
        val hit = ink.lastOrNull { i -> val k = scene.k(i); val a = ((x - scene.ox(i)) / k).toFloat(); val b = ((y - scene.oy(i)) / k).toFloat(); !i.kind.high && Eraser.hits(i.pts, a, b, a, b, (9 * dp / k).toFloat() + i.width / 2) }
        if (hit != null) { val near = ink.filter { !it.kind.high && it.page == hit.page }; val marks = near.map { i -> val k = scene.k(i); val w = i.width; Rows.Mark((scene.ox(i) + (i.left + w) * k).toFloat(), (scene.oy(i) + (i.top + w) * k).toFloat(), (scene.ox(i) + (i.right - w) * k).toFloat(), (scene.oy(i) + (i.bottom - w) * k).toFloat()) }
            onHold(); pick(Near.word(near.indexOf(hit), marks).map { near[it] }); hint(picked); return }
        if (typed != null) { words.start(typed, x, y); return }
        (tableAt(x, y) ?: pictureAt(x, y))?.let { onHold(); pick(listOf(it)); if (it.table) hint(listOf(it)) else { val r = 34 * dp; onPoint(listOf(RectF(x - r, y - r, x + r, y + r)), true) }; return }
        print()
    }
    /** Somebody else's mark under this point. */
    private fun theirs(x: Float, y: Float) = scene.items.lastOrNull { i -> i.held && !i.veiled && scene.k(i).let { k -> val a = ((x - scene.ox(i)) / k).toFloat(); val b = ((y - scene.oy(i)) / k).toFloat(); k in .02..400.0 && if (i.inked || i.taped) Eraser.hits(i.pts, a, b, a, b, (10 * dp / k).toFloat() + i.width / 2) else a in i.left..i.right && b in i.top..i.bottom } }
    var onWho: (RectF, Item) -> Unit = { _, _ -> }
    /** Lines over the words that are selected, in the colour of the highlighter. */
    fun markWords(kind: Int, color: Int) { val l = words.lines(); val page = words.typed?.page ?: stack?.pages?.find { p -> val n = stack!!.pages.indexOf(p); l.isNotEmpty() && n == stack!!.at(wx + l[0].centerX() / camera.scale, wy + l[0].centerY() / camera.scale) }?.id; val x0 = leftOf(page); val y0 = topOf(page); words.close(); if (l.isEmpty()) return
        trade(emptyList(), l.map { r -> val s = outline(Shapes.line(r.left, r.centerY(), r.right, r.centerY(), dp), .5f); Item(UUID.randomUUID().toString(), camera.x.plus(Big.of(-x0)), camera.y.plus(Big.of(-y0)), camera.scale, nextZ++, kind or EXACT, color, r.height(), s, page, null, System.currentTimeMillis()).also(Ink::shape) }, false) }
    /** Nothing handwritten here could be turned into text. */
    val anyInk get() = stack.let { st -> val on = st?.pages?.get(current)?.id; scene.items.any { it.page == on && it.inked && !it.kind.high } }

    fun worldX(x: Float) = camera.x + Big.of(x / camera.scale)
    fun worldY(y: Float) = camera.y + Big.of(y / camera.scale)
    private fun cornerOf(page: String?): Pair<Double, Double> = stack?.let { st -> st.pages.indexOfFirst { it.id == page }.takeIf { it >= 0 }?.let { st.lefts[it] to st.tops[it] } } ?: (0.0 to 0.0)
    /** The page something belongs to once its corner is at ([x], [y]), and where that page starts. */
    private fun home(i: Item, x: Big, y: Big): Triple<String?, Double, Double> {
        val st = stack ?: return Triple(null, 0.0, 0.0)
        val n = st.at((x - Big.ZERO) + (i.left + i.right) / 2 / i.scale, (y - Big.ZERO) + (i.top + i.bottom) / 2 / i.scale)
        return Triple(st.pages[n].id, st.lefts[n], st.tops[n])
    }

    /** Carries out a move, resize or turn that was shown live, as one step for Undo. */
    private fun shift(px: Float, py: Float, nx: Float, ny: Float, f: Double, angle: Double) {
        keepStyle()
        val m = Lasso.Move(worldX(px), worldY(py), worldX(nx), worldY(ny), f, angle)
        val old = picked.toList()
        change(old, old.map { val (a, b) = cornerOf(it.page); m.apply(it, a, b, page = ::home).also(Ink::shape) })
    }
    private fun change(old: List<Item>, new: List<Item>) {
        live.reset()
        val e = Edit(old, new); swap(e.removed, e.added, null); remember(e)
        picked = LinkedHashSet(new); dry.invalidate(); tell()
    }

    fun deletePicked() { keepStyle(); val e = Edit(picked.toList(), emptyList()); unpick(); swap(e.removed, e.added, null); remember(e) }
    fun raise(up: Boolean) {
        val z0 = scene.items.minOfOrNull { it.z } ?: 0.0; val old = picked.sortedBy { it.z }
        change(old, old.mapIndexed { n, i -> i.with(z = if (up) nextZ++ else z0 - old.size + n).also { it.mesh = i.mesh; it.detail = i.detail } })
    }

    /** Copied things, kept while the app is open, so they can go into another note. */
    private val board = context.getSystemService(android.content.ClipboardManager::class.java)
    /** Text or a picture copied anywhere after the last thing copied on a page. */
    private fun outside() = runCatching { board.primaryClipDescription }.getOrNull()?.takeIf { d -> d.timestamp > clipAt && (0 until d.mimeTypeCount).any { d.getMimeType(it).startsWith("text/") || d.getMimeType(it).startsWith("image/") } }

    private fun pasteOutside(x: Float, y: Float) {
        val i = runCatching { board.primaryClip?.getItemAt(0) }.getOrNull() ?: return; val u = i.uri
        if (u != null && context.contentResolver.getType(u)?.startsWith("image/") == true) { val id = note
            kotlin.concurrent.thread { val p = runCatching { Photos.take(u) }.getOrNull(); post { if (note == id && p != null) addPictures(listOf(p)) } }; return }
        val t = Maths.tidy(i.coerceToText(context)?.toString() ?: return).trim(); if (t.isNotEmpty()) typeAt(t, x, y)
    }

    /** Puts finished text where the page was held, as wide as it needs, and selects it. */
    private fun typeAt(t: String, x: Float, y: Float) {
        finishText(); unpick(); val s = spot(x, y)
        val need = t.split('\n').maxOf { l -> val r = Maths.rich(l, s.size, textColor, s.wide); android.text.Layout.getDesiredWidth(r, Type.paint(s.size, textColor)) } + 4
        val w = min(s.wide, max(need, s.size * 3)); val high = Type.tall(t, s.size, w, s.line); val p = s.page; var top = s.y
        if (p != null && p.grow != GROWS) { val h = high / s.scale; val over = (top - Big.ZERO) + h - (p.h - 16)
            // Too long for the rest of the page: it starts higher, or gets pages of its own.
            if (h > p.h - 60) { addText(t, null, stack!!.pages.indexOf(p)); return }
            if (over > 0) top = Big.of(((top - Big.ZERO) - over).coerceAtLeast(20.0)) }
        change(emptyList(), listOf(typed(t, s.x, top, s.scale, s.size, w, s.line, p?.id, high).also(Ink::shape)))
    }

    private class Clip(val items: List<Item>, val x: Big, val y: Big, val scale: Double, val sheet: Boolean)
    val canPaste get() = clip != null || outside() != null
    fun copy() {
        keepStyle(); val b = bounds()
        clipAt = System.currentTimeMillis(); clip = Clip(picked.sortedBy { it.z }.map { val (a, b) = cornerOf(it.page); it.with(x = it.x + Big.of(a), y = it.y + Big.of(b), page = null) }, worldX(b.centerX()), worldY(b.centerY()), camera.scale, paged)
    }
    /** Pastes with the middle at a point on the screen. Between sheets the real size is kept, otherwise the size it had on screen. */
    fun paste(x: Float = width / 2f, y: Float = height / 2f) {
        if (outside() != null) { pasteOutside(x, y); return }
        val c = clip ?: return
        val f = if (c.sheet && paged) 1.0 else c.scale / camera.scale
        val m = Lasso.Move(c.x, c.y, worldX(x), worldY(y), f)
        change(emptyList(), c.items.map { m.apply(it, z = nextZ++, page = ::home).also(Ink::shape) })
    }
    /** The table in hand, kept for pasting. */
    fun copyTable(cut: Boolean) { val i = tables.on ?: return; tables.close(); picked = setOf(i); copy(); picked = emptySet(); if (cut) trade(listOf(i), emptyList(), false) else dry.invalidate() }
    fun duplicatePicked() { val b = bounds(); copy(); paste(b.centerX() + 24 * dp, b.centerY() + 24 * dp) }

    // ---------------------------------------------------------------- easy writing pad

    /** The part of the page being written on: its corner, and how wide it is in page units. */
    private class Pad(var x: Big, var y: Big, var wide: Double, var start: Big)
    private var pad: Pad? = null
    val padOpen get() = pad != null
    /** Where the pad's title row goes, or null once it is closed. */
    var onPad: (Float?) -> Unit = {}
    private var padding = false
    private var eaten = false
    private var boxing = 0
    private var padMotion: android.animation.ValueAnimator? = null
    private var lift = 0f
    private val padH get() = 153 * dp
    private val padTop get() = height - lift - padH
    private val padScale get() = width / pad!!.wide
    /** How much of the height shows the page. */
    private val usable get() = if (pad == null) height.toFloat() else padTop - 44 * dp

    /** The camera for which the pad's part of the screen shows the box. Ink written there needs no other conversion. */
    private fun padCamera(): Camera { val s = padScale; return Camera(pad!!.x, pad!!.y.plus(-padTop / s, s), s) }
    private fun padBox(): RectF {
        val p = pad!!; val s = camera.scale; val x = ((p.x - camera.x) * s).toFloat(); val y = ((p.y - camera.y) * s).toFloat()
        return RectF(x, y, x + (p.wide * s).toFloat(), y + (padH / padScale * s).toFloat())
    }
    private fun mapX(x: Float) = if (padding) (((pad!!.x - camera.x) + x / padScale) * camera.scale).toFloat() else x
    private fun mapY(y: Float) = if (padding) (((pad!!.y - camera.y) + (y - padTop) / padScale) * camera.scale).toFloat() else y

    fun openPad() {
        if (pad != null || width == 0 || reading) return
        finishText(); unpick(); lift = 0f
        val wide = width / 2.77 / camera.scale; val tall = padH / (width / wide)
        val st = stack
        pad = if (st == null) worldX(width * .08f).let { Pad(it, worldY(height * .12f), wide, it) } else {
            val y = wy; val n = if (st.side) st.lead(current) else st.at(0.0, y); val x = Big.of(max(st.lefts[n], wx))
            Pad(x, Big.of(st.tops[n] + onLine(st.pages[n], max(0.0, y - st.tops[n]), tall)), wide, x)
        }
        look(camera); onPad(padTop - 44 * dp); show()
    }
    fun closePad() { if (pad == null) return; removeCallbacks(advance); padMotion?.end(); pad = null; padding = false; onPad(null); look(camera) }

    /** The first place at or below [from] where the bottom of the box sits on a ruled line. */
    private fun onLine(p: Page, from: Double, tall: Double): Double {
        val (first, step) = (if (p.pdf == null) Papers.ruled(p) else null) ?: return from
        return first + max(0.0, ceil((from + tall - 3 - first) / step)) * step - tall + 3
    }

    fun liftPad(by: Float) { if (pad == null) return; lift = (lift + by).coerceIn(0f, max(0f, height - padH - 44 * dp - 120 * dp)); onPad(padTop - 44 * dp); look(camera) }

    fun stepPad(by: Int) {
        val p = pad ?: return; padMotion?.end()
        val x = p.x + Big.of(p.wide * .8 * by)
        val from = padPage()?.let { stack!!.lefts[it] } ?: 0.0
        if (paged && (x - Big.ZERO) - from + p.wide * .35 > PAGE_W) { linePad(); return }
        movePad(if (paged && x - Big.ZERO < from) Big.of(from) else x, p.y)
    }
    /** The page the box is on. */
    private fun padPage(): Int? { val p = pad ?: return null; return stack?.at((p.x - Big.ZERO) + p.wide * .15, (p.y - Big.ZERO) + padH / padScale / 2) }
    fun linePad() {
        val p = pad ?: return; padMotion?.end(); val tall = padH / padScale; padPage()?.let { n -> val a = stack!!.lefts[n]; if (p.start - Big.ZERO < a || p.start - Big.ZERO > a + PAGE_W) p.start = Big.of(a) }
        val st = stack ?: run { movePad(p.start, p.y + Big.of(tall * .9)); return }
        val y = p.y - Big.ZERO; val n = padPage()!!; val page = st.pages[n]
        val step = (if (page.pdf == null) Papers.ruled(page) else null)?.second?.toDouble()
        val to = if (step == null) y + tall * .9 else y + step * max(1.0, ceil(tall * .55 / step))
        if (to + tall <= st.tops[n] + page.h + 4) { movePad(p.start, Big.of(to)); return }
        // The next line is on the next page, which is added if need be.
        if (n == st.pages.size - 1) { if (page.grow == GROWS) { movePad(p.start, Big.of(to)); return }; addPage(n + 1) }
        stack!!.let { movePad(p.start + Big.of(it.lefts[n + 1] - it.lefts[n]), Big.of(it.tops[n + 1] + onLine(it.pages[n + 1], 0.0, tall))) }
    }
    private val advance = Runnable { if (inkId == null) stepPad(1) else later() }
    private fun later() { postDelayed(advance, 300) }

    private fun movePad(x: Big, y: Big) {
        val p = pad ?: return; val fx = p.x; val fy = p.y; if (abs(x - p.start) > PAGE_W) p.start = x
        padMotion = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 210; interpolator = Ui.EASE
            addUpdateListener { val t = (it.animatedValue as Float).toDouble(); if (t >= 1) { p.x = x; p.y = y } else { p.x = fx + Big.of((x - fx) * t); p.y = fy + Big.of((y - fy) * t) }; dry.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { p.x = x; p.y = y; if (pad === p) show() } })
            start()
        }
    }

    /** Scrolls the page so that the box can be seen. */
    private fun show() {
        val b = padBox(); val m = 10 * dp
        val dy = if (b.bottom > usable - m) usable - m - b.height() - usable * .25f - b.top else if (b.top < 0) m - b.top else 0f
        val dx = if (b.right > width + 2 && b.width() < width) width - b.right - m else if (b.left < -2 && b.width() < width) m - b.left else 0f
        if (dx == 0f && dy == 0f) return
        val from = camera; animate { t -> val u = (t / .22).coerceAtMost(1.0); val e = 1 - (1 - u) * (1 - u); look(from.pan(dx * e, dy * e)); u < 1 }
    }

    private fun dragBox(ev: MotionEvent) {
        val p = pad ?: return; penUpAt = ev.eventTime
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y }
            MotionEvent.ACTION_MOVE -> {
                val dx = (ev.x - downX) / camera.scale; val dy = (ev.y - downY) / camera.scale; downX = ev.x; downY = ev.y
                if (boxing == SIZE) p.wide = (p.wide + dx).coerceIn(width / 8.0 / camera.scale, width * .8 / camera.scale)
                else { p.x = p.x + Big.of(dx); p.y = p.y + Big.of(dy) }
                dry.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                stack?.let { st ->
                    val n = padPage()!!; p.x = Big.of((p.x - Big.ZERO).coerceIn(st.lefts[n], st.lefts[n] + max(0.0, PAGE_W - p.wide * .3))); val tall = padH / padScale
                    val y = p.y - Big.ZERO; p.y = Big.of(y.coerceIn(st.tops[n], max(st.tops[n], st.tops[n] + st.pages[n].h - tall)))
                }
                p.start = p.x; boxing = NONE; dry.invalidate(); show()
            }
        }
    }

    // ---------------------------------------------------------------- changing the style of what is written

    var styleColor = Color.BLACK
    var styleSize = 6
    private var styling = false

    private fun restyle(i: Item, color: Int?, size: Int?): Item {
        if (i.pictured || i.sticky || i.table) return i
        if (i.taped) return if (color == null) i else i.with(color = color, text = "")
        val c = if (color == null) i.color else (color and 0xFFFFFF) or (i.color and (255 shl 24))
        if (i.typed) return i.with(color = c).also(Ink::shape)
        val w = if (size == null) i.width else (Pen.dp(i.kind.tip, size) * dp * i.scale / (if (paged) inkScale else camera.scale)).toFloat()
        return if (c == i.color && abs(w - i.width) < 1e-4f * w) i else i.with(color = c, width = w).also(Ink::shape)
    }

    /** The pen touches writing: it takes on the chosen colour and thickness. */
    private fun touchUp(x: Float, y: Float) {
        for (i in scene.items.toTypedArray()) {
            if (i.id in newIds || i.pictured || i.over || i.table || i.fixed) continue
            val k = scene.k(i); if (k < .02 || k > 400 || !scene.visible(i, width.toFloat(), height.toFloat(), 20 * dp)) continue
            val ox = scene.ox(i); val oy = scene.oy(i); val r = (5 * dp / k).toFloat() + i.width / 2
            val ax = ((eraseX - ox) / k).toFloat(); val ay = ((eraseY - oy) / k).toFloat(); val bx = ((x - ox) / k).toFloat(); val by = ((y - oy) / k).toFloat()
            if (max(ax, bx) < i.left - r || min(ax, bx) > i.right + r || max(ay, by) < i.top - r || min(ay, by) > i.bottom + r) continue
            if (!i.typed && !Eraser.hits(i.pts, ax, ay, bx, by, r)) continue
            val new = restyle(i, styleColor, styleSize)
            if (new === i) continue
            scene.remove(i); goneIds[i.id] = i; newIds[new.id] = new; scene.add(new)
        }
        eraseX = x; eraseY = y; dry.invalidate()
    }

    private var plain: List<Item>? = null
    /** Shows the selection in another colour or thickness. Kept, as one step, when the panel closes. */
    fun stylePicked(color: Int?, size: Int?) {
        if (picked.isEmpty()) return
        val from = plain ?: picked.toList().also { plain = it }
        val new = from.map { restyle(it, color, size).let { n -> if (n === it) it.with().also(Ink::shape) else n } }
        picked.forEach(scene::remove); new.forEach(scene::add); picked = LinkedHashSet(new); dry.invalidate()
    }
    fun keepStyle() {
        val old = plain ?: return; plain = null
        val new = picked.toList(); if (new.isEmpty()) return
        store.apply(note, old, new); remember(Edit(old, new)); tell()
    }

    // ---------------------------------------------------------------- typing

    var textColor = Color.BLACK
    var textSize = 24
    private var box: TypeBox? = null
    /** The text being changed; its old version stays hidden until typing ends. */
    private var hidden: Item? = null
    val typing get() = box != null
    var onTyping: (View?) -> Unit = {}

    fun edit(i: Item) { if (i.held) return; finishText(); hidden = i; textColor = i.color; begin(i) }
    /** Types into the text under this point, or starts a new one there. */
    fun write(x: Float, y: Float) {
        finishText(); tableAt(x, y)?.let { tables.tap(it, x, y); return }
        val hit = scene.items.lastOrNull { i -> i.typed && !i.fixed && scene.k(i).let { k -> (x - scene.ox(i)) / k in i.left.toDouble()..i.right.toDouble() && (y - scene.oy(i)) / k in i.top.toDouble()..i.bottom.toDouble() } }
        if (hit != null) { hidden = hit; textColor = hit.color; begin(hit); return }
        val s = spot(x, y); begin(typed("", s.x, s.y, s.scale, s.size, s.wide, s.line, s.page?.id))
    }

    /** Where text begins when it is put at a point on the screen, its letters' size, and how wide it may get. */
    private class Spot(val x: Big, val y: Big, val scale: Double, val size: Float, val wide: Float, val line: Float, val page: Page?)
    private fun spot(x: Float, y: Float): Spot {
        val st = stack
        if (st == null) {
            val size = textSize * .75f * dp; val line = size * 1.35f
            return Spot(worldX(x), worldY(y - line * .6f), camera.scale, size, min(380 * dp, max(width - x - 16 * dp, 160 * dp)), line, null)
        }
        val at = wy + y / camera.scale; val n = st.at(wx + x / camera.scale, at); val p = st.pages[n]; val s = fitScale
        val left = max(Papers.margin(p.paper), (wx - st.lefts[n] + x / camera.scale).toFloat()).coerceAtMost(PAGE_W.toFloat() - 260)
        val into = (at - st.tops[n]).toFloat().coerceIn(20f, p.h.toFloat() - 40)
        // On ruled paper the writing sits on the lines.
        val ruled = if (p.pdf == null) Papers.ruled(p) else null
        val line = if (ruled != null) ceil(textSize * 1.22f / ruled.second) * ruled.second else textSize * 1.35f
        val top = if (ruled != null) { val (first, step) = ruled; val rule = first + max(0f, ceil((into - first) / step)) * step; rule - 5 - Type.rise((textSize * s).toFloat()) / s.toFloat() } else into - line * .6f
        return Spot(Big.of(left.toDouble()), Big.of(top.toDouble()), s, (textSize * s).toFloat(), ((PAGE_W - 40 - left) * s).toFloat(), (line * s).toFloat(), p)
    }

    fun typed(text: String, x: Big, y: Big, scale: Double, size: Float, w: Float, line: Float, page: String?, high: Float = line, z: Double = nextZ++) =
        Item(UUID.randomUUID().toString(), x, y, scale, z, TEXT, textColor, size, Points(floatArrayOf(0f, w, 0f), floatArrayOf(0f, high, line), IntArray(3), FloatArray(3), FloatArray(3), FloatArray(3)), page, text, System.currentTimeMillis())

    private fun begin(i: Item) {
        val b = TypeBox(context, i) { reveal() }
        box = b; scene.place(i)
        addView(b, LayoutParams(i.pts.x[1].toInt(), LayoutParams.WRAP_CONTENT)); placeBox()
        b.requestFocus(); b.setSelection(b.text.length)
        onTyping(b); dry.invalidate(); postDelayed({ reveal() }, 420)
    }

    /** New colour or size for the text being typed. */
    fun styleText() {
        if (sink != null) return
        val b = box ?: return; val i = b.item; val at = b.selectionEnd; val text = b.text.toString()
        val grow = if (paged) (textSize * fitScale).toFloat() / i.width else textSize * .75f * dp / i.width
        val fits = paged && abs(i.scale / fitScale - 1) < 1e-6 || !paged
        val f = if (fits && hidden == null) grow else 1f
        val ruled = stack?.pages?.find { it.id == i.page }?.takeIf { it.pdf == null }?.let { Papers.ruled(it) }
        val line = if (f == 1f) i.pts.y[2] else if (ruled != null) (ceil(textSize * 1.22f / ruled.second) * ruled.second * i.scale).toFloat() else i.pts.y[2] * f
        // The first line keeps its place while the letters grow.
        val y = i.y + Big.of(((Type.rise(i.width) - Type.rise(i.width * f)) / i.scale))
        removeView(b); begin(typed(text, i.x, y, i.scale, i.width * f, i.pts.x[1], line, i.page, z = i.z)); box!!.setSelection(at.coerceIn(0, text.length))
    }

    fun finishText() {
        val b = box ?: return; val old = hidden
        box = null; hidden = null
        val text = b.text.toString().trimEnd(); val i = b.item
        removeView(b); onTyping(null); dry.invalidate()
        sink?.let { f -> sink = null; f(text); return }
        if (old != null && text == old.text && i.color == old.color) return
        val new = if (text.isEmpty()) emptyList() else {
            listOf(typed(text, i.x, i.y, i.scale, i.width, i.pts.x[1], i.pts.y[2], i.page, Type.tall(text, i.width, i.pts.x[1], i.pts.y[2]), i.z).with(color = i.color).also(Ink::shape))
        }
        val e = Edit(listOfNotNull(old), new)
        if (e.removed.isEmpty() && e.added.isEmpty()) return
        swap(e.removed, e.added, null); remember(e)
    }

    private fun placeBox() {
        val b = box ?: return
        scene.place(b.item); b.scaleX = scene.k(b.item).toFloat(); b.scaleY = b.scaleX; b.translationX = scene.ox(b.item).toFloat(); b.translationY = scene.oy(b.item).toFloat()
    }

    /** Room taken by the keyboard, in pixels from the bottom of this view. */
    var covered = 0
        set(v) { field = v; if (v > 0) reveal() }
    /** Moves the page up when the line being typed is behind the keyboard. */
    private fun reveal() {
        val b = box ?: return; val l = b.layout ?: return
        val end = b.y + l.getLineBottom(l.getLineForOffset(b.selectionEnd.coerceAtLeast(0))) * b.scaleY
        val over = end - (height - covered - 24 * dp)
        if (over > 0) { val from = camera; animate { t -> val u = (t / .2).coerceAtMost(1.0); look(from.pan(0.0, -over * (1 - (1 - u) * (1 - u)))); u < 1 } }
    }

    // ---------------------------------------------------------------- fingers

    private var fingers = 0
    private var midX = 0f
    private var midY = 0f
    private var span = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var zoomed = false
    private var before = Camera.HOME
    private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private fun finger(ev: MotionEvent) {
        val a = ev.actionMasked
        if (a == MotionEvent.ACTION_DOWN) {
            stopMotion()
            fingers = 0
            // A touch right after the pen lifts is the side of the hand.
            if (guide != null || strip != null || lasing || styling || inkId != null || erasing || ev.eventTime - penUpAt < 200) return
            touchedAt = ev.eventTime; level(); before = camera; moved = false; zoomed = false; startPage = current; way = 0
            downX = ev.x; downY = ev.y
            speed?.recycle(); speed = VelocityTracker.obtain()
            measure(ev, -1)
            fingers = 1
            removeCallbacks(held)
            if (reading || tool == Tool.LASSO || tool == Tool.TEXT || ev.eventTime - penUpAt > 1200) postDelayed(held, 450)
        }
        if (fingers == 0) return
        speed?.addMovement(ev)
        if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_MOVE) removeCallbacks(held)
        when (a) {
            MotionEvent.ACTION_POINTER_DOWN -> { measure(ev, -1); fingers = ev.pointerCount; moved = true }
            MotionEvent.ACTION_POINTER_UP -> { measure(ev, ev.actionIndex); fingers = ev.pointerCount - 1 }
            MotionEvent.ACTION_MOVE -> {
                // Locked: two fingers move the page, three can still zoom, one does nothing.
                if (locked && ev.pointerCount < 2) return
                if (!moved && hypot(ev.x - downX, ev.y - downY) < slop) return
                if (!moved) { moved = true
                    // Sideways a finger either turns pages or scrolls the page it is on.
                    if (side && camera.scale <= fitScale * 1.03) way = if (abs(ev.x - downX) >= abs(ev.y - downY)) 1 else 2
                    measure(ev, -1); return }
                val ox = midX; val oy = midY; val os = span
                measure(ev, -1); if (ev.pointerCount > 1) way = 0
                val mx = if (way == 2) 0f else midX - ox; val my = if (way == 1) 0f else midY - oy
                var c = if (side) camera.pan(dragged(mx), my.toDouble()) else camera.pan(mx.toDouble(), dragged(my))
                if (ev.pointerCount > (if (locked) 2 else 1) && os > 20 * dp && span > 20 * dp) {
                    var f = (span / os).toDouble()
                    if (paged) {
                        // Past the limits the page resists, then springs back when you let go.
                        val z = c.scale / fitScale
                        if (z < MIN_ZOOM && f < 1 || z > MAX_ZOOM && f > 1) f = f.pow(0.35)
                        f = (z * f).coerceIn(MIN_ZOOM * 0.6, MAX_ZOOM * 1.6) / z
                    }
                    c = c.zoom(midX.toDouble(), midY.toDouble(), f)
                    zoomed = true
                }
                val before = pull
                stack?.let { if (!zoomed && !it.open && way != 2) pull += max(0.0, (it.bound(c, width.toDouble(), usable.toDouble()).let { b -> if (it.side) c.x - b.x else c.y - b.y } * c.scale) * (if (pull > full) GIVE * .35f else GIVE)).toFloat() }
                if (before < full && pull >= full) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                look(c)
            }
            MotionEvent.ACTION_UP -> {
                fingers = 0
                if (pull > 0) { speed?.computeCurrentVelocity(1000); release(-((if (side) speed?.xVelocity else speed?.yVelocity) ?: 0f)); return }
                if (zoomed && paged) { settle(); return }
                if (!moved) { if (!locked) tap(ev.x, ev.y) } else if (!zoomed) {
                    speed?.computeCurrentVelocity(1000)
                    if (way == 2) { if (stack!!.uneven) fling(0f, speed?.yVelocity ?: 0f) } else if (!snap(speed?.xVelocity ?: 0f)) fling(speed?.xVelocity ?: 0f, speed?.yVelocity ?: 0f)
                }
            }
            // The tablet decided this was a palm: put the page back where it was.
            MotionEvent.ACTION_CANCEL -> { fingers = 0; pull = 0f; look(before) }
        }
    }

    // Pulling up past the last sheet adds a new one.
    private var pull = 0f

    /** Finger movement left for scrolling after easing back any pull. */
    private fun dragged(dy: Float): Double {
        if (pull <= 0 || dy <= 0) return dy.toDouble()
        val used = min(pull / GIVE, dy)
        pull -= used * GIVE
        return (dy - used).toDouble()
    }

    /** Back inside the zoom limits, and exactly to page width when you end up close to it. */
    private fun settle() {
        val z = camera.scale / fitScale
        val to = if (abs(z - 1) < 0.07) 1.0 else z.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (abs(z - to) < 1e-4) { snap(0f); return }
        val from = camera; val x = midX.toDouble(); val y = midY.toDouble()
        animate { t ->
            val u = (t / 0.26).coerceAtMost(1.0); val e = 1 - (1 - u).pow(3)
            look(from.zoom(x, y, (to / z).pow(e))); if (u >= 1) snap(0f); u < 1
        }
    }

    private var startPage = 0
    /** Which way a finger moves sideways notes: 1 across, 2 along the page, 0 freely. */
    private var way = 0
    /** Sideways, a page or pair always comes to rest in the middle, unless it is enlarged. [v] is the speed of the finger to the right. */
    private fun snap(v: Float, to: Int? = null): Boolean {
        val st = stack ?: return false; if (!st.side || camera.scale > fitScale * 1.03) return false
        val step = if (view == PAIR) 2 else 1; val from = st.lead(startPage)
        val n = to ?: (if (v < -300 * dp) from + step else if (v > 300 * dp) from - step else st.lead(current))
        val goal = st.stop(st.lead(n.coerceIn(0, st.pages.size - 1)), width.toDouble(), camera.scale); val was = wx
        if (abs(goal - was) * camera.scale < .5) return true
        animate { t -> val u = (t / .38).coerceAtMost(1.0); look(Camera(Big.of(was + (goal - was) * (1 - (1 - u).pow(3.4))), camera.y, camera.scale)); u < 1 }
        return true
    }

    /** How far the last page must be pulled up before letting go adds another. */
    private val full get() = if (side) min(200 * dp, width * .22f) else min(260 * dp, usable * .3f)

    /** Lets go of a pull, [v] being how fast the finger was moving up. */
    private fun release(v: Float) {
        val from = pull
        if (from < full) { animate { t -> val u = (t / .3).coerceAtMost(1.0); pull = (from * (1 - u).pow(3)).toFloat(); dry.invalidate(); u < 1 }; return }
        // The new page takes the place of the space that was pulled open, so nothing on screen jumps.
        val st = stack!!; val new = another(st.pages.size); newborn = new.id; bornAt = SystemClock.uptimeMillis()
        setPages(st.pages + new); pull = 0f; look(if (side) camera.pan(-from.toDouble(), 0.0) else camera.pan(0.0, -from.toDouble()))
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        if (snap(0f, st.pages.size)) return
        // Then it carries on a little with the speed of the pull and springs back into place.
        val v0 = v.coerceIn(0f, 3200 * dp).toDouble(); val to = min(v0 * .085, usable * .2); val w = 13.0; val z = .58; val wd = w * kotlin.math.sqrt(1 - z * z); var done = 0.0
        animate { t ->
            val at = to - exp(-z * w * t) * (to * kotlin.math.cos(wd * t) + (z * w * to - v0 * .55) / wd * kotlin.math.sin(wd * t))
            look(if (side) camera.pan(done - at, 0.0) else camera.pan(0.0, done - at)); done = at; t < .9
        }
    }
    /** The page that was just added at the end; it rises into view. */
    private var newborn = ""
    private var bornAt = 0L

    /** A page like the one before position [at]. At the end of a note that was infinite, an infinite one. */
    private fun another(at: Int): Page {
        val pages = stack!!.pages; val like = pages[(at - 1).coerceAtLeast(0)]; val own = Styles.own(like.pdf); val id = UUID.randomUUID().toString()
        if (at >= pages.size) pages.lastOrNull(::free)?.let { if (it.grow != 0) return Page(id, 2 * A4_H, it.paper, it.tint, mm = it.mm, grow = GROWS) }
        return Page(id, if (like.grow != 0) A4_H else like.h, like.paper, like.tint, if (own) like.pdf else null, if (own) like.pdfPage else 0, like.mm)
    }

    /** The grey strip after page [k], on screen. */
    private fun strip(k: Int): RectF {
        val st = stack!!; val s = camera.scale; val x = ((st.lefts[k] - wx) * s).toFloat(); val y = ((st.tops[k] - wy) * s).toFloat(); val w = (PAGE_W * s).toFloat(); val h = (st.pages[k].h * s).toFloat(); val g = (st.gap * s).toFloat()
        return if (st.side) RectF(x + w, y, x + w + g, y + h) else RectF(x, y + h, x + w, y + h + g)
    }
    /** The middle of the plus after page [k]: right beside its number, on the page itself. Null where the number isn't shown. */
    private fun plus(k: Int): android.graphics.PointF? {
        if (reading) return null
        val st = stack!!; val p = st.pages[k]; if (p.grow == GROWS) return null; val s = camera.scale
        val x = ((st.lefts[k] - wx) * s).toFloat(); val y = ((st.tops[k] - wy) * s).toFloat()
        val end = min(x + (PAGE_W * s).toFloat(), width.toFloat()); val foot = min(y + (p.h * s).toFloat(), usable)
        return if (foot > y + 48 * dp && end > x + 80 * dp) android.graphics.PointF(end - 23.5f * dp, foot - 19.5f * dp) else null
    }
    private fun onPlus(k: Int, x: Float, y: Float) = plus(k)?.let { hypot(x - it.x, y - it.y) < 10 * dp } == true

    /** Which page has the plus or the strip after it at this point, or -1. A finger may miss by [slack]. */
    private fun gapAt(x: Float, y: Float, slack: Float): Int {
        val st = stack ?: return -1
        val n = st.at(wx + x / camera.scale, wy + y / camera.scale)
        for (k in n - 1..n + 1) if (k in st.pages.indices) {
            plus(k)?.let { o -> if (hypot(x - o.x, y - o.y) < 10 * dp + slack) return k }
            if (st.gap > 0 && k < st.pages.size - 1) { val b = strip(k); if (st.side) b.inset(-slack, 0f) else b.inset(0f, -slack); if (b.contains(x, y)) return k }
        }
        return -1
    }

    /** One tap between two pages parts them, and a new one opens there. The page you were on stays where it is. */
    private fun insertPage(at: Int) {
        val st = stack ?: return
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); opening?.end()
        val new = another(at); setPages(st.pages.toMutableList().apply { add(at, new) })
        // Near the bottom there would be little of it to see, so the pages also move up a bit.
        val all = if (side) width.toFloat() else usable; val strip = ((if (side) stack!!.lefts[at] - wx else stack!!.tops[at] - wy) * camera.scale).toFloat()
        val up = if (strip > all * .66f && !(side && camera.scale < fitScale * 1.03)) strip - all * .45f else 0f
        part(at, up)
        onInserted()
    }
    /** The pages part where page [at] is, and everything moves [up] meanwhile. */
    private fun part(at: Int, up: Float) { openAt = at; room = 0f; var done = 0f; val across = side
        opening = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460; interpolator = android.view.animation.PathInterpolator(.3f, 0f, .1f, 1f)
            addUpdateListener { room = it.animatedValue as Float; if (up > 0) { look((done - up * room).toDouble().let { d -> if (across) camera.pan(d, 0.0) else camera.pan(0.0, d) }); done = up * room }; dry.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { room = 1f; openAt = -1; opening = null; dry.invalidate() } })
            start()
        }
    }
    var onInserted: () -> Unit = {}
    private var opening: android.animation.ValueAnimator? = null
    /** Which page is opening up between two others, and how far, from 0 to 1. */
    private var openAt = -1
    private var room = 1f

    // ---- the bar at the right edge

    private var barAt = 0L
    private var barY = 0f
    private var barring = false
    private fun bar(): RectF? {
        val st = stack ?: return null; if (hideBar && !reading) return null; val h = if (st.side) width.toFloat() else usable; val all = ((if (st.side) st.width else st.height) * camera.scale).toFloat()
        if (all < h * 1.05f) return null
        val len = max(44 * dp, h * h / all); val f = ((if (st.side) wx else wy) * camera.scale / (all - h)).toFloat().coerceIn(0f, 1f); val a = 6 * dp + f * (h - len - 12 * dp)
        return if (st.side) RectF(a, usable - 11 * dp, a + len, usable - 7.5f * dp) else RectF(width - 11 * dp, a, width - 7.5f * dp, a + len)
    }
    private fun slideBar(ev: MotionEvent) {
        if (ev.actionMasked == MotionEvent.ACTION_MOVE) { val st = stack ?: return; val b = bar() ?: return
            if (st.side) { val all = st.width * camera.scale; look(camera.pan(-(ev.x - barY) * (all - width) / (width - b.width() - 12 * dp), 0.0)); barY = ev.x }
            else { val all = st.height * camera.scale; look(camera.pan(0.0, -(ev.y - barY) * (all - usable) / (usable - b.height() - 12 * dp))); barY = ev.y } }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) { barring = false; startPage = current; level(); snap(0f) }
    }

    private fun measure(ev: MotionEvent, skip: Int) {
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until ev.pointerCount) if (i != skip) { x += ev.getX(i); y += ev.getY(i); n++ }
        midX = x / n; midY = y / n
        var s = 0f
        for (i in 0 until ev.pointerCount) if (i != skip) s += hypot(ev.getX(i) - midX, ev.getY(i) - midY)
        span = 2 * s / n
    }

    /** While a recording plays: whether something was written later than the moment being heard. It is shown faintly. */
    var later: ((Item) -> Boolean)? = null
        set(v) { field = v; dry.invalidate() }
    /** Offered a tap on something written; true when it was used. */
    var onInk: ((Item) -> Boolean)? = null
    private var touchedAt = 0L
    /** Keeps what was being written in view, unless the page was moved by hand just now. */
    fun follow(i: Item) {
        if (SystemClock.uptimeMillis() - touchedAt < 4000 || i !in scene.items) return
        val k = scene.k(i); val y = scene.oy(i) + (i.top + i.bottom) / 2 * k; val x = scene.ox(i) + (i.left + i.right) / 2 * k
        if (y > height * .08 && y < height * .9 && x > 0 && x < width) return
        val st = stack; if (st != null && st.side) goTo(whereIs(st.pages.firstOrNull { it.id == i.page } ?: return))
        else flyTo(camera.pan(if (st == null) width / 2.0 - x else 0.0, height * .4 - y).let { st?.bound(it, width.toDouble(), usable.toDouble()) ?: it }, keep = false)
    }

    /** Words covered for repeating. */
    class Cover(val item: String, val from: Int, val to: Int) { /** 0 covered, 1 looked at, 2 known, 3 not known */ var state = 0 }
    var covers: List<Cover> = emptyList()
        set(v) { field = v; coverAt = v.groupBy { it.item }; dry.invalidate() }
    private var coverAt: Map<String, List<Cover>> = emptyMap()
    var onCover: (Cover) -> Unit = {}
    fun recover() = dry.invalidate()
    /** Where a cover lies on the screen, one box for each line of text. */
    private fun boxes(c: Cover, i: Item): List<RectF> { val l = i.mesh as? android.text.StaticLayout ?: Type.lay(i).also { i.mesh = it }; val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); val n = l.text.length; val a = c.from.coerceIn(0, n); val b = c.to.coerceIn(a, n); val out = ArrayList<RectF>()
        for (r in l.getLineForOffset(a)..l.getLineForOffset(b)) { val p = if (r == l.getLineForOffset(a)) l.getPrimaryHorizontal(a) else l.getLineLeft(r); val q = if (r == l.getLineForOffset(b)) l.getPrimaryHorizontal(b) else l.getLineRight(r); if (abs(q - p) < 2) continue
            val base = l.getLineBaseline(r).toFloat(); val tall = i.width; val top = if (c.from == 0 && c.to >= n && Maths.has(i.text ?: "")) l.getLineTop(r).toFloat() else base - tall * .92f; val foot = if (c.from == 0 && c.to >= n && Maths.has(i.text ?: "")) l.getLineBottom(r).toFloat() else base + tall * .28f
            out.add(RectF(x + (min(p, q) - tall * .1f) * k, y + top * k, x + (max(p, q) + tall * .1f) * k, y + foot * k)) }; return out }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun drawCovers(canvas: Canvas) { if (coverAt.isEmpty()) return; val fill = coverPaint; for (i in scene.items) { val l = coverAt[i.id] ?: continue; if (!i.typed) continue; val top = scene.oy(i) + i.top * scene.k(i); val foot = scene.oy(i) + i.bottom * scene.k(i); if (foot < 0 || top > height) continue
        for (c in l) for (b in boxes(c, i)) { val r = b.height() * .22f; when (c.state) { 0 -> { fill.color = 0xFFBFD0F7.toInt(); canvas.drawRoundRect(b, r, r, fill) }; else -> { fill.color = when (c.state) { 2 -> 0xFF3FA65B.toInt(); 3 -> 0xFFE5534B.toInt(); else -> 0xFF3E7BFA.toInt() }; fill.alpha = 48; canvas.drawRoundRect(b, r, r, fill); fill.alpha = 255 } } } } }

    private fun tap(x: Float, y: Float) {
        stickyAt(x, y)?.let { memos.open(it); return }
        if (coverAt.isNotEmpty()) { for (i in scene.items) for (c in coverAt[i.id] ?: continue) if (boxes(c, i).any { it.inset(-7 * dp, -5 * dp); it.contains(x, y) }) { onCover(c); return } }
        if (links.isNotEmpty()) scene.items.lastOrNull { i -> i.id in links && scene.k(i).let { k -> val m = 12 * dp / k; (x - scene.ox(i)) / k in i.left - m..i.right + m && (y - scene.oy(i)) / k in i.top - m..i.bottom + m } }?.let { onLink(links.getValue(it.id)); return }
        val ear = onInk; if (ear != null && tool != Tool.LASSO && tool != Tool.TEXT) scene.items.lastOrNull { i -> val k = scene.k(i); val lx = ((x - scene.ox(i)) / k).toFloat(); val ly = ((y - scene.oy(i)) / k).toFloat()
            !i.pictured && k > .02 && if (i.typed) lx in i.left..i.right && ly in i.top..i.bottom else Eraser.hits(i.pts, lx, ly, lx, ly, (14 * dp / k).toFloat() + i.width / 2) }?.let { if (ear(it)) return }
        if (paged) { val n = if (reading) -1 else gapAt(x, y, 9 * dp); if (n >= 0) { insertPage(n + 1); return } }
        tapeAt(x, y)?.let { peel(it); return }
        webAt(x, y)?.let { onWeb(it); return }
        if (!reading && tool != Tool.LASSO && tool != Tool.TEXT) tableAt(x, y)?.let { tables.tap(it, x, y); return }
        if (tool == Tool.TEXT) { write(x, y); return }
        if (tool == Tool.LASSO && !reading) { tapPick(x, y); return }
        if (paged) return
        val d = dry.dots.minByOrNull { hypot(it.sx - x, it.sy - y) } ?: return
        if (hypot(d.sx - x, d.sy - y) > 28 * dp) return
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        flyTo(scene.fit(d.items, width.toDouble(), height.toDouble()))
    }

    var onWeb: (String) -> Unit = {}
    /** A web address in typed text at this point. With the keyboard or the lasso in hand text is text. */
    private fun webAt(x: Float, y: Float): String? { if (!reading && (tool == Tool.TEXT || tool == Tool.LASSO)) return null
        val i = scene.items.lastOrNull { i -> i.typed && scene.k(i).let { k -> k > .02 && (x - scene.ox(i)) / k in i.left.toDouble()..i.right.toDouble() && (y - scene.oy(i)) / k in i.top.toDouble()..i.bottom.toDouble() } } ?: return null
        val l = i.mesh as? android.text.StaticLayout ?: return null; val k = scene.k(i); val a = ((x - scene.ox(i)) / k).toFloat(); val r = l.getLineForVertical(((y - scene.oy(i)) / k).toInt()); if (a > l.getLineRight(r) + 8 * dp) return null
        val at = l.getOffsetForHorizontal(r, a); return Type.webs(i.text ?: "").firstOrNull { at in it.first }?.second }

    // ---------------------------------------------------------------- moving the camera

    private var motion: Choreographer.FrameCallback? = null

    private fun stopMotion() { chasing = null; motion?.let { Choreographer.getInstance().removeFrameCallback(it) }; motion = null }

    /** Calls [step] each frame with seconds since start, until it returns false. */
    private fun animate(step: (Double) -> Boolean) {
        stopMotion()
        val start = SystemClock.uptimeMillis()
        motion = object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (step((SystemClock.uptimeMillis() - start) / 1000.0) && motion === this)
                    Choreographer.getInstance().postFrameCallback(this)
                else if (motion === this) motion = null
            }
        }.also { Choreographer.getInstance().postFrameCallback(it) }
    }

    private fun fling(vx: Float, vy: Float) {
        if (hypot(vx, vy) < 200 * dp) return
        var done = 0.0
        animate { t ->
            val at = (1 - exp(-4.0 * t)) / 4
            val was = camera
            look(camera.pan(vx * (at - done), vy * (at - done)))
            done = at
            if (paged && was.y - camera.y == 0.0 && was.x - camera.x == 0.0) return@animate false
            hypot(vx, vy) * exp(-4.0 * t) > 15
        }
    }

    private val trail = ArrayDeque<Camera>()
    val canReturn get() = trail.isNotEmpty()

    private fun flyTo(target: Camera, keep: Boolean = true) {
        if (keep) { trail.addLast(camera); if (trail.size > 50) trail.removeFirst() }
        val from = camera
        if (paged && (abs((target.y - from.y) * from.scale) > height * 2.5 || abs((target.x - from.x) * from.scale) > width * 2.5)) { look(target); return }
        val secs = Camera.flightMillis(from, target) / 1000.0
        animate { t ->
            val u = (t / secs).coerceAtMost(1.0)
            look(Camera.fly(from, target, width.toDouble(), height.toDouble(), u * u * (3 - 2 * u)))
            u < 1
        }
    }

    /** 1 when a sheet exactly fills the width, whichever way the tablet is held. */
    val zoom get() = if (width == 0) 1.0 else if (paged) camera.scale / fitScale else camera.scale

    /** Back to 100% on sheets, around the middle of the screen; on an infinite page, everything written. */
    fun fit() {
        if (!paged) { flyHome(); return }
        val from = camera; val z = zoom
        animate { t ->
            val u = (t / 0.3).coerceAtMost(1.0); val e = 1 - (1 - u).pow(3)
            look(from.zoom(width / 2.0, height / 2.0, (1 / z).pow(e))); if (u >= 1) snap(0f); u < 1
        }
    }

    fun flyHome() = flyTo(scene.fit(scene.items, width.toDouble(), height.toDouble()))
    fun flyReturn() { trail.removeLastOrNull()?.let { flyTo(it, keep = false) } }

    // ---------------------------------------------------------------- finished ink

    private inner class Dry(context: Context) : View(context) {
        private val renderer = CanvasStrokeRenderer.create(Ink.textures)
        private val matrix = Matrix()
        private val grid = Paint().apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 1.6f * dp }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 16 * dp; textAlign = Paint.Align.RIGHT }
        private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
        private var marks = FloatArray(0)
        var dots: List<Dot> = emptyList()

        override fun onDraw(canvas: Canvas) {
            budget = 6
            val st = stack
            if (st == null) { canvas.drawColor(tint); drawGrid(canvas); drawInk(canvas, null) } else drawSheets(canvas, st)
            if (budget == 0) postInvalidateOnAnimation()
            if (st == null) drawDots(canvas)
            tables.draw(canvas)
            taping()?.let { scene.place(it); Extras.draw(canvas, it, scene.ox(it).toFloat(), scene.oy(it).toFloat(), scene.k(it).toFloat()) }
            drawChoice(canvas); neat.draw(canvas); maths.draw(canvas)
            words.draw(canvas); memos.draw(canvas); if (memos.open != null) guide?.ghost?.let { g -> drawGuide(canvas, g.page) }
            drawCovers(canvas)
            if (glows.isNotEmpty()) { val t = SystemClock.uptimeMillis() - glowAt
                if (glowOn < 0 && t > 4500) glows = emptyList() else { fill.color = 0xFFFFC400.toInt(); val show = if (glowOn < 0) minOf(1f, t / 250f, (4500 - t) / 700f).coerceAtLeast(0f) else 1f
                    for ((n, h) in glows.withIndex()) glow(h)?.let { fill.color = if (n == glowOn) 0xFFFF8A00.toInt() else 0xFFFFC400.toInt(); fill.alpha = ((if (n == glowOn) 120 else 95) * show).toInt(); it.inset(-4 * dp, -2 * dp); if (it.bottom > 0 && it.top < height) canvas.drawRoundRect(it, 4 * dp, 4 * dp, fill) }; fill.alpha = 255; if (glowOn < 0) postInvalidateOnAnimation() } }
            drawPad(canvas)
            if (st == null && pad == null) { val t = depth()
                small.color = 0xFF9A9AA0.toInt()
                canvas.drawText(t, width - 18 * dp, height - 14 * dp, small)
            }
            if (erasing) {
                fill.color = 0x22000000; canvas.drawCircle(rawX, rawY, eraserRadius, fill)
                ring.color = 0x88000000.toInt(); canvas.drawCircle(rawX, rawY, eraserRadius, ring)
            }
        }

        /** A page of a PDF that hasn't been sent yet. */
        private fun drawLack(canvas: Canvas) { fill.color = 0xFFF4F4F6.toInt(); canvas.drawRect(spot, fill); val d = lackIcon; val r = (22 * dp).toInt(); val x = spot.centerX().toInt(); val y = spot.centerY().toInt(); d.setBounds(x - r, y - r, x + r, y + r); d.draw(canvas) }
        private val lackIcon by lazy { context.getDrawable(R.drawable.ic_pdf)!!.mutate().apply { setTint(0xFFB0B0B6.toInt()) } }
        private var budget = 0
        val pdfWidth get() = min(width, 1500)
        private val spot = RectF()

        private fun drawSheets(canvas: Canvas, st: Stack) {
            canvas.drawColor(0xFFE6E6E8.toInt())
            canvas.save()
            val across = st.side
            if (across) canvas.translate(-pull, 0f) else canvas.translate(0f, -pull)
            val s = camera.scale.toFloat(); val wide = PAGE_W.toFloat() * s
            // While a page opens between two others, those after it are still on their way.
            val shut = if (openAt in st.pages.indices) ((1 - room) * ((if (across) PAGE_W else st.pages[openAt].h) + st.gap) * camera.scale).toFloat() else 0f
            val more = (pull + shut) / camera.scale
            val shown = st.among(wx, wy, wx + width / camera.scale + more, wy + height / camera.scale + more)
            for (n in shown) {
                val p = st.pages[n]; val part = if (n == openAt) room else 1f
                val born = if (p.id == newborn) ((SystemClock.uptimeMillis() - bornAt) / 280f).coerceIn(0f, 1f) else 1f; val rise = (1 - born).pow(3)
                if (born < 1) postInvalidateOnAnimation()
                slip(st, n, shut, rise * 46 * dp)
                canvas.save(); canvas.translate(slipX, slipY)
                val x = ((st.lefts[n] - wx) * camera.scale).toFloat(); val y = ((st.tops[n] - wy) * camera.scale).toFloat(); val tall = p.h.toFloat() * s
                spot.set(x, y, x + wide * (if (across) part else 1f), y + tall * (if (across) 1f else part))
                if (view != ENDLESS) { fill.color = 0x14000000; canvas.drawRect(spot.left - dp, spot.top, spot.right + dp, spot.bottom + 2 * dp, fill) }
                canvas.save()
                canvas.clipRect(spot)
                spot.set(x, y, x + wide, y + tall) // uncovered at its own size, never squashed
                Papers.draw(canvas, p, x, y, s, fill)
                if (p.pdf != null) {
                    if (shared && pdfs.lacks(p)) drawLack(canvas)
                    pdfs.page(p, pdfWidth)?.let { canvas.drawBitmap(it, null, spot, picture) }
                    if (camera.scale * PAGE_W > pdfWidth * 1.05) for (t in pdfs.tiles) if (t.page == p.id && t.scale > camera.scale * 0.7) {
                        spot.set(x + t.area.left * s, y + t.area.top * s, x + t.area.right * s, y + t.area.bottom * s)
                        canvas.drawBitmap(t.bitmap, null, spot, picture)
                    }
                }
                drawInk(canvas, p.id)
                if (born < 1) { fill.color = 0xFFE6E6E8.toInt(); fill.alpha = (rise * 255).toInt(); canvas.drawRect(x, y, x + wide, y + tall, fill); fill.alpha = 255 }
                // Pages that touch are told apart by a hairline.
                if (st.gap == 0.0 && view != ENDLESS && n < st.pages.size - 1) { fill.color = 0xFFB9B9BE.toInt(); if (across) canvas.drawRect(x + wide - max(1f, dp * .6f), y, x + wide, y + tall, fill) else canvas.drawRect(x, y + tall - max(1f, dp * .6f), x + wide, y + tall, fill) }
                canvas.restore()
                // Every page carries its number in its bottom right corner. While that corner is below the screen, the number waits at the screen's edge.
                val foot = min(y + tall, usable + if (across) 0f else pull) - 14 * dp; val end = min(x + wide, width.toFloat() + if (across) pull else 0f) - 18 * dp
                // Beside it is the plus that adds a page after this one. An infinite page has neither: it has no end.
                if (!magnified && part == 1f && p.grow != GROWS && view != ENDLESS && foot > y + 34 * dp && end > x + 62 * dp) {
                    small.color = GREY; canvas.drawText("${n + 1}/${st.pages.size}", end - 20 * dp, foot, small)
                    if (!reading) { val px = end - 5.5f * dp; val py = foot - 5.5f * dp; val q = 5.5f * dp
                        ring.color = GREY; ring.strokeCap = Paint.Cap.ROUND; ring.strokeWidth = 1.6f * dp
                        canvas.drawLine(px - q, py, px + q, py, ring); canvas.drawLine(px, py - q, px, py + q, ring); ring.strokeWidth = 1.5f * dp }
                }
                canvas.restore(); slipX = 0f; slipY = 0f
            }
            canvas.restore()
            if (magnified) return
            if (pull > 0) {
                // As in Samsung Notes: the page lifts off a grey space with a ring that fills up around an arrow.
                val part = (pull / full).coerceAtMost(1f); val r = 17.5f * dp; val cx = if (st.side) width - pull / 2 else width / 2f; val cy = if (st.side) usable / 2 else usable - pull + max(70 * dp, min(97 * dp, pull * .62f))
                val tone = if (part < 1) 0xFF69696C.toInt() else 0xFF2E2E30.toInt(); val a = (part * 3).coerceAtMost(1f)
                ring.color = tone; ring.alpha = (a * 255).toInt(); ring.strokeCap = Paint.Cap.ROUND; ring.strokeWidth = 1.6f * dp
                canvas.drawArc(cx - r, cy - r, cx + r, cy + r, 90f, 360 * part, false, ring)
                canvas.drawLine(cx, cy + r * .62f, cx, cy - r * .3f, ring); canvas.drawLine(cx, cy - r * .3f, cx - r * .34f, cy + r * .04f, ring); canvas.drawLine(cx, cy - r * .3f, cx + r * .34f, cy + r * .04f, ring)
                ring.alpha = 255; ring.strokeWidth = 1.5f * dp
                small.color = tone; small.alpha = (a * 255).toInt(); small.textAlign = Paint.Align.CENTER; small.textSize = 13.5f * dp
                if (!st.side || pull > 130 * dp) canvas.drawText(if (part < 1) "Drag for new page." else "Release for new page.", cx, cy + r + 19 * dp, small); small.textAlign = Paint.Align.RIGHT; small.textSize = 16 * dp; small.alpha = 255
            }
            val since = SystemClock.uptimeMillis() - barAt
            if (since < 1300 || barring) bar()?.let { b ->
                fill.color = 0xFF4B4B50.toInt(); fill.alpha = if (barring || since < 1000) 255 else ((1300 - since) * 255 / 300).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(b, 2 * dp, 2 * dp, fill); fill.alpha = 255
                if (since < 1000) postInvalidateDelayed(1010 - since) else postInvalidateOnAnimation()
            }
        }

        /** How far the page being drawn is from where it belongs, while pages move apart. */
        private var slipX = 0f; private var slipY = 0f
        private fun slip(st: Stack, n: Int, shut: Float, rise: Float) { val back = if (shut > 0 && n > openAt) -shut else 0f; if (st.side) { slipX = back + rise; slipY = 0f } else { slipX = 0f; slipY = back + rise } }
        private fun seen(i: Item): Boolean { val k = scene.k(i); val x = scene.ox(i) + slipX; val y = scene.oy(i) + slipY; return x + i.right * k > 0 && x + i.left * k < width && y + i.bottom * k > 0 && y + i.top * k < height }

        private fun drawInk(canvas: Canvas, page: String?) {
            if (shining.isNotEmpty()) drawShine(canvas, page)
            // The eye: one's own writing and that of others come and go apart from each other.
            if (showMine < 1 || showHers < 1) { for (theirs in booleanArrayOf(false, true)) { val a = if (theirs) showHers else showMine; if (a <= .01f) continue; if (a < 1) canvas.saveLayerAlpha(null, (a * 255).toInt()); drawInk(canvas, page) { (it.by != null) == theirs }; if (a < 1) canvas.restore() }; return }
            val late = later; if (late == null) { drawInk(canvas, page) { true }; return }
            drawInk(canvas, page) { !late(it) }
            canvas.saveLayerAlpha(null, 60); drawInk(canvas, page) { late(it) }; canvas.restore()
        }

        private fun drawInk(canvas: Canvas, page: String?, now: (Item) -> Boolean) {
            for (i in scene.items) if (i.under && i.page == page && i !in picked && now(i) && seen(i)) {
                val k = scene.k(i); if (i.table) { if (!tables.holds(i) || magnified) Extras.unfold(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), k.toFloat(), part(i)); continue }; if (max(i.right - i.left, i.bottom - i.top) * k >= .7) settle(canvas, i) { Photos.draw(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), k.toFloat()) }
            }
            // Highlighter goes under the pen, so writing stays dark.
            val turned = neat.sweep?.now; val since = if (turned != null) neat.sweep!!.changedAt else glideAt
            val rest = Ui.EASE.getInterpolation(((SystemClock.uptimeMillis() - since) / 320f).coerceIn(0f, 1f)).let { 1 - it }
            if (rest > 0) postInvalidateOnAnimation() else if (glides.isNotEmpty()) glides.clear()
            for (high in booleanArrayOf(true, false)) for (first in scene.items) { val i = turned?.get(first) ?: first
                if (i.under || i.over || i.kind.high != high || i.page != page || i === hidden || i in picked || !now(i) || !seen(i) || growing.isNotEmpty() && i.id in growing) continue
                val k = scene.k(i)
                if (max(i.right - i.left, i.bottom - i.top) * k < 0.7) continue
                // Diving into the line itself: fade it out, or the screen would just be ink.
                val thick = i.width * k / min(width, height)
                if (thick > 1.2) continue
                val want = Ink.detailFor(k)
                if (i.typed) { settle(canvas, i) { Type.draw(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), k.toFloat()) }; continue }
                if (want > i.detail && budget > 0) { budget--; Ink.shape(i, want) }
                val stroke = i.mesh as? Stroke ?: continue
                matrix.setScale(k.toFloat(), k.toFloat())
                matrix.postTranslate(scene.ox(i).toFloat(), scene.oy(i).toFloat())
                if (rest > 0) { if (i !== first) matrix.preTranslate((first.left - i.left) * rest, (first.top - i.top) * rest) else glides[i]?.let { matrix.preTranslate(it[0] * rest, it[1] * rest) } }
                if (thick > 0.4) canvas.saveLayerAlpha(null, ((1.2 - thick) / 0.8 * 255).toInt())
                canvas.save()
                coming[i]?.let { canvas.clipPath(written(i, it[0])) }
                canvas.concat(matrix)
                renderer.draw(canvas, stroke, matrix)
                canvas.restore()
                if (thick > 0.4) canvas.restore()
            }
            drawGuide(canvas, page)
            // Tape covers writing; notes lie on top of everything.
            for (sticky in booleanArrayOf(false, true)) for (i in scene.items) if (i.over && i.sticky == sticky && i.page == page && i !in picked && now(i) && seen(i)) { val k = scene.k(i); if (max(i.right - i.left, i.bottom - i.top) * k < .7 || memos.holds(i)) continue
                val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); settle(canvas, i) { if (i.taped && lifted(i)) Extras.peeled(canvas, i, x, y, k.toFloat()) else Extras.draw(canvas, i, x, y, k.toFloat()) } }
            for ((i, at) in leaving) if (i.page == page && !magnified) { scene.place(i); if (!seen(i)) continue; val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat(); canvas.saveLayerAlpha(null, ((1 - at[0].coerceIn(0f, 1f)) * 255).toInt()); val q = 1 - .06f * at[0]; if (!i.inked) canvas.scale(q, q, x + (i.left + i.right) / 2 * k, y + (i.top + i.bottom) / 2 * k)
                if (i.typed) Type.draw(canvas, i, x, y, k) else if (i.pictured) Photos.draw(canvas, i, x, y, k) else if (!i.inked) Extras.draw(canvas, i, x, y, k) else (i.mesh as? Stroke)?.let { m -> matrix.setScale(k, k); matrix.postTranslate(x, y); canvas.concat(matrix); renderer.draw(canvas, m, matrix) }; canvas.restore() }
        }
        /** What is new since the last visit glows once, in the colour of a warm lamp. */
        private fun drawShine(canvas: Canvas, page: String?) { val now = SystemClock.uptimeMillis(); val it = shining.entries.iterator()
            while (it.hasNext()) { val (i, from) = it.next(); val t = (now - from) / 2200f; if (t >= 1) { it.remove(); continue }; if (i.page != page || i.veiled) continue; val a = if (t < .22f) Ui.EASE.getInterpolation(t / .22f) else 1 - Ui.EASE.getInterpolation((t - .22f) / .78f); val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat()
                if (i.inked) { path.reset(); for (n in 0 until i.pts.size) { val u = x + i.pts.x[n] * k; val v = y + i.pts.y[n] * k; if (n == 0) { path.moveTo(u, v); path.lineTo(u + .1f, v) } else path.lineTo(u, v) }; for (m in 3 downTo 1) { shine.strokeWidth = i.width * k + m * 7 * dp; shine.alpha = (a * 46).toInt(); canvas.drawPath(path, shine) } }
                else for (m in 3 downTo 1) { fill.color = 0xFFFFB300.toInt(); fill.alpha = (a * 46).toInt(); val g = m * 4 * dp; canvas.drawRoundRect(x + i.left * k - g, y + i.top * k - g, x + i.right * k + g, y + i.bottom * k + g, g + 4 * dp, g + 4 * dp, fill) }; fill.alpha = 255 }
            if (shining.isNotEmpty()) postInvalidateOnAnimation() }
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB300.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

        /** Something that is just arriving fades in and settles at its size. */
        private inline fun settle(canvas: Canvas, i: Item, draw: () -> Unit) { val at = coming[i]?.get(0); if (at == null) { draw(); return }; val k = scene.k(i).toFloat(); val q = .88f + .12f * at
            canvas.saveLayerAlpha(null, (at.coerceIn(0f, 1f) * 255).toInt()); canvas.scale(q, q, scene.ox(i).toFloat() + (i.left + i.right) / 2 * k, scene.oy(i).toFloat() + (i.top + i.bottom) / 2 * k); draw(); canvas.restore() }

        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF27B4F2.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val blue = 0xFF3E7BFA.toInt()
        private val dash = android.graphics.DashPathEffect(floatArrayOf(5 * dp, 4 * dp), 0f)
        private val both = Matrix()

        /** What is selected, glowing and wherever it has been dragged to, with its handles; or the loop being drawn. */
        private fun drawChoice(canvas: Canvas) {
            if (loopX.size > 1) {
                path.reset(); path.moveTo(loopX[0], loopY[0])
                if (lassoBox) path.apply { reset(); addRect(min(loopX[0], loopX.last()), min(loopY[0], loopY.last()), max(loopX[0], loopX.last()), max(loopY[0], loopY.last()), android.graphics.Path.Direction.CW) }
                else for (i in 1 until loopX.size) path.lineTo(loopX[i], loopY[i])
                fill.color = 0x143E7BFA; canvas.drawPath(path, fill)
                ring.color = blue; ring.pathEffect = dash; canvas.drawPath(path, ring); ring.pathEffect = null
            }
            area?.let { ring.color = blue; ring.pathEffect = dash; canvas.drawRect(it, ring); ring.pathEffect = null }
            if (picked.isEmpty()) return
            canvas.save(); canvas.concat(live)
            for (i in picked) if (i.table) Extras.table(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), scene.k(i).toFloat()) else if (i.pictured) Photos.draw(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), scene.k(i).toFloat())
            for (high in booleanArrayOf(true, false)) for (i in picked) {
                if (i.under || i.over || i.kind.high != high) continue
                val k = scene.k(i).toFloat(); val x = scene.ox(i).toFloat(); val y = scene.oy(i).toFloat()
                if (max(i.right - i.left, i.bottom - i.top) * k < 0.7f || i.width * k > 3 * max(width, height)) continue
                if (i.typed) { Type.draw(canvas, i, x, y, k); continue }
                if (!high) { path.reset(); for (n in 0 until i.pts.size) { val a = x + i.pts.x[n] * k; val b = y + i.pts.y[n] * k; if (n == 0) { path.moveTo(a, b); path.lineTo(a + .1f, b) } else path.lineTo(a, b) }
                    glow.strokeWidth = i.width * k + 4.5f * dp; canvas.drawPath(path, glow) }
                val stroke = i.mesh as? Stroke ?: continue
                matrix.setScale(k, k); matrix.postTranslate(x, y); both.set(matrix); both.postConcat(live)
                canvas.save(); canvas.concat(matrix); renderer.draw(canvas, stroke, both); canvas.restore()
            }
            for (i in picked) if (i.over) Extras.draw(canvas, i, scene.ox(i).toFloat(), scene.oy(i).toFloat(), scene.k(i).toFloat())
            val b = bounds()
            ring.color = blue; ring.strokeWidth = 1.2f * dp; canvas.drawRect(b, ring)
            canvas.drawLine(b.centerX(), b.top, b.centerX(), b.top - 21 * dp, ring)
            for (n in 0..3) { val x = if (n % 2 == 0) b.left else b.right; val y = if (n < 2) b.top else b.bottom; fill.color = Color.WHITE; canvas.drawCircle(x, y, 5.5f * dp, fill); canvas.drawCircle(x, y, 5.5f * dp, ring) }
            val x = b.centerX(); val y = b.top - 28 * dp
            fill.color = Color.WHITE; canvas.drawCircle(x, y, 8 * dp, fill); canvas.drawCircle(x, y, 8 * dp, ring)
            for (a in floatArrayOf(-60f, 120f)) { canvas.drawArc(x - 4 * dp, y - 4 * dp, x + 4 * dp, y + 4 * dp, a, 120f, false, ring) }
            ring.strokeWidth = 1.5f * dp
            canvas.restore()
        }
        private val path = android.graphics.Path()

        private var magnified = false
        /** The blue box on the page, and the pad below showing the same place enlarged. */
        private fun drawPad(canvas: Canvas) {
            val p = pad ?: return
            val b = padBox(); val top = padTop
            ring.color = blue; ring.strokeWidth = 2 * dp; canvas.drawRoundRect(b, 2 * dp, 2 * dp, ring); ring.strokeWidth = 1.5f * dp
            path.reset(); path.moveTo(b.right - 5 * dp, b.bottom - 14 * dp); path.lineTo(b.right - 5 * dp, b.bottom - 5 * dp); path.lineTo(b.right - 14 * dp, b.bottom - 5 * dp); path.close()
            fill.color = blue; canvas.drawPath(path, fill)
            canvas.save(); canvas.clipRect(0f, top, width.toFloat(), top + padH)
            val was = camera; camera = padCamera(); scene.look(camera); magnified = true
            val st = stack
            if (st == null) { canvas.drawColor(tint); drawGrid(canvas); drawInk(canvas, null) } else drawSheets(canvas, st)
            magnified = false; camera = was; scene.look(was)
            // Writing past the mark moves the box along.
            val m = width * MARK
            fill.color = 0x0F000000; canvas.drawRect(m, top, width.toFloat(), top + padH, fill)
            fill.color = blue; canvas.drawRect(m - .7f * dp, top, m + .7f * dp, top + padH, fill)
            path.reset(); path.moveTo(m - 6 * dp, top); path.lineTo(m + 6 * dp, top); path.lineTo(m + 6 * dp, top + 11 * dp); path.lineTo(m, top + 17 * dp); path.lineTo(m - 6 * dp, top + 11 * dp); path.close(); canvas.drawPath(path, fill)
            fill.color = 0xFFD9DADD.toInt(); canvas.drawRect(0f, top, width.toFloat(), top + dp, fill)
            canvas.restore()
        }

        /** A line or shape that is still being drawn. */
        private fun drawGuide(canvas: Canvas, page: String?) {
            val i = guide?.ghost ?: return
            if (i.page != page) return
            val stroke = i.mesh as? Stroke ?: return
            val k = scene.k(i).toFloat()
            matrix.setScale(k, k); matrix.postTranslate(scene.ox(i).toFloat(), scene.oy(i).toFloat())
            canvas.save(); canvas.concat(matrix); renderer.draw(canvas, stroke, matrix); canvas.restore()
        }

        private fun drawDots(canvas: Canvas) {
            dots = scene.dots(width.toFloat(), height.toFloat(), 9 * dp)
            for (d in dots) {
                fill.color = 0x333E7BFA; canvas.drawCircle(d.sx, d.sy, 13 * dp, fill)
                ring.color = 0xFF3E7BFA.toInt(); canvas.drawCircle(d.sx, d.sy, 13 * dp, ring)
                fill.color = 0xFF3E7BFA.toInt(); canvas.drawCircle(d.sx, d.sy, 4 * dp, fill)
            }
        }

        /** Faint dots that keep dividing as you zoom, so you can feel movement on empty paper. */
        private fun drawGrid(canvas: Canvas) {
            if (paper == Papers.BLANK) return
            val e = ceil(ln(28 * dp / camera.scale) / ln(2.0)).toInt()
            val gap = Math.scalb(camera.scale, e).toFloat()              // between 28 and 56 dp
            val near = (gap / (28 * dp) - 1).coerceIn(0f, 1f)
            lattice(canvas, e, gap, 0x2A * near)
            lattice(canvas, e + 1, gap * 2, 0x2A.toFloat())
        }

        private fun lattice(canvas: Canvas, e: Int, gap: Float, alpha: Float) {
            if (alpha < 2) return
            val x0 = -(camera.x.modPow2(e) * camera.scale).toFloat()
            val y0 = -(camera.y.modPow2(e) * camera.scale).toFloat()
            val nx = (width / gap).toInt() + 2; val ny = (height / gap).toInt() + 2
            if (marks.size < nx * ny * 2) marks = FloatArray(nx * ny * 2)
            if (paper == Papers.GRID) {
                val v = if (Papers.dark(tint)) 255 else 0; grid.color = Color.argb((alpha * .55f).toInt(), v, v, v)
                for (a in 0 until nx) canvas.drawRect(x0 + a * gap, 0f, x0 + a * gap + max(1f, dp * .6f), height.toFloat(), grid)
                for (b in 0 until ny) canvas.drawRect(0f, y0 + b * gap, width.toFloat(), y0 + b * gap + max(1f, dp * .6f), grid)
                return
            }
            var n = 0
            for (a in 0 until nx) for (b in 0 until ny) { marks[n++] = x0 + a * gap; marks[n++] = y0 + b * gap }
            val v = if (Papers.dark(tint)) 255 else 0; grid.color = Color.argb(alpha.toInt(), v, v, v)
            canvas.drawPoints(marks, 0, n, grid)
        }
    }

    /** Saves the place and a small picture for the library. */
    fun save() {
        keepStyle()
        if (loaded) {
            store.saveCamera(note, if (stack?.uneven == true) Camera(camera.x, Big.of(wy - stack!!.shift(current)), camera.scale) else camera)
            val st = stack
            val w = 480; val h = 600
            val file = store.thumb(note)
            if (st != null) {
                val first = st.pages[0]; val ink = inkOn(first.id)
                val app = context.applicationContext
                store.background { runCatching { Thumbs.sheet(app, first, ink, w, h, file) } }
            } else {
                scene.look(scene.fit(scene.items, w.toDouble() * 3, h.toDouble() * 3))
                val at = scene.items.filter { scene.k(it) < 50 }.map { Thumbs.Placed(it, scene.ox(it).toFloat() / 3, scene.oy(it).toFloat() / 3, scene.k(it).toFloat() / 3) }
                scene.look(camera)
                val back = tint
                store.background { runCatching { Thumbs.free(at, back, w, h, file) } }
            }
        }
        store.flush()
    }

    /** How deep we are, short enough for a small label. */
    fun depth(): String {
        stack?.let { return "${current + 1}/${it.pages.size}" }
        val s = camera.scale
        val e = ln(s) / ln(10.0)
        if (abs(e) >= 6) {
            val sup = "⁰¹²³⁴⁵⁶⁷⁸⁹"
            val n = Math.round(e)
            return "10" + (if (n < 0) "⁻" else "") + abs(n).toString().map { sup[it - '0'] }.joinToString("") + "×"
        }
        return when {
            s >= 1000 -> "${(s / 1000).toInt()}K×"
            s >= 10 -> "${s.toInt()}×"
            s >= 0.1 -> "${Math.round(s * 100)}%"
            else -> "1/${Math.round(1 / s)}"
        }
    }

    private companion object {
        const val NONE = 0; const val LOOP = 1; const val DRAG = 2; const val TURN = 3; const val SIZE = 4
        /** How far across the pad writing goes before the box moves along. */
        const val MARK = .93f
        /** The strip between pages, in page units, as in Samsung Notes. */
        const val GAP = 21.4
        const val GREY = 0xFF9A9AA0.toInt()
        /** How long something stays alight after the one who points has let go. */
        const val LINGER = 4500L
        /** The line stands just below the top of a page. */
        const val STOP_TOP = 14.0
        private var clip: Clip? = null
        private var sheetClip: Pair<Page, List<Item>>? = null
        private var clipAt = 0L
    }
}
