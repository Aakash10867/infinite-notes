package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.hypot

const val LASER_LINE = 0
const val LASER_OUTLINE = 1
const val LASER_DOT = 2

/** Glowing ink for pointing at things. It is never saved: a moment after the pen lifts, it fades away. */
class Laser(c: Context) : View(c) {
    var style = LASER_LINE
    var rainbow = false
    var color = Color.RED

    private val lines = ArrayList<Path>()
    private var x = 0f
    private var y = 0f
    private var touching = false
    private var lifted = 0L
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val colours by lazy { LinearGradient(0f, 0f, 170 * dp, 120 * dp,
        IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360, .9f, 1f)) }, null, Shader.TileMode.REPEAT) }

    fun down(x: Float, y: Float) {
        if (alphaNow() <= 0f || style == LASER_DOT) lines.clear()
        touching = true; this.x = x; this.y = y
        lines.add(Path().apply { moveTo(x, y); lineTo(x + .1f, y) }); invalidate()
    }
    fun move(x: Float, y: Float) {
        val l = lines.lastOrNull() ?: return
        if (hypot(x - this.x, y - this.y) < 1.5f) return
        l.quadTo(this.x, this.y, (x + this.x) / 2, (y + this.y) / 2)
        this.x = x; this.y = y; invalidate()
    }
    fun up() { if (!touching) return; touching = false; lifted = SystemClock.uptimeMillis(); invalidate() }
    fun clear() { lines.clear(); touching = false; invalidate() }

    /** Stays for a second after the last lift, then fades. Drawing again keeps everything lit. */
    private fun alphaNow(): Float = if (touching) 1f else {
        val t = SystemClock.uptimeMillis() - lifted
        if (style == LASER_DOT) 1f - t / 180f else 1f - (t - 1000) / 450f
    }.coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        if (lines.isEmpty()) return
        val a = alphaNow()
        if (a <= 0f) { lines.clear(); return }
        if (a < 1f) c.saveLayerAlpha(null, (a * 255).toInt())
        p.shader = if (rainbow) colours else null
        if (style == LASER_DOT) {
            p.style = Paint.Style.FILL
            for ((r, o) in GLOW) { p.color = tone(o); c.drawCircle(x, y, (r / 2 + 4) * dp, p) }
            p.color = tone(255); c.drawCircle(x, y, 6.5f * dp, p)
            p.shader = null; p.color = Color.WHITE; c.drawCircle(x, y, 2.6f * dp, p)
        } else {
            p.style = Paint.Style.STROKE
            for ((w, o) in GLOW) { p.color = tone(o); p.strokeWidth = w * dp; for (l in lines) c.drawPath(l, p) }
            p.color = tone(255); p.strokeWidth = (if (style == LASER_OUTLINE) 6f else 3.6f) * dp; for (l in lines) c.drawPath(l, p)
            p.shader = null
            p.color = if (style == LASER_OUTLINE) Color.WHITE else 0x73FFFFFF
            p.strokeWidth = (if (style == LASER_OUTLINE) 3f else 1.2f) * dp; for (l in lines) c.drawPath(l, p)
        }
        if (a < 1f) c.restore()
        if (!touching) postInvalidateOnAnimation()
    }

    private fun tone(o: Int) = if (rainbow) Color.argb(o, 255, 255, 255) else (color and 0xFFFFFF) or (o shl 24)

    private companion object { val GLOW = listOf(18f to 20, 14f to 26, 10.5f to 36, 7.5f to 60) }
}
