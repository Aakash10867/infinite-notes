package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.aakash.infinitenotes.core.Graph
import kotlin.math.abs
import kotlin.math.hypot

/** A graph to play with: two fingers zoom, one moves it, and a finger on a curve reads its values. */
@SuppressLint("ViewConstructor")
class GraphView(c: Context, private val g: Graph) : View(c) {
    private var x0 = g.from; private var x1 = g.to; private var y0 = 0.0; private var y1 = 1.0
    private var lines: List<List<DoubleArray>> = emptyList(); private var marks: List<Graph.Mark> = emptyList()
    /** The curve being read, and where. */
    private var on = -1; private var at = 0.0; private var mark: Graph.Mark? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }; private val path = Path()
    init { home(); contentDescription = "Graph ${g.title}"; background = Ui.round(0xFF1E1E21.toInt(), 14 * dp); clipToOutline = true }

    fun home() { x0 = g.from; x1 = g.to; g.tall(x0, x1).let { y0 = it.first; y1 = it.second }; on = -1; mark = null; settle() }
    /** A slider moved: the frame stays, so that the change can be seen. */
    fun moved() { lines = g.curves.map { g.trace(it, x0, x1, y0, y1) }; marks = emptyList(); mark = null; invalidate() }
    fun settle() { moved(); marks = g.marks(x0, x1, y0, y1); invalidate() }

    private fun sx(x: Double, w: Int) = ((x - x0) / (x1 - x0) * w).toFloat(); private fun sy(y: Double, h: Int) = ((y1 - y) / (y1 - y0) * h).toFloat()
    private fun tone(n: Int, light: Boolean) = (if (light) LIGHT else DARK)[n % DARK.size]
    override fun onDraw(c: Canvas) = draw(c, width, height, dp, false)

    private fun draw(c: Canvas, w: Int, h: Int, d: Float, light: Boolean) {
        val soft = if (light) 0xFFE3E5EA.toInt() else 0xFF2C2C31.toInt(); val axis = if (light) 0xFF7A7D85.toInt() else 0xFF77777E.toInt(); val word = if (light) 0xFF55585F.toInt() else 0xFF9A9AA0.toInt(); p.textSize = 11 * d; p.style = Paint.Style.FILL
        val tx = Graph.ticks(x0, x1, (w / (62 * d)).toInt().coerceAtLeast(2)); val ty = Graph.ticks(y0, y1, (h / (44 * d)).toInt().coerceAtLeast(2)); p.strokeWidth = d
        p.color = soft; for (t in tx) c.drawLine(sx(t, w), 0f, sx(t, w), h.toFloat(), p); for (t in ty) c.drawLine(0f, sy(t, h), w.toFloat(), sy(t, h), p)
        val ax = sy(0.0, h).coerceIn(0f, h - 1f); val ay = sx(0.0, w).coerceIn(0f, w - 1f); p.color = axis; p.strokeWidth = 1.5f * d; c.drawLine(0f, ax, w.toFloat(), ax, p); c.drawLine(ay, 0f, ay, h.toFloat(), p)
        p.color = word; val under = if (ax < h - 20 * d) ax + 13 * d else ax - 5 * d
        for (t in tx) if (t != 0.0 && sx(t, w) in 12 * d..w - 16 * d) { val s = Graph.say(t, x1 - x0); c.drawText(s, sx(t, w) - p.measureText(s) / 2, under, p) }
        for (t in ty) if (t != 0.0 && sy(t, h) in 14 * d..h - 8 * d) { val s = Graph.say(t, y1 - y0); val q = p.measureText(s); c.drawText(s, if (ay > q + 8 * d) ay - q - 5 * d else ay + 5 * d, sy(t, h) + 4 * d, p) }
        p.textSize = 12 * d; c.drawText(g.xName, w - p.measureText(g.xName) - 8 * d, if (ax > 34 * d) ax - 8 * d else ax + 30 * d, p); c.drawText(g.yName, if (ay < w * .6f) ay + 8 * d else ay - p.measureText(g.yName) - 8 * d, 15 * d, p)
        for ((n, l) in lines.withIndex()) { p.style = Paint.Style.STROKE; p.strokeWidth = (if (n == on) 3.2f else 2.4f) * d; p.color = tone(n, light); path.reset(); for (s in l) { path.moveTo(sx(s[0], w), sy(s[1], h)); for (k in 2 until s.size step 2) path.lineTo(sx(s[k], w), sy(s[k + 1], h)) }; c.drawPath(path, p) }
        p.style = Paint.Style.FILL; if (!light) for (m in marks) { p.color = 0xFF1E1E21.toInt(); c.drawCircle(sx(m.x, w), sy(m.y, h), 4.6f * d, p); p.color = 0xFFC9C9CF.toInt(); c.drawCircle(sx(m.x, w), sy(m.y, h), 3 * d, p) }
        p.textSize = 12.5f * d; for (q in g.dots) { val (x, y) = g.at(q); if (!x.isFinite() || !y.isFinite()) continue; p.color = if (light) 0xFFC2410C.toInt() else 0xFFFFB454.toInt(); c.drawCircle(sx(x, w), sy(y, h), 4.6f * d, p); val t = p.measureText(q.name); c.drawText(q.name, (sx(x, w) + 8 * d).let { if (it + t > w - 4 * d) it - t - 16 * d else it }, (sy(y, h) - 8 * d).coerceAtLeast(26 * d), p) }
        // Names of the curves, when there is more than one.
        if (g.curves.size > 1) { var y = h - 10 * d - (g.curves.size - 1) * 17 * d; val far = g.curves.maxOf { p.measureText(it.name) } + 30 * d; p.color = if (light) 0xE6FFFFFF.toInt() else 0xD91E1E21.toInt(); c.drawRoundRect(5 * d, y - 15 * d, 5 * d + far, h - 3 * d, 7 * d, 7 * d, p); for ((n, k) in g.curves.withIndex()) { p.color = tone(n, light); c.drawCircle(15 * d, y - 4.5f * d, 4 * d, p); p.color = if (light) 0xFF333333.toInt() else 0xFFDCDCE0.toInt(); c.drawText(k.name, 24 * d, y, p); y += 17 * d } }
        val k = g.curves.getOrNull(on); if (k != null && !light) { val x = mark?.x ?: at; val y = mark?.y ?: g.y(k, x); if (y.isFinite()) { val a = sx(x, w); val b = sy(y, h).coerceIn(0f, h.toFloat()); p.color = 0x66FFFFFF; p.style = Paint.Style.STROKE; p.strokeWidth = d; p.pathEffect = DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f); c.drawLine(a, b, a, ax, p); c.drawLine(a, b, ay, b, p); p.pathEffect = null; p.style = Paint.Style.FILL
            p.color = Color.WHITE; c.drawCircle(a, b, 6 * d, p); p.color = tone(on, false); c.drawCircle(a, b, 4.2f * d, p); p.textSize = 13 * d; val s = (mark?.let { "${it.what}  " } ?: "") + "${Graph.say(x, x1 - x0)},  ${Graph.say(y, y1 - y0)}"; val t = p.measureText(s); val l = (a - t / 2 - 9 * d).coerceIn(4 * d, w - t - 22 * d); val top = if (b > 46 * d) b - 42 * d else b + 14 * d
            p.color = 0xFF3A3A40.toInt(); c.drawRoundRect(l, top, l + t + 18 * d, top + 27 * d, 9 * d, 9 * d, p); p.color = Color.WHITE; c.drawText(s, l + 9 * d, top + 18 * d, p) } }
    }
    /** For the page: on white, as large as it prints well. */
    fun picture(): Bitmap { val w = 1400; val h = 1400 * height.coerceAtLeast(1) / width.coerceAtLeast(1); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(Color.WHITE); draw(c, w, h, w / 420f, true); return b }

    private var fx = 0f; private var fy = 0f; private var pointer = -1
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(s: ScaleGestureDetector): Boolean { val k = 1 / s.scaleFactor; val cx = x0 + (x1 - x0) * s.focusX / width; val cy = y1 - (y1 - y0) * s.focusY / height; if ((x1 - x0) * k !in 1e-6..1e9) return true; x0 = cx + (x0 - cx) * k; x1 = cx + (x1 - cx) * k; y0 = cy + (y0 - cy) * k; y1 = cy + (y1 - cy) * k; moved(); return true } })
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); fx = e.x; fy = e.y; pointer = e.getPointerId(0); val near = near(e.x, e.y); on = near; if (near >= 0) read(e.x, e.y) else mark = null; invalidate() }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && e.getPointerId(0) == pointer && !pinch.isInProgress) { if (on >= 0) read(e.x, e.y) else { val dx = (x1 - x0) * (fx - e.x) / width; val dy = (y1 - y0) * (e.y - fy) / height; x0 += dx; x1 += dx; y0 += dy; y1 += dy; fx = e.x; fy = e.y; moved() } } else { fx = e.x; fy = e.y; pointer = e.getPointerId(0) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (on < 0) settle()
        }
        return true
    }
    private fun near(x: Float, y: Float): Int { val u = x0 + (x1 - x0) * x / width; return g.curves.indices.filter { g.curves[it].way == Graph.Way.PLAIN }.map { it to g.y(g.curves[it], u) }.filter { it.second.isFinite() }.map { (n, v) -> n to abs(sy(v, height) - y) }.filter { it.second < 30 * dp }.minByOrNull { it.second }?.first ?: -1 }
    private fun read(x: Float, y: Float) { at = x0 + (x1 - x0) * x.coerceIn(0f, width.toFloat()) / width; val v = g.y(g.curves[on], at); mark = if (!v.isFinite()) null else marks.filter { hypot(sx(it.x, width) - x, sy(it.y, height) - sy(v, height)) < 13 * dp }.minByOrNull { abs(it.x - at) }; invalidate() }

    companion object { private val DARK = intArrayOf(0xFF6EA0FF.toInt(), 0xFFFFA45C.toInt(), 0xFF5CC46B.toInt(), 0xFFFF7D9C.toInt(), 0xFFB79CFF.toInt(), 0xFF4FD0D0.toInt()); private val LIGHT = intArrayOf(0xFF2F62E0.toInt(), 0xFFD9661A.toInt(), 0xFF22863A.toInt(), 0xFFC42D57.toInt(), 0xFF7046D6.toInt(), 0xFF12838A.toInt()) }
}
