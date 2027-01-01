package com.aakash.infinitenotes

import android.graphics.Color
import android.text.TextPaint
import com.aakash.infinitenotes.core.*
import java.util.UUID
import kotlin.math.ceil

/** Sets lecture notes on pages: ordinary text, strokes and pictures that can be changed like anything else. Runs on the main thread. */
class Compose(private val first: Page, private val textSize: Float, private val k: Double, private val scale: Double, private val spot: (Double, Double) -> Pair<Big, Big>, private val paged: Boolean, private var z: Double, under: Double = 0.0, private val tagged: Boolean = false) {
    val pages = arrayListOf(first); val items = ArrayList<Item>()
    private val dark = Color.luminance(first.tint) < .3f
    private val tones = if (dark) NIGHT else DAY
    private val ruled = Papers.ruled(first)
    private val gap: Double = if (ruled != null) ceil(textSize * 1.22 / ruled.second) * ruled.second else textSize * 1.4
    private val base: Double = if (ruled != null) ruled.first + (if (ruled.first < 90) ceil((90 - ruled.first) / ruled.second.toDouble()) * ruled.second else 0.0) else 90.0
    private val left = Papers.margin(first.paper).toDouble(); private val wide = PAGE_W - (if (tagged) 128 else 44) - left
    private val rows = if (first.grow == GROWS || !paged) Int.MAX_VALUE else ((first.h - 46 - base) / gap).toInt() + 1
    /** Under other writing, notes start a little below it. */
    private var row = if (under <= 0) 0 else ceil((under - base) / gap).toInt().coerceAtLeast(0) + 4
    private val id get() = if (paged) pages.last().id else null
    private val measure = TextPaint(Type.paint(100f, 0)).let { p -> { t: String, s: Float -> p.measureText(t) * s / 100 } }

    private fun next() { pages.add(Page(UUID.randomUUID().toString(), first.h, first.paper, first.tint, first.pdf, first.pdfPage, first.mm)); row = 0 }
    private fun need(n: Int) { if (row > 0 && row + n > rows) next(); if (fresh) { fresh = false; tagRow = row } }
    /** Labels at the right edge that say where a line comes from, and what each leads to. */
    val links = LinkedHashMap<String, String>()
    private var fresh = false
    private var tagRow = 0
    private var lastTag = ""
    private fun tag(l: List<Pair<String, String>>, always: Boolean) { val name = l.joinToString { it.first + it.second }; if (l.isEmpty() || !always && name == lastTag && tagRow > 0) return; lastTag = name
        val s = textSize * .66; l.take(maxOf(1, row - tagRow).coerceAtMost(2)).forEachIndexed { n, (t, to) -> val w = measure(t, s.toFloat()) + 6.0
            words(t, PAGE_W - 34 - w, base + (tagRow + n) * gap - 5 - Type.rise((s * k).toFloat()) / k, s, tones[if (to.isEmpty()) 5 else 1], w + 4, s * 1.3); if (to.isNotEmpty()) links[items.last().id] = to } }
    private fun add(x: Double, y: Double, kind: Int, color: Int, width: Float, pts: Points, text: String? = null) { val (a, b) = spot(x, y); items.add(Item(UUID.randomUUID().toString(), a, b, scale, z++, kind, color, width, pts, id, text)) }
    private fun words(t: String, x: Double, y: Double, size: Double, color: Int, w: Double, line: Double): Double { val s = (size * k).toFloat(); val a = (w * k).toFloat(); val l = (line * k).toFloat(); val tall = Type.tall(t, s, a, l)
        add(x, y, TEXT, color, s, Points(floatArrayOf(0f, a, 0f), floatArrayOf(0f, tall, l), IntArray(3), FloatArray(3), FloatArray(3), FloatArray(3)), t); return tall / k }
    /** Text whose first line stands on row [row]. Says how many rows it takes. */
    private fun write(t: String, x: Double, w: Double, tone: Int = 0, size: Double = textSize.toDouble(), at: Int = row): Int { val y = base + at * gap - 5 - Type.rise((size * k).toFloat()) / k; return ceil(words(t, x, y, size, tones[tone], w, gap) / gap - .1).toInt().coerceAtLeast(1) }
    private fun tall(t: String, w: Double, size: Double = textSize.toDouble()) = ceil(Type.tall(t, (size * k).toFloat(), (w * k).toFloat(), (gap * k).toFloat()) / k / gap - .1).toInt().coerceAtLeast(1)
    private fun stroke(x: FloatArray, y: FloatArray, dx: Double, dy: Double, tone: Int, width: Double) { val n = x.size; add(dx, dy, kindOf(PEN, SOLID, true), tones[tone], (width * k).toFloat(), Points(FloatArray(n) { (x[it] * k).toFloat() }, FloatArray(n) { (y[it] * k).toFloat() }, IntArray(n) { it * 5 }, FloatArray(n) { .5f }, FloatArray(n) { -1f }, FloatArray(n) { -1f })) }

    private fun text(t: String, inset: Double, tone: Int = 0, mark: String? = null, bar: Int = -1) { val w = wide - inset; val n = tall(t, w); need(n)
        if (mark != null) write(mark, left + inset - 24, 30.0, tone); val top = row; row += write(t, left + inset, w, tone)
        if (bar >= 0) stroke(floatArrayOf(0f, 0f), floatArrayOf(0f, ((n - 1) * gap + textSize * 1.0).toFloat()), left + 6, base + top * gap - 5 - textSize * .86, bar, 4.5) }

    private fun art(name: String, make: (Float) -> Art) { val a = make(1f); val room = (rows.toLong().coerceAtMost(500) - 1).toInt() * gap; val f = minOf(1.0, wide / a.w, room / a.h); val n = ceil((a.h * f + gap * .5) / gap).toInt(); need(n + (if (name.isEmpty()) 0 else 1))
        if (name.isNotEmpty()) row += write(name, left, wide, 9, textSize * .9)
        val x0 = left + (wide - a.w * f) * .12; val y0 = base + (row - 1) * gap + gap * .25
        for (l in a.lines) stroke(FloatArray(l.x.size) { (l.x[it] * f).toFloat() }, FloatArray(l.y.size) { (l.y[it] * f).toFloat() }, x0, y0, l.tone, l.width * f)
        for (w in a.words) words(w.text, x0 + w.x * f, y0 + w.y * f, w.size * f, tones[w.tone], measure(w.text, w.size) * f * 1.04 + 4, w.size * f * 1.24)
        row += n }

    fun build(title: String, day: String, lines: List<Lesson.Line>, shots: Map<Int, Photos.Pic>, tags: List<List<Pair<String, String>>>? = null): Compose {
        if (title.isNotEmpty()) row += write(title, left, wide, 0, textSize * 1.55)
        if (day.isNotEmpty()) row += write(day, left, wide, 9, textSize * .85)
        for ((at, l) in lines.withIndex()) { fresh = true; val page0 = pages.size; when (l.kind) {
            Lesson.Kind.TOPIC -> { if (row > 0 && items.size > 2) row++; val s = textSize * 1.25; need(tall(l.text, wide, s) + 2); row += write(l.text, left, wide, 1, s) }
            Lesson.Kind.PART -> { need(tall(l.text, wide) + 1); row += write(l.text, left, wide, 1) }
            Lesson.Kind.POINT -> text(l.text, 26.0, 0, "•"); Lesson.Kind.DETAIL -> text(l.text, 60.0, 0, "–")
            Lesson.Kind.TERM -> text(l.text, 26.0, 0, bar = 2); Lesson.Kind.EXAM -> text(l.text, 26.0, 4, bar = 4); Lesson.Kind.TASK -> text(l.text, 26.0, 3, "☐")
            Lesson.Kind.TEXT -> text(l.text, 0.0)
            Lesson.Kind.MATHS -> text("\\[" + l.text + "\\]", 60.0)
            Lesson.Kind.ASK -> { val (q, a) = Lesson.ask(l.text); need(tall(q, wide - 26) + 1); text(q, 26.0, 2, "Q"); if (a.isNotEmpty()) text(a, 26.0, 0, "A") }
            Lesson.Kind.FLOW -> Flow.of(l.text)?.let { f -> art(f.title) { Art.flow(f, wide.toFloat(), textSize * .86f, measure) } }
            Lesson.Kind.GRAPH -> Plot.of(l.text)?.let { p -> art(p.title) { Art.plot(p, (wide * .62).toFloat(), textSize * .86f, measure) } }
            Lesson.Kind.PHOTO -> shots[l.photo]?.let { p -> val f = minOf(wide * .7 / p.w, 460.0 / p.h, (rows.toLong().coerceAtMost(500) - 2) * gap / p.h); val n = ceil((p.h * f + gap * .5) / gap).toInt(); need(n + 1)
                add(left, base + (row - 1) * gap + gap * .3, IMAGE, 0, 0f, Photos.corners((p.w * f * k).toFloat(), (p.h * f * k).toFloat()), (if (p.crop == null) Photo(p.id) else Photo(p.id, p.crop)).text()); row += n; if (l.text.isNotEmpty()) row += write(l.text, left, wide, 9, textSize * .85) }
        }
            // A line that had to go on over the page is labelled where it began only if that page is still the last one.
            if (tags != null && !fresh) { val now = row; if (pages.size == page0 || tagRow < row) tag(tags[at], l.kind == Lesson.Kind.TOPIC || l.kind == Lesson.Kind.PHOTO); row = now } }
        items.forEach { Ink.shape(it) }; return this
    }

    companion object {
        /** Colours by number, on paper and on a dark ground. */
        val DAY = intArrayOf(0xFF252525.toInt(), 0xFF2563C9.toInt(), 0xFFD9730D.toInt(), 0xFF2B8A4B.toInt(), 0xFFC93A32.toInt(), 0xFF6B57D6.toInt(), 0, 0, 0, 0xFF6E6E74.toInt())
        val NIGHT = intArrayOf(0xFFFAFAFA.toInt(), 0xFF6C9BFF.toInt(), 0xFFFFB454.toInt(), 0xFF5CC46B.toInt(), 0xFFFF7D73.toInt(), 0xFFA899FF.toInt(), 0, 0, 0, 0xFFA0A0A4.toInt())
    }
}
