package com.aakash.infinitenotes

import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.text.StaticLayout
import android.view.MotionEvent
import com.aakash.infinitenotes.core.*
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/** Selecting words on the page with a long press: in typed text, in a PDF's own text, and in print the tablet can only see, such as a scan. */
class TextPick(private val v: PageView) {
    /** What is selected: the words, and their lines as parts of the page, or in the pixels of a text box. */
    class Found(val text: String, val lines: List<RectF>, val a: PointF, val b: PointF)
    private interface Source { /** Everything from one point to another; the word there when they are the same. */ fun pick(a: PointF, b: PointF): Found?; fun all(): Found? }

    private var source: Source? = null; private var item: Item? = null; private var page: String? = null
    var found: Found? = null; private set
    val active get() = found != null
    /** The selection settled at this place; null when it is being changed or gone. */
    var onText: (RectF?) -> Unit = {}
    /** The selection has changed, also while it is being stretched; or it is over. */
    var onShow: (Boolean) -> Unit = {}
    private val dp = v.resources.displayMetrics.density; private var end = 0; private var turn = 0; private var offX = 0f; private var offY = 0f
    private val work = Executors.newSingleThreadExecutor()
    val typed get() = item?.let { i -> v.scene.items.find { it.id == i.id } }

    fun close() { turn++; val was = found != null; source = null; found = null; item = null; page = null; end = 0; if (was) { v.redraw(); onText(null); onShow(false) } }

    /** In a text box. */
    fun start(i: Item, x: Float, y: Float) { close(); item = i; val l = i.mesh as? StaticLayout ?: Type.lay(i); val t = l.text.toString(); if (t.isBlank()) return
        source = object : Source {
            private fun at(p: PointF): Int { val r = l.getLineForVertical(p.y.toInt()); return l.getOffsetForHorizontal(r, p.x) }
            private fun made(a: Int, b: Int): Found? { if (a >= b) return null; val out = ArrayList<RectF>(); for (r in l.getLineForOffset(a)..l.getLineForOffset(b)) { val p = if (r == l.getLineForOffset(a)) l.getPrimaryHorizontal(a) else l.getLineLeft(r); val q = if (r == l.getLineForOffset(b)) l.getPrimaryHorizontal(b) else l.getLineRight(r); if (q - p > .5f) out.add(RectF(p, l.getLineBaseline(r) - i.width * .95f, q, l.getLineBaseline(r) + i.width * .28f)) }
                return if (out.isEmpty()) null else Found(t.substring(a, b), out, PointF(out.first().left, out.first().bottom), PointF(out.last().right, out.last().bottom)) }
            override fun pick(a: PointF, b: PointF): Found? { var p = at(a); var q = at(b); if (a.x == b.x && a.y == b.y) { val w = java.text.BreakIterator.getWordInstance(); w.setText(t); q = w.following(p.coerceIn(0, t.length - 1)).let { if (it < 0) t.length else it }; p = w.previous().coerceAtLeast(0); if (t.substring(p, q).isBlank() && p > 0) p = w.previous().coerceAtLeast(0) } else if (p > q) p = q.also { q = p }
                return made(p, if (p == q) (q + 1).coerceAtMost(t.length) else q) }
            override fun all() = made(0, t.length) }
        val k = v.scene.k(i); val p = PointF(((x - v.scene.ox(i)) / k).toFloat(), ((y - v.scene.oy(i)) / k).toFloat()); show(source!!.pick(p, p)); end = 2; offX = 0f; offY = 0f }

    /** On a printed page. [none] is called when no word is there. */
    fun start(p: Page, at: PointF, none: () -> Unit) { close(); val mine = ++turn; page = p.id; val app = v.context.applicationContext; end = 2; offX = 0f; offY = 0f
        work.execute { val s = runCatching { open(app, p) }.also { android.util.Log.i("AI", "text layer: ${it.getOrNull() != null}") }.onFailure { android.util.Log.i("AI", "no text layer: $it") }.getOrNull(); var use = s; var f = runCatching { s?.pick(at, at) }.getOrNull(); if (f == null) { use = runCatching { seen(app, p) }.getOrNull(); f = use?.pick(at, at) }
            v.post { if (turn != mine) return@post; if (f == null) { end = 0; page = null; none() } else { source = use; show(f); if (end == 0) onText(box()) } } } }

    private fun show(f: Found?) { if (f != null) { found = f; v.redraw(); onShow(true) } }
    fun all() { val s = source ?: return; val mine = turn; val go = { val f = runCatching { s.all() }.getOrNull(); v.post { if (turn == mine && f != null) { show(f); onText(box()) } }; Unit }; if (item != null) go() else work.execute { go() } }

    private var doc: PdfRenderer? = null; private var name = ""
    /** The text that is in the PDF itself: exact, also for formulas and foreign letters. Android offers it from version 15 on. */
    private fun open(app: android.content.Context, p: Page): Source? { if (Build.VERSION.SDK_INT < 35) return null
        if (name != p.pdf) { doc?.close(); doc = null; doc = PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(app, p.pdf!!), ParcelFileDescriptor.MODE_READ_ONLY)); name = p.pdf }; val d = doc!!; val n = p.pdfPage
        return object : Source {
            private fun made(s: android.graphics.pdf.models.selection.PageSelection?, w: Float, h: Float): Found? { val parts = s?.selectedTextContents ?: return null; val text = parts.joinToString("\n") { it.text.trimEnd('\r', '\n') }.trim().replace("\r\n", "\n").replace('\r', '\n'); val lines = parts.flatMap { it.bounds }.map { RectF(it.left / w, it.top / h, it.right / w, it.bottom / h) }.filter { it.width() > 0 && it.height() > 0 }
                return if (text.isEmpty() || lines.isEmpty()) null else Found(text, lines, PointF(lines.first().left, lines.first().bottom), PointF(lines.last().right, lines.last().bottom)) }
            override fun pick(a: PointF, b: PointF): Found? = d.openPage(n).use { q -> val w = q.width.toFloat(); val h = q.height.toFloat(); fun at(o: PointF) = android.graphics.pdf.models.selection.SelectionBoundary(Point((o.x * w).toInt(), (o.y * h).toInt()))
                made(q.selectContent(at(a), at(b)), w, h) }
            override fun all(): Found? = d.openPage(n).use { q -> val t = q.textContents.joinToString("") { it.text }; if (t.isBlank()) null else made(q.selectContent(android.graphics.pdf.models.selection.SelectionBoundary(0), android.graphics.pdf.models.selection.SelectionBoundary(t.length)), q.width.toFloat(), q.height.toFloat()) } } }

    private var read: Pair<String, Source>? = null
    /** The words the tablet reads from the picture of the page, for scans and older tablets. */
    private fun seen(app: android.content.Context, p: Page): Source { val key = "${p.pdf}#${p.pdfPage}"; read?.let { if (it.first == key) return it.second }
        val b = PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(app, p.pdf!!), ParcelFileDescriptor.MODE_READ_ONLY)).use { Pdfs.draw(it, p.pdfPage, RectF(0f, 0f, PAGE_W.toFloat(), p.h.toFloat()), 1.5) }; val words = Reader.words(b); b.recycle()
        val s = object : Source {
            private fun near(o: PointF, far: Float): Int { var best = -1; var d = far; words.forEachIndexed { n, (_, r, _) -> val dx = maxOf(r.left - o.x, 0f, o.x - r.right); val dy = maxOf(r.top - o.y, 0f, o.y - r.bottom) * 3; if (dx + dy < d) { d = dx + dy; best = n } }; return best }
            private fun made(a: Int, b: Int): Found { val t = StringBuilder(); val lines = ArrayList<RectF>(); for (n in a..b) { val (w, r, l) = words[n]; if (n > a) t.append(if (words[n - 1].third != l) "\n" else " "); t.append(w); if (n > a && words[n - 1].third == l) lines.last().union(r) else lines.add(RectF(r)) }; return Found(t.toString(), lines, PointF(lines.first().left, lines.first().bottom), PointF(lines.last().right, lines.last().bottom)) }
            override fun pick(a: PointF, b: PointF): Found? { if (a.x == b.x && a.y == b.y) { val n = near(a, .012f); return if (n < 0) null else made(n, n) }; val p = near(a, 9f); val q = near(b, 9f); return if (p < 0 || q < 0) null else made(minOf(p, q), maxOf(p, q)) }
            override fun all() = if (words.isEmpty()) null else made(0, words.size - 1) }
        read = key to s; return s }

    // ---- where it is on the screen

    private fun frame(): FloatArray? { item?.let { val i = typed ?: return null; val k = v.scene.k(i).toFloat(); return floatArrayOf(v.scene.ox(i).toFloat(), v.scene.oy(i).toFloat(), k, k) }; val p = v.stack?.pages?.find { it.id == page } ?: return null; val s = v.camera.scale
        return floatArrayOf(((v.leftOf(p.id) - (v.camera.x - Big.ZERO)) * s).toFloat(), ((v.topOf(p.id) - (v.camera.y - Big.ZERO)) * s).toFloat(), (PAGE_W * s).toFloat(), (p.h * s).toFloat()) }
    /** The page it is on. */
    val on get() = page ?: typed?.page
    private fun screen(r: RectF, f: FloatArray) = RectF(f[0] + r.left * f[2], f[1] + r.top * f[3], f[0] + r.right * f[2], f[1] + r.bottom * f[3])
    fun lines(): List<RectF> { val f = frame() ?: return emptyList(); return found?.lines?.map { screen(it, f) } ?: emptyList() }
    fun box(): RectF? { val l = lines(); if (l.isEmpty()) return null; val o = RectF(l[0]); l.forEach(o::union); return o }
    private fun hands(): List<PointF>? { val f = frame() ?: return null; val q = found ?: return null; return listOf(q.a, q.b).map { PointF(f[0] + it.x * f[2], f[1] + it.y * f[3]) } }

    /** Handles are dragged; the finger that selected may also just go on. Any other touch ends the selection and is not used up, except a tap. */
    fun touch(e: MotionEvent): Boolean { if (end == 0 && found == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { val h = hands() ?: run { close(); return false }; end = 0; for (n in 1 downTo 0) if (hypot(e.x - h[n].x, e.y - (h[n].y + 9 * dp)) < 25 * dp) { end = n + 1; offX = h[n].x - e.x; offY = h[n].y - 6 * dp - e.y; onText(null); return true }
                if (lines().any { it.inset(-6 * dp, -6 * dp); it.contains(e.x, e.y) }) { end = -1; return true }; close(); return false }
            MotionEvent.ACTION_MOVE -> { if (end <= 0) return end < 0; val f = frame() ?: return true; val q = found ?: return true; val s = source ?: return true; val to = PointF((e.x + offX - f[0]) / f[2], (e.y + offY - f[1]) / f[3]); val fix = if (end == 2) PointF(q.a.x + .002f * (if (item == null) 1 else 0), q.lines.first().centerY()) else PointF(q.b.x - .002f * (if (item == null) 1 else 0), q.lines.last().centerY())
                if (hypot(e.x - lastX, e.y - lastY) < 3 * dp) return true; lastX = e.x; lastY = e.y
                // Crossing over the other end swaps the two.
                val g = { runCatching { s.pick(if (end == 2) fix else to, if (end == 2) to else fix) }.getOrNull() }
                if (item != null) show(g()) else { val mine = turn; val n = ++asked; work.execute { if (n == asked) { val r = g(); v.post { if (turn == mine && n == asked) show(r) } } } }; return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val was = end; end = 0; lastX = -1e6f; if (found != null) { v.post { box()?.let { onText(it) } } }; return was != 0 }
        }
        return end != 0 }
    @Volatile private var asked = 0; private var lastX = -1e6f; private var lastY = 0f
    fun moved() { if (found != null && end == 0) onText(box()) }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun draw(c: Canvas) { if (found == null) return; p.color = 0x593E7BFA; for (r in lines()) c.drawRect(r, p); val h = hands() ?: return; p.color = 0xFF3E7BFA.toInt(); val r = 8.5f * dp
        // Drops hanging from both ends, like everywhere on the tablet.
        for ((n, o) in h.withIndex()) { val d = if (n == 0) -1 else 1; val x = o.x + d * r * .95f; val y = o.y + r; c.drawCircle(x, y, r, p); if (d < 0) c.drawRect(x, o.y, x + r, y, p) else c.drawRect(x - r, o.y, x, y, p) } }
}
