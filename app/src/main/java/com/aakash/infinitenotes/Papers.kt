package com.aakash.infinitenotes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.aakash.infinitenotes.core.*

/** The printed paper under the ink, and quick small drawings of strokes for thumbnails. */
object Papers {
    const val BLANK = 0; const val GRID = 3; const val DOTS = 5
    const val LINED = 12
    /** Numbers are saved with each page, so they never change meaning; new papers go at the end. */
    private val names = listOf("Blank page", "College ruled", "College (narrow)", "Grid (small)", "Grid (fine)", "Dots (small)", "Cornell", "To-do",
        "Two columns", "Graph paper", "Music (small)", "Day planner",
        "Lined", "Lined (narrow)", "Lined (wide)", "Grid", "Grid (narrow)", "Grid (wide)", "Dot", "Dot (narrow)", "Dot (wide)")
    fun name(id: Int) = names.getOrNull(id) ?: Templates.name(id) ?: ""

    // Measured from Samsung Notes: the first line, then the space between lines. A page is 1000 wide.
    private const val FIRST = 28f
    private const val GREY = 0xFFCACACA.toInt()
    private fun step(paper: Int) = when (paper) { 12, 15 -> 63.75f; 13, 16 -> 44.4f; 14, 17 -> 105.6f; 18 -> 74.2f; 19 -> 59.3f; else -> 104f }
    private fun first(paper: Int) = if (step(paper) > 80) 66f else FIRST
    /** Samsung's page colours, three rows of six. The first is plain white. */
    val tints = intArrayOf(-1, 0xFFE5E5E5.toInt(), 0xFFF3E3D3.toInt(), 0xFFF3D9D9.toInt(), 0xFFC9DADC.toInt(), 0xFF000000.toInt(),
        0xFFFFC39A.toInt(), 0xFFFFE98F.toInt(), 0xFFC5EEE3.toInt(), 0xFFC7DFF8.toInt(), 0xFFE3DBF8.toInt(), 0xFFFFC9CB.toInt(),
        0xFFEEC8BC.toInt(), 0xFFA8CCCE.toInt(), 0xFFB0B4CA.toInt(), 0xFF7AB890.toInt(), 0xFF6592B2.toInt(), 0xFFCD8F90.toInt())
    fun dark(tint: Int) = Color.luminance(tint) < .2f

    private const val LINE = 0xFFC9D3E2.toInt()
    private const val FAINT = 0xFFE3E8F0.toInt()
    private const val RED = 0xFFF0B4B0.toInt()

    /** The first ruled line and the space between lines, in page units, for papers you can type on the lines of. */
    fun ruled(paper: Int): Pair<Float, Float>? = when (paper) { 1 -> 120f to 40f; 2 -> 100f to 28f; 3, 5 -> 40f to 40f; 4 -> 25f to 25f; 6 -> 170f to 40f; 8 -> 150f to 40f; in 12..20 -> first(paper) to step(paper); else -> Templates.ruled(paper) }
    /** Papers with nothing but a ruling follow the real size of the page: a larger sheet holds more lines. */
    private fun plain(paper: Int) = paper in 1..5 || paper == 9 || paper in 12..20
    fun ruled(p: Page): Pair<Float, Float>? = ruled(p.paper)?.let { (a, b) -> if (plain(p.paper)) { val k = p.fine.toFloat(); a * k to b * k } else a to b }
    /** An infinite page ended below everything written on it, at the end of a line. [end] is how far down that goes. */
    fun ended(p: Page, end: Double): Page {
        if (end <= 0) return p.with(h = A4_H, grow = 0)
        val step = ruled(p)?.second?.toDouble() ?: 1.0; val h = maxOf(400.0, end + 40)
        return p.with(h = kotlin.math.ceil(h / step) * step, grow = ENDED)
    }
    /** Where typing starts on this paper. */
    fun margin(paper: Int) = when (paper) { 1, 2 -> 124f; 6 -> 294f; else -> 48f }

    /** The same line on dark paper. */
    private fun mix(v: Int) = Color.rgb((Color.red(v) * .42f).toInt(), (Color.green(v) * .42f).toInt(), (Color.blue(v) * .42f).toInt())

    /** Fills the page's rectangle, whose corner is at ([x], [y]) and where one page unit is [s] pixels. */
    fun draw(c: Canvas, p: Page, x: Float, y: Float, scale: Float, paint: Paint) {
        val k = if (plain(p.paper)) p.fine.toFloat() else 1f; val s = scale * k; val w = PAGE_W.toFloat() / k; val h = p.h.toFloat() / k
        paint.style = Paint.Style.FILL; paint.color = p.tint
        c.drawRect(x, y, x + w * s, y + h * s, paint)
        if (p.paper == BLANK) return
        if (p.paper > 20) { Templates.draw(c, p, x, y, s, paint); return }
        val dark = dark(p.tint)
        fun on(v: Int) = if (dark) mix(v) else v
        paint.strokeWidth = maxOf(1f, 1.1f * s)
        // A long page has far more lines than the screen shows: only those are drawn.
        val clip = c.clipBounds; val top = (clip.top - y) / s; val foot = (clip.bottom - y) / s
        fun skip(from: Float, step: Float) = from + maxOf(0f, kotlin.math.ceil((top - from) / step) - 1) * step
        fun hl(at: Float, a: Float = 0f, b: Float = w, col: Int = LINE) { paint.color = on(col); c.drawLine(x + a * s, y + at * s, x + b * s, y + at * s, paint) }
        fun vl(at: Float, a: Float = 0f, b: Float = h, col: Int = LINE) { paint.color = on(col); c.drawLine(x + at * s, y + maxOf(a, minOf(top, b)) * s, x + at * s, y + minOf(b, maxOf(a, foot)) * s, paint) }
        fun lines(from: Float, step: Float, a: Float = 0f, b: Float = w, to: Float = h - 30) { var q = skip(from, step); while (q < minOf(to, foot)) { hl(q, a, b); q += step } }
        fun grid(step: Float, col: Int) {
            var q = step; while (q < w) { vl(q, col = col); q += step }
            q = skip(step, step); while (q < minOf(h, foot)) { hl(q, col = col); q += step }
        }
        when (p.paper) {
            in 12..17 -> {
                paint.strokeWidth = maxOf(1f, 1.25f * s); val gap = step(p.paper)
                var q = skip(first(p.paper), gap); while (q < minOf(h - 8, foot)) { hl(q, col = GREY); q += gap }
                if (p.paper > 14) { q = w % gap / 2; while (q < w) { vl(q, col = GREY); q += gap } }
            }
            in 18..20 -> {
                val gap = step(p.paper); val side = w % gap / 2; paint.color = on(0xFFB0B0B0.toInt())
                var b = skip(first(p.paper), gap); while (b < minOf(h - 8, foot + 3)) { var a = side; while (a < w) { c.drawCircle(x + a * s, y + b * s, maxOf(.7f, 2.2f * s), paint); a += gap }; b += gap }
            }
            1 -> { lines(120f, 40f); vl(110f, col = RED) }
            2 -> { lines(100f, 28f); vl(110f, col = RED) }
            3 -> grid(40f, LINE)
            4 -> grid(25f, FAINT)
            5 -> {
                paint.color = on(0xFFB4BECC.toInt())
                var b = skip(40f, 40f)
                while (b < minOf(h, foot + 3)) { var a = 40f; while (a < w) { c.drawCircle(x + a * s, y + b * s, maxOf(.6f, 1.8f * s), paint); a += 40f }; b += 40f }
            }
            6 -> { hl(130f); vl(280f, 130f, h - 260); hl(h - 260); lines(170f, 40f, 280f, w, h - 265) }
            7 -> {
                var q = 110f
                while (q < h - 40) {
                    hl(q + 14, 130f, w - 60)
                    paint.style = Paint.Style.STROKE; paint.color = 0xFF9FB0C8.toInt()
                    c.drawRoundRect(x + 70 * s, y + (q - 18) * s, x + 98 * s, y + (q + 10) * s, 5 * s, 5 * s, paint)
                    paint.style = Paint.Style.FILL
                    q += 58
                }
            }
            8 -> { hl(110f); vl(w / 2, 110f); lines(150f, 40f) }
            9 -> { grid(20f, FAINT); grid(100f, LINE) }
            10 -> { var q = 110f; while (q < h - 90) { for (n in 0..4) hl(q + n * 13, 50f, w - 50, 0xFF9AA5B5.toInt()); q += 125 } }
            11 -> {
                hl(110f); vl(150f, 110f)
                val step = (h - 150) / 16
                paint.textSize = 24 * s
                for (n in 0..15) {
                    if (n > 0) hl(110 + n * step)
                    paint.color = 0xFF9AA5B5.toInt()
                    c.drawText("${(n + 6) % 12 + 1}", x + 70 * s, y + (110 + n * step + 34) * s, paint)
                }
            }
        }
    }

    /** A plain version of a stroke. Unlike the real ink it can be drawn on any thread. */
    fun sketch(c: Canvas, i: Item, ox: Float, oy: Float, k: Float, paint: Paint) {
        if (i.typed) { Type.draw(c, i, ox, oy, k); return }
        if (i.table || i.over) { Extras.draw(c, i, ox, oy, k); return }
        if (i.pictured) { Photos.draw(c, i, ox, oy, k); return }
        paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = if (i.kind.tip == HIGHLIGHTER) Paint.Cap.BUTT else Paint.Cap.ROUND
        paint.color = i.color
        paint.strokeWidth = maxOf(i.width * k, .9f)
        val path = Path()
        for (n in 0 until i.pts.size) {
            val px = ox + i.pts.x[n] * k; val py = oy + i.pts.y[n] * k
            if (n == 0) { path.moveTo(px, py); if (i.pts.size == 1) path.lineTo(px + .1f, py) } else path.lineTo(px, py)
        }
        c.drawPath(path, paint)
    }

    /** Ink of one page, drawn small. */
    fun inkOf(c: Canvas, items: List<Item>, x: Float, y: Float, s: Float, paint: Paint) {
        fun put(i: Item) = sketch(c, i, x + ((i.x - Big.ZERO) * s).toFloat(), y + ((i.y - Big.ZERO) * s).toFloat(), (s / i.scale).toFloat(), paint)
        for (i in items) if (i.under) put(i)
        for (high in booleanArrayOf(true, false)) for (i in items) if (i.kind.high == high && !i.under && !i.over) put(i)
        for (i in items) if (i.over) put(i)
        paint.style = Paint.Style.FILL
    }
}
