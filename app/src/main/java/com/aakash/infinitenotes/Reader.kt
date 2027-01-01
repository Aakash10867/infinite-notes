package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.aakash.infinitenotes.core.Big
import com.aakash.infinitenotes.core.Item
import com.aakash.infinitenotes.core.PAGE_W
import com.aakash.infinitenotes.core.Rows
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import com.google.mlkit.vision.digitalink.RecognitionContext
import com.google.mlkit.vision.digitalink.WritingArea
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/** A line of text and where it is: as fractions of its page or picture, or the strokes it is written with. */
class Line(val text: String, val at: RectF, val ink: List<String> = emptyList())

/** Reads print in pictures. On the tablet itself it is free and works without internet; Gemini also reads handwriting and formulas. */
object Reader {
    private val eyes by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Lines on this tablet, grouped in paragraphs. Not for the main thread. */
    fun lines(b: Bitmap): List<List<Line>> {
        val w = b.width.toFloat(); val h = b.height.toFloat()
        return Tasks.await(eyes.process(InputImage.fromBitmap(b, 0))).textBlocks.map { k -> k.lines.map { l -> val r = l.boundingBox; Line(l.text, if (r == null) RectF() else RectF(r.left / w, r.top / h, r.right / w, r.bottom / h)) } }
    }

    /** The text of a page that is nothing but print, or null when its look matters: pictures, tables, formulas, handwriting, or little text. [b] is the page and [k] its lines. */
    fun plain(b: Bitmap, k: List<Line>): String? { if (b.width > b.height) return null; val t = k.joinToString("\n") { it.text }; if (t.length < 700) return null
        // Many signs and digits: a table or mathematics, which has to be seen.
        if (t.count { it in "=+∑∫√≤≥±×^|<>%{}[]" || it.isDigit() } > t.length * .09) return null
        val w = 240; val h = (w * b.height / b.width).coerceIn(60, 900); val s = Bitmap.createScaledBitmap(b, w, h, true); val p = IntArray(w * h); s.getPixels(p, 0, w, 0, 0, w, h); if (s !== b) s.recycle(); fun gray(c: Int) = (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10
        val count = IntArray(26); p.forEach { count[gray(it) / 10]++ }; val ground = count.indices.maxByOrNull { count[it] }!! * 10 + 5; val text = BooleanArray(w * h)
        for (l in k) { val x0 = (l.at.left * w - 3).toInt().coerceAtLeast(0); val x1 = (l.at.right * w + 3).toInt().coerceAtMost(w - 1); val y0 = (l.at.top * h - 3).toInt().coerceAtLeast(0); val y1 = (l.at.bottom * h + 3).toInt().coerceAtMost(h - 1); for (y in y0..y1) for (x in x0..x1) text[y * w + x] = true }
        // Something dark away from the text, more than a rule or a page number, is a picture. The outermost edge may be the scanner's shadow.
        var dark = 0; for (y in h / 30 until h - h / 30) for (x in w / 25 until w - w / 25) if (!text[y * w + x] && kotlin.math.abs(gray(p[y * w + x]) - ground) > 45) dark++
        return if (dark > w * h * .012) null else t }

    /** Every word in a picture with its place, as parts of the picture, and the number of its line. */
    fun words(b: Bitmap): List<Triple<String, RectF, Int>> { val w = b.width.toFloat(); val h = b.height.toFloat(); var n = 0
        return Tasks.await(eyes.process(InputImage.fromBitmap(b, 0))).textBlocks.flatMap { k -> k.lines.flatMap { l -> n++; val t = l.boundingBox; l.elements.mapNotNull { e -> e.boundingBox?.let { r -> Triple(e.text, RectF(r.left / w, (t?.top ?: r.top) / h, r.right / w, (t?.bottom ?: r.bottom) / h), n) } } } } }

    private const val ASK = "Copy out everything written in %s, handwriting and print alike, exactly as it stands and in its own language. " +
        "Keep the reading order, line breaks between separate lines, lists and headings. Join lines that only wrapped at the edge. " +
        "Write every formula in LaTeX: inside a sentence between \\( and \\), alone on its line between \\[ and \\]. Never use dollar signs around formulas. Fractions are \\frac, and only common LaTeX math commands are allowed. " +
        "Ordinary words, numbers and prices stay plain text. Ignore crossed out words. If there is no text at all, answer with only: (none). " +
        "Give only the text, no comments and no formatting marks.%s"

    /** The print in [pics], read on this tablet. */
    fun here(pics: List<Bitmap>): List<String> = pics.map { p -> lines(p).joinToString("\n\n") { k -> k.joinToString("\n") { it.text } } }

    /** All text in [pics], handwriting too, one piece for each. */
    fun read(c: Context, pics: List<Bitmap>): List<String> {
        val one = pics.size == 1
        val said = Ai.ask(c, ASK.format(if (one) "this picture" else "these ${pics.size} pictures", if (one) "" else " Between one picture and the next put a line with only =====."), pics)
        return (if (one) listOf(said) else said.split(Regex("\n?={5,}\n?"))).map { it.trim().let { t -> if (t == "(none)") "" else Maths.tidy(t) } }
    }

    // ---- so that search finds what is printed in scans, PDFs and photos

    private val work = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "reader") }
    private var busy = false
    private var more = false
    /** Told on the main thread when something new can be found. */
    var news: () -> Unit = {}
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val tell = Runnable { news() }

    /** Reads whatever has not been read yet, quietly, one page after another. */
    @Synchronized fun catchUp(app: Context) {
        if (busy) { more = true; return }; busy = true
        work.execute { do { runCatching { if (!have()) print(app); script(app); print(app) }.onFailure { android.util.Log.i("AI", "reading stopped: ${it.javaClass.simpleName}") } } while (synchronized(this) { more.also { more = false; busy = it } }) }
    }
    private fun said() { if (!main.hasCallbacks(tell)) main.postDelayed(tell, 400) }

    /** Reads the print of one note that has not been read yet, for somebody who is waiting. */
    fun printNow(app: Context, note: String) = print(app, note)

    private fun print(app: Context, only: String? = null) {
        val store = Store.get(app); var doc: PdfRenderer? = null; var name = ""; var n0 = 0
        try {
            while (only == null || n0++ < 80) {
                val src = store.unread(only) ?: break; val pdf = src.substringBeforeLast('#', "")
                val found = runCatching {
                    val b = if (pdf.isEmpty()) Photos.get(src, 2000f) ?: error("no picture") else {
                        if (name != pdf) { doc?.close(); doc = null; doc = PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(app, pdf), ParcelFileDescriptor.MODE_READ_ONLY)); name = pdf }
                        val n = src.substringAfterLast('#').toInt(); val h = doc!!.openPage(n).use { PAGE_W * it.height / it.width }
                        Pdfs.draw(doc!!, n, RectF(0f, 0f, PAGE_W.toFloat(), h.toFloat()), minOf(1.7, 6000 / h))
                    }
                    lines(b).flatten()
                }.onFailure { android.util.Log.i("AI", "unreadable $src ${it.javaClass.simpleName}") }.getOrDefault(emptyList())
                // A source that cannot be read is noted as empty and not tried again.
                store.read(src, found); said()
                // New handwriting does not wait behind a long PDF.
                if (only == null && synchronized(this) { more }) script(app)
            }
        } finally { runCatching { doc?.close() } }
    }

    // ---- handwriting, from the pen's own path

    /** Languages handwriting can be read in, by their tags. */
    val TONGUES = linkedMapOf("en-US" to "English", "hi" to "Hindi", "bn" to "Bengali", "mr" to "Marathi", "ta" to "Tamil", "te" to "Telugu", "gu" to "Gujarati", "pa" to "Punjabi", "fr" to "French", "de" to "German", "es" to "Spanish")
    @Volatile var tongue = "en-US"
    private val models = HashMap<String, DigitalInkRecognitionModel>(); private val hands = HashMap<String, com.google.mlkit.vision.digitalink.DigitalInkRecognizer>()
    private val language: DigitalInkRecognitionModel get() = synchronized(models) { models.getOrPut(tongue) { DigitalInkRecognitionModel.builder(DigitalInkRecognitionModelIdentifier.fromLanguageTag(tongue)!!).build() } }
    private val hand get() = synchronized(models) { hands.getOrPut(tongue) { DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(language).setMaxResultCount(4).build()) } }
    fun fetched() = have()
    fun fetch() = ready()

    fun rows(p: List<com.aakash.infinitenotes.core.Hand.Path>): List<List<Int>> = Rows.of(p.map { it.mark })
    /** Reads lines of writing on the tablet, each given as its strokes with their times. */
    fun hear(lines: List<List<Pair<com.aakash.infinitenotes.core.Hand.Path, IntArray>>>, before: String = ""): List<String> {
        if (!ready()) return emptyList(); var past = before
        return lines.mapNotNull { row -> val l = row.minOf { it.first.l }; val t = row.minOf { it.first.t }; val made = Ink.builder(); var clock = 0L
            for ((p, at) in row) { val k = Ink.Stroke.builder(); for (q in p.x.indices) k.addPoint(Ink.Point.create(p.x[q] - l, p.y[q] - t, clock + at[q])); clock += (at.lastOrNull() ?: 0) + 180; made.addStroke(k.build()) }
            val about = RecognitionContext.builder().setPreContext(past.takeLast(20)).setWritingArea(WritingArea((row.maxOf { it.first.r } - l).coerceAtLeast(1f), (row.maxOf { it.first.b } - t).coerceAtLeast(1f))).build()
            Tasks.await(hand.recognize(made.build(), about)).candidates.firstOrNull()?.text?.also { past = it } }
    }

    /** Without that reader print goes first, so that it doesn't wait for the download. */
    private fun have() = runCatching { Tasks.await(RemoteModelManager.getInstance().isModelDownloaded(language)) }.getOrDefault(false)
    /** The reader for handwriting is fetched once, about 20 MB, and then works without internet. */
    private fun ready(): Boolean = runCatching {
        val all = RemoteModelManager.getInstance()
        if (!Tasks.await(all.isModelDownloaded(language))) { android.util.Log.i("AI", "fetching the handwriting reader"); Tasks.await(all.download(language, DownloadConditions.Builder().build()), 180, java.util.concurrent.TimeUnit.SECONDS) }
        true
    }.onFailure { android.util.Log.i("AI", "no handwriting reader yet: ${it.javaClass.simpleName}") }.getOrDefault(false)

    private fun script(app: Context) {
        val store = Store.get(app); var able = false
        while (true) {
            val s = store.unreadInk() ?: return
            if (s.items.isNotEmpty() && !able) { able = ready(); if (!able) return }
            store.read(s.src, runCatching { written(s) }.onFailure { android.util.Log.i("AI", "illegible ${it.javaClass.simpleName}") }.getOrDefault(emptyList()), s.made); said()
        }
    }

    /** What is written on a page, line by line. */
    private fun written(s: Store.Script): List<Line> {
        // Without pages, writing at very different zooms is read one depth at a time.
        val depths = ArrayList<ArrayList<Item>>()
        if (s.page != null) depths.add(ArrayList(s.items)) else for (i in s.items.sortedBy { it.scale }) { val d = depths.lastOrNull(); if (d == null || i.scale > d.last().scale * 4) depths.add(arrayListOf(i)) else d.add(i) }
        val out = ArrayList<Line>()
        for (d in depths) {
            val ink = d.sortedBy { it.z }; val x0 = if (s.page != null) Big.ZERO else ink[0].x; val y0 = if (s.page != null) Big.ZERO else ink[0].y; val f = if (s.page != null) 1.0 else ink[0].scale
            fun x(i: Item, v: Float) = (((i.x - x0) + v / i.scale) * f).toFloat()
            fun y(i: Item, v: Float) = (((i.y - y0) + v / i.scale) * f).toFloat()
            val marks = ink.map { i -> Rows.Mark(x(i, i.pts.x.min()), y(i, i.pts.y.min()), x(i, i.pts.x.max()), y(i, i.pts.y.max())) }
            var before = ""
            for (row in Rows.of(marks)) {
                val l = row.minOf { marks[it].l }; val t = row.minOf { marks[it].t }; val r = row.maxOf { marks[it].r }; val b = row.maxOf { marks[it].b }
                val made = Ink.builder(); var clock = 0L
                for (n in row) { val i = ink[n]; val k = Ink.Stroke.builder(); for (q in 0 until i.pts.size) k.addPoint(Ink.Point.create(x(i, i.pts.x[q]) - l, y(i, i.pts.y[q]) - t, clock + i.pts.t[q])); clock += (i.pts.t.lastOrNull() ?: 0) + 180; made.addStroke(k.build()) }
                val about = RecognitionContext.builder().setPreContext(before.takeLast(20)).setWritingArea(WritingArea((r - l).coerceAtLeast(1f), (b - t).coerceAtLeast(1f))).build()
                val said = Tasks.await(hand.recognize(made.build(), about)).candidates.map { it.text }.distinct(); if (said.isEmpty()) continue
                before = said[0]
                out.add(Line(said.joinToString(" ¦ "), if (s.page == null) RectF() else RectF(l / PAGE_W.toFloat(), t / s.page.h.toFloat(), r / PAGE_W.toFloat(), b / s.page.h.toFloat()), if (s.page == null) row.map { ink[it].id } else emptyList()))
            }
        }
        return out
    }
}
