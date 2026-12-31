package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.aakash.infinitenotes.core.PAGE_W
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/** A line of print and where it is, as fractions of its picture's width and height. */
class Line(val text: String, val at: RectF)

/** Reads print in pictures. On the tablet itself it is free and works without internet; Gemini also reads handwriting and formulas. */
object Reader {
    private val eyes by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Lines on this tablet, grouped in paragraphs. Not for the main thread. */
    fun lines(b: Bitmap): List<List<Line>> {
        val w = b.width.toFloat(); val h = b.height.toFloat()
        return Tasks.await(eyes.process(InputImage.fromBitmap(b, 0))).textBlocks.map { k -> k.lines.map { l -> val r = l.boundingBox; Line(l.text, if (r == null) RectF() else RectF(r.left / w, r.top / h, r.right / w, r.bottom / h)) } }
    }

    private const val ASK = "Copy out everything written in %s, handwriting and print alike, exactly as it stands and in its own language. " +
        "Keep the reading order, line breaks between separate lines, lists and headings. Join lines that only wrapped at the edge. " +
        "Write formulas in plain characters such as σ², x₁, √, ∫, Σ, ≤ and a/b, never in LaTeX. Ignore crossed out words. If there is no text at all, answer with only: (none). " +
        "Give only the text, no comments and no formatting marks.%s"

    /** The print in [pics], read on this tablet. */
    fun here(pics: List<Bitmap>): List<String> = pics.map { p -> lines(p).joinToString("\n\n") { k -> k.joinToString("\n") { it.text } } }

    /** All text in [pics], handwriting too, one piece for each. */
    fun read(c: Context, pics: List<Bitmap>): List<String> {
        val one = pics.size == 1
        val said = Ai.ask(c, ASK.format(if (one) "this picture" else "these ${pics.size} pictures", if (one) "" else " Between one picture and the next put a line with only =====."), pics)
        return (if (one) listOf(said) else said.split(Regex("\n?={5,}\n?"))).map { it.trim().let { t -> if (t == "(none)") "" else t } }
    }

    // ---- so that search finds what is printed in scans, PDFs and photos

    private val work = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "reader") }
    @Volatile private var busy = false

    /** Reads whatever has not been read yet, quietly, one page after another. */
    fun catchUp(app: Context) {
        if (busy) return; busy = true
        work.execute {
            val store = Store.get(app); var doc: PdfRenderer? = null; var name = ""
            try {
                while (true) {
                    val src = store.unread() ?: break; val pdf = src.substringBeforeLast('#', "")
                    val found = runCatching {
                        val b = if (pdf.isEmpty()) Photos.get(src, 2000f) ?: error("no picture") else {
                            if (name != pdf) { doc?.close(); doc = null; doc = PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(app, pdf), ParcelFileDescriptor.MODE_READ_ONLY)); name = pdf }
                            val n = src.substringAfterLast('#').toInt(); val h = doc!!.openPage(n).use { PAGE_W * it.height / it.width }
                            Pdfs.draw(doc!!, n, RectF(0f, 0f, PAGE_W.toFloat(), h.toFloat()), minOf(1.7, 6000 / h))
                        }
                        lines(b).flatten()
                    }.onFailure { android.util.Log.i("AI", "unreadable $src ${it.javaClass.simpleName}") }.getOrDefault(emptyList())
                    // A source that cannot be read is noted as empty and not tried again.
                    store.read(src, found)
                }
            } finally { runCatching { doc?.close() }; busy = false }
        }
    }
}
