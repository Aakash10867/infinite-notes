package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.aakash.infinitenotes.core.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** What the stars button asks for: sums up, orders, corrects, translates and answers. Nothing here runs on the main thread. */
class Assist(private val app: Context, private val note: String) {
    private val store = Store.get(app)

    /** Which part of the note it is about: a page, everything, or what is selected, given as a picture and its text boxes. */
    class Scope(val page: String? = null, val picked: List<Item>? = null, val shot: Bitmap? = null) { val whole get() = page == null && picked == null }

    private class Stuff(val note: Export.Note, val text: String, val pics: List<Bitmap>, val told: String)

    fun full(): Export.Note { var n: Export.Note? = null; val gate = CountDownLatch(1); Export.read(store, note) { n = it; gate.countDown() }; gate.await(20, TimeUnit.SECONDS); return n ?: throw Trouble("This note couldn't be read") }

    private fun small(b: Bitmap, most: Int): Bitmap { val f = most / max(b.width, b.height).toFloat(); return if (f >= 1) b else Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true).also { if (it !== b) b.recycle() } }

    private fun gather(s: Scope, pictures: Int = 10): Stuff {
        val n = full()
        if (s.picked != null) { val typed = s.picked.all { it.typed }; return Stuff(n, if (typed) s.picked.joinToString("\n\n") { it.text ?: "" } else "", if (typed) emptyList() else listOfNotNull(s.shot), "") }
        val on = if (s.page == null) emptyList() else n.items.filter { it.page == s.page }
        // A page that is only typed is known word for word; no picture is needed.
        if (on.isNotEmpty() && on.all { it.typed } && !printed(n, s.page!!)) { fun y(i: Item) = (i.y - Big.ZERO) + (i.pts.y[2] / 2) / i.scale
            fun x(i: Item) = i.x - Big.ZERO
            val rows = ArrayList<ArrayList<Item>>(); for (i in on.sortedBy(::y)) { val r = rows.lastOrNull(); if (r != null && y(i) - y(r[0]) < .5 * i.pts.y[2] / i.scale) r.add(i) else rows.add(arrayListOf(i)) }
            return Stuff(n, rows.joinToString("\n") { r -> r.sortedBy(::x).joinToString(" ") { when (it.text) { "•" -> "-"; "–" -> "--"; else -> it.text ?: "" } } }, emptyList(), "") }
        if (s.page != null || n.kind == INFINITE) { val p = Export.reading(app, n, s.page).take(4).map { small(it, 2200) }; if (p.isEmpty()) throw Trouble("There is nothing here yet"); return Stuff(n, "", p, if (p.size > 1) "The pictures show one long page from top to bottom." else "") }
        Reader.printNow(app, note); val parts = store.material(note); val order = n.pages.map { it.id }
        // Writing by hand is seen as it is, as far as that many pictures can be sent; everything else goes as text.
        val inked = n.items.filter { it.inked && !it.kind.high || it.pictured }.mapNotNull { it.page }.distinct().sortedBy { order.indexOf(it) }.take(pictures)
        val pics = ArrayList<Bitmap>(); val names = ArrayList<String>(); for (p in inked) Export.reading(app, n, p).firstOrNull()?.let { pics.add(small(it, 1500)); names.add("p${order.indexOf(p) + 1}") }
        val text = tagged(parts, order).take(380_000); if (text.isBlank() && pics.isEmpty()) throw Trouble("There is nothing here yet")
        return Stuff(n, text, pics, if (names.isEmpty()) "" else "The pictures show, in this order: ${names.joinToString()}. Where a page is given both as text and as a picture, trust the picture.")
    }
    private fun tagged(parts: List<Store.Part>, order: List<String>, with: String = ""): String = parts.filter { it.text.isNotBlank() }.groupBy { it.tag ?: it.page?.let { p -> "p${order.indexOf(p) + 1}" } ?: "p1" }.entries.sortedBy { (k, _) -> if (k.startsWith("L")) 1_000_000 else k.drop(1).toIntOrNull() ?: 0 }.joinToString("\n\n") { (k, l) -> (if (k.startsWith("L")) "" else "[$with$k]\n") + l.joinToString("\n") { it.text } }

    private fun lines(s: Stuff, task: String, hard: Boolean = false): List<Lesson.Line> {
        val said = Ai.ask(app, task + "\n\n" + FORMAT + (if (s.told.isEmpty()) "" else "\n\n" + s.told) + (if (s.text.isEmpty()) "" else "\n\nNOTE \"${s.note.title}\"\n" + s.text), s.pics, hard, brisk = hard)
        return Lesson.loose(said).map { tidy(it) }.ifEmpty { throw Trouble("There is nothing here yet") }
    }
    private fun tidy(l: Lesson.Line) = if (l.kind == Lesson.Kind.MATHS || l.kind == Lesson.Kind.FLOW || l.kind == Lesson.Kind.GRAPH) l else Lesson.Line(l.at, l.kind, Maths.tidy(l.text).replace("\\[", "\\(").replace("\\]", "\\)"), l.photo)

    fun summary(s: Scope, long: Boolean) = lines(gather(s), "Sum up these notes of a student in the language they are written in. " + (if (long) "Give a detailed summary he can revise from: every topic with its main points, definitions, formulas, results and key numbers, in the order of the notes." else "Give 4 to 8 points, each one short sentence, with the main ideas, results and key numbers. No headings.") + " Only what is in the notes, nothing of your own.", long)

    fun order(s: Scope, meeting: Boolean) = lines(gather(s), if (meeting) "Turn these notes into clear meeting notes in the language they are written in: what it was about, the points discussed under short headings, what was decided (as \"!\" lines), and who does what until when (as \"~\" lines). Leave out what is not there. Add nothing of your own."
        else "Put these notes of a student in good order, in the language they are written in: headings, short points, details under the point they belong to, definitions, formulas. Keep everything that is there and keep his wording where it is clear; only complete broken sentences, join what belongs together and correct slips of the pen. Add nothing of your own.")

    // ---------------------------------------------------------------- spelling

    /** A correction together with where it belongs: a text box that can be changed, or a page written by hand. */
    class Slip(val fix: Answers.Fix, val item: String?, val page: String?)
    fun slips(s: Scope): List<Slip> {
        val n = full(); val order = n.pages.map { it.id }
        val boxes = (s.picked ?: n.items).filter { it.typed && !it.text.isNullOrBlank() && (s.page == null || it.page == s.page) }.take(400)
        val inked = if (s.picked != null) (if (s.picked.any { it.inked }) listOf<String?>(null) else emptyList()) else n.items.filter { it.inked && !it.kind.high && (s.page == null || it.page == s.page) }.map { it.page }.distinct().sortedBy { order.indexOf(it) }.take(8)
        val pics = if (s.picked != null) (if (inked.isEmpty()) emptyList() else listOfNotNull(s.shot)) else inked.mapNotNull { p -> Export.reading(app, n, p).firstOrNull()?.let { small(it, 1800) } }
        if (boxes.isEmpty() && pics.isEmpty()) throw Trouble("There is no writing of yours here")
        val said = Ai.ask(app, SPELL + (if (pics.isEmpty()) "" else "\n\nThe pictures show pages written by hand, in this order: ${pics.indices.joinToString { "P${it + 1}" }}. Report only slips in the handwriting itself, not in anything printed, and only where the writing is clear.") +
            (if (boxes.isEmpty()) "" else "\n\nTEXT BOXES\n" + boxes.mapIndexed { k, i -> "B${k + 1} | ${i.text!!.replace('\n', ' ')}" }.joinToString("\n")), pics)
        return Answers.fixes(said).mapNotNull { f -> val k = f.where.drop(1).toInt() - 1; if (f.where[0] == 'B') boxes.getOrNull(k)?.let { i -> if (Answers.mend(i.text!!, f.wrong, f.right) == null) null else Slip(f, i.id, i.page) } else if (k in pics.indices) Slip(f, null, inked[k]) else null }
    }

    // ---------------------------------------------------------------- translating

    /** Asks for numbered pieces in another language, and asks the strongest model if they come back as they were. */
    private fun pieces(l: List<String>, to: String, more: String = ""): Map<Int, String> { val from = l.joinToString("\n"); val ask = PIECES.format(to) + more + "\n\n" + l.mapIndexed { n, t -> "${n + 1} | ${t.replace('\n', ' ')}" }.joinToString("\n") + "\n\nNow give all ${l.size} pieces in $to:"
        for (hard in listOf(false, true)) { val got = Answers.pieces(Ai.ask(app, ask, hard = hard, brisk = hard)); if (got.isNotEmpty() && Answers.into(got.values.joinToString("\n"), to, from)) return got; android.util.Log.i("AI", "not in $to: ${got.values.joinToString(" ").take(80)}") }
        throw Trouble("This couldn't be translated") }

    /** Reading comes first and translating second: a model asked for both at once sometimes only does the first. */
    fun translate(s: Scope, to: String): List<Lesson.Line> {
        val l = lines(gather(s, 12), "Copy out these notes completely, in the language they are written in, and put each line into the form below. A sentence that only goes on in the next row because the page ends there is one line. Change no words, leave nothing out, add nothing.")
        val at = l.indices.filter { l[it].kind != Lesson.Kind.MATHS && l[it].kind != Lesson.Kind.GRAPH }; if (at.isEmpty()) return l; val out = ArrayList(l)
        for (part in at.chunked(60)) { val got = pieces(part.map { l[it].text }, to, " Keep the signs =>, ->, | and : where a piece has them, and translate the words between them."); part.forEachIndexed { n, k -> got[n + 1]?.let { out[k] = tidy(Lesson.Line(l[k].at, l[k].kind, it, l[k].photo)) } } }
        return out
    }

    /** Text boxes keep their places: each gets its own translation. */
    fun boxes(items: List<Item>, to: String): Map<String, String> { val got = pieces(items.map { it.text!! }, to); return items.mapIndexedNotNull { n, i -> got[n + 1]?.takeIf { it.isNotEmpty() }?.let { i.id to it } }.toMap() }

    /** One paragraph on a printed page: where it is, how large its letters are, and its colours. */
    private class Block(val text: String, val at: RectF, val high: Float, val rows: Int)
    class Sheet(val picture: Bitmap, val h: Double, val blocks: Int)

    /** Whether a page is printed, so that its translation can stand where the original does. */
    fun printed(n: Export.Note, page: String) = n.pages.find { it.id == page }?.let { it.pdf != null && !Styles.own(it.pdf) } == true || n.items.any { it.page == page && it.pictured }

    /** The same page in another language: the paragraphs are covered and written again in their places. */
    fun sheet(n: Export.Note, page: String, to: String): Sheet? {
        val p = n.pages.first { it.id == page }; val b = Export.reading(app, n, page).firstOrNull()?.let { small(it, 2300) } ?: return null; val w = b.width.toFloat(); val h = b.height.toFloat()
        val all = Reader.lines(b).mapNotNull { k -> val t = k.joinToString(" ") { it.text }; val l = k.filter { !it.at.isEmpty }; if (l.isEmpty() || t.count { it.isLetter() } < 2) null else Block(t, RectF(l.minOf { it.at.left } * w, l.minOf { it.at.top } * h, l.maxOf { it.at.right } * w, l.maxOf { it.at.bottom } * h), l.map { it.at.height() * h }.sorted()[l.size / 2], l.size) }
        if (all.size < 2 && all.sumOf { it.text.length } < 40) return null
        val got = pieces(all.map { it.text }, to, " The pieces are the paragraphs, labels and headings of one page and were read by a machine: correct clear misreadings silently. Repeat a piece unchanged only when it is nothing but a formula, a number, a name or code.")
        val usual = all.map { it.high }.sorted()[all.size / 2]
        val out = b.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out); val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for ((i, k) in all.withIndex()) { val t = got[i + 1] ?: continue; if (t == k.text) continue
            val (back, ink) = colours(b, k.at); val y0 = k.at.top.toInt().coerceIn(0, b.height - 1); val y1 = k.at.bottom.toInt().coerceIn(y0, b.height - 1)
            /** Nothing but ground in this column. */
            fun bare(x: Int): Boolean { for (y in y0..y1 step max(1, (y1 - y0) / 60)) { val v = b.getPixel(x, y); if (Math.abs(Color.red(v) - Color.red(back)) + Math.abs(Color.green(v) - Color.green(back)) + Math.abs(Color.blue(v) - Color.blue(back)) > 60) return false }; return true }
            // The reader's boxes sometimes cut into the first letter: they reach out until there is a gap.
            fun reach(from: Float, way: Int): Float { var x = from.toInt(); var gap = 0; var end = x; while (x in 0 until b.width && Math.abs(x - from) < k.high * 1.4f && gap < k.high * .22f) { if (bare(x)) gap++ else { gap = 0; end = x }; x += way }; return if (gap < k.high * .22f) from else end + way * 2f }
            val r = RectF(min(k.at.left, reach(k.at.left, -1)), k.at.top - k.high * .12f, max(k.at.right, reach(k.at.right, 1)), k.at.bottom + k.high * .12f); paint.color = back; c.drawRect(r, paint)
            // Another language may need more room: first to the right as far as it is empty, then smaller letters.
            val free = all.filter { it !== k && it.at.top < k.at.bottom && it.at.bottom > k.at.top && it.at.left >= k.at.right }.minOfOrNull { it.at.left } ?: (w * .97f); var room = r.right.toInt() + 1; while (room < min(free, w * .97f) && bare(room)) room++; val wide = min(max(k.at.width() * 1.02f, min(k.at.width() * 1.35f, room - r.left - k.high * .6f)), w - r.left)
            val q = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = k.high * .98f; if (k.high > usual * 1.3f) typeface = Ui.medium }; var l: StaticLayout
            while (true) { l = StaticLayout.Builder.obtain(t, 0, t.length, q, wide.toInt().coerceAtLeast(8)).setIncludePad(false).setLineSpacing(0f, if (k.rows > 1) min(1.12f, k.at.height() / k.rows / (k.high * 1.17f)).coerceAtLeast(.92f) else 1f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build(); if (l.height <= k.at.height() + k.high * (if (k.rows == 1) .5f else .25f) && (k.rows > 1 || l.lineCount == 1) || q.textSize < k.high * .45f) break; q.textSize *= .95f }
            c.save(); c.translate(r.left + 1, k.at.top + max(0f, if (k.rows == 1) (k.at.height() - l.height) / 2 else 0f)); l.draw(c); c.restore() }
        return Sheet(out, p.h, all.size)
    }
    /** The colour around a paragraph, and the one it is written in. */
    private fun colours(b: Bitmap, r: RectF): Pair<Int, Int> {
        val q = Rect(r.left.toInt().coerceIn(0, b.width - 2), r.top.toInt().coerceIn(0, b.height - 2), 0, 0).apply { right = r.right.toInt().coerceIn(left + 1, b.width - 1); bottom = r.bottom.toInt().coerceIn(top + 1, b.height - 1) }
        val many = HashMap<Int, IntArray>(); val sx = max(1, q.width() / 90); val sy = max(1, q.height() / 40)
        for (y in q.top..q.bottom step sy) for (x in q.left..q.right step sx) { val v = b.getPixel(x, y); val k = (Color.red(v) shr 4 shl 8) or (Color.green(v) shr 4 shl 4) or (Color.blue(v) shr 4); val a = many.getOrPut(k) { IntArray(4) }; a[0]++; a[1] += Color.red(v); a[2] += Color.green(v); a[3] += Color.blue(v) }
        // The ground is exactly its commonest colour, so that no edge shows where it is covered.
        val exact = HashMap<Int, Int>(); for (y in q.top..q.bottom step sy) for (x in q.left..q.right step sx) exact.merge(b.getPixel(x, y), 1, Int::plus)
        fun of(a: IntArray) = Color.rgb(a[1] / a[0], a[2] / a[0], a[3] / a[0])
        val back = many.values.maxBy { it[0] }.let(::of).let { v -> val e = exact.maxBy { it.value }; if (e.value > q.width() / sx * (q.height() / sy) / 8) e.key else v }; fun far(v: Int) = Math.abs(Color.red(v) - Color.red(back)) + Math.abs(Color.green(v) - Color.green(back)) + Math.abs(Color.blue(v) - Color.blue(back))
        // Few letters are as dark as they were meant to be, so the farthest colour that is not a speck counts.
        val total = many.values.sumOf { it[0] }; val ink = many.values.filter { it[0] >= max(2, total / 250) }.map(::of).maxByOrNull(::far)?.takeIf { far(it) > 90 } ?: if (Color.luminance(back) > .4f) Color.BLACK else Color.WHITE
        return back to ink
    }
    /** Translated pages become a PDF of the app's own, so they are saved like any other. */
    fun save(sheets: List<Sheet>): List<Page> { val id = java.util.UUID.randomUUID().toString(); val d = PdfDocument()
        for ((n, s) in sheets.withIndex()) { val w = 1000; val h = (1000.0 * s.picture.height / s.picture.width).toInt(); val p = d.startPage(PdfDocument.PageInfo.Builder(w, h, n + 1).create()); p.canvas.drawBitmap(s.picture, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)); d.finishPage(p) }
        Pdfs.file(app, id).outputStream().use { d.writeTo(it) }; d.close(); return Pdfs.sheets(app, id) }

    // ---------------------------------------------------------------- asking

    /** An answer, and which note each number in its sources stands for. */
    class Answer(val text: String, val notes: Map<Int, Pair<String, String>>)
    fun ask(q: String, before: List<Pair<String, String>>, page: String?, everywhere: Boolean): Answer {
        val past = if (before.isEmpty()) "" else "\n\nTHE CONVERSATION SO FAR\n" + before.takeLast(5).joinToString("\n") { "Student: ${it.first}\nYou: ${it.second.take(1500)}" }
        if (!everywhere) {
            val n = full(); Reader.printNow(app, note); val order = n.pages.map { it.id }; val text = tagged(store.material(note), order).take(400_000)
            // The page he is looking at is seen as well: it may hold a drawing the question is about.
            val pics = (if (n.kind == INFINITE) Export.reading(app, n) else if (page != null) Export.reading(app, n, page) else emptyList()).take(1).map { small(it, 1800) }
            if (text.isBlank() && pics.isEmpty()) throw Trouble("There is nothing in this note yet")
            return Answer(Ai.ask(app, ASK + "\n\n" + FORMAT + (if (pics.isEmpty()) "" else "\n\nThe picture shows ${if (page == null || n.kind == INFINITE) "p1" else "p${order.indexOf(page) + 1}"}, which the student is looking at.") + "\n\nNOTE \"${n.title}\"\n" + text + past + "\n\nQUESTION\n" + q, pics), emptyMap())
        }
        val more = runCatching { Ai.ask(app, "A student searches all his notes for the answer to this question: \"$q\"" + past.takeLast(1500) + "\n\nGive up to 12 single words that are likely to stand in the notes that answer it: the key words themselves, their usual synonyms and technical terms, in English, and in Hindi only if the question is in Hindi. Only the words, separated by spaces.") }.getOrDefault("")
        val all = store.everything(); if (all.isEmpty()) throw Trouble("There are no notes yet"); val hits = Answers.best(all.map { it.title + " " + it.part.text }, (Answers.terms(q) + Answers.terms(more)).distinct(), 45); val names = LinkedHashMap<String, Int>(); val used = LinkedHashMap<Int, Pair<String, String>>(); val b = StringBuilder()
        for (h in hits) { val x = all[h]; if (b.length > 160_000) break; val k = names.getOrPut(x.note) { names.size + 1 }; used[k] = x.note to x.title.ifEmpty { "Untitled" }; b.append("[N$k ${x.part.tag ?: "p${x.number}"}] from \"${x.title.ifEmpty { "Untitled" }}\"\n").append(x.part.text.take(6000)).append("\n\n") }
        if (b.isEmpty()) return Answer("= I found nothing about this in your notes.", emptyMap())
        return Answer(Ai.ask(app, ASK.replace("[p3]", "[N2 p3]").replace("[p3, p12]", "[N2 p3, N5 p12]").replace("[L2 12:30]", "[N2 L1 12:30]") + "\n\n" + FORMAT + "\n\nPIECES OF HIS NOTES\n" + b + past + "\n\nQUESTION\n" + q), used)
    }

    // ---------------------------------------------------------------- covers

    fun cover(): Pair<Covers.Cover, String> {
        val n = full(); val text = tagged(store.material(note), n.pages.map { it.id }).take(3000)
        val said = Ai.ask(app, "Choose a cover for a student's note.\nCOLOURS 0 blue and cream, 1 lilac and green, 2 pink and plum, 3 sage and violet, 4 warm grey, 5 pink and sea blue, 6 pale blue, 7 dark, 8 orange and coral, 9 mint and teal\nDESIGNS 1 dotted spine, 2 plain with dark spine, 3 split top, 4 waves, 5 dark band, 6 light band, 7 blocks, 8 stripes, 9 polka dots, 10 mountains and sun, 11 rainbow arcs, 12 sun rays, 13 confetti, 14 night sky, 15 graph paper, 16 geometric tiles, 17 sea, 18 diagonal, 19 framed\nSTICKERS ${Covers.stickers.joinToString(" ")}\n\nTITLE ${n.title.ifEmpty { "(none)" }}\nCONTENT\n$text\n\nPick what suits the subject. Answer with one line only: colour number | design number | sticker | a title of at most 4 words")
        val f = said.trim().lines().last { "|" in it }.split('|').map { it.trim() }; return Covers.Cover(f[0].filter(Char::isDigit).toInt().coerceIn(Covers.themes.indices), f[1].filter(Char::isDigit).toInt().coerceIn(0, Covers.DESIGNS - 1), Covers.stickers.find { it == f.getOrNull(2) } ?: "") to (if (n.title.isEmpty()) f.getOrNull(3)?.take(40) ?: "" else "")
    }

    companion object {
        val LANGUAGES = listOf("English", "Hindi", "Bengali", "Gujarati", "Kannada", "Malayalam", "Marathi", "Punjabi", "Tamil", "Telugu", "Urdu", "Arabic", "Chinese", "French", "German", "Japanese", "Spanish")
        private const val FORMAT = """FORMAT. Plain lines, each beginning with its mark:
# Heading
## Smaller heading
- A point
-- A detail that belongs to the point above it
! Term: its definition, or a statement worth remembering
${'$'} \frac{a}{b} = c      (a formula on its own line, in LaTeX)
? A question => its answer
> Something for the exam, or stressed as important
~ Something to do, with its date
= A sentence or paragraph of running text
[flow Title | Cause -> Effect : how | Effect -> Result]      (only for a process or causes and effects, 3 to 8 boxes)
Small formulas inside a sentence stand between \( and \), never between dollar signs. No other marks, no bold, no tables, no comments, no introduction."""
        private const val SPELL = """Check a student's notes for mistakes in spelling and grammar, in whatever language they are written. Report only real mistakes that he would want to correct. These are notes: short forms, missing articles, missing capitals or full stops, bullet style, names, abbreviations, symbols and formulas are not mistakes.
One line for each: the place, a bar, the wrong words exactly as they stand, =>, the right words, a bar, the reason in at most 4 words. Take as few words as possible, but enough to be found. For example:
B2 | recieve => receive | spelling
P1 | the datas shows => the data show | plural
If there are none, answer only: NONE"""
        private const val PIECES = "Translate each numbered piece into %s, in natural, simple language. Keep the numbers and answer with one line for each piece in the same form, \"number | translation\", nothing else. Formulas between \\( and \\), numbers, names and code stay as they are."
        private const val ASK = """You help a student with his own notes. Answer his question from the notes below: clear, correct and short, in the language of the question, the way a good tutor would, with steps where he needs them.
- After each statement taken from the notes, give its source in square brackets exactly as it is marked there: [p3], [p3, p12], or for something said in a lecture [L2 12:30]. Never invent a source.
- If the notes do not answer it, say so in one sentence first. Then you may answer from general knowledge, beginning that part with the line "## Not from your notes", without sources.
- If he asks to be quizzed, ask questions as "?" lines with the answers after "=>"."""
    }
}
