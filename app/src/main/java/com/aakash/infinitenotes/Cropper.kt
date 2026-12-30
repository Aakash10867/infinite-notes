package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.min

/** Trimming a picture: the whole of it on black, with a frame whose edges and corners can be dragged. */
@SuppressLint("ViewConstructor")
class Cropper(c: Context, private val photo: Photo, private val done: (RectF?) -> Unit) : FrameLayout(c) {
    private val keep = RectF(photo.crop)
    private val board = Board(c)
    init {
        setBackgroundColor(0xFF101012.toInt()); isClickable = true; contentDescription = "Crop picture"
        addView(board, LayoutParams(-1, -1).apply { bottomMargin = px(64) })
        val row = LinearLayout(c)
        for ((n, f) in listOf("Cancel" to { close(null) }, "Reset" to { keep.set(0f, 0f, 1f, 1f); board.invalidate() }, "Done" to { close(keep) })) row.addView(c.label(n, 17f, bold = true).apply {
            gravity = Gravity.CENTER; contentDescription = "$n crop"; background = Ui.ripple(null, px(20).toFloat()); setOnClickListener { f() } }, LinearLayout.LayoutParams(px(130), px(52)))
        addView(row, LayoutParams(-2, px(52), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(6) })
        alpha = 0f; animate().alpha(1f).setDuration(180).start()
    }
    fun close(r: RectF?) { if (!isEnabled) return; isEnabled = false; done(r); animate().alpha(0f).setDuration(160).withEndAction { (parent as? FrameLayout)?.removeView(this) }.start() }

    private inner class Board(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val all = RectF(); private val r = RectF()
        private var hold = 0; private var x0 = 0f; private var y0 = 0f; private val start = RectF()
        override fun onDraw(c: Canvas) {
            val b = Photos.get(photo.id, 1300f) ?: run { postInvalidateDelayed(60); return }
            val m = 34 * dp; val f = min((width - 2 * m) / b.width, (height - 2 * m) / b.height)
            all.set((width - b.width * f) / 2, (height - b.height * f) / 2, (width + b.width * f) / 2, (height + b.height * f) / 2)
            c.drawBitmap(b, null, all, p)
            r.set(all.left + keep.left * all.width(), all.top + keep.top * all.height(), all.left + keep.right * all.width(), all.top + keep.bottom * all.height())
            p.style = Paint.Style.FILL; p.color = 0xA6101012.toInt()
            c.drawRect(all.left, all.top, all.right, r.top, p); c.drawRect(all.left, r.bottom, all.right, all.bottom, p); c.drawRect(all.left, r.top, r.left, r.bottom, p); c.drawRect(r.right, r.top, all.right, r.bottom, p)
            p.style = Paint.Style.STROKE; p.color = 0x80FFFFFF.toInt(); p.strokeWidth = .8f * dp
            for (n in 1..2) { c.drawLine(r.left + r.width() * n / 3, r.top, r.left + r.width() * n / 3, r.bottom, p); c.drawLine(r.left, r.top + r.height() * n / 3, r.right, r.top + r.height() * n / 3, p) }
            p.color = Color.WHITE; p.strokeWidth = 1.4f * dp; c.drawRect(r, p); p.strokeWidth = 4 * dp; p.strokeCap = Paint.Cap.ROUND
            val a = 18 * dp
            for (x in 0..1) for (y in 0..1) { val cx = if (x == 0) r.left else r.right; val cy = if (y == 0) r.top else r.bottom; c.drawLine(cx, cy, cx + a * (1 - 2 * x), cy, p); c.drawLine(cx, cy, cx, cy + a * (1 - 2 * y), p) }
            c.drawLine(r.centerX() - a / 2, r.top, r.centerX() + a / 2, r.top, p); c.drawLine(r.centerX() - a / 2, r.bottom, r.centerX() + a / 2, r.bottom, p)
            c.drawLine(r.left, r.centerY() - a / 2, r.left, r.centerY() + a / 2, p); c.drawLine(r.right, r.centerY() - a / 2, r.right, r.centerY() + a / 2, p)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (all.isEmpty) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.x; y0 = e.y; start.set(keep); val g = 28 * dp; hold = 0
                    val nearX = e.x > r.left - g && e.x < r.right + g; val nearY = e.y > r.top - g && e.y < r.bottom + g
                    if (nearX && nearY) {
                        val l = abs(e.x - r.left); val t = abs(e.y - r.top); val rr = abs(e.x - r.right); val b = abs(e.y - r.bottom)
                        if (min(l, rr) < g) hold = hold or if (l < rr) 1 else 4
                        if (min(t, b) < g) hold = hold or if (t < b) 2 else 8
                        if (hold == 0) hold = 16
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.x - x0) / all.width(); val dy = (e.y - y0) / all.height(); val s = .04f
                    if (hold and 1 != 0) keep.left = (start.left + dx).coerceIn(0f, keep.right - s)
                    if (hold and 4 != 0) keep.right = (start.right + dx).coerceIn(keep.left + s, 1f)
                    if (hold and 2 != 0) keep.top = (start.top + dy).coerceIn(0f, keep.bottom - s)
                    if (hold and 8 != 0) keep.bottom = (start.bottom + dy).coerceIn(keep.top + s, 1f)
                    if (hold == 16) { keep.set(start); keep.offset(dx.coerceIn(-start.left, 1 - start.right), dy.coerceIn(-start.top, 1 - start.bottom)) }
                    invalidate()
                }
            }
            return true
        }
    }
}
