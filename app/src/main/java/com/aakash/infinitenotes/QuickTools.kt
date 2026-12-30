package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.aakash.infinitenotes.core.high
import kotlin.math.abs
import kotlin.math.hypot

/** What the small tool windows can ask for. */
interface PenDesk {
    val current: Pen
    val saved: List<Pen>
    val undoable: Boolean
    val redoable: Boolean
    fun undoIt()
    fun redoIt()
    /** Takes the next pen in the row, or the next saved one. */
    fun step(by: Int, among: Boolean)
    fun openPens(anchor: View, saved: Boolean)
    fun openColours(anchor: View)
    fun openSize(anchor: View)
}

private const val INKY = 0xFFD8D8DA.toInt()

/** The pen panel shrunk to a narrow bar at the edge. Drag it up, down or across to the other side. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PenBar(c: Context, private val desk: PenDesk, private val closed: () -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val star = c.getDrawable(R.drawable.ic_pen_star)!!.mutate().apply { setTint(Color.WHITE) }
    private var art: Bitmap? = null
    private var look = ""
    private var dx = 0f; private var dy = 0f; private var sx = 0f; private var sy = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    init { contentDescription = "Pen bar"; elevation = 6 * dp; background = Ui.round(Ui.PANEL, 26 * dp) }

    override fun onDraw(c: Canvas) {
        val m = width / 2f; val pen = desk.current
        star.setBounds((m - 11 * dp).toInt(), (15 * dp).toInt(), (m + 11 * dp).toInt(), (37 * dp).toInt()); star.draw(c)
        if (look != pen.text()) { look = pen.text(); val k = .56f * dp
            art = still(40 * dp, 26 * dp) { b -> b.translate(38 * dp, 13 * dp); b.rotate(90f); b.scale(k, k); PenArt.draw(b, pen, false) } }
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawBitmap(art!!, 6 * dp, 70 * dp, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp; p.color = 0xFF77777A.toInt(); c.drawLine(6.5f * dp, 70 * dp, 6.5f * dp, 96 * dp, p); c.drawLine(m - 10 * dp, 215 * dp, m + 10 * dp, 215 * dp, p)
        p.style = Paint.Style.FILL; p.color = pen.color; c.drawCircle(m, 136 * dp, 13 * dp, p); rim(c, p, pen.color, m, 136 * dp, 13 * dp)
        p.color = 0xFF858588.toInt(); c.drawCircle(m, 181 * dp, 13.5f * dp, p)
        p.color = pen.color; c.drawCircle(m, 181 * dp, dot(pen) * dp, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dp; p.color = Color.WHITE
        c.drawLine(m - 5 * dp, 233 * dp, m + 5 * dp, 243 * dp, p); c.drawLine(m + 5 * dp, 233 * dp, m - 5 * dp, 243 * dp, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val host = parent as View
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = translationX; sy = translationY; dragging = false; animate().cancel() }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(e.rawX - dx, e.rawY - dy) > slop) dragging = true
                if (dragging) { translationX = sx + e.rawX - dx; translationY = sy + e.rawY - dy }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> if (dragging) {
                val right = x + width / 2 > host.width / 2
                animate().translationX(if (right) (host.width - width).toFloat() - left else -left.toFloat()).translationY((y.coerceIn(0f, (host.height - height).toFloat())) - top).setDuration(300).setInterpolator(Ui.BOUNCE).start()
            } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                val y = e.y / dp
                if (y < 52) desk.openPens(this, true) else if (y < 112) desk.openPens(this, false) else if (y < 159) desk.openColours(this) else if (y < 208) desk.openSize(this) else closed()
            }
        }
        return true
    }
}

/** Dark colours get a thin rim, or they would vanish on the dark bar. */
private fun View.rim(c: Canvas, p: Paint, color: Int, x: Float, y: Float, r: Float) { if (Color.luminance(color) < .06f) { p.style = Paint.Style.STROKE; p.strokeWidth = dp * .8f; p.color = 0xFF77777A.toInt(); c.drawCircle(x, y, r, p); p.style = Paint.Style.FILL } }

private fun dot(pen: Pen) = (if (pen.tip.high) 2f + pen.size * .09f else 1.6f + pen.size * .085f).coerceAtMost(11f)

/** Quick tools: a wheel at the pen's tip with the pen, its colour and thickness, undo and redo. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Wheel(c: Context, private val desk: PenDesk) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun icon(id: Int) = context.getDrawable(id)!!.mutate()
    private val undo = icon(R.drawable.ic_undo2); private val redo = icon(R.drawable.ic_redo2)
    private val star = icon(R.drawable.ic_pen_star); private val plain = icon(R.drawable.ic_pen)
    private var among = false
    private var art: Bitmap? = null
    private var look = ""
    private var slide = 0f
    private var downX = 0f
    private var downY = 0f
    init { contentDescription = "Quick tools" }

    fun open(host: FrameLayout, x: Float, y: Float) {
        val s = px(SIZE)
        host.addView(this, FrameLayout.LayoutParams(s, s).apply {
            leftMargin = (x - s / 2).toInt().coerceIn(px(4), maxOf(px(4), host.width - s - px(4))); topMargin = (y - s / 2).toInt().coerceIn(px(4), maxOf(px(4), host.height - s - px(4))) })
        elevation = 16 * dp; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setOval(0, 0, v.width, v.height) }
        scaleX = .5f; scaleY = .5f; alpha = 0f
        animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(Ui.BOUNCE).start()
    }
    var closing = false
        private set
    fun close() {
        if (closing) return
        closing = true
        animate().scaleX(.7f).scaleY(.7f).alpha(0f).setDuration(150).setInterpolator(Ui.EASE).withEndAction { (parent as? FrameLayout)?.removeView(this) }.start()
    }

    private fun put(c: Canvas, d: android.graphics.drawable.Drawable, x: Float, y: Float, r: Float, color: Int) { d.setTint(color); d.setBounds((x - r).toInt(), (y - r).toInt(), (x + r).toInt(), (y + r).toInt()); d.draw(c) }

    override fun onDraw(c: Canvas) {
        val m = width / 2f; val pen = desk.current
        p.style = Paint.Style.FILL; p.color = 0xFF252527.toInt(); c.drawCircle(m, m, m, p)
        p.color = 0xFF1B1B1C.toInt(); c.drawCircle(m, m, 50 * dp, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = .7f * dp; p.color = 0xFF48484A.toInt(); c.drawCircle(m, m, 50 * dp, p)
        put(c, undo, m - 51 * dp, m - 51 * dp, 12 * dp, if (desk.undoable) INKY else 0xFF59595C.toInt()); put(c, redo, m + 51 * dp, m - 51 * dp, 12 * dp, if (desk.redoable) INKY else 0xFF59595C.toInt())
        p.style = Paint.Style.FILL; p.color = 0xFF39393B.toInt(); c.drawCircle(m - 73 * dp, m, 17 * dp, p)
        p.color = pen.color; c.drawCircle(m - 73 * dp, m, dot(pen) * dp, p); c.drawCircle(m + 73 * dp, m, 13 * dp, p); rim(c, p, pen.color, m + 73 * dp, m, 13 * dp)
        if (look != pen.text()) { look = pen.text(); val k = 1.42f * dp
            art = still(36 * dp, 120 * dp) { b -> b.translate(18 * dp, 2 * dp); b.scale(k, k); PenArt.draw(b, pen, false) } }
        p.color = Color.BLACK; p.alpha = (255 * (1 - abs(slide) / (60 * dp)).coerceIn(0f, 1f)).toInt(); c.drawBitmap(art!!, m - 18 * dp + slide, m - 69 * dp, p); p.alpha = 255
        // The switch between all pens and saved pens sits on the pen's foot.
        p.color = 0xFF3A3A3C.toInt(); c.drawRoundRect(m - 45 * dp, m + 50 * dp, m + 45 * dp, m + 88 * dp, 19 * dp, 19 * dp, p)
        p.color = 0xFF535356.toInt(); val k = m + (if (among) -26 else 26) * dp; c.drawCircle(k, m + 69 * dp, 19 * dp, p)
        put(c, star, m - 26 * dp, m + 69 * dp, 10 * dp, if (among) INKY else 0xFF77777A.toInt()); put(c, plain, m + 26 * dp, m + 69 * dp, 10 * dp, if (among) 0xFF77777A.toInt() else INKY)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val m = width / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_MOVE -> if (hypot(downX - m, downY - m) < 50 * dp) { slide = e.x - downX; invalidate() }
            MotionEvent.ACTION_CANCEL -> { slide = 0f; invalidate() }
            MotionEvent.ACTION_UP -> {
                val x = (e.x - m) / dp; val y = (e.y - m) / dp; val far = e.x - downX
                slide = 0f
                if (abs(far) > 24 * dp && hypot(downX - m, downY - m) < 50 * dp) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); desk.step(if (far < 0) 1 else -1, among) }
                else if (y > 49 && abs(x) < 47) { among = x < 0; if (among && desk.saved.isNotEmpty()) desk.step(0, true) }
                else if (hypot(x, y) < 50) desk.openPens(this, among)
                else if (y < -30) { if (x < 0) desk.undoIt() else desk.redoIt() }
                else if (x < -50) desk.openSize(this) else if (x > 50) desk.openColours(this)
                invalidate()
            }
        }
        return true
    }
    companion object { const val SIZE = 191 }
}

/** Zoom level with a button that fits the page. Shows itself while you zoom. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ZoomPill(c: Context, private val fit: () -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val r = RectF(); private val path = Path()
    private var text = ""
    private var on = false
    init { contentDescription = "Fit page"; background = Ui.ripple(Ui.round(Ui.STRIP, 22 * dp), 22 * dp); elevation = 3 * dp; alpha = 0f; visibility = INVISIBLE; springy(.94f); setOnClickListener { fit() } }
    private val leave = Runnable { set(false) }

    private fun set(show: Boolean) {
        if (on == show) return
        on = show
        if (show) visibility = VISIBLE
        animate().alpha(if (show) 1f else 0f).translationY(if (show) 0f else -8 * dp).setDuration(180).setInterpolator(Ui.EASE).withEndAction { if (!on) visibility = INVISIBLE }.start()
    }
    /** [stay]: keep showing until the page fits again, instead of leaving after a moment. */
    fun show(t: String, stay: Boolean) { removeCallbacks(leave); if (t != text) { text = t; invalidate() }; set(true); if (!stay) postDelayed(leave, 2500) }
    fun hide(now: Boolean = false) { removeCallbacks(leave); if (now) { animate().cancel(); on = false; alpha = 0f; visibility = INVISIBLE } else if (on) postDelayed(leave, 500) }

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        p.style = Paint.Style.FILL; p.color = 0xFFF5F5F5.toInt(); p.textSize = 17 * dp; p.textAlign = Paint.Align.CENTER; c.drawText(text, 29.5f * dp, y + 6 * dp, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = .8f * dp; p.color = 0xFFB0B0B2.toInt(); c.drawLine(53 * dp, y - 8.5f * dp, 53 * dp, y + 8.5f * dp, p)
        val x = 72 * dp; val s = 8.2f * dp
        p.color = Color.WHITE; p.strokeWidth = 1.5f * dp; r.set(x - s, y - s, x + s, y + s); c.drawRoundRect(r, 2 * dp, 2 * dp, p)
        val a = 4.3f * dp; val b = 4 * dp; path.reset()
        path.moveTo(x - a, y + a); path.lineTo(x + a, y - a); path.moveTo(x + a - b, y - a); path.lineTo(x + a, y - a); path.lineTo(x + a, y - a + b); path.moveTo(x - a + b, y + a); path.lineTo(x - a, y + a); path.lineTo(x - a, y + a - b)
        c.drawPath(path, p)
    }
}
