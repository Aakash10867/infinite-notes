package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.widget.ImageView
import kotlin.math.sin

/** A cloud with a ring around it: how much has arrived, or that something is going on. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class CloudView(c: Context, icon: Int, tone: Int, private val track: Int, private val width: Float = 2f) : ImageView(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }; private var shown = 0f; private var ring = 0f; private var began = SystemClock.uptimeMillis()
    /** 0 to 1; below zero it only turns; null for no ring. */
    var part: Float? = null; set(v) { if (v != field) { if (field == null) { began = SystemClock.uptimeMillis(); shown = v?.coerceAtLeast(0f) ?: 0f }; field = v; invalidate() } }
    init { setImageResource(icon); tint(tone) }
    fun tint(t: Int) { imageTintList = ColorStateList.valueOf(t) }
    fun icon(r: Int) { if (tag != r) { tag = r; setImageResource(r) } }
    override fun onDraw(c: Canvas) { super.onDraw(c); val to = if (part == null) 0f else 1f; ring += (to - ring) * .2f; if (ring < .02f && to == 0f) { ring = 0f; return }
        val v = part ?: 1f; if (v >= 0) shown += (v - shown) * .18f; val w = width * resources.displayMetrics.density; val r = minOf(getWidth(), height) / 2f - w; val x = getWidth() / 2f; val y = height / 2f; p.strokeWidth = w
        p.color = track; p.alpha = (p.alpha * ring).toInt(); c.drawCircle(x, y, r, p); p.color = 0xFF3E7BFA.toInt(); p.alpha = (255 * ring).toInt(); val t = SystemClock.uptimeMillis() - began
        if (v < 0) c.drawArc(x - r, y - r, x + r, y + r, t * .36f % 360, 70 + 50 * sin(t / 380f), false, p) else c.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * shown.coerceIn(.02f, 1f), false, p)
        postInvalidateOnAnimation() }
}
