package com.aakash.infinitenotes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import com.aakash.infinitenotes.core.PAGE_W
import com.aakash.infinitenotes.core.Page
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A small drawing kit in page units: a page is 1000 wide. Colours turn themselves round on dark paper. */
class Sheet(private val c: Canvas, private val x: Float, private val y: Float, private val s: Float, private val p: Paint, val h: Float, tint: Int) {
    private val dark = Color.luminance(tint) < .2f
    private fun ink(v: Int): Int { p.color = if (!dark) v else { val f = FloatArray(3); Color.colorToHSV(v, f)
        if (f[2] > .88f && f[1] < .25f) Color.argb(Color.alpha(v), 40, 40, 43) else { f[2] = (1.12f - f[2] * .75f).coerceIn(.38f, .92f); f[1] *= .7f; Color.HSVToColor(Color.alpha(v), f) } }; return p.color }
    private fun pen(v: Int, w: Float) { ink(v); p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(w * s, .8f); p.strokeCap = Paint.Cap.BUTT }

    fun line(x0: Float, y0: Float, x1: Float, y1: Float, v: Int = SOFT, w: Float = 1.25f) { pen(v, w); c.drawLine(x + x0 * s, y + y0 * s, x + x1 * s, y + y1 * s, p) }
    fun row(at: Float, a: Float = L, b: Float = R, v: Int = SOFT, w: Float = 1.25f) = line(a, at, b, at, v, w)
    fun col(at: Float, a: Float, b: Float, v: Int = SOFT, w: Float = 1.25f) = line(at, a, at, b, v, w)
    fun rows(a: Float, b: Float, step: Float, l: Float = L, r: Float = R, v: Int = SOFT, w: Float = 1.25f) { var q = a; while (q <= b + .5f) { row(q, l, r, v, w); q += step } }
    fun cols(a: Float, b: Float, step: Float, t: Float, m: Float, v: Int = SOFT, w: Float = 1.25f) { var q = a; while (q <= b + .5f) { col(q, t, m, v, w); q += step } }
    fun grid(l: Float, t: Float, r: Float, b: Float, step: Float, v: Int = FAINT, w: Float = 1f) { cols(l, r, step, t, b, v, w); rows(t, b, step, l, r, v, w) }
    fun fill(l: Float, t: Float, r: Float, b: Float, v: Int, round: Float = 0f) { ink(v); p.style = Paint.Style.FILL; c.drawRoundRect(x + l * s, y + t * s, x + r * s, y + b * s, round * s, round * s, p) }
    fun box(l: Float, t: Float, r: Float, b: Float, v: Int = SOFT, w: Float = 1.4f, round: Float = 0f) { pen(v, w); c.drawRoundRect(x + l * s, y + t * s, x + r * s, y + b * s, round * s, round * s, p) }
    fun ring(a: Float, b: Float, r: Float, v: Int = SOFT, w: Float = 1.25f) { pen(v, w); c.drawCircle(x + a * s, y + b * s, r * s, p) }
    fun dot(a: Float, b: Float, r: Float, v: Int) { ink(v); p.style = Paint.Style.FILL; c.drawCircle(x + a * s, y + b * s, r * s, p) }
    fun dots(l: Float, t: Float, r: Float, b: Float, step: Float, v: Int = 0xFFB0B0B0.toInt(), size: Float = 2f) { var j = t; while (j <= b + .5f) { var i = l; while (i <= r + .5f) { dot(i, j, size, v); i += step }; j += step } }
    /** [at] is -1 for text that starts here, 0 for the middle, 1 for text that ends here. */
    fun say(t: String, a: Float, b: Float, size: Float = 17f, v: Int = TEXT, at: Int = -1, bold: Boolean = true) {
        ink(v); p.style = Paint.Style.FILL; p.isSubpixelText = true; p.isLinearText = true; p.textSize = size * s; p.typeface = if (bold) Ui.medium else Typeface.DEFAULT
        p.textAlign = if (at < 0) Paint.Align.LEFT else if (at == 0) Paint.Align.CENTER else Paint.Align.RIGHT
        c.drawText(t, x + a * s, y + b * s, p); p.textAlign = Paint.Align.LEFT
    }
    fun path(v: Int, w: Float, vararg q: Float, shut: Boolean = false) { pen(v, w); val o = Path(); for (i in q.indices step 2) if (i == 0) o.moveTo(x + q[0] * s, y + q[1] * s) else o.lineTo(x + q[i] * s, y + q[i + 1] * s); if (shut) o.close(); c.drawPath(o, p) }
    fun tick(a: Float, b: Float, size: Float = 24f, v: Int = MID) = box(a, b - size / 2, a + size, b + size / 2, v, 1.8f, 4f)
    fun head(t: String, v: Int = MID) { say(t, L, 62f, 26f); say("Date", 720f, 60f, 15f, MID); row(66f, 765f, R, SOFT); row(86f, v = v, w = 2.2f) }
    fun clip(l: Float, t: Float, r: Float, b: Float, f: () -> Unit) { c.save(); c.clipRect(x + l * s, y + t * s, x + r * s, y + b * s); f(); c.restore() }
    /** A named area with ruled lines in it. */
    fun part(name: String, l: Float, t: Float, r: Float, b: Float, step: Float = 44f, back: Int = 0) {
        if (back != 0) fill(l, t, r, b, back, 8f); box(l, t, r, b, SOFT, 1.4f, 8f); say(name, l + 14, t + 28, 16f, MID)
        if (step > 0) rows(t + 40 + step, b - 14, step, l + 14, r - 14, FAINT)
    }
    fun star(a: Float, b: Float, r: Float, v: Int = MID) { val q = FloatArray(20); for (i in 0..9) { val d = if (i % 2 == 0) r else r * .45f; val t = -PI / 2 + i * PI / 5; q[i * 2] = a + d * cos(t).toFloat(); q[i * 2 + 1] = b + d * sin(t).toFloat() }; path(v, 1.3f, *q, shut = true) }
    fun face(a: Float, b: Float, r: Float, mood: Int, v: Int = MID) { ring(a, b, r, v, 1.3f); dot(a - r * .35f, b - r * .2f, r * .1f, v); dot(a + r * .35f, b - r * .2f, r * .1f, v)
        val k = (2 - mood) * r * .14f; path(v, 1.3f, a - r * .4f, b + r * .35f - k * .6f, a - r * .15f, b + r * .35f + k * .5f, a + r * .15f, b + r * .35f + k * .5f, a + r * .4f, b + r * .35f - k * .6f) }

    companion object {
        const val L = 32f; const val R = 968f
        val SOFT = 0xFFC4C4C6.toInt(); val FAINT = 0xFFE2E2E5.toInt(); val MID = 0xFF8C8C90.toInt(); val TEXT = 0xFF55555A.toInt()
        val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
        val MONTHS = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    }
}

/**
 * Page styles beyond plain lines and grids. Each has a number that is saved with the page, so numbers
 * never change meaning. The first groups follow Samsung Notes; the rest are layouts found in other note apps and on paper sites.
 */
object Templates {
    class Style(val id: Int, val name: String, val draw: Sheet.() -> Unit)
    private val all = LinkedHashMap<Int, Style>()
    private fun add(id: Int, name: String, draw: Sheet.() -> Unit) { all[id] = Style(id, name, draw) }

    fun name(id: Int) = all[id]?.name
    fun draw(c: Canvas, p: Page, x: Float, y: Float, s: Float, paint: Paint) {
        val t = all[p.paper] ?: return
        val face = paint.typeface; t.draw(Sheet(c, x, y, s, paint, p.h.toFloat(), p.tint)); paint.typeface = face; paint.style = Paint.Style.FILL; paint.strokeCap = Paint.Cap.BUTT
    }
    /** For papers with one even set of lines: the first line and the space between them. */
    fun ruled(id: Int): Pair<Float, Float>? = when (id) { 21 -> 66f to 105.6f; 22 -> 158f to 45f; 104 -> 158f to 100f; else -> null }

    /** The tabs, in Samsung's order, with our own groups between Creative and Custom. */
    val groups: List<Pair<String, List<Int>>> = listOf(
        "Basic" to listOf(0) + (12..21) + listOf(1, 2, 3, 4, 5),
        "Academic" to (22..27) + listOf(6) + (28..39) + 55,
        "Planners" to (56..63) + listOf(11, 7) + (64..75),
        "Journals" to (85..93).toList(),
        "Creative" to (94..110) + listOf(8, 10),
        "Maths" to listOf(9) + (40..54),
        "Work" to (76..84).toList(),
    )

    private const val WARM = 0xFFFBF5E9.toInt(); private const val COOL = 0xFFEEF3FA.toInt(); private const val MINT = 0xFFEFF7F5.toInt(); private const val LILAC = 0xFFF5F2F9.toInt(); private const val LEAF = 0xFFF3F6E9.toInt()
    private const val BLUE2 = 0xFFB9CDEB.toInt(); private const val GREEN2 = 0xFFAFC9BC.toInt(); private const val RED2 = 0xFFE7A6A2.toInt(); private const val OLIVE = 0xFFC9D1A0.toInt()

    private fun Sheet.months(top: Float, bottom: Float, f: (Int, Float, Float, Float, Float) -> Unit) { val w = 936f / 3; val t = (bottom - top) / 4; for (i in 0..11) f(i, 32 + i % 3 * w, top + i / 3 * t, 32 + (i % 3 + 1) * w, top + (i / 3 + 1) * t) }
    private fun Sheet.week(l: Float, t: Float, r: Float, b: Float, weeks: Int, names: Boolean = true) {
        val w = (r - l) / 7; val g = (b - t - 36) / weeks
        for (i in 0..7) col(l + i * w, t, b); row(t, l, r, Sheet.MID, 1.8f); row(t + 36, l, r); for (i in 1..weeks) row(t + 36 + i * g, l, r)
        if (names) for (i in 0..6) say(Sheet.DAYS[i], l + (i + .5f) * w, t + 25, 14f, Sheet.MID, 0)
    }

    init {
        // ---------------------------------------------------------------- basic
        add(21, "Oxford") { rows(66f, h - 8, 105.6f, 0f, 1000f, 0xFFCACACA.toInt()); col(196f, 0f, h, RED2, 1.6f); col(208f, 0f, h, RED2, 1.6f) }

        // ---------------------------------------------------------------- academic
        add(22, "Notebook") { say("/", 762f, 96f, 26f, Sheet.MID, bold = false); say("/", 862f, 96f, 26f, Sheet.MID, bold = false); row(113f, v = Sheet.MID, w = 2.4f); rows(158f, h - 30, 45f, v = 0xFFB4B4B6.toInt()) }
        add(23, "Planner 1") { row(130f, v = Sheet.SOFT); months(130f, h - 34) { i, l, t, r, b -> say(Sheet.MONTHS[i], l + 18, t + 40, 17f, Sheet.TEXT); if (i % 3 < 2) col(r, t, b, Sheet.FAINT); if (i > 2) row(t, l, r, Sheet.FAINT) }; row(h - 34, w = 2f) }
        add(24, "Planner 2") { fill(32f, 76f, 968f, 156f, 0xFFF0F0F1.toInt()); months(186f, h - 34) { i, l, t, r, b -> box(l, t, r, b); row(t + 50, l, r); say(Sheet.MONTHS[i], (l + r) / 2, t + 32, 15f, Sheet.MID, 0) } }
        add(25, "Planner 3") { var q = 178f; var n = 0; while (q + 40 <= h - 34) { if (n % 2 == 0) fill(32f, q, 968f, q + 40, COOL); row(q); q += 40; n++ }; row(q); row(106f); cols(92f, 968f, 73f, 106f, q); line(32f, 106f, 92f, 178f) }
        add(26, "Planner 4") {
            fill(32f, 62f, 168f, 92f, WARM); say("DAILY PLAN", 44f, 84f, 17f); row(72f, 640f, 968f); say("/", 760f, 104f, 22f, Sheet.MID, bold = false); say("/", 850f, 104f, 22f, Sheet.MID, bold = false)
            row(120f, v = Sheet.MID, w = 2f); row(166f, v = Sheet.FAINT); col(500f, 120f, 166f, Sheet.FAINT); row(256f, v = Sheet.MID, w = 2f); fill(32f, 300f, 968f, 346f, WARM); row(300f, v = Sheet.MID, w = 2f)
            rows(346f, 780f, 45f, v = Sheet.FAINT); row(346f); col(290f, 300f, 794f, Sheet.MID); col(906f, 300f, 794f, Sheet.MID); path(Sheet.MID, 2f, 924f, 322f, 934f, 332f, 952f, 312f); row(794f, v = Sheet.MID, w = 2f); row(842f, v = Sheet.MID, w = 2f)
            var q = 842f; var n = 0; while (q + 42 <= h - 30) { row(q + 42, v = Sheet.FAINT); ring(46f, q + 21, 9f, Sheet.MID); if (n < 24) { say("${(6 + n) % 24}", 522f, q + 27, 14f, Sheet.MID, 0); say("${(6 + n + 13) % 24}", 754f, q + 27, 14f, Sheet.MID, 0) }; q += 42; n++ }
            cols(546f, 730f, 30.6f, 842f, q, Sheet.FAINT); cols(780f, 968f, 31.3f, 842f, q, Sheet.FAINT); for (a in floatArrayOf(498f, 546f, 730f, 780f)) col(a, 842f, q, Sheet.MID); row(q, v = Sheet.MID, w = 2f) }
        add(27, "School schedule") {
            say("CLASS INFORMATION", 500f, 54f, 15f, Sheet.MID, 0); fill(32f, 76f, 968f, 118f, LEAF); row(210f, v = OLIVE, w = 2f); row(254f, v = OLIVE); row(300f, v = OLIVE, w = 2f); col(344f, 210f, 254f, OLIVE); col(656f, 210f, 300f, OLIVE)
            for ((t, a) in listOf("Subject" to 44f, "Time" to 356f, "Teacher" to 668f)) say(t, a, 238f, 14f, Sheet.MID); say("Room", 44f, 283f, 14f, Sheet.MID); say("Contact", 668f, 283f, 14f, Sheet.MID)
            val b = h - 344; rows(345f, b, 45f, v = Sheet.FAINT); col(344f, 300f, b, OLIVE, 2f); row(b, v = OLIVE, w = 2f); fill(32f, b + 4, 968f, h - 34, 0xFFFAFBF5.toInt()); dots(54f, b + 26, 950f, h - 50, 22.4f, 0xFFDDE2C6.toInt(), 1.3f) }
        fun cornell(id: Int, name: String, fill: Sheet.(Float, Float) -> Unit) = add(id, name) { fill(130f, h - 260); row(130f, 0f, 1000f, RED2, 2f); col(280f, 130f, h - 260, RED2, 2f); row(h - 260, 0f, 1000f, RED2, 2f); say("Topic", 32f, 60f, 16f, Sheet.MID); say("Cues", 32f, 164f, 16f, Sheet.MID); say("Summary", 32f, h - 226, 16f, Sheet.MID) }
        cornell(28, "Cornell (grid)") { a, b -> grid(280f, a, 1000f, b, 40f) }
        cornell(29, "Cornell (dot)") { a, b -> dots(320f, a + 40, 980f, b - 20, 40f) }
        add(30, "Lecture notes") { head("Lecture notes"); say("Course", 32f, 122f, 15f, Sheet.MID); row(130f, 100f, 480f); say("Lecturer", 510f, 122f, 15f, Sheet.MID); row(130f, 590f, 968f); part("Key ideas", 32f, 160f, 968f, 330f, 42f, WARM)
            rows(390f, h - 250, 45f, 32f, 700f); col(724f, 360f, h - 250, RED2, 1.6f); say("Questions", 744f, 382f, 16f, Sheet.MID); part("To review", 32f, h - 222, 968f, h - 34, 42f, COOL) }
        add(31, "Timetable") { head("Timetable"); val w = 852f / 6; val g = (h - 34 - 170) / 12; row(130f, v = Sheet.MID, w = 2f); for (i in 0..6) col(116 + i * w, 130f, h - 34); col(32f, 130f, h - 34)
            for (i in 0..5) say(Sheet.DAYS[i], 116 + (i + .5f) * w, 157f, 15f, Sheet.MID, 0); for (i in 0..12) row(170 + i * g); for (i in 0..11) { say("${(7 + i) % 12 + 1}:00", 74f, 170 + i * g + 26, 14f, Sheet.MID, 0); row(170 + (i + .5f) * g, 116f, 968f, Sheet.FAINT) } }
        add(32, "Assignment tracker") { head("Assignments"); val at = floatArrayOf(32f, 90f, 300f, 640f, 790f, 968f); fill(32f, 120f, 968f, 166f, COOL); val e = 166 + ((h - 200) / 56).toInt() * 56f; rows(166f, e, 56f); for (a in at) col(a, 120f, e); row(120f, v = Sheet.MID, w = 2f)
            for ((n, t) in listOf("Subject", "Task", "Due", "Grade").withIndex()) say(t, at[n + 1] + 12, 150f, 15f, Sheet.MID); var q = 194f; while (q < e) { tick(49f, q); q += 56 } }
        add(33, "Reading notes") { head("Reading notes"); for ((n, t) in listOf("Title", "Author", "Pages").withIndex()) { say(t, 32f, 126f + n * 42, 15f, Sheet.MID); row(134f + n * 42, 100f, 968f) }; val m = h * .56f; part("Main argument", 32f, 250f, 968f, 420f, 42f, WARM); part("Evidence and quotes", 32f, 440f, 490f, m + 180); part("My thoughts", 510f, 440f, 968f, m + 180); part("Questions to follow up", 32f, m + 200, 968f, h - 34) }
        add(34, "Essay plan") { head("Essay plan"); part("Question", 32f, 110f, 968f, 220f, 0f, WARM); part("Thesis", 32f, 238f, 968f, 360f, 42f); val g = (h - 34 - 380 - 190) / 3; for (i in 0..2) { val t = 380 + i * g; part("Point ${i + 1}", 32f, t, 490f, t + g - 18, 42f); part("Evidence", 510f, t, 968f, t + g - 18, 42f, COOL) }; part("Conclusion", 32f, h - 206, 968f, h - 34, 42f) }
        add(35, "Lab report") { head("Lab report"); part("Aim", 32f, 110f, 968f, 230f, 42f); part("Apparatus", 32f, 248f, 380f, 560f, 42f); part("Method", 398f, 248f, 968f, 560f, 42f); val b = h * .74f; box(32f, 578f, 968f, b, Sheet.SOFT, 1.4f); grid(32f, 578f, 968f, b, 23.4f, Sheet.FAINT, .8f); part("Results and errors", 32f, b + 18, 490f, h - 34, 42f); part("Conclusion", 510f, b + 18, 968f, h - 34, 42f, MINT) }
        add(36, "Revision planner") { head("Revision planner"); val g = (h - 34 - 170) / 14; fill(32f, 120f, 968f, 170f, LILAC); for (i in 0..14) row(170 + i * g); for (a in floatArrayOf(32f, 420f, 968f)) col(a, 120f, h - 34); say("Topic", 46f, 152f, 15f, Sheet.MID)
            for ((n, t) in listOf("Read", "Notes", "Practice", "Review 1", "Review 2").withIndex()) { val a = 420 + n * 109.6f; say(t, a + 55, 152f, 14f, Sheet.MID, 0); for (i in 0..13) tick(a + 42, 170 + (i + .5f) * g, 26f) } }
        add(37, "Flash cards") { val g = (h - 80) / 4; for (i in 0..7) { val l = 32 + i % 2 * 477f; val t = 32 + i / 2 * (g + 5.3f); box(l, t, l + 459, t + g - 12, Sheet.SOFT, 1.6f, 16f); row(t + 60, l + 20, l + 439, RED2); rows(t + 105, t + g - 34, 45f, l + 20, l + 439, Sheet.FAINT) } }
        add(38, "Vocabulary") { head("Vocabulary"); for ((n, t) in listOf("Word", "Meaning", "Example").withIndex()) say(t, floatArrayOf(44f, 312f, 640f)[n], 122f, 15f, Sheet.MID); rows(140f, h - 34, 52f); col(300f, 100f, h - 34, RED2); col(628f, 100f, h - 34, Sheet.SOFT) }
        add(39, "Formula sheet") { head("Formulas"); val g = (h - 34 - 110) / 6; for (i in 0..11) { val l = 32 + i % 2 * 477f; val t = 110 + i / 2 * g; box(l, t, l + 459, t + g - 16, Sheet.SOFT, 1.4f, 10f); row(t + 40, l, l + 459, Sheet.FAINT); fill(l + 2, t + 2, l + 457, t + 39, COOL, 8f) } }
        add(55, "Derivation") { head("Derivation"); say("Given", 32f, 124f, 15f, Sheet.MID); row(178f); say("To show", 510f, 124f, 15f, Sheet.MID); col(500f, 100f, 178f); say("Step", 32f, 210f, 15f, Sheet.MID); say("Reason", 690f, 210f, 15f, Sheet.MID); rows(230f, h - 100, 58f, v = Sheet.FAINT); col(676f, 178f, h - 100, BLUE2, 1.8f); row(h - 92, v = Sheet.MID, w = 2f); say("Result", 32f, h - 60, 15f, Sheet.MID); box(690f, h - 78, 968f, h - 34, Sheet.MID, 2f, 6f) }

        // ---------------------------------------------------------------- planners
        add(56, "Checklist") { val g = 104f; var q = g; while (q <= h) { row(q, 0f, 1000f); q += g }; q = g / 2; while (q < h - 20) { tick(66f, q, 38f); q += g } }
        add(57, "Weekly planner") { val g = (h - 74) / 7; for (i in 0..7) row(74 + i * g, 0f, 1000f); col(142f, 74f, h); for (i in 0..6) say(Sheet.DAYS[i], 71f, 74 + i * g + 40, 18f, Sheet.MID, 0) }
        add(58, "Monthly plan") { row(182f, 334f, 664f); row(242f, 0f, 1000f); row(298f, 0f, 1000f); val g = (h - 298) / 5; for (i in 1..5) row(298 + i * g, 0f, 1000f); for (i in 1..6) col(i * 142.86f, 242f, h); for (i in 0..6) say(Sheet.DAYS[i], (i + .5f) * 142.86f, 278f, 16f, Sheet.MID, 0) }
        add(59, "Monthly planner") { row(74f, v = Sheet.MID, w = 2f); rows(120f, 212f, 46f, v = Sheet.FAINT); fill(32f, 76f, 174f, 256f, 0xFFF1F1F2.toInt()); col(174f, 74f, 258f); row(258f, v = Sheet.MID, w = 2f); fill(32f, 304f, 968f, 392f, 0xFFF1F1F2.toInt()); row(304f, v = Sheet.MID, w = 2f)
            val w = 794f / 12; for (i in 0..11) say(Sheet.MONTHS[i], 174 + (i + .5f) * w, 342f, 13f, Sheet.MID, 0); cols(174f, 968f, w / 4, 392f, h - 34, Sheet.FAINT); cols(174f, 968f, w, 360f, h - 34); rows(392f, h - 40, 45f); row(h - 34, v = Sheet.MID, w = 2f) }
        add(60, "Work planner") { say("QUARTERLY", 32f, 58f, 17f); row(76f, v = GREEN2); row(142f, v = GREEN2, w = 2f); line(32f, 76f, 76f, 142f, GREEN2); val g = (h - 34 - 142) / 31; for (i in 1..31) { row(142 + i * g, v = 0xFFD5E2DB.toInt()); say("%02d".format(i), 54f, 142 + (i - .3f) * g, 14f, Sheet.MID, 0) }; for (a in floatArrayOf(76f, 373f, 671f)) col(a, 76f, h - 34, GREEN2, 1.8f); row(h - 34, v = GREEN2, w = 2f) }
        add(61, "Health planner") { say("WORKOUT PLAN", 32f, 58f, 16f); fill(32f, 76f, 968f, 300f, MINT); row(300f, v = 0xFFB6D6D3.toInt(), w = 2f); rows(345f, 480f, 45f, v = 0xFFD9E9E7.toInt()); row(525f, v = 0xFFB6D6D3.toInt(), w = 2f); say("BEFORE", 32f, 600f, 15f, Sheet.MID); say("AFTER", 512f, 600f, 15f, Sheet.MID)
            fill(32f, 618f, 488f, 1106f, MINT); fill(512f, 618f, 968f, 1106f, MINT); for (l in floatArrayOf(32f, 512f)) { row(1150f, l, l + 456, 0xFFB6D6D3.toInt(), 2f); rows(1195f, h - 34, 45f, l, l + 456, 0xFFD9E9E7.toInt()); col(l + 228, 1150f, h - 34, 0xFFB6D6D3.toInt()) } }
        add(62, "Travel plan") { say("TRAVEL PLAN", 32f, 58f, 16f); fill(32f, 76f, 968f, 146f, 0xFFF1F1F2.toInt()); for ((t, a, b) in listOf(Triple("Dates", 44f, 176f), Triple("With", 512f, 176f), Triple("Stay", 44f, 220f))) say(t, a, b, 14f, Sheet.MID); row(190f, v = Sheet.FAINT); col(500f, 146f, 190f); row(234f); val m = h * .69f; grid(32f, 234f, 968f, m, 23.4f, Sheet.FAINT, .8f); box(32f, 234f, 968f, m); rows(m + 45, h - 40, 45f, v = Sheet.FAINT); col(670f, m, h - 34); row(h - 34, v = Sheet.MID, w = 2f) }
        add(63, "Monthly budget") { fill(32f, 76f, 968f, 210f, LILAC); val v = 0xFFC9BFD8.toInt(); row(76f, v = v, w = 2f); row(210f, v = v, w = 2f); for (i in 0..30) { ring(78 + i % 7 * 56f, 270 + i / 7 * 79f, 20f, v); say("${i + 1}", 78 + i % 7 * 56f, 276 + i / 7 * 79f, 14f, Sheet.MID, 0) }; rows(260f, 620f, 45f, 495f, 968f, Sheet.FAINT)
            row(662f, v = v, w = 2f); rows(707f, 1020f, 45f, v = Sheet.FAINT); for ((t, a) in listOf("Date" to 44f, "Item" to 180f, "In" to 634f, "Out" to 805f)) say(t, a, 694f, 14f, Sheet.MID); for (a in floatArrayOf(164f, 620f, 790f)) col(a, 662f, 1066f, v); row(1066f, v = v, w = 2f); say("Notes", 44f, 1098f, 14f, Sheet.MID); fill(32f, 1112f, 968f, h - 38, LILAC); row(h - 34, v = v, w = 2f) }
        add(64, "Daily planner") { head("Today"); say("Schedule", 32f, 124f, 16f, Sheet.MID); val g = (h - 34 - 140) / 17; for (i in 0..17) row(140 + i * g, 32f, 500f, if (i == 0) Sheet.MID else Sheet.SOFT); for (i in 0..16) { say("${(5 + i) % 12 + 1} ${if (i < 6) "am" else "pm"}", 44f, 140 + i * g + 28, 14f, Sheet.MID); row(140 + (i + .5f) * g, 120f, 500f, Sheet.FAINT) }; col(110f, 140f, h - 34)
            say("Top three", 530f, 124f, 16f, Sheet.MID); for (i in 0..2) { ring(556f, 176 + i * 62f, 18f, Sheet.MID); say("${i + 1}", 556f, 182 + i * 62f, 16f, Sheet.MID, 0); row(204 + i * 62f, 590f, 968f) }; say("To do", 530f, 384f, 16f, Sheet.MID); for (i in 0..8) { tick(530f, 424 + i * 48f); row(448 + i * 48f, 570f, 968f, Sheet.FAINT) }; part("Notes", 530f, 870f, 968f, h - 34, 44f, WARM) }
        add(65, "Priority matrix") { head("Priorities"); val m = (110 + h - 34) / 2; for ((n, q) in listOf("Do now" to WARM, "Plan it" to COOL, "Hand over" to MINT, "Drop it" to LILAC).withIndex()) { val l = 62 + n % 2 * 458f; val t = if (n < 2) 140f else m + 10; val b = if (n < 2) m - 4 else h - 34; fill(l, t, l + 448, b, q.second, 12f); say(q.first, l + 18, t + 36, 20f, Sheet.TEXT); rows(t + 96, b - 20, 48f, l + 18, l + 430, 0xFFE0E0E2.toInt()) }; say("Urgent", 286f, 130f, 15f, Sheet.MID, 0); say("Not urgent", 744f, 130f, 15f, Sheet.MID, 0) }
        add(66, "Task board") { head("Task board"); for ((n, t) in listOf("To do", "Doing", "Done").withIndex()) { val l = 32 + n * 316f; fill(l, 110f, l + 304, 160f, intArrayOf(WARM, COOL, MINT)[n], 10f); say(t, l + 152, 142f, 18f, Sheet.TEXT, 0); val g = (h - 34 - 172) / 5; for (i in 0..4) box(l, 172 + i * g, l + 304, 172 + (i + 1) * g - 12, Sheet.FAINT, 1.6f, 10f) } }
        add(67, "Goal planner") { head("My goal"); part("What I want", 32f, 110f, 968f, 250f, 44f, WARM); part("Why it matters", 32f, 268f, 968f, 420f, 44f); say("Steps", 32f, 466f, 16f, Sheet.MID); say("By when", 780f, 466f, 15f, Sheet.MID); val e = h - 290; var q = 510f; while (q < e) { tick(32f, q); row(q + 26, 76f, 750f); row(q + 26, 780f, 968f); q += 58 }; say("Progress", 32f, h - 224, 16f, Sheet.MID); for (i in 0..9) { box(32 + i * 94.6f, h - 206, 116 + i * 94.6f, h - 160, Sheet.SOFT, 1.5f, 8f); say("${(i + 1) * 10}%", 74 + i * 94.6f, h - 176, 14f, Sheet.MID, 0) }; part("Reward", 32f, h - 136, 968f, h - 34, 0f, MINT) }
        add(68, "Habit tracker") { head("Habit tracker"); val w = 26.4f; val g = (h - 34 - 160) / 16; for (i in 0..30) say("${i + 1}", 150 + (i + .5f) * w, 148f, 11f, Sheet.MID, 0); for (k in 0..15) { if (k % 2 == 0) fill(32f, 160 + k * g, 968f, 160 + (k + 1) * g, COOL); for (i in 0..30) ring(150 + (i + .5f) * w, 160 + (k + .5f) * g, 10f, Sheet.SOFT) }; row(160f); row(h - 34); col(146f, 120f, h - 34) }
        add(69, "Project planner") { head("Project"); part("Goal", 32f, 110f, 968f, 230f, 42f, WARM); part("People", 32f, 248f, 490f, 420f, 42f); part("Resources", 510f, 248f, 968f, 420f, 42f); val b = h - 250; fill(32f, 440f, 968f, 484f, COOL); for ((t, a) in listOf("Task" to 80f, "Who" to 566f, "Due" to 712f, "Done" to 868f)) say(t, a, 468f, 15f, Sheet.MID); var q = 484f; while (q + 50 <= b) { q += 50; row(q); tick(906f, q - 25) }; for (a in floatArrayOf(32f, 550f, 700f, 855f, 968f)) col(a, 440f, q); part("Risks and notes", 32f, q + 18, 968f, h - 34, 42f) }
        add(70, "Meeting notes") { head("Meeting"); for ((n, t) in listOf("Topic", "People").withIndex()) { say(t, 32f, 126f + n * 44, 15f, Sheet.MID); row(134f + n * 44, 110f, 968f) }; part("Agenda", 32f, 200f, 968f, 380f, 42f, COOL); say("Notes", 32f, 424f, 16f, Sheet.MID); rows(470f, h - 350, 45f, v = Sheet.FAINT); say("Actions", 32f, h - 300, 16f, Sheet.MID); say("Who", 640f, h - 300, 15f, Sheet.MID); say("By", 820f, h - 300, 15f, Sheet.MID); for (i in 0..4) { val q = h - 262 + i * 50; tick(32f, q); row(q + 24, 76f, 620f); row(q + 24, 640f, 800f); row(q + 24, 820f, 968f) } }
        add(71, "Week at a glance") { head("This week"); val m = (h - 34 + 110) / 2; val w = 936f / 4; for (i in 0..7) { val l = 32 + i % 4 * w; val t = if (i < 4) 110f else m; box(l, t, l + w, t + m - 110); fill(l + 1, t + 1, l + w - 1, t + 42, if (i < 7) COOL else WARM); say(if (i < 7) Sheet.DAYS[i] else "NOTES", l + 14, t + 29, 16f, Sheet.TEXT); rows(t + 87, t + m - 130, 45f, l + 12, l + w - 12, Sheet.FAINT) } }
        add(72, "Year at a glance") { say("Year", 32f, 62f, 26f); row(86f, v = Sheet.MID, w = 2.2f); months(100f, h - 34) { i, l, t, r, b -> val w = (r - l - 24) / 7; val g = (b - t - 80) / 6; say(Sheet.MONTHS[i], l + 14, t + 36, 18f, Sheet.TEXT); for (d in 0..6) say("MTWTFSS"[d].toString(), l + 12 + (d + .5f) * w, t + 66, 12f, Sheet.MID, 0); for (k in 0..6) row(t + 76 + k * g, l + 12, r - 12, Sheet.FAINT); for (k in 0..7) col(l + 12 + k * w, t + 76, t + 76 + 6 * g, Sheet.FAINT) } }
        add(73, "Meal planner") { head("Meals"); val g = (h - 34 - 156) / 9; fill(32f, 112f, 968f, 156f, LEAF); for ((n, t) in listOf("Breakfast", "Lunch", "Snack", "Dinner").withIndex()) say(t, 132 + (n + .5f) * 209, 141f, 15f, Sheet.MID, 0); for (i in 0..7) row(156 + i * g); for (i in 0..6) say(Sheet.DAYS[i], 82f, 156 + (i + .5f) * g + 6, 16f, Sheet.MID, 0); for (i in 0..4) col(132 + i * 209f, 112f, 156 + 7 * g); part("Shopping list", 32f, 156 + 7 * g + 18, 968f, h - 34, 44f, LEAF) }
        add(74, "Gantt chart") { head("Timeline"); val w = 660f / 12; val g = 48f; var q = 170f; for (i in 0..11) say("W${i + 1}", 308 + (i + .5f) * w, 150f, 13f, Sheet.MID, 0); var n = 0; while (q + g <= h - 34) { if (n % 2 == 0) fill(32f, q, 968f, q + g, 0xFFF6F6F7.toInt()); row(q, v = Sheet.FAINT); q += g; n++ }; row(q); cols(308f, 968f, w, 130f, q, Sheet.FAINT); col(308f, 120f, q, Sheet.MID); row(170f); say("Task", 44f, 150f, 15f, Sheet.MID) }
        add(75, "Focus sessions") { head("Focus"); part("Today I will finish", 32f, 110f, 968f, 230f, 42f, WARM); var q = 270f; var n = 1; while (q + 84 <= h - 34) { say("$n", 58f, q + 42, 22f, Sheet.MID, 0); row(q + 52, 96f, 640f); for (i in 0..3) { ring(690 + i * 74f, q + 34, 26f, Sheet.SOFT, 1.6f); line(690 + i * 74f, q + 34, 690 + i * 74f, q + 18, Sheet.SOFT); line(690 + i * 74f, q + 34, 700 + i * 74f, q + 34, Sheet.SOFT) }; q += 84; n++ } }

        // ---------------------------------------------------------------- work
        fun quad(id: Int, name: String, t: List<String>, c: List<Int>) = add(id, name) { head(name); val m = (110 + h - 34) / 2; for (n in 0..3) { val l = 32 + n % 2 * 474f; val a = if (n < 2) 110f else m + 6; part(t[n], l, a, l + 462, if (n < 2) m - 6 else h - 34, 46f, c[n]) } }
        quad(76, "SWOT", listOf("Strengths", "Weaknesses", "Opportunities", "Threats"), listOf(MINT, WARM, COOL, LILAC))
        fun canvas(id: Int, name: String, t: List<String>) = add(id, name) { head(name); val b = h * .70f; val m = (110 + b) / 2; val w = 187.2f
            fun p(n: Int, l: Float, a: Float, r: Float, z: Float) { box(l, a, r, z, Sheet.SOFT, 1.6f); say(t[n], l + 12, a + 28, 14f, Sheet.MID) }
            p(0, 32f, 110f, 32 + w, b); p(1, 32 + w, 110f, 32 + 2 * w, m); p(2, 32 + w, m, 32 + 2 * w, b); fill(32 + 2 * w, 110f, 32 + 3 * w, b, WARM); p(3, 32 + 2 * w, 110f, 32 + 3 * w, b); p(4, 32 + 3 * w, 110f, 32 + 4 * w, m); p(5, 32 + 3 * w, m, 32 + 4 * w, b); p(6, 32 + 4 * w, 110f, 968f, b); p(7, 32f, b, 500f, h - 34); p(8, 500f, b, 968f, h - 34) }
        canvas(77, "Business canvas", listOf("Partners", "Activities", "Resources", "Value offered", "Relationships", "Channels", "Customers", "Costs", "Income"))
        canvas(78, "Lean canvas", listOf("Problem", "Solution", "Key numbers", "Unique value", "Unfair edge", "Channels", "Customers", "Costs", "Income"))
        add(79, "Five forces") { head("Five forces"); val m = (110 + h - 34) / 2; part("Rivalry", 340f, m - 170, 660f, m + 170, 46f, WARM); part("New entrants", 340f, 110f, 660f, m - 200, 46f, COOL); part("Substitutes", 340f, m + 200, 660f, h - 34, 46f, COOL); part("Suppliers", 32f, m - 170, 310f, m + 170, 46f, MINT); part("Buyers", 690f, m - 170, 968f, m + 170, 46f, MINT)
            path(Sheet.MID, 2f, 490f, m - 184, 500f, m - 174, 510f, m - 184); path(Sheet.MID, 2f, 490f, m + 184, 500f, m + 174, 510f, m + 184); path(Sheet.MID, 2f, 316f, m - 10, 326f, m, 316f, m + 10); path(Sheet.MID, 2f, 684f, m - 10, 674f, m, 684f, m + 10) }
        add(80, "Ledger") { head("Ledger"); fill(32f, 112f, 968f, 156f, LEAF); for ((t, a) in listOf("Date" to 44f, "Details" to 164f, "Debit" to 566f, "Credit" to 700f, "Balance" to 836f)) say(t, a, 141f, 15f, Sheet.MID); rows(156f, h - 34, 40f, v = 0xFFCBDCC9.toInt()); for (a in floatArrayOf(150f, 552f, 686f, 822f)) { col(a, 112f, h - 34, RED2); if (a > 500) col(a + 5, 112f, h - 34, RED2) } }
        add(81, "Decision matrix") { head("Decision"); val w = 700f / 5; val g = (h - 34 - 170) / 14; fill(32f, 112f, 968f, 170f, COOL); say("Option", 46f, 148f, 15f, Sheet.MID); for (i in 0..14) row(170 + i * g); col(32f, 112f, h - 34); for (i in 0..5) col(268 + i * w, 112f, h - 34); say("Total", 898f, 148f, 15f, Sheet.MID, 0) }
        add(82, "Goals and results") { head("Goals and results"); val g = (h - 34 - 110) / 3; for (i in 0..2) { val t = 110 + i * g; fill(32f, t, 968f, t + 64, intArrayOf(WARM, COOL, MINT)[i], 10f); say("Goal ${i + 1}", 48f, t + 40, 17f, Sheet.TEXT); for (k in 0..3) { val q = t + 64 + (k + 1) * (g - 90) / 4; row(q, 48f, 720f); say("Result", 48f, q - 34, 13f, Sheet.MID); box(740f, q - 26, 968f, q - 6, Sheet.SOFT, 1.4f, 10f) } } }
        add(83, "Cause and effect") { head("Cause and effect"); val m = h / 2 + 20; line(50f, m, 780f, m, Sheet.MID, 2.6f); box(780f, m - 90, 968f, m + 90, Sheet.MID, 2f, 10f); say("Problem", 874f, m - 60, 15f, Sheet.MID, 0); for ((n, t) in listOf("People", "Process", "Tools", "Materials", "Place", "Measures").withIndex()) { val a = 130 + n % 3 * 230f; val up = n < 3; val e = if (up) m - 400 else m + 400; line(a, e, a + 130, m, Sheet.SOFT, 2f); box(a - 80, if (up) e - 50 else e, a + 80, if (up) e else e + 50, Sheet.SOFT, 1.6f, 8f); say(t, a, if (up) e - 18 else e + 32, 16f, Sheet.TEXT, 0); for (k in 1..3) { val f = k / 4f; val yy = e + (m - e) * f; row(yy, a + 130 * f - 90, a + 130 * f, Sheet.FAINT) } } }
        add(84, "Two by two") { val a = 90f; val t = 90f; val r = 950f; val b = h - 120; box(a, t, r, b, Sheet.SOFT, 1.6f); row((t + b) / 2, a, r, Sheet.MID, 2f); col((a + r) / 2, t, b, Sheet.MID, 2f); row(b + 40, a, r, Sheet.MID); path(Sheet.MID, 2f, r - 12, b + 30, r, b + 40, r - 12, b + 50); col(50f, t, b, Sheet.MID); path(Sheet.MID, 2f, 40f, t + 12, 50f, t, 60f, t + 12); say("Low", a, b + 76, 15f, Sheet.MID); say("High", r, b + 76, 15f, Sheet.MID, 1) }

        // ---------------------------------------------------------------- journals
        add(85, "Daily journal") { row(72f, v = Sheet.MID, w = 2f); val g = (h - 34 - 186) / 2 + 10; for (k in 0..1) { val t = 186 + k * g; val b = t + g - 110 + k * 90; row(t, v = Sheet.MID, w = 2f); row(t + 46, 32f, 508f); say("/", 110f, t + 34, 20f, Sheet.MID, bold = false); say("/", 200f, t + 34, 20f, Sheet.MID, bold = false); col(284f, t, t + 46); for (i in 0..4) face(314 + i * 42f, t + 23, 13f, i); grid(32f, t + 46, 508f, b, 23.8f, Sheet.FAINT, .8f); col(508f, t, b, Sheet.MID); rows(t + 46, b - 10, 46f, 508f, 968f); row(b, v = Sheet.MID, w = 2f) } }
        add(86, "Movie/book review") { say("REVIEW", 32f, 58f, 16f, RED2); box(32f, 76f, 350f, 530f); row(76f, 386f, 968f, Sheet.MID, 2f); say("Title", 386f, 112f, 14f, Sheet.MID); row(210f, 386f, 968f); say("/", 800f, 242f, 20f, Sheet.MID, bold = false); say("/", 880f, 242f, 20f, Sheet.MID, bold = false); row(256f, 386f, 968f, Sheet.FAINT); col(724f, 210f, 300f); for (i in 0..4) star(756 + i * 44f, 278f, 14f); rows(300f, 530f, 46f, 386f, 968f, Sheet.FAINT); row(300f, 386f, 968f); rows(572f, 800f, 45f, v = Sheet.FAINT); row(572f, v = Sheet.MID); row(800f); grid(32f, 844f, 968f, h - 34, 23.4f, Sheet.FAINT, .8f); box(32f, 844f, 968f, h - 34) }
        add(87, "Pet care log") { say("PROFILE", 32f, 100f, 16f, Sheet.MID); fill(32f, 120f, 968f, 660f, COOL); rows(706f, 844f, 46f, v = BLUE2); col(344f, 798f, 844f, BLUE2); col(656f, 798f, 844f, BLUE2); for ((t, a) in listOf("Age" to 44f, "Weight" to 356f, "Vet" to 668f)) say(t, a, 828f, 14f, Sheet.MID); say("Name", 44f, 692f, 14f, Sheet.MID); grid(32f, 888f, 968f, h - 34, 23.4f, 0xFFDCE8F2.toInt(), .8f); box(32f, 888f, 968f, h - 34, BLUE2) }
        add(88, "Gratitude") { head("Gratitude"); part("Today I am thankful for", 32f, 110f, 968f, 420f, 60f, WARM); part("What made me smile", 32f, 440f, 490f, 760f, 48f); part("Someone I appreciate", 510f, 440f, 968f, 760f, 48f); part("A small win", 32f, 780f, 968f, 960f, 48f, MINT); part("Tomorrow I look forward to", 32f, 980f, 968f, h - 34, 48f, LILAC) }
        add(89, "Mood tracker") { head("Mood"); for (i in 0..4) face(90 + i * 60f, 140f, 20f, i); val g = 150f; for (i in 0..30) { val a = 98 + i % 7 * 134f; val b = 270 + i / 7 * g; ring(a, b, 50f, Sheet.SOFT, 1.8f); say("${i + 1}", a, b + 7, 18f, Sheet.MID, 0) }; part("What changed my mood", 32f, 980f, 968f, h - 34, 48f, COOL) }
        add(90, "Reading log") { head("Reading log"); fill(32f, 112f, 968f, 156f, WARM); for ((t, a) in listOf("Title" to 44f, "Author" to 444f, "Finished" to 664f, "Rating" to 806f)) say(t, a, 141f, 15f, Sheet.MID); var q = 156f; while (q + 56 <= h - 34) { for (i in 0..4) star(822 + i * 32f, q + 28, 11f, Sheet.SOFT); q += 56; row(q) }; for (a in floatArrayOf(430f, 650f, 792f)) col(a, 112f, q) }
        add(91, "Weekly reflection") { head("My week"); val g = (h - 34 - 110) / 5; for ((n, t) in listOf("What went well", "What was hard", "What I learned", "What to change", "Next week's focus").withIndex()) part(t, 32f, 110 + n * g, 968f, 110 + (n + 1) * g - 16, 46f, intArrayOf(MINT, 0, COOL, 0, WARM)[n]) }
        add(92, "Workout log") { head("Workout"); fill(32f, 112f, 968f, 156f, MINT); say("Exercise", 44f, 141f, 15f, Sheet.MID); val w = 640f / 5; for (i in 0..4) say("Set ${i + 1}", 328 + (i + .5f) * w, 141f, 15f, Sheet.MID, 0); var q = 156f; while (q + 64 <= h - 200) { q += 64; row(q); row(q - 32, 328f, 968f, Sheet.FAINT) }; for (i in 0..4) col(328 + i * w, 112f, q); part("How it felt", 32f, q + 18, 968f, h - 34, 44f) }
        add(93, "Sleep tracker") { head("Sleep"); val w = 780f / 24; val g = (h - 34 - 160) / 31; for (i in 0..23 step 2) say("${(i + 18) % 24}", 100 + i * w, 148f, 12f, Sheet.MID, 0); for (i in 0..31) row(160 + i * g, 100f, 880f, Sheet.FAINT); cols(100f, 880f, w, 160f, h - 34, Sheet.FAINT); for (i in 0..30) say("${i + 1}", 66f, 160 + (i + .72f) * g, 13f, Sheet.MID, 0); say("Hours", 924f, 148f, 13f, Sheet.MID, 0); for (i in 0..30) row(160 + (i + .9f) * g, 896f, 952f) }

        // ---------------------------------------------------------------- creative
        fun Sheet.stave(t: Float, n: Int = 5, gap: Float = 13f) { for (i in 0 until n) row(t + i * gap, 64f, 936f, Sheet.MID, 1.3f) }
        add(94, "Music") { row(110f, 252f, 752f); var q = 200f; while (q + 60 < h - 40) { stave(q); q += 172 } }
        add(95, "Grand staff") { row(100f, 300f, 700f); var q = 180f; while (q + 180 < h - 40) { stave(q); stave(q + 118); col(64f, q, q + 170, Sheet.MID, 2.4f); col(936f, q, q + 170, Sheet.MID, 1.6f); path(Sheet.MID, 2.4f, 58f, q, 48f, q + 20, 52f, q + 70, 42f, q + 85, 52f, q + 100, 48f, q + 150, 58f, q + 170); q += 240 } }
        add(96, "Guitar tabs") { row(100f, 300f, 700f); var q = 170f; while (q + 110 < h - 30) { stave(q, 6, 19f); for ((i, t) in "EBGDAE".withIndex()) say(t.toString(), 44f, q + i * 19 + 5, 13f, Sheet.MID, 0); for (k in 0..4) col(64 + k * 218f, q, q + 95, Sheet.MID); q += 170 } }
        add(97, "Recipes and meal plan") { fill(32f, 76f, 968f, 210f, LEAF); row(76f, v = OLIVE, w = 2f); row(210f, v = OLIVE, w = 2f); val m = h * .655f; rows(255f, m - 10, 45f, 32f, 290f, Sheet.FAINT); grid(290f, 210f, 968f, m, 22.6f, Sheet.FAINT, .8f); col(290f, 210f, h - 34, OLIVE, 2f); row(m, v = OLIVE, w = 2f); rows(m + 45, h - 40, 45f, 290f, 968f, Sheet.FAINT); row(h - 34, v = OLIVE, w = 2f); say("Ingredients", 32f, 238f, 14f, Sheet.MID); say("Method", 304f, m + 30, 14f, Sheet.MID); say("Servings", 32f, m + 30, 14f, Sheet.MID) }
        fun board(id: Int, name: String, across: Int, down: Int) = add(id, name) { val w = (936f - (across - 1) * 20) / across; val g = (h - 80 - (down - 1) * 16) / down; for (i in 0 until across * down) { val l = 32 + i % across * (w + 20); val t = 46 + i / across * (g + 16); val f = minOf(w * 9 / 16, g - 60); box(l, t, l + w, t + f, Sheet.MID, 2f, 4f); rows(t + f + 34, t + g, 34f, l, l + w, Sheet.FAINT) } }
        board(98, "Storyboard", 2, 4); board(99, "Storyboard (large)", 1, 2)
        add(100, "Comic") { val a = h - 34; val r1 = 32 + (a - 32) * .3f; val r2 = 32 + (a - 32) * .62f; for ((l, t, r, b) in listOf(listOf(32f, 32f, 600f, r1 - 8), listOf(616f, 32f, 968f, r1 - 8), listOf(32f, r1 + 8, 968f, r2 - 8), listOf(32f, r2 + 8, 330f, a), listOf(346f, r2 + 8, 650f, a), listOf(666f, r2 + 8, 968f, a))) box(l, t, r, b, Sheet.MID, 3f) }
        fun Sheet.rays(cx: Float, cy: Float, n: Int, v: Int = Sheet.FAINT) { for (i in 0 until n) { val t = i * PI / n; val dx = cos(t).toFloat() * 3000; val dy = sin(t).toFloat() * 3000; line(cx - dx, cy - dy, cx + dx, cy + dy, v) } }
        add(101, "One-point perspective") { val m = h * .42f; rays(500f, m, 36); row(m, 0f, 1000f, Sheet.MID, 2f); for (k in 1..7) { val f = 1.6f.pow(k) * 22; box(500 - f, m - f * .9f, 500 + f, m + f * 1.1f, Sheet.SOFT) } }
        add(102, "Two-point perspective") { val m = h * .45f; rays(20f, m, 48); rays(980f, m, 48); row(m, 0f, 1000f, Sheet.MID, 2f); cols(50f, 950f, 75f, 0f, h, Sheet.FAINT) }
        add(103, "Calligraphy") { var q = 70f; while (q + 120 < h - 20) { row(q, 32f, 968f, Sheet.FAINT); row(q + 40, 32f, 968f, BLUE2); row(q + 80, 32f, 968f, Sheet.MID, 1.8f); row(q + 120, 32f, 968f, Sheet.FAINT); clip(32f, q, 968f, q + 120) { var a = -40f; while (a < 1000) { line(a, q + 120, a + 63, q, Sheet.FAINT); a += 60 } }; q += 150 } }
        add(104, "Handwriting") { var q = 58f; while (q + 100 < h - 10) { row(q, v = BLUE2, w = 1.6f); var a = 32f; while (a < 960) { row(q + 34, a, a + 14, BLUE2); a += 26 }; row(q + 68, v = RED2, w = 1.6f); q += 100 } }
        add(105, "Character grid") { val g = 936f / 8; var q = 40f; while (q + g <= h - 30) { for (i in 0..7) { val l = 32 + i * g; line(l, q, l + g, q + g, Sheet.FAINT); line(l + g, q, l, q + g, Sheet.FAINT); row(q + g / 2, l, l + g, Sheet.FAINT); col(l + g / 2, q, q + g, Sheet.FAINT); box(l, q, l + g, q + g, RED2) }; q += g } }
        add(106, "Phone screens") { dots(40f, 40f, 960f, h - 30, 23f, Sheet.FAINT, 1.4f); for (i in 0..5) { val l = 62 + i % 3 * 306f; val g = (h - 90) / 2; val t = 40 + i / 3 * (g + 20); val b = t + minOf(g - 50, 580f); fill(l, t, l + 264, b, -1, 34f); box(l, t, l + 264, b, Sheet.MID, 2.4f, 34f); fill(l + 102, t + 14, l + 162, t + 26, Sheet.FAINT, 6f); row(b + 32, l, l + 264, Sheet.FAINT) } }
        add(107, "Web page") { val b = h * .62f; box(32f, 40f, 968f, b, Sheet.MID, 2.4f, 14f); row(100f, v = Sheet.SOFT); for (i in 0..2) ring(66 + i * 30f, 70f, 9f, Sheet.SOFT); box(170f, 54f, 930f, 86f, Sheet.SOFT, 1.4f, 16f); for (i in 1..11) col(32 + i * 78f, 100f, b, Sheet.FAINT); rows(b + 60, h - 34, 45f, v = Sheet.FAINT) }
        add(108, "Mind map") { val m = h / 2; box(360f, m - 70, 640f, m + 70, Sheet.MID, 2.4f, 70f); for (i in 0..7) { val a = 32 + (i % 2) * 676f; val t = 60 + i / 2 * (h - 220) / 3; box(a, t, a + 260, t + 100, Sheet.SOFT, 1.8f, 24f); val x1 = if (i % 2 == 0) 292f else 708f; val x2 = if (i % 2 == 0) 380f else 620f; line(x1, t + 50, x2, m + (t + 50 - m) * .11f, Sheet.SOFT, 1.8f) } }
        add(109, "Knitting chart") { val a = 936f / 40; val g = a * .72f; var q = 40f; var n = 0; while (q <= h - 34) { row(q, v = if (n % 10 == 0) Sheet.MID else Sheet.FAINT); q += g; n++ }; for (i in 0..40) col(32 + i * a, 40f, q - g, if (i % 10 == 0) Sheet.MID else Sheet.FAINT) }
        add(110, "Rule of thirds") { val g = (h - 90) / 2; for (k in 0..1) { val t = 34 + k * (g + 20); val f = minOf(g, 624f); box(32f, t, 968f, t + f, Sheet.MID, 2f); for (i in 1..2) { col(32 + i * 312f, t, t + f, Sheet.FAINT); row(t + i * f / 3, v = Sheet.FAINT) } } }

        // ---------------------------------------------------------------- maths and science
        fun Sheet.axes(l: Float, t: Float, r: Float, b: Float, step: Float) { val cx = (l + r) / 2; val cy = (t + b) / 2; var i = 0f; while (cx + i <= r + .5f) { col(cx + i, t, b, Sheet.FAINT); col(cx - i, t, b, Sheet.FAINT); i += step }; i = 0f; while (cy + i <= b + .5f) { row(cy + i, l, r, Sheet.FAINT); row(cy - i, l, r, Sheet.FAINT); i += step }
            row(cy, l, r, Sheet.TEXT, 2.2f); col(cx, t, b, Sheet.TEXT, 2.2f); path(Sheet.TEXT, 2.2f, r - 12, cy - 8, r, cy, r - 12, cy + 8); path(Sheet.TEXT, 2.2f, cx - 8, t + 12, cx, t, cx + 8, t + 12); say("x", r - 8, cy + 30, 20f, at = 1); say("y", cx + 16, t + 22, 20f) }
        add(40, "Coordinate plane") { axes(40f, 40f, 960f, h - 40, 46f) }
        add(41, "Four graphs") { val g = (h - 100) / 2; for (i in 0..3) { val l = 32 + i % 2 * 478f; val t = 40 + i / 2 * (g + 20); axes(l, t, l + 458, t + g, 38f) } }
        fun Sheet.iso(d: Float, dotsOnly: Boolean, up: Boolean = true) { val v = d * sqrt(3f) / 2
            if (dotsOnly) { var n = 0; var a = 0f; while (a <= 1000) { var b = if (n % 2 == 0) 0f else d / 2; while (b <= h) { dot(a, b, 2.2f, 0xFFAFAFB2.toInt()); b += d }; a += v; n++ }; return }
            if (up) { var a = 0f; while (a <= 1000) { col(a, 0f, h, Sheet.FAINT); a += v }; val k = 1 / sqrt(3f); var b = -1000 * k - d; b = kotlin.math.floor(b / d) * d; while (b < h + 1000 * k) { line(0f, b, 1000f, b + 1000 * k, Sheet.FAINT); line(0f, b, 1000f, b - 1000 * k, Sheet.FAINT); b += d } }
            else { var b = 0f; while (b <= h) { row(b, 0f, 1000f, Sheet.FAINT); b += v }; val k = h / sqrt(3f); var a = -kotlin.math.ceil(k / d) * d; while (a < 1000 + k) { line(a, 0f, a + k, h, Sheet.FAINT); line(a, 0f, a - k, h, Sheet.FAINT); a += d } } }
        add(42, "Isometric") { iso(46f, false) }; add(43, "Isometric dots") { iso(46f, true) }; add(46, "Triangles") { iso(60f, false, up = false) }
        fun Sheet.hex(r: Float) { val w = r * sqrt(3f); var n = 0; var b = 0f; while (b - r <= h) { var a = if (n % 2 == 0) 0f else w / 2; while (a - w <= 1000) { path(Sheet.SOFT, 1.1f, a - w / 2, b + r / 2, a - w / 2, b - r / 2, a, b - r, a + w / 2, b - r / 2); a += w }; b += r * 1.5f; n++ } }
        add(44, "Hexagons") { hex(40f) }; add(45, "Hexagons (small)") { hex(20f) }
        fun Sheet.polar(cx: Float, cy: Float, r: Float) { for (i in 1..10) ring(cx, cy, r * i / 10, if (i % 5 == 0) Sheet.SOFT else Sheet.FAINT); for (i in 0..35) { val t = i * PI / 18; val a = if (i % 3 == 0) 0f else r * .2f; line(cx + a * cos(t).toFloat(), cy - a * sin(t).toFloat(), cx + r * cos(t).toFloat(), cy - r * sin(t).toFloat(), if (i % 9 == 0) Sheet.MID else Sheet.FAINT); if (i % 3 == 0) say("${i * 10}°", cx + (r + 22) * cos(t).toFloat(), cy - (r + 22) * sin(t).toFloat() + 5, 14f, Sheet.MID, 0) } }
        add(47, "Polar") { polar(500f, 510f, 440f); rows(1040f, h - 34, 45f, v = Sheet.FAINT) }
        fun Sheet.log(l: Float, t: Float, r: Float, b: Float, decades: Int, flat: Boolean) { for (d in 0 until decades) for (n in 1..9) { val f = (d + log10(n.toFloat())) / decades; val v = if (n == 1) Sheet.MID else Sheet.FAINT; if (flat) row(b - (b - t) * f, l, r, v) else col(l + (r - l) * f, t, b, v) } }
        add(48, "Semi-log") { cols(40f, 960f, 46f, 40f, h - 40, Sheet.FAINT); log(40f, 40f, 960f, h - 40, 4, true); box(40f, 40f, 960f, h - 40, Sheet.MID) }
        add(49, "Log-log") { log(40f, 40f, 960f, h - 40, 3, false); log(40f, 40f, 960f, h - 40, 4, true); box(40f, 40f, 960f, h - 40, Sheet.MID) }
        add(50, "Engineering") { val v = 0xFFCFE2CF.toInt(); val m = 0xFF9DBF9D.toInt(); fill(0f, 0f, 1000f, h, 0xFFFBFDF3.toInt()); grid(90f, 150f, 970f, h - 30, 22f, v, .9f); grid(90f, 150f, 970f, h - 30, 110f, m, 1.4f); box(30f, 40f, 970f, h - 30, m, 1.8f); row(150f, 30f, 970f, m, 1.8f); col(90f, 40f, h - 30, m, 1.8f); col(500f, 40f, 150f, m); col(740f, 40f, 150f, m) }
        add(51, "Millimetre") { val v = 0xFFF3D3C4.toInt(); val m = 0xFFE3A98E.toInt(); grid(25f, 25f, 975f, h - 20, 9.5f, v, .6f); grid(25f, 25f, 975f, h - 20, 47.5f, m, .9f); grid(25f, 25f, 975f, h - 20, 95f, m, 1.6f) }
        add(52, "Smith chart") { val cx = 500f; val cy = 520f; val r = 450f; ring(cx, cy, r, Sheet.MID, 2f); row(cy, cx - r, cx + r, Sheet.MID); for (a in floatArrayOf(.2f, .5f, 1f, 2f, 5f)) { ring(cx + r * a / (1 + a), cy, r / (1 + a), if (a == 1f) Sheet.MID else Sheet.SOFT); say("$a", cx + r * (a - 1) / (a + 1) + 4, cy - 6, 13f, Sheet.MID) }
            for (q in floatArrayOf(.2f, .5f, 1f, 2f, 5f)) for (sg in floatArrayOf(-1f, 1f)) { val pts = ArrayList<Float>(); for (i in 0..60) { val a = (10f.pow(i / 60f * 2.6f) - 1) / 8; val d = (a + 1) * (a + 1) + q * q; pts.add(cx + r * (a * a - 1 + q * q) / d); pts.add(cy + sg * r * 2 * q / d) }; path(Sheet.SOFT, 1.25f, *pts.toFloatArray()) }; rows(1050f, h - 34, 45f, v = Sheet.FAINT) }
        add(53, "Number lines") { var q = 100f; while (q < h - 50) { row(q, 40f, 960f, Sheet.MID, 2f); path(Sheet.MID, 2f, 52f, q - 8, 40f, q, 52f, q + 8); path(Sheet.MID, 2f, 948f, q - 8, 960f, q, 948f, q + 8); for (i in -10..10) { col(500 + i * 43f, q - if (i % 5 == 0) 14 else 8, q + if (i % 5 == 0) 14 else 8, Sheet.MID); if (i % 5 == 0) say("$i", 500 + i * 43f, q + 38, 15f, Sheet.MID, 0) }; q += 130 } }
        add(54, "Unit circle") { polar(500f, 500f, 400f); row(500f, 60f, 940f, Sheet.TEXT, 2f); col(500f, 60f, 940f, Sheet.TEXT, 2f); ring(500f, 500f, 400f, Sheet.TEXT, 2.2f); rows(1010f, h - 34, 45f, v = Sheet.FAINT) }
    }
}
