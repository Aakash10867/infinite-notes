package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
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

enum class Tool { PEN, HIGHLIGHTER, ERASER }

/** The infinite page. The pen writes, fingers move and zoom. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, private val store: Store, private val note: String) :
    FrameLayout(context), InProgressStrokesFinishedListener {

    var tool = Tool.PEN
    var penColor = Color.BLACK
    var penWidth = 4f
    var highlighterColor = Color.YELLOW
    var highlighterWidth = 30f
    var eraserRadius = 20f
    var eraseWhole = false
    var onChange: () -> Unit = {}

    val scene = Scene()
    var camera = Camera.HOME
        private set

    private val dp = resources.displayMetrics.density
    private val dry = Dry(context)
    private val wet = InProgressStrokesView(context)
    private val predictor by lazy { MotionEventPredictor.newInstance(this) }
    private var nextZ = 1.0
    private var loaded = false

    init {
        setBackgroundColor(Color.WHITE)
        addView(dry, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        wet.addFinishedStrokesListener(this)
        wet.eagerInit()
        store.load(note,
            camera = { c -> post { if (c != null) look(c) } },
            batch = { list ->
                list.forEach { Ink.shape(it) }
                post { list.forEach { scene.add(it); nextZ = max(nextZ, it.z + 1) }; look(camera) }
            },
            done = { post { loaded = true; onChange() } })
    }

    private fun look(c: Camera) {
        camera = c
        scene.look(c)
        dry.invalidate()
        onChange()
    }

    // ---------------------------------------------------------------- undo

    private class Edit(val removed: List<Item>, val added: List<Item>)
    private val undos = ArrayDeque<Edit>()
    private val redos = ArrayDeque<Edit>()
    val canUndo get() = undos.isNotEmpty()
    val canRedo get() = redos.isNotEmpty()

    private fun swap(removed: List<Item>, added: List<Item>) {
        removed.forEach(scene::remove)
        added.forEach(scene::add)
        store.apply(note, removed, added)
        dry.invalidate()
        onChange()
    }

    private fun remember(e: Edit) {
        undos.addLast(e)
        if (undos.size > 300) undos.removeFirst()
        redos.clear()
        onChange()
    }

    fun undo() { val e = undos.removeLastOrNull() ?: return; redos.addLast(e); swap(e.added, e.removed) }
    fun redo() { val e = redos.removeLastOrNull() ?: return; undos.addLast(e); swap(e.removed, e.added) }

    // ---------------------------------------------------------------- touch routing

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val type = ev.getToolType(ev.actionIndex)
        if (type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER) pen(ev) else finger(ev)
        return true
    }

    // ---------------------------------------------------------------- pen

    private class Pending(val camera: Camera, val kind: Int, val color: Int, val width: Float)
    private val pending = HashMap<InProgressStrokeId, Pending>()
    private var inkId: InProgressStrokeId? = null
    private var erasing = false
    private var penUpAt = 0L

    private fun wantsErase(ev: MotionEvent) = tool == Tool.ERASER ||
        ev.getToolType(ev.actionIndex) == MotionEvent.TOOL_TYPE_ERASER ||
        ev.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0

    private fun pen(ev: MotionEvent) {
        val i = ev.actionIndex
        val id = ev.getPointerId(i)
        penUpAt = ev.eventTime
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stopMotion()
                fingers = 0
                // Ask for samples as they happen instead of once per screen refresh.
                requestUnbufferedDispatch(ev)
                predictor.record(ev)
                if (wantsErase(ev)) startErase(ev) else startInk(ev, id)
            }
            MotionEvent.ACTION_MOVE -> {
                predictor.record(ev)
                val erase = wantsErase(ev)
                // The S Pen button can be pressed or let go in the middle of a stroke.
                if (erase && inkId != null) { finishInk(ev, id); startErase(ev) }
                else if (!erase && erasing) { endErase(); startInk(ev, id) }
                else if (erasing) moveErase(ev)
                else inkId?.let {
                    val guess = predictor.predict()
                    wet.addToStroke(ev, id, it, guess)
                    guess?.recycle()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (erasing) { moveErase(ev); endErase() } else finishInk(ev, id)
            }
            MotionEvent.ACTION_CANCEL -> {
                if (erasing) endErase()
                inkId?.let { pending.remove(it); wet.cancelStroke(it, ev) }
                inkId = null
            }
        }
    }

    private fun startInk(ev: MotionEvent, id: Int) {
        val high = tool == Tool.HIGHLIGHTER
        val p = Pending(camera, if (high) HIGHLIGHTER else PEN,
            if (high) highlighterColor else penColor, if (high) highlighterWidth else penWidth)
        inkId = wet.startStroke(ev, id, Ink.brush(p.kind, p.color, p.width)).also { pending[it] = p }
    }

    private fun finishInk(ev: MotionEvent, id: Int) {
        inkId?.let { wet.finishStroke(ev, id, it) }
        inkId = null
    }

    /** Live ink is done: hand it to the page in the same frame, so nothing flickers. */
    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        for ((id, s) in strokes) {
            val p = pending.remove(id) ?: continue
            if (s.inputs.size == 0) continue
            val item = Item(UUID.randomUUID().toString(), p.camera.x, p.camera.y, p.camera.scale, nextZ++,
                p.kind, p.color, p.width, Ink.points(s.inputs))
            item.mesh = s; item.detail = 0
            scene.add(item)
            store.apply(note, emptyList(), listOf(item))
            remember(Edit(emptyList(), listOf(item)))
        }
        dry.invalidate()
        wet.removeFinishedStrokes(strokes.keys)
    }

    // ---------------------------------------------------------------- eraser

    private var eraseX = 0f
    private var eraseY = 0f
    private val goneIds = LinkedHashMap<String, Item>()
    private val newIds = LinkedHashMap<String, Item>()

    private fun startErase(ev: MotionEvent) {
        erasing = true
        goneIds.clear(); newIds.clear()
        eraseX = ev.x; eraseY = ev.y
        rub(ev.x, ev.y)
    }

    private fun moveErase(ev: MotionEvent) {
        for (h in 0 until ev.historySize) rub(ev.getHistoricalX(h), ev.getHistoricalY(h))
        rub(ev.x, ev.y)
    }

    private fun rub(x: Float, y: Float) {
        for (i in scene.items.toTypedArray()) {
            val k = scene.k(i)
            // Leave alone ink from far deeper or far shallower levels: you cannot see it here.
            if (k < 0.02 || k > 400 || !scene.visible(i, width.toFloat(), height.toFloat(), eraserRadius)) continue
            val ox = scene.ox(i); val oy = scene.oy(i)
            val ax = ((eraseX - ox) / k).toFloat(); val ay = ((eraseY - oy) / k).toFloat()
            val bx = ((x - ox) / k).toFloat(); val by = ((y - oy) / k).toFloat()
            val r = (eraserRadius / k).toFloat() + i.width * 0.4f
            if (max(ax, bx) < i.left - r || min(ax, bx) > i.right + r ||
                max(ay, by) < i.top - r || min(ay, by) > i.bottom + r) continue
            val pieces = if (eraseWhole) { if (Eraser.hits(i.pts, ax, ay, bx, by, r)) emptyList() else null }
                else Eraser.cut(i.pts, ax, ay, bx, by, r)
            if (pieces == null) continue
            scene.remove(i)
            if (newIds.remove(i.id) == null) goneIds[i.id] = i
            pieces.forEachIndexed { n, p ->
                val piece = Item(UUID.randomUUID().toString(), i.x, i.y, i.scale, i.z + n * 1e-6, i.kind, i.color, i.width, p)
                Ink.shape(piece)
                newIds[piece.id] = piece
                scene.add(piece)
            }
        }
        eraseX = x; eraseY = y
        dry.invalidate()
    }

    private fun endErase() {
        erasing = false
        dry.invalidate()
        if (goneIds.isEmpty()) return
        val e = Edit(goneIds.values.toList(), newIds.values.toList())
        store.apply(note, e.removed, e.added)
        remember(e)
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
            if (inkId != null || erasing || ev.eventTime - penUpAt < 200) return
            before = camera; moved = false; zoomed = false
            downX = ev.x; downY = ev.y
            speed?.recycle(); speed = VelocityTracker.obtain()
            measure(ev, -1)
            fingers = 1
        }
        if (fingers == 0) return
        speed?.addMovement(ev)
        when (a) {
            MotionEvent.ACTION_POINTER_DOWN -> { measure(ev, -1); fingers = ev.pointerCount; moved = true }
            MotionEvent.ACTION_POINTER_UP -> { measure(ev, ev.actionIndex); fingers = ev.pointerCount - 1 }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(ev.x - downX, ev.y - downY) < slop) return
                if (!moved) { moved = true; measure(ev, -1); return }
                val ox = midX; val oy = midY; val os = span
                measure(ev, -1)
                var c = camera.pan((midX - ox).toDouble(), (midY - oy).toDouble())
                if (ev.pointerCount > 1 && os > 20 * dp && span > 20 * dp) {
                    c = c.zoom(midX.toDouble(), midY.toDouble(), (span / os).toDouble())
                    zoomed = true
                }
                look(c)
            }
            MotionEvent.ACTION_UP -> {
                fingers = 0
                if (!moved) tap(ev.x, ev.y) else if (!zoomed) {
                    speed?.computeCurrentVelocity(1000)
                    fling(speed?.xVelocity ?: 0f, speed?.yVelocity ?: 0f)
                }
            }
            // The tablet decided this was a palm: put the page back where it was.
            MotionEvent.ACTION_CANCEL -> { fingers = 0; look(before) }
        }
    }

    private fun measure(ev: MotionEvent, skip: Int) {
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until ev.pointerCount) if (i != skip) { x += ev.getX(i); y += ev.getY(i); n++ }
        midX = x / n; midY = y / n
        var s = 0f
        for (i in 0 until ev.pointerCount) if (i != skip) s += hypot(ev.getX(i) - midX, ev.getY(i) - midY)
        span = 2 * s / n
    }

    private fun tap(x: Float, y: Float) {
        val d = dry.dots.minByOrNull { hypot(it.sx - x, it.sy - y) } ?: return
        if (hypot(d.sx - x, d.sy - y) > 28 * dp) return
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        flyTo(scene.fit(d.items, width.toDouble(), height.toDouble()))
    }

    // ---------------------------------------------------------------- moving the camera

    private var motion: Choreographer.FrameCallback? = null

    private fun stopMotion() { motion?.let { Choreographer.getInstance().removeFrameCallback(it) }; motion = null }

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
            look(camera.pan(vx * (at - done), vy * (at - done)))
            done = at
            hypot(vx, vy) * exp(-4.0 * t) > 15
        }
    }

    private val trail = ArrayDeque<Camera>()
    val canReturn get() = trail.isNotEmpty()

    private fun flyTo(target: Camera, keep: Boolean = true) {
        if (keep) { trail.addLast(camera); if (trail.size > 50) trail.removeFirst() }
        val from = camera
        val secs = Camera.flightMillis(from, target) / 1000.0
        animate { t ->
            val u = (t / secs).coerceAtMost(1.0)
            look(Camera.fly(from, target, width.toDouble(), height.toDouble(), u * u * (3 - 2 * u)))
            u < 1
        }
    }

    fun flyHome() = flyTo(scene.fit(scene.items, width.toDouble(), height.toDouble()))
    fun flyReturn() { trail.removeLastOrNull()?.let { flyTo(it, keep = false) } }

    // ---------------------------------------------------------------- finished ink

    private inner class Dry(context: Context) : View(context) {
        private val renderer = CanvasStrokeRenderer.create()
        private val matrix = Matrix()
        private val grid = Paint().apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 1.6f * dp }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        private var marks = FloatArray(0)
        var dots: List<Dot> = emptyList()

        override fun onDraw(canvas: Canvas) {
            drawGrid(canvas)
            var budget = 6
            // Highlighter goes under the pen, so writing stays dark.
            for (kind in intArrayOf(HIGHLIGHTER, PEN)) for (i in scene.items) {
                if (i.kind != kind || !scene.visible(i, width.toFloat(), height.toFloat())) continue
                val k = scene.k(i)
                if (max(i.right - i.left, i.bottom - i.top) * k < 0.7) continue
                // Diving into the line itself: fade it out, or the screen would just be ink.
                val thick = i.width * k / min(width, height)
                if (thick > 1.2) continue
                val want = Ink.detailFor(k)
                if (want > i.detail && budget > 0) { budget--; Ink.shape(i, want) }
                val stroke = i.mesh as? Stroke ?: continue
                matrix.setScale(k.toFloat(), k.toFloat())
                matrix.postTranslate(scene.ox(i).toFloat(), scene.oy(i).toFloat())
                if (thick > 0.4) canvas.saveLayerAlpha(null, ((1.2 - thick) / 0.8 * 255).toInt())
                canvas.save()
                canvas.concat(matrix)
                renderer.draw(canvas, stroke, matrix)
                canvas.restore()
                if (thick > 0.4) canvas.restore()
            }
            if (budget == 0) postInvalidateOnAnimation()
            dots = scene.dots(width.toFloat(), height.toFloat(), 9 * dp)
            for (d in dots) {
                fill.color = 0x333E7BFA; canvas.drawCircle(d.sx, d.sy, 13 * dp, fill)
                ring.color = 0xFF3E7BFA.toInt(); canvas.drawCircle(d.sx, d.sy, 13 * dp, ring)
                fill.color = 0xFF3E7BFA.toInt(); canvas.drawCircle(d.sx, d.sy, 4 * dp, fill)
            }
            if (erasing) {
                fill.color = 0x22000000; canvas.drawCircle(eraseX, eraseY, eraserRadius, fill)
                ring.color = 0x88000000.toInt(); canvas.drawCircle(eraseX, eraseY, eraserRadius, ring)
            }
        }

        /** Faint dots that keep dividing as you zoom, so you can feel movement on empty paper. */
        private fun drawGrid(canvas: Canvas) {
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
            var n = 0
            for (a in 0 until nx) for (b in 0 until ny) { marks[n++] = x0 + a * gap; marks[n++] = y0 + b * gap }
            grid.color = Color.argb(alpha.toInt(), 0, 0, 0)
            canvas.drawPoints(marks, 0, n, grid)
        }
    }

    fun save() { if (loaded) store.saveCamera(note, camera); store.flush() }

    /** How deep we are, short enough for a small label. */
    fun depth(): String {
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
}
