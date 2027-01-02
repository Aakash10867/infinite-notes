package com.aakash.infinitenotes

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.aakash.infinitenotes.core.*
import com.aakash.infinitenotes.core.Grid
import kotlin.math.max

/** Draws tape, sticky notes and tables, the same on the screen, in thumbnails and in files. */
object Extras {
    // ---- tape

    /** One pattern: its paper, the size of the piece that repeats, in page units, and what is drawn on it. */
    private class Pattern(val paper: Int, val w: Float, val h: Float, val draw: (Canvas, Paint) -> Unit)
    private fun line(p: Paint, c: Int, w: Float) = p.apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = c; strokeWidth = w }
    private fun solid(p: Paint, c: Int) = p.apply { style = Paint.Style.FILL; color = c }
    private val PATTERNS = listOf(
        Pattern(0xFFC8E8F1.toInt(), 31f, 62f) { c, p -> line(p, 0xFF3F5580.toInt(), 3.2f); for ((x, y) in listOf(8f to 15f, 23.5f to 46f, -7.5f to 46f, 39f to 15f)) { c.drawLine(x - 6, y, x + 6, y, p); c.drawLine(x, y - 6, x, y + 6, p) } },
        Pattern(0xFFF2EED9.toInt(), 40f, 16.6f) { c, p -> line(p, 0xFF5B6BAE.toInt(), 2f); c.drawLine(-5f, 8f, 45f, 8f, p) },
        Pattern(0xFFD0DAF3.toInt(), 50f, 50f) { c, p -> solid(p, 0xFF8BCAC1.toInt()); c.drawRect(0f, 0f, 25f, 25f, p); c.drawRect(25f, 25f, 50f, 50f, p) },
        Pattern(0xFFC48980.toInt(), 96f, 96f) { c, p -> solid(p, 0xFFFFF0E8.toInt()); for ((x, y, r) in listOf(Triple(10f, 12f, 4.5f), Triple(38f, 8f, 5.5f), Triple(70f, 14f, 4f), Triple(88f, 30f, 5f), Triple(22f, 34f, 5f), Triple(52f, 36f, 4.6f), Triple(8f, 58f, 4f), Triple(36f, 60f, 5.6f), Triple(68f, 54f, 5f), Triple(86f, 72f, 4.4f), Triple(18f, 82f, 5.2f), Triple(50f, 84f, 4f), Triple(70f, 88f, 3.4f))) c.drawCircle(x, y, r, p) },
        Pattern(0xFFF9C9D8.toInt(), 50f, 50f) { c, p -> line(p, 0xFFFFE3C8.toInt(), 4.4f); c.drawLine(-5f, 12f, 55f, 13f, p); c.drawLine(-5f, 37f, 55f, 36f, p); c.drawLine(12f, -5f, 13f, 55f, p); c.drawLine(38f, -5f, 37f, 55f, p) },
        Pattern(0xFF3E6BA9.toInt(), 52f, 80f) { c, p -> line(p, 0xFFA9BADF.toInt(), 3.6f); for ((n, x) in floatArrayOf(5f, 18f, 31f, 44f).withIndex()) { val q = Path(); q.moveTo(x, -5f); q.quadTo(x + (if (n % 2 == 0) 2.4f else -2f), 40f, x, 85f); c.drawPath(q, p) } },
        Pattern(0xFF515F7E.toInt(), 62f, 56f) { c, p -> line(p, 0xFFF1A0C8.toInt(), 4.6f); for ((x, y) in listOf(16f to 14f, 47f to 42f, -15f to 42f, 78f to 14f)) { val q = Path(); q.moveTo(x - 7, y - 6); q.lineTo(x, y + 6); q.lineTo(x + 8, y - 7); c.drawPath(q, p) } },
        Pattern(0xFF634182.toInt(), 68f, 27f) { c, p -> line(p, 0xFFFFC1B6.toInt(), 4f); val q = Path(); q.moveTo(-34f, 14f); for (n in -1..2) { val x = n * 34f; q.cubicTo(x + 8, 20f, x + 11, 20f, x + 17, 14f); q.cubicTo(x + 23, 7f, x + 26, 7f, x + 34, 14f) }; c.drawPath(q, p) },
        Pattern(0xFF005A4A.toInt(), 84f, 62f) { c, p -> solid(p, 0xFFD99F48.toInt()); for ((x, y) in listOf(6f to 10f, 48f to 6f, 26f to 32f, 68f to 36f, 4f to 52f, 46f to 56f, 88f to 52f, 90f to 10f, 46f to -6f)) { val q = Path(); q.moveTo(x - 14, y - 5); q.lineTo(x + 14, y - 6); q.cubicTo(x + 14, y + 4, x + 8, y + 9, x, y + 9); q.cubicTo(x - 9, y + 9, x - 13, y + 3, x - 14, y - 5); q.close(); c.drawPath(q, p) } })
    val PATTERN_COUNT = PATTERNS.size
    private const val FINE = 3f
    private val tiles = arrayOfNulls<Bitmap>(PATTERNS.size)
    @Synchronized private fun tile(n: Int): Bitmap = tiles[n] ?: PATTERNS[n].let { t -> Bitmap.createBitmap((t.w * FINE).toInt(), (t.h * FINE).toInt(), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(t.paper); val c = Canvas(b); c.scale(b.width / t.w, b.height / t.h); t.draw(c, Paint(Paint.ANTI_ALIAS_FLAG)); tiles[n] = b } }
    /** Number of the pattern, from 0, or -1 for a plain colour. */
    fun pattern(i: Item) = i.text?.takeIf { it.startsWith("p") }?.drop(1)?.toIntOrNull()?.takeIf { it in PATTERNS.indices } ?: -1

    fun path(p: Points, x: Float, y: Float, k: Float) = Path().apply {
        for (n in 0 until p.size) { val a = x + p.x[n] * k; val b = y + p.y[n] * k
            if (n == 0) { moveTo(a, b); if (p.size == 1) lineTo(a + .1f, b) } else if (n == p.size - 1) lineTo(a, b) else { val c = x + p.x[n + 1] * k; val d = y + p.y[n + 1] * k; quadTo(a, b, (a + c) / 2, (b + d) / 2) } } }

    /** [look] 255 covers; less shows what is below. */
    fun tape(c: Canvas, pts: Points, width: Float, color: Int, pattern: Int, x: Float, y: Float, k: Float, unit: Float, look: Int = 255) {
        val q = path(pts, x, y, k); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; strokeJoin = Paint.Join.ROUND; strokeWidth = width * k }
        if (look == 255) { p.color = 0x2E000000; c.save(); c.translate(0f, max(1f, width * k * .02f)); c.drawPath(q, p); c.restore() }
        if (pattern >= 0) { val t = PATTERNS[pattern]; val b = tile(pattern); p.color = Color.BLACK; p.shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(Matrix().apply { setScale(t.w * unit * k / b.width, t.h * unit * k / b.height); postTranslate(x, y) }) } } else p.color = color or (255 shl 24)
        p.alpha = look; c.drawPath(q, p)
    }
    /** How many of its own pixels a page unit is worth, for patterns of the same size everywhere. */
    private fun unit(i: Item) = if (i.page != null) i.scale.toFloat() else i.width / 50f

    // ---- sticky notes

    /** The note folded up: a small square of its colour with a turned corner. */
    fun icon(c: Canvas, i: Item, x: Float, y: Float, k: Float) { val s = i.pts.x[1] * k; val tint = Memo.TINTS[memo(i).tint.coerceIn(0, 3)]; val r = s * .24f; val f = s * .44f; val p = Paint(Paint.ANTI_ALIAS_FLAG); val w = s * .045f; val l = x + w / 2; val t = y + w / 2; val e = x + s - w / 2; val b = y + s - w / 2
        val q = Path().apply { moveTo(l + r, t); lineTo(e - r, t); quadTo(e, t, e, t + r); lineTo(e, b - f); lineTo(e - f, b); lineTo(l + r, b); quadTo(l, b, l, b - r); lineTo(l, t + r); quadTo(l, t, l + r, t); close() }
        p.color = tint; c.drawPath(q, p); p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeJoin = Paint.Join.ROUND; p.color = 0xFF837C6E.toInt(); c.drawPath(q, p)
        c.drawPath(Path().apply { moveTo(e, b - f); lineTo(e - f + r, b - f); quadTo(e - f, b - f, e - f, b - f + r); lineTo(e - f, b) }, p) }
    fun memo(i: Item): Memo = i.mesh as? Memo ?: Memo.of(i.text).also { i.mesh = it }

    // ---- tables

    /** A table ready to be drawn: its texts set, and where its rows begin. */
    class Laid(val grid: Grid, val texts: List<List<StaticLayout>>, val tops: FloatArray, val lefts: FloatArray)
    fun padX(size: Float) = size * .5f
    fun padY(size: Float) = size * .42f
    fun paint(size: Float, color: Int, l: Grid.Look, head: Boolean = false) = Type.paint(size, color).apply { isFakeBoldText = false; typeface = Typeface.create(Typeface.DEFAULT, (if (l.bold || head) Typeface.BOLD else 0) or (if (l.italic) Typeface.ITALIC else 0)); isUnderlineText = l.under; isStrikeThruText = l.strike }
    private fun lay(t: String, p: TextPaint, w: Float, a: Int) = StaticLayout.Builder.obtain(t, 0, t.length, p, max(1, w.toInt())).setIncludePad(false).setLineSpacing(Type.extra(p, p.textSize * 1.35f), 1f)
        .setAlignment(when (a) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }).build()
    fun lay(g: Grid, size: Float, color: Int): Laid { val texts = g.cells.mapIndexed { r, row -> row.mapIndexed { c, t -> lay(t, paint(size, color, g.look, g.look.head && r == 0 || g.look.first && c == 0), g.cols[c] - 2 * padX(size), g.look.align) } }
        val tops = FloatArray(g.rows.size + 1); for (r in g.rows.indices) tops[r + 1] = tops[r] + max(g.rows[r], texts[r].maxOf { it.height } + 2 * padY(size)); val lefts = FloatArray(g.cols.size + 1); for (c in g.cols.indices) lefts[c + 1] = lefts[c] + g.cols[c]
        return Laid(g, texts, tops, lefts) }
    fun laid(i: Item): Laid = i.mesh as? Laid ?: lay(Grid.of(i.text), i.width, i.color).also { i.mesh = it }
    /** The corners of a table that is set like this. */
    fun corners(l: Laid) = Points(floatArrayOf(0f, l.lefts.last()), floatArrayOf(0f, l.tops.last()), IntArray(2), FloatArray(2) { -1f }, FloatArray(2) { -1f }, FloatArray(2) { -1f })

    fun table(c: Canvas, i: Item, x: Float, y: Float, k: Float, skip: Pair<Int, Int>? = null) { val l = laid(i); val g = l.grid; val look = g.look; val s = i.width; val p = Paint(Paint.ANTI_ALIAS_FLAG); val w = l.lefts.last(); val h = l.tops.last(); val round = if (look.edge == 0 || look.edge == 4) s * .72f else 0f
        c.save(); c.translate(x, y); c.scale(k, k); val box = RectF(0f, 0f, w, h); val edge = max(s * .03f, .9f / k); val ink = 0xFFB9B59B.toInt()
        c.save(); if (round > 0) c.clipPath(Path().apply { addRoundRect(box, round, round, Path.Direction.CW) })
        if (look.fill != 0) { p.color = look.fill; c.drawRect(box, p) }
        // The header is the same colour, deeper.
        val deep = if (look.fill == 0) 0x1F7A7660 else Color.rgb(Color.red(look.fill) * 9 / 10, Color.green(look.fill) * 9 / 10, Color.blue(look.fill) * 9 / 10)
        p.color = deep; if (look.head) c.drawRect(0f, 0f, w, l.tops[1], p); if (look.first) c.drawRect(0f, if (look.head) l.tops[1] else 0f, l.lefts[1], h, p)
        c.restore()
        p.style = Paint.Style.STROKE; p.strokeWidth = edge; p.color = ink; if (look.edge == 4) p.pathEffect = DashPathEffect(floatArrayOf(s * .22f, s * .18f), 0f)
        if (look.edge != 3) for (r in 1 until l.tops.size - 1) c.drawLine(0f, l.tops[r], w, l.tops[r], p)
        if (look.edge in intArrayOf(0, 1, 4)) { for (q in 1 until l.lefts.size - 1) c.drawLine(l.lefts[q], 0f, l.lefts[q], h, p); c.drawRoundRect(box, round, round, p) } else { c.drawLine(0f, 0f, w, 0f, p); c.drawLine(0f, h, w, h, p) }
        for (r in l.texts.indices) for (q in l.texts[r].indices) { if (skip != null && skip.first == r && skip.second == q) continue; val t = l.texts[r][q]; if (t.text.isEmpty()) continue; c.save(); c.translate(l.lefts[q] + padX(s), l.tops[r] + (l.tops[r + 1] - l.tops[r] - t.height) / 2); t.draw(c); c.restore() }
        c.restore() }

    /** A table that is opening: its rows slide out from under each other, one after the other. [part] goes from 0 to 1. */
    fun unfold(c: Canvas, i: Item, x: Float, y: Float, k: Float, part: Float) { if (part >= 1f) { table(c, i, x, y, k); return }; val l = laid(i); val rows = l.tops.size - 1; val n = minOf(rows, 8); val lag = .55f / n; val w = l.lefts.last() * k; val m = 3 * k.coerceAtLeast(1f)
        for (b in 0 until n) { val q = ((part - b * lag) / (1 - (n - 1) * lag)).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) * (1 - it) }; if (q <= 0f) continue; val t = l.tops[b * rows / n] * k; val e = l.tops[(b + 1) * rows / n] * k; val high = e - t
            c.save(); c.clipRect(x - m, y + t - (if (b == 0) m else 0f), x + w + m, y + e + if (b == n - 1) m else 0f); c.saveLayerAlpha(x - m, y + t - m, x + w + m, y + e + m, (q * 255).toInt()); table(c, i, x, y - (1 - q) * high * .7f, k); c.restore(); c.restore() } }

    /** Any of the three, where it lies on the page. */
    fun draw(c: Canvas, i: Item, x: Float, y: Float, k: Float) = when { i.taped -> tape(c, i.pts, i.width, i.color, pattern(i), x, y, k, unit(i)); i.sticky -> icon(c, i, x, y, k); else -> table(c, i, x, y, k) }
    fun peeled(c: Canvas, i: Item, x: Float, y: Float, k: Float) = tape(c, i.pts, i.width, i.color, pattern(i), x, y, k, unit(i), 46)
}
