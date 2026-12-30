package com.aakash.infinitenotes

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.aakash.infinitenotes.core.*
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Draws something detailed once, in software, to be shown as a picture from then on. Shaded and clipped
 * shapes redrawn on every frame are slow, and have frozen one graphics driver outright.
 */
fun still(w: Float, h: Float, draw: (Canvas) -> Unit): Bitmap =
    Bitmap.createBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

private fun View.glide(from: Float, to: Float, ms: Long = 260, step: (Float) -> Unit) =
    ValueAnimator.ofFloat(from, to).apply { duration = ms; interpolator = Ui.EASE; addUpdateListener { step(it.animatedValue as Float); invalidate() }; start() }

/** Minus, a track with a numbered thumb, plus. With [tint] it is an opacity slider in that colour. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Slider(c: Context, value: Int, private var tint: Int? = null, private val changed: (Int) -> Unit) : View(c) {
    fun tone(c: Int) { tint = c; track = null; invalidate() }
    var value = value
        private set
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private var track: Bitmap? = null
    private var grow = 0f
    private var held = 0
    private val l get() = 49.5f * dp
    private val r get() = width - 49.5f * dp
    private fun at(v: Int) = l + 14 * dp + (r - l - 28 * dp) * (v - 1) / 99f

    private fun set(v: Int) { val n = v.coerceIn(1, 100); if (n != value) { value = n; changed(n); invalidate() } }
    private val again = object : Runnable { override fun run() { if (held != 0) { set(value + held); postDelayed(this, 60) } } }

    override fun onDraw(c: Canvas) {
        val tint = tint
        val y = height / 2f
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp
        p.color = if (value > 1) Color.WHITE else 0xFF5A5A5D.toInt(); c.drawLine(15 * dp, y, 32 * dp, y, p)
        val x = width - 23.5f * dp
        p.color = if (value < 100) Color.WHITE else 0xFF5A5A5D.toInt(); c.drawLine(x - 8.5f * dp, y, x + 8.5f * dp, y, p); c.drawLine(x, y - 8.5f * dp, x, y + 8.5f * dp, p)
        p.style = Paint.Style.FILL
        val h = 7 * dp
        if (tint == null) {
            p.color = 0xFF48484A.toInt(); c.drawRoundRect(l, y - h, r, y + h, h, h, p)
            p.color = 0xFF7E7E82.toInt()
            for (i in 0..10) c.drawCircle(l + 14 * dp + (r - l - 28 * dp) * i / 10f, y, (.9f + i * .1f) * dp, p)
        } else {
            val b = track ?: still(r - l, h * 2) { t ->
                val q = Paint(Paint.ANTI_ALIAS_FLAG); val w = r - l
                path.reset(); path.addRoundRect(0f, 0f, w, h * 2, h, h, Path.Direction.CW); t.clipPath(path)
                t.drawColor(0xFF1C1C1D.toInt())
                q.color = 0xFF3A3A3C.toInt(); val s = h * 2 / 3
                var i = 0; while (i * s < w) { for (k in 0..2) if ((i + k) % 2 == 0) t.drawRect(i * s, k * s, i * s + s, k * s + s, q); i++ }
                q.shader = LinearGradient(0f, 0f, w, 0f, tint and 0xFFFFFF, tint or (255 shl 24), Shader.TileMode.CLAMP); t.drawRect(0f, 0f, w, h * 2, q)
            }.also { track = it }
            p.color = Color.WHITE; c.drawBitmap(b, l, y - h, p)
        }
        val rad = (14 + 3 * grow) * dp
        p.color = 0x40000000; c.drawCircle(at(value), y + dp, rad + dp * .6f, p)
        p.color = if (tint == null) 0xFF77777A.toInt() else mix(0xFF6E6E70.toInt(), tint, .2f + .6f * value / 100)
        c.drawCircle(at(value), y, rad, p)
        p.color = if (tint != null && Color.luminance(p.color) > .5f) 0xFF252525.toInt() else Color.WHITE
        p.textSize = 12.5f * dp; p.textAlign = Paint.Align.CENTER; c.drawText("$value", at(value), y + 4.4f * dp, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                held = if (e.x < l - 4 * dp) -1 else if (e.x > r + 4 * dp) 1 else 0
                if (held != 0) { set(value + held); postDelayed(again, 380) } else { drag(e.x); glide(grow, 1f, 140) { grow = it } }
            }
            MotionEvent.ACTION_MOVE -> if (held == 0) drag(e.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (held == 0) glide(grow, 0f, 220) { grow = it }; held = 0; removeCallbacks(again) }
        }
        return true
    }
    private fun drag(x: Float) = set((1 + 99 * (x - l - 14 * dp) / (r - l - 28 * dp)).roundToInt())
}

fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

/** Drawings of the pens, shared by the pen panel, the small bar and the wheel. */
object PenArt {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    /** Fills the current path with [color], lit from the upper left like a round barrel of half-width [w]. */
    private fun solid(c: Canvas, color: Int, w: Float = 9.8f) {
        p.style = Paint.Style.FILL; p.shader = null; p.color = color; c.drawPath(path, p)
        p.color = Color.BLACK
        p.shader = LinearGradient(-w, 0f, w, 0f, intArrayOf(0x4D000000, 0x26000000, 0x24FFFFFF, 0x0DFFFFFF, 0x2E000000), floatArrayOf(0f, .22f, .55f, .78f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(path, p); p.shader = null
    }
    private fun slab(c: Canvas, color: Int, top: Float, bottom: Float, a: Float, b: Float = a) {
        path.reset(); path.moveTo(-a, top); path.lineTo(a, top); path.lineTo(b, bottom); path.lineTo(-b, bottom); path.close(); solid(c, color, maxOf(a, b))
    }

    /** [full]: the pen in use, coloured all the way down. Its tip is at 0,0 and it is about 20 wide. */
    fun draw(c: Canvas, pen: Pen, full: Boolean) {
        val col = pen.color or (255 shl 24); val grey = 0xFF858587.toInt(); val dark = 0xFF6D6D6F.toInt(); val low = 90f; val foot = if (full) col else grey
        // Soft shadow to the left.
        p.style = Paint.Style.FILL; p.shader = LinearGradient(-15f, 0f, -8f, 0f, 0, 0x40000000, Shader.TileMode.CLAMP); c.drawRect(-15f, 42f, -8f, low, p); p.shader = null
        when (pen.tip) {
            FOUNTAIN, CALLIGRAPHY -> {
                path.reset()
                if (pen.tip == FOUNTAIN) { path.moveTo(-.8f, 0f); path.cubicTo(-2f, 13f, -8.8f, 17f, -9f, 25f); path.cubicTo(-9f, 31f, -6.6f, 34f, -6.2f, 39f); path.lineTo(6.2f, 39f); path.cubicTo(6.6f, 34f, 9f, 31f, 9f, 25f); path.cubicTo(8.8f, 17f, 2f, 13f, .8f, 0f) }
                else { path.moveTo(-2.7f, 0f); path.cubicTo(-3f, 8f, -6.6f, 12f, -9f, 15.5f); path.cubicTo(-9f, 23f, -6.8f, 30f, -6.4f, 39f); path.lineTo(6.4f, 39f); path.cubicTo(6.8f, 30f, 9f, 23f, 9f, 15.5f); path.cubicTo(6.6f, 12f, 3f, 8f, 2.7f, 0f) }
                path.close(); solid(c, 0xFFA2A2A4.toInt(), 9f)
                val hole = mix(0xFF1C1C1E.toInt(), col, .8f)
                p.style = Paint.Style.STROKE; p.strokeWidth = .8f; p.color = 0xFF2C2C2E.toInt(); c.drawLine(0f, 0f, 0f, 17f, p)
                p.style = Paint.Style.FILL; p.color = hole; c.drawRoundRect(-1.5f, 16f, 1.5f, 24.5f, 1.3f, 1.3f, p)
                slab(c, 0xFF3A3A3C.toInt(), 38f, 40f, 7.6f, 8f); slab(c, mix(col, 0xFF2A2A2C.toInt(), .08f), 40f, 54f, 8.6f, 9.8f); slab(c, foot, 54f, low, 9.8f)
            }
            PEN -> {
                path.reset(); path.moveTo(-1.6f, 4.5f); path.lineTo(-1.2f, 1f); path.quadTo(0f, -.8f, 1.2f, 1f); path.lineTo(1.6f, 4.5f); path.close(); solid(c, col, 2f)
                slab(c, dark, 4.3f, 9f, 1.7f, 4f); slab(c, 0xFF97979A.toInt(), 9f, 28f, 4.3f, 8.8f); slab(c, grey, 28f, 39.5f, 9f, 9.2f); slab(c, col, 39.5f, 44f, 9.6f); slab(c, col, 44f, 54f, 10.2f); slab(c, foot, 54f, low, 10.2f)
            }
            PENCIL -> {
                path.reset(); path.moveTo(-9.9f, 35.5f); path.lineTo(-1.2f, .8f); path.quadTo(0f, -.8f, 1.2f, .8f); path.lineTo(9.9f, 35.5f); path.lineTo(9.9f, 42f); path.lineTo(-9.9f, 42f); path.close(); solid(c, 0xFFE9CDA2.toInt())
                path.reset(); path.moveTo(-3.1f, 11.8f); path.lineTo(-1.2f, .8f); path.quadTo(0f, -.8f, 1.2f, .8f); path.lineTo(3.1f, 11.8f); path.close(); solid(c, col, 3.2f)
                path.reset(); path.moveTo(-10f, 35.5f); path.quadTo(-6.5f, 31.5f, -4f, 35f); path.quadTo(0f, 31.5f, 4f, 35f); path.quadTo(6.5f, 31.5f, 10f, 35.5f); path.lineTo(10f, 40f); path.lineTo(-10f, 40f); path.close(); solid(c, if (full) col else dark)
                slab(c, col, 39.5f, 54f, 10f); slab(c, if (full) col else dark, 54f, low, 10f)
                p.style = Paint.Style.STROKE; p.strokeWidth = .5f; p.color = 0x30000000; c.drawLine(-4f, 35f, -4f, low, p); c.drawLine(4f, 35f, 4f, low, p)
            }
            BRUSH -> {
                path.reset(); path.moveTo(0f, 0f); path.cubicTo(3f, 7f, 7.6f, 15f, 7.7f, 26f); path.cubicTo(7.7f, 33f, 6f, 36f, 5.8f, 41f); path.lineTo(-5.8f, 41f); path.cubicTo(-6f, 36f, -7.7f, 33f, -7.7f, 26f); path.cubicTo(-7.6f, 15f, -3f, 7f, 0f, 0f); path.close()
                solid(c, grey, 7.7f)
                p.shader = LinearGradient(0f, 16f, 0f, 39f, col, col and 0xFFFFFF, Shader.TileMode.CLAMP); p.style = Paint.Style.FILL; c.drawPath(path, p); p.shader = null
                slab(c, col, 40f, 54f, 7.4f, 9.6f); slab(c, foot, 54f, low, 9.6f, 10.4f)
            }
            HIGHLIGHTER -> {
                path.reset(); path.moveTo(-3.9f, 5f); path.lineTo(3.9f, 0f); path.lineTo(3.9f, 9f); path.lineTo(-3.9f, 9f); path.close(); solid(c, mix(col, 0xFF777779.toInt(), .3f), 4f)
                slab(c, dark, 8.5f, 16f, 4.9f); slab(c, grey, 16f, 34f, 5.2f, 9f); slab(c, dark, 34f, 40f, 10f, 11f); slab(c, mix(col, 0xFF777779.toInt(), .38f), 40f, 54f, 11f); slab(c, if (full) mix(col, 0xFF777779.toInt(), .38f) else grey, 54f, low, 11f)
            }
            else -> {
                path.reset(); path.addRoundRect(-3.9f, 0f, 3.9f, 12f, 3.9f, 3.9f, Path.Direction.CW); solid(c, col, 4f)
                slab(c, dark, 7.5f, 14.5f, 4.9f); slab(c, grey, 14.5f, 33f, 7.2f, 9f); slab(c, dark, 33f, 39f, 10f, 11f); slab(c, col, 39f, 53f, 11f); slab(c, foot, 53f, low, 11f)
            }
        }
    }
}

/** The pens standing side by side. The one in use is taller and shows a sample of its line. */
@SuppressLint("ViewConstructor")
class PenRack(c: Context, private val pens: List<Pen>, var at: Int, allUp: Boolean = false, private val pick: (Int) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val looks = arrayOfNulls<String>(pens.size)
    private val bodies = arrayOfNulls<Bitmap>(pens.size)
    private val fulls = arrayOfNulls<Bitmap>(pens.size)
    private val samples = arrayOfNulls<Bitmap>(pens.size)
    private val up = FloatArray(pens.size) { if (allUp || it == at) 1f else 0f }
    private var downX = 0f
    /** Set to react to holding a pen. */
    var onHold: ((Int) -> Unit)? = null
    private var held = false
    private val hold = Runnable { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); near(downX)?.let { onHold?.invoke(it) } }
    private fun near(at: Float) = pens.indices.filter { pens[it].tip >= 0 }.minByOrNull { abs(x(it) - at) }?.takeIf { abs(x(it) - at) < 34 * dp }
    init { contentDescription = "Pens" }

    private fun x(i: Int) = if (pens.size == 5) (52 + 49.2f * i) * dp else (101.5f + 97.5f * i) * dp

    fun choose(i: Int) {
        if (i == at) return
        val old = at; at = i; pick(i)
        if (old >= 0) glide(up[old], 0f) { up[old] = it }; glide(up[i], 1f, 340) { up[i] = it }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; held = false; if (onHold != null) postDelayed(hold, 450) }
        if (e.actionMasked != MotionEvent.ACTION_DOWN && (e.actionMasked != MotionEvent.ACTION_MOVE || abs(e.x - downX) > 12 * dp)) removeCallbacks(hold)
        if (e.actionMasked == MotionEvent.ACTION_UP && !held && abs(e.x - downX) < 12 * dp) near(e.x)?.let { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); choose(it) }
        return true
    }

    override fun onDraw(c: Canvas) {
        for (i in pens.indices) if (pens[i].tip >= 0) {
            val look = pens[i].text(); val top = height - (66 + 11 * up[i]) * dp
            if (looks[i] != look) {
                looks[i] = look
                bodies[i] = still(34 * dp, 82 * dp) { b -> b.translate(17 * dp, 2 * dp); b.scale(dp, dp); PenArt.draw(b, pens[i], false) }
                fulls[i] = still(34 * dp, 82 * dp) { b -> b.translate(17 * dp, 2 * dp); b.scale(dp, dp); PenArt.draw(b, pens[i], true) }
                samples[i] = still(36 * dp, 36 * dp) { b -> b.translate(0f, 20 * dp); b.scale(dp, dp); sample(b, pens[i]) }
            }
            p.shader = null; p.style = Paint.Style.FILL; p.color = Color.BLACK
            if (up[i] > .02f) { p.alpha = (255 * up[i]).toInt(); c.drawBitmap(samples[i]!!, x(i), top - 20 * dp, p); p.alpha = 255 }
            c.drawBitmap(bodies[i]!!, x(i) - 17 * dp, top - 2 * dp, p)
            if (up[i] > .02f) { p.alpha = (255 * up[i]).toInt(); c.drawBitmap(fulls[i]!!, x(i) - 17 * dp, top - 2 * dp, p); p.alpha = 255 }
        }
        p.style = Paint.Style.FILL; p.shader = null; p.color = 0xFF4A4A4D.toInt(); c.drawRect(0f, height - dp, width.toFloat(), height.toFloat(), p)
    }

    private fun sample(c: Canvas, pen: Pen) {
        p.shader = null; p.color = pen.ink
        if (pen.tip == HIGHLIGHTER) {
            p.style = Paint.Style.FILL; path.reset(); path.moveTo(3f, -9f); path.cubicTo(12f, -14f, 20f, -4f, 31f, -8f); path.lineTo(31f, 10f); path.cubicTo(20f, 14f, 12f, 4f, 3f, 9f); path.close(); c.drawPath(path, p); return
        }
        p.style = Paint.Style.STROKE
        path.reset(); path.moveTo(3f, -4f); path.cubicTo(8f, -11f, 20f, -16f, 25f, -11f); path.cubicTo(28f, -7f, 20f, -4f, 23f, -1.5f); path.cubicTo(25f, 0f, 29f, -1f, 31f, -2f)
        p.strokeWidth = when (pen.tip) { ROUND_HIGHLIGHTER -> 6f; BRUSH -> 3f; CALLIGRAPHY -> 2f; else -> 1.1f }
        val s = p.strokeWidth
        p.pathEffect = when (if (pen.tip.high) TAPERED else pen.line) { DASHED -> DashPathEffect(floatArrayOf(s * 3, s * 3.2f), 0f); DOTTED -> DashPathEffect(floatArrayOf(.01f, s * 2.2f), 0f); else -> null }
        c.drawPath(path, p); p.pathEffect = null
    }
}

/** Solid, tapered, dashed, dotted. Also the three laser styles, which look the same but glow. */
@SuppressLint("ViewConstructor")
class Pills(c: Context, private val order: IntArray, private var on: Int, private val laser: Boolean = false, private val rough: Boolean = false, private val pick: (Int) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private var at = order.indexOf(on).toFloat()
    private val gap get() = (if (laser) 14.5f else 8f) * dp
    private val w get() = (width - gap * (order.size - 1)) / order.size

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        val i = (e.x / (w + gap)).toInt().coerceIn(order.indices)
        if (order[i] != on) { on = order[i]; pick(on); glide(at, i.toFloat()) { at = it } }
        return true
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val y = h / 2
        p.style = Paint.Style.FILL; p.color = 0xFF363638.toInt()
        for (i in order.indices) c.drawRoundRect(i * (w + gap), 0f, i * (w + gap) + w, h, y, y, p)
        p.color = 0xFF565659.toInt(); val x0 = at * (w + gap); c.drawRoundRect(x0, 0f, x0 + w, h, y, y, p)
        for (i in order.indices) {
            val m = i * (w + gap) + w / 2; val r = 17 * dp
            p.color = Color.WHITE
            if (laser) {
                p.style = Paint.Style.STROKE
                for ((s, a) in listOf(11f to 28, 8.5f to 40, 6.5f to 70)) { p.strokeWidth = s * dp; p.alpha = a; if (order[i] == LASER_DOT) c.drawPoint(m, y, p.apply { strokeWidth = (s + 5) * dp }) else c.drawLine(m - r, y, m + r, y, p) }
                p.alpha = 255
                if (order[i] == LASER_DOT) { p.strokeWidth = 2.6f * dp; c.drawCircle(m, y, 4 * dp, p) }
                else { p.strokeWidth = 5.4f * dp; c.drawLine(m - r, y, m + r, y, p); if (order[i] == LASER_OUTLINE) { p.color = 0xFF454548.toInt(); p.strokeWidth = 2.6f * dp; c.drawLine(m - r, y, m + r, y, p) } }
                p.style = Paint.Style.FILL; continue
            }
            p.strokeWidth = 3.6f * dp; p.style = Paint.Style.STROKE
            when (order[i]) {
                SOLID -> c.drawLine(m - r, y, m + r, y, p)
                TAPERED -> { p.style = Paint.Style.FILL; path.reset(); path.moveTo(m - r - dp, y - 1.9f * dp); path.quadTo(m - r - 2.6f * dp, y, m - r - dp, y + 1.9f * dp); path.lineTo(m + r + dp, y + 1.1f * dp); path.quadTo(m + r + 2 * dp, y, m + r + dp, y - 1.1f * dp); path.close(); c.drawPath(path, p) }
                DASHED -> { c.drawLine(m - r + dp, y, m - r + 11 * dp, y, p); c.drawLine(m + r - 11 * dp, y, m + r - dp, y, p) }
                DOTTED -> for (k in -3..3) c.drawPoint(m + k * 5.2f * dp, y, p)
            }
            p.style = Paint.Style.FILL
            // Pencil lines look grainy: rub flecks of the button's own colour over them.
            if (rough) { val rnd = java.util.Random(5); p.color = if (order[i] == on) 0xFF565659.toInt() else 0xFF363638.toInt()
                repeat(120) { c.drawCircle(m - r - 3 * dp + rnd.nextFloat() * (2 * r + 6 * dp), y - 2.2f * dp + rnd.nextFloat() * 4.4f * dp, .45f * dp, p) } }
        }
    }
}

/** Colours to swipe through: recent ones, then three sets. The last circle is the colour in use and opens the full picker. */
@SuppressLint("ViewConstructor")
class ColourPager(c: Context, private var now: Int, recent: List<Int>, private val pick: (Int) -> Unit, start: Int = 1, private val drop: (() -> Unit)? = null, private val more: () -> Unit) : View(c) {
    private val pages = listOf(recent.take(7)) + SETS.map { it.toList() }
    private var at = start.toFloat()
    private val dropper = c.getDrawable(R.drawable.ic_dropper)!!.mutate().apply { setTint(Color.WHITE) }
    private var ring: Bitmap? = null
    private var core: Bitmap? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downX = 0f
    private var from = 0f
    private var sliding = false
    private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val step get() = (width - 58 * dp) / 8.08f
    private fun x(i: Int) = 31 * dp + i * step
    init { contentDescription = "Colours" }

    fun show(color: Int) { now = color; invalidate() }

    override fun onDraw(c: Canvas) {
        val y = 16 * dp; val r = 12 * dp; val room = x(8) - r - 3 * dp
        c.save(); c.clipRect(0f, 0f, room, 34 * dp)
        for ((n, set) in pages.withIndex()) {
            val o = (n - at) * room
            if (abs(o) >= room) continue
            for ((i, k) in set.withIndex()) {
                p.style = Paint.Style.FILL; p.color = k or (255 shl 24); c.drawCircle(x(i) + o, y, r, p)
                if (Color.luminance(k) < .03f) { p.style = Paint.Style.STROKE; p.strokeWidth = dp * .8f; p.color = 0xFF66666A.toInt(); c.drawCircle(x(i) + o, y, r, p) }
                if ((k xor now) and 0xFFFFFF == 0) {
                    p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 2 * dp; p.color = if (Color.luminance(k) > .5f) 0xFF252525.toInt() else Color.WHITE
                    c.drawLine(x(i) + o - 4.6f * dp, y + .3f * dp, x(i) + o - 1.4f * dp, y + 3.6f * dp, p); c.drawLine(x(i) + o - 1.4f * dp, y + 3.6f * dp, x(i) + o + 5 * dp, y - 3.4f * dp, p)
                }
            }
            if (set.isEmpty()) { p.style = Paint.Style.FILL; p.color = 0xFF454548.toInt(); for (i in 0..6) c.drawCircle(x(i) + o, y, 3 * dp, p) }
            if (n == 0) { p.style = Paint.Style.STROKE; p.strokeWidth = dp * .8f; p.color = 0xFF5A5A5E.toInt(); c.drawCircle(x(7) + o, y, r, p)
                dropper.setBounds((x(7) + o - 8 * dp).toInt(), (y - 8 * dp).toInt(), (x(7) + o + 8 * dp).toInt(), (y + 8 * dp).toInt()); dropper.draw(c) }
        }
        c.restore()
        val m = x(8)
        val b = ring ?: still(2 * r + 2, 2 * r + 2) { it.drawCircle(r + 1, r + 1, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = SweepGradient(r + 1, r + 1, RAINBOW, null) }) }.also { ring = it }
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawBitmap(b, m - r - 1, y - r - 1, p)
        if (pages.any { set -> set.any { (it xor now) and 0xFFFFFF == 0 } }) {
            val w = core ?: still(2 * r, 2 * r) { it.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(r, r, r, intArrayOf(Color.WHITE, 0xD0FFFFFF.toInt(), 0x00FFFFFF), floatArrayOf(0f, .25f, .95f), Shader.TileMode.CLAMP) }) }.also { core = it }
            c.drawBitmap(w, m - r, y - r, p)
        } else { p.color = Color.WHITE; c.drawCircle(m, y, 10 * dp, p); p.color = now or (255 shl 24); c.drawCircle(m, y, 8.3f * dp, p) }
        // Beside the recent colours, the last circle is a small grid instead.
        if (at < 1) { val f = ((1 - at) * 255).toInt().coerceIn(0, 255)
            p.style = Paint.Style.FILL; p.color = Ui.PANEL; p.alpha = f; c.drawCircle(m, y, r + dp, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp * .8f; p.color = 0xFF5A5A5E.toInt(); p.alpha = f; c.drawCircle(m, y, r, p); p.style = Paint.Style.FILL
            for (i in 0..5) { p.color = intArrayOf(0xFFFE3636.toInt(), 0xFFFF913C.toInt(), 0xFFF7EB00.toInt(), 0xFF2FEBD2.toInt(), 0xFF3396FE.toInt(), 0xFF9933FF.toInt())[i]; p.alpha = f; c.drawCircle(m + (i % 3 - 1) * 5.6f * dp, y + (i / 3 - .5f) * 6.4f * dp, 2.1f * dp, p) } }
        // Where you are: a clock for the recent colours, then a dot for each set.
        val d = 53 * dp; val s = 19 * dp; val x0 = width / 2f - s * (pages.size - 1) / 2
        for (n in pages.indices) {
            val on = 1 - abs(at - n).coerceAtMost(1f); p.color = mix(0xFF4C4C4F.toInt(), 0xFF9C9C9F.toInt(), on)
            if (n == 0) { c.drawCircle(x0, d, 5.6f * dp, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.3f * dp; p.color = Ui.PANEL; c.drawLine(x0, d, x0, d - 3.2f * dp, p); c.drawLine(x0, d, x0 + 2.8f * dp, d, p); p.style = Paint.Style.FILL }
            else c.drawCircle(x0 + n * s, d, 3.6f * dp, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; from = at; sliding = false; speed?.recycle(); speed = VelocityTracker.obtain().also { it.addMovement(e) } }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (!sliding && abs(e.x - downX) > slop) { sliding = true; parent.requestDisallowInterceptTouchEvent(true) }
                if (sliding) { var q = from - (e.x - downX) / width; if (q < 0) q /= 3; if (q > pages.size - 1) q = pages.size - 1 + (q - pages.size + 1) / 3; at = q; invalidate() }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (sliding) {
                    speed?.computeCurrentVelocity(1000); val v = speed?.xVelocity ?: 0f
                    go(if (v < -300 * dp) from.roundToInt() + 1 else if (v > 300 * dp) from.roundToInt() - 1 else at.roundToInt())
                } else if (e.actionMasked == MotionEvent.ACTION_UP) tap(e.x, e.y)
            }
        }
        return true
    }
    private fun go(n: Int) { glide(at, n.coerceIn(pages.indices).toFloat(), 300) { at = it } }
    private fun tap(tx: Float, ty: Float) {
        if (ty > 36 * dp) { val s = 19 * dp; go(((tx - width / 2f) / s + (pages.size - 1) / 2f).roundToInt()); return }
        val i = ((tx - 31 * dp) / step).roundToInt().coerceIn(0, 8)
        if (i == 8) { more(); return }
        if (i == 7 && at.roundToInt() == 0) { drop?.invoke(); return }
        val k = pages[at.roundToInt()].getOrNull(i) ?: return
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); now = k or (255 shl 24); invalidate(); pick(now)
    }

    companion object {
        val RAINBOW = intArrayOf(0xFFFFB13D.toInt(), 0xFFFF4B4B.toInt(), 0xFFE040E0.toInt(), 0xFF5A48FF.toInt(), 0xFF36B8FF.toInt(), 0xFF8BE86A.toInt(), 0xFFFFE94A.toInt(), 0xFFFFB13D.toInt())
        // The same three sets as Samsung Notes.
        val SETS = arrayOf(
            intArrayOf(0xFFFE3636.toInt(), 0xFFFFCB31.toInt(), 0xFFF7EB00.toInt(), 0xFF2FEBD2.toInt(), 0xFF3396FE.toInt(), 0xFF1547FF.toInt(), 0xFF9933FF.toInt(), 0xFF252525.toInt()),
intArrayOf(0xFFE54D62.toInt(), 0xFFFF8E01.toInt(), 0xFF24BCEB.toInt(), 0xFF786AE5.toInt(), 0xFFFFDA29.toInt(), 0xFF8FD82F.toInt(), 0xFF01BC8F.toInt(), 0xFFEB5CD8.toInt()),
            intArrayOf(0xFFFF0B84.toInt(), 0xFFFE2400.toInt(), 0xFF0DFB05.toInt(), 0xFF0D0EFF.toInt(), 0xFFFF00FE.toInt(), 0xFFFFFF00.toInt(), 0xFF20FFFA.toInt(), 0xFFA82AFF.toInt()))
    }
}
