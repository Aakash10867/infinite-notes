package com.aakash.infinitenotes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.aakash.infinitenotes.core.*
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The sticky note that is open over the page. Pen, highlighter, eraser and keyboard work on it; a touch beside it folds it up again. */
class Memos(private val v: PageView) {
    /** The open note's item; it is replaced by a new one with every change. */
    var open: Item? = null; private set
    var onMenu: (RectF) -> Unit = {}
    private val dp = v.resources.displayMetrics.density
    private enum class Grip { NONE, MOVE, TALL, INK, RUB, TAP }
    private var grip = Grip.NONE; private var downX = 0f; private var downY = 0f; private var dx = 0f; private var dy = 0f
    private var live: Memo? = null; private var lastX = 0f; private var lastY = 0f
    private var typing: Item? = null; private var hidden: Item? = null
    private val memo get() = live ?: open?.let { Extras.memo(it) }
    private val renderer by lazy { CanvasStrokeRenderer.create(Ink.textures) }

    private fun k(i: Item) = v.scene.k(i).toFloat()
    /** Where the open note lies on the screen: hanging from its icon, inside its page. */
    fun box(): RectF? { val i = open ?: return null; val m = memo!!; val k = k(i); val w = m.w * k; val h = m.h * k; val x = v.scene.ox(i).toFloat(); val y = v.scene.oy(i).toFloat(); var l = x + i.pts.x[1] * k / 2 - w / 2; var t = y
        if (v.paged) { val s = v.camera.scale; val a = ((v.leftOf(i.page) - (v.camera.x - Big.ZERO)) * s).toFloat(); val b = a + (PAGE_W * s).toFloat(); val g = (13 * s).toFloat(); l = l.coerceIn(a + g, max(a + g, b - g - w)); val page = v.stack!!.pages.find { it.id == i.page }; if (page != null) { val top = ((v.topOf(i.page) - (v.camera.y - Big.ZERO)) * s).toFloat(); t = t.coerceIn(top, max(top, top + (page.h * s).toFloat() - h)) } }
        return RectF(l + dx, t + dy, l + dx + w, t + dy + h) }

    fun open(i: Item) { v.finishText(); v.unpick(); val again = last?.takeIf { it.born == i.born }; last = null; open = i; live = null; dx = 0f; dy = 0f; move(if (again != null) at else 0f, 1f, Spring.LIVELY); v.redraw(); v.onChange() }
    /** It goes back into its icon. */
    fun close() { val i = open ?: return; if (typing != null) v.finishText(); val now = open ?: i; lastBox = box(); last = now; thrown = false; open = null; live = null; move(at, 0f, Spring.MOVE) { last = null }; v.redraw(); v.onChange() }
    /** Another note is opened: nothing is left to see of this one. */
    fun drop() { motion?.cancel(); motion = null; last = null; if (open != null) { if (typing != null) v.finishText(); open = null; live = null }; at = 1f }

    /** How far the note has come out of its icon, and the one that is on its way back or being thrown away. */
    private var at = 1f; private var motion: android.animation.ValueAnimator? = null; private var last: Item? = null; private var lastBox: RectF? = null; private var thrown = false
    fun holds(i: Item) = open?.id == i.id || last?.id == i.id
    private fun move(from: Float, to: Float, s: Spring, end: () -> Unit = {}) { motion?.cancel(); at = from; motion = android.animation.ValueAnimator.ofFloat(from, to).apply { duration = s.time; interpolator = s; addUpdateListener { at = it.animatedValue as Float; v.redraw() }
        addListener(object : android.animation.AnimatorListenerAdapter() { var off = false; override fun onAnimationCancel(a: android.animation.Animator) { off = true }; override fun onAnimationEnd(a: android.animation.Animator) { if (!off) { motion = null; end(); v.redraw() } } }); start() } }
    /** Something replaced items on the page: Undo, or this note's own change. */
    fun follow(gone: List<Item>, new: List<Item>) { val i = open ?: return; if (gone.none { it.id == i.id }) return; open = new.firstOrNull { it.sticky && it.born == i.born }; live = null; if (open == null) v.onChange() }

    private fun change(m: Memo) { val i = open ?: return; if (i.held) { live = null; v.redraw(); return }; val new = i.with(text = m.text()).also { it.mesh = m }; live = null; v.trade(listOf(i), listOf(new), false) }
    fun tint(n: Int) { memo?.let { change(it.with(tint = n)) } }
    val tint get() = memo?.tint ?: 0
    fun delete() { val i = open ?: return; if (i.held) return; lastBox = box(); last = i; thrown = true; move(1f, 0f, Spring.MOVE) { last = null }; open = null; v.trade(listOf(i), emptyList(), false) }

    /** A new note at this point of the screen, opened at once. */
    fun add(x: Float, y: Float) { v.finishText(); v.unpick(); val s = v.unit; val u = if (v.paged) 1f else (v.width / PAGE_W / s).toFloat(); val side = 49f * u * s.toFloat(); val m = Memo(0, 584f * u * s.toFloat(), 584f * u * s.toFloat(), emptyList()); val (px, py, page) = v.placeAt(x, y, side / s)
        val i = Item(UUID.randomUUID().toString(), px, py, s, v.nextLayer(), STICKY, Color.BLACK, 1f, Points(floatArrayOf(0f, side), floatArrayOf(0f, side), IntArray(2), FloatArray(2) { -1f }, FloatArray(2) { -1f }, FloatArray(2) { -1f }), page, m.text(), System.currentTimeMillis()).also { it.mesh = m }
        v.trade(emptyList(), listOf(i), false); open(i) }

    // ---- touching it

    private fun small(b: RectF) = floatArrayOf(b.right - 69 * dp, b.top + 27 * dp)
    private fun dots(b: RectF) = floatArrayOf(b.right - 28 * dp, b.top + 27 * dp)
    /** True when the touch belongs to the note. Ink itself goes the normal way and comes back through [take]. */
    fun touch(e: MotionEvent, writes: Boolean, erases: Boolean): Boolean { val b = box() ?: return false; val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = x; downY = y; lastX = x; lastY = y; grip = Grip.NONE
                if (!b.contains(x, y)) { if (!open!!.held && b.top - 26 * dp < y && y <= b.top && kotlin.math.abs(x - b.centerX()) < 50 * dp) { grip = Grip.MOVE; return true }; close(); grip = Grip.TAP; downX = -1f; return true }
                if (v.typing && typing != null) v.finishText()
                if (hypot(x - small(b)[0], y - small(b)[1]) < 21 * dp) { close(); downX = -1f; grip = Grip.TAP; return true }
                // Somebody else's note is only read.
                if (open!!.held) { downX = -1f; grip = Grip.TAP; return true }
                if (hypot(x - dots(b)[0], y - dots(b)[1]) < 21 * dp) { downX = -1f; grip = Grip.TAP; val d = dots(b); onMenu(RectF(d[0] - 8 * dp, d[1] - 8 * dp, d[0] + 8 * dp, d[1] + 8 * dp)); return true }
                if (y > b.bottom - 22 * dp && kotlin.math.abs(x - b.centerX()) < 60 * dp) { grip = Grip.TALL; live = memo; return true }
                if (y < b.top + 50 * dp) { grip = Grip.MOVE; return true }
                if (erases) { grip = Grip.RUB; live = memo; rub(x, y); return true }
                if (writes) { grip = Grip.INK; return false }
                grip = Grip.TAP; return true }
            MotionEvent.ACTION_MOVE -> { when (grip) { Grip.INK, Grip.NONE -> return false; Grip.MOVE -> { dx = x - downX; dy = y - downY }; Grip.TALL -> { val m = Extras.memo(open!!); live = m.with(h = (m.h + (y - downY) / k(open!!)).coerceIn(m.w * .3f, m.w * 2.2f)) }; Grip.RUB -> { for (n in 0 until e.historySize) rub(e.getHistoricalX(n), e.getHistoricalY(n)); rub(x, y) }; Grip.TAP -> Unit }; v.redraw(); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { val g = grip; grip = Grip.NONE; when (g) { Grip.INK, Grip.NONE -> return false
                Grip.MOVE -> { val i = open!!; val w = memo!!.w * k(i); val moved = hypot(dx, dy) > 3 * dp; dx = 0f; dy = 0f; if (moved) { val s = v.camera.scale; val (px, py, page) = v.placeAt(b.left + w / 2 - i.pts.x[1] * k(i) / 2, b.top, i.pts.x[1] / i.scale); v.trade(listOf(i), listOf(i.with(x = px, y = py, page = page).also { it.mesh = i.mesh }), false); if (s != v.camera.scale) Unit } }
                Grip.TALL, Grip.RUB -> live?.let { m -> if (m !== Extras.memo(open!!)) change(m) else live = null }
                Grip.TAP -> if (downX >= 0 && v.tool == Tool.TEXT && hypot(x - downX, y - downY) < 12 * dp) write(x, y) }; v.redraw(); return true }
        }
        return grip != Grip.INK && grip != Grip.NONE }

    private fun rub(x: Float, y: Float) { val i = open ?: return; val m = live ?: return; val b = box()!!; val k = k(i); var hit = false; val out = ArrayList<Item>()
        for (q in m.items) { val f = (k / q.scale).toFloat(); val ox = b.left + ((q.x - Big.ZERO) * k).toFloat(); val oy = b.top + ((q.y - Big.ZERO) * k).toFloat(); val r = v.eraserRadius / f + q.width * .4f; val ax = (lastX - ox) / f; val ay = (lastY - oy) / f; val bx = (x - ox) / f; val by = (y - oy) / f
            val left = if (!q.inked || v.eraseHighlighterOnly && !q.kind.high) null else if (v.eraseWhole) (if (Eraser.hits(q.pts, ax, ay, bx, by, r)) emptyList() else null) else Eraser.cut(q.pts, ax, ay, bx, by, r)
            if (left == null) out.add(q) else { hit = true; left.forEachIndexed { n, p -> out.add(Item(UUID.randomUUID().toString(), q.x, q.y, q.scale, q.z + n * 1e-6, q.kind, q.color, q.width, p, null, null, q.born).also(Ink::shape)) } } }
        lastX = x; lastY = y; if (hit) live = m.with(items = out); v.redraw() }

    /** Writing that was just finished over the open note becomes part of it. */
    fun take(q: Item) { val i = open ?: return; val b = box() ?: return; v.scene.place(q); change(memo!!.let { it.with(items = it.items + inside(q, i, b)) }) }
    private fun inside(q: Item, i: Item, b: RectF): Item { val k = k(i).toDouble(); val s = q.scale * k / v.camera.scale
        return Item(UUID.randomUUID().toString(), Big.of((v.scene.ox(q) - b.left) / k), Big.of((v.scene.oy(q) - b.top) / k), s, q.z, q.kind, q.color, q.width, q.pts, null, q.text, q.born).also(Ink::shape) }

    private fun write(x: Float, y: Float) { val i = open ?: return; val b = box()!!; val k = k(i); val hit = memo!!.items.lastOrNull { q -> q.typed && (k / q.scale).toFloat().let { f -> val ox = b.left + ((q.x - Big.ZERO) * k).toFloat(); val oy = b.top + ((q.y - Big.ZERO) * k).toFloat(); x in ox..ox + q.right * f && y in oy..oy + q.bottom * f } }
        val world = if (hit != null) { val s = v.camera.scale * hit.scale / k; Item(UUID.randomUUID().toString(), v.worldX((b.left + (hit.x - Big.ZERO) * k).toFloat()).plus(Big.of(-v.leftOf(i.page))), v.worldY((b.top + (hit.y - Big.ZERO) * k).toFloat()).plus(Big.of(-v.topOf(i.page))), s, hit.z, TEXT, hit.color, hit.width, hit.pts, i.page, hit.text, hit.born) }
            else { val s = v.unit; val size = if (v.paged) (v.textSize * s).toFloat() else v.textSize * .75f * dp; val f = (v.camera.scale / s).toFloat(); val line = size * 1.35f; val ox = max(b.left + 14 * dp, min(x, b.right - 90 * dp)); v.typed("", v.worldX(ox).plus(Big.of(-v.leftOf(i.page))), v.worldY(y - line * f * .6f).plus(Big.of(-v.topOf(i.page))), s, size, (b.right - 14 * dp - ox) / f, line, i.page) }
        hidden = hit; typing = world
        v.typeIn(world) { t -> val old = hidden; typing = null; hidden = null; val now = memo; if (open != null && now != null && (old != null || t.isNotEmpty()) && t != old?.text) { val r = box()!!; val new = if (t.isEmpty()) null else world.with(text = t, pts = Points(world.pts.x, floatArrayOf(0f, Type.tall(t, world.width, world.pts.x[1], world.pts.y[2]), world.pts.y[2]), world.pts.t, world.pts.pressure, world.pts.tilt, world.pts.orient)).let { v.scene.place(it); inside(it, open!!, r) }
            change(now.with(items = now.items.filter { it !== old } + listOfNotNull(new))) }; v.redraw() } }

    // ---- drawing it

    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val m = android.graphics.Matrix()
    fun draw(c: Canvas) {
        last?.let { i -> val b = lastBox ?: return@let; v.scene.place(i); val q = at.coerceIn(0f, 1f)
            // Thrown away it shrinks where it is; closed it goes back to where it came from.
            if (thrown) { c.saveLayerAlpha(null, (q * 255).toInt()); val s = .7f + .3f * q; c.scale(s, s, b.centerX(), b.centerY()); sheet(c, i, Extras.memo(i), b); c.restore() } else from(c, i, Extras.memo(i), b) }
        val i = open ?: return; val b = box() ?: return; if (motion != null) from(c, i, memo!!, b) else sheet(c, i, memo!!, b) }
    /** Between the icon and the full note: the one turns into the other. */
    private fun from(c: Canvas, i: Item, m: Memo, b: RectF) { val k = k(i); val x = v.scene.ox(i).toFloat(); val y = v.scene.oy(i).toFloat(); val s = i.pts.x[1] * k; fun mix(a: Float, z: Float): Float { return a + (z - a) * at }; val l = mix(x, b.left); val t = mix(y, b.top); val sx = mix(s / b.width(), 1f).coerceAtLeast(.01f); val sy = mix(s / b.height(), 1f).coerceAtLeast(.01f); val seen = (at * 3.2f).coerceIn(0f, 1f)
        if (seen < 1f) { c.saveLayerAlpha(null, ((1 - seen) * 255).toInt()); Extras.icon(c, i, x, y, k); c.restore() }
        c.saveLayerAlpha(null, (seen * 255).toInt()); c.translate(l, t); c.scale(sx, sy); c.translate(-b.left, -b.top); sheet(c, i, m, b); c.restore() }
    private fun sheet(c: Canvas, i: Item, memo: Memo, b: RectF) { val k = k(i); val tint = Memo.TINTS[memo.tint.coerceIn(0, 3)]
        p.style = Paint.Style.FILL; p.color = 0x22000000; c.drawRect(b.left, b.top + 3 * dp, b.right + 1 * dp, b.bottom + 4 * dp, p); p.color = tint; c.drawRect(b, p)
        c.save(); c.clipRect(b); contents(c, memo, b.left, b.top, k, hidden); c.restore()
        // The strip of tape it hangs from.
        val x = b.centerX(); val y = b.top; p.color = 0xFFECA294.toInt(); c.drawPath(Path().apply { moveTo(x - 34 * dp, y + 5 * dp); quadTo(x - 2 * dp, y - 8 * dp, x + 19 * dp, y - 25 * dp); lineTo(x + 34 * dp, y + 1 * dp); quadTo(x + 9 * dp, y + 22 * dp, x - 20 * dp, y + 31 * dp); close() }, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.7f * dp; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = 0xFF1C1C1E.toInt(); val (sx, sy) = small(b).let { it[0] to it[1] }
        for (d in floatArrayOf(1f, -1f)) { val q = d * dp; c.drawLine(sx + 8 * q, sy - 8 * q, sx + 1.8f * q, sy - 1.8f * q, p); c.drawLine(sx + 1.8f * q, sy - 1.8f * q, sx + 7 * q, sy - 1.8f * q, p); c.drawLine(sx + 1.8f * q, sy - 1.8f * q, sx + 1.8f * q, sy - 7 * q, p) }
        p.style = Paint.Style.FILL; val (ox, oy) = dots(b).let { it[0] to it[1] }; for (n in -1..1) c.drawCircle(ox, oy + n * 6.3f * dp, 1.7f * dp, p)
        p.color = 0xFF9C9C9E.toInt(); c.drawRoundRect(x - 13 * dp, b.bottom - 9 * dp, x + 13 * dp, b.bottom - 4.6f * dp, 2.2f * dp, 2.2f * dp, p) }
    private fun contents(c: Canvas, memo: Memo, x: Float, y: Float, k: Float, skip: Item?) { for (high in booleanArrayOf(true, false)) for (q in memo.items) { if (q.kind.high != high || q === skip) continue; val f = (k / q.scale).toFloat(); val ox = x + ((q.x - Big.ZERO) * k).toFloat(); val oy = y + ((q.y - Big.ZERO) * k).toFloat()
        if (q.typed) { Type.draw(c, q, ox, oy, f); continue }; if (q.mesh == null) Ink.shape(q); val s = q.mesh as? Stroke ?: continue; m.setScale(f, f); m.postTranslate(ox, oy); c.save(); c.concat(m); renderer.draw(c, s, m); c.restore() } }
}
