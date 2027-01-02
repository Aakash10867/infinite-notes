package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.aakash.infinitenotes.core.*
import java.io.File
import java.util.concurrent.Executors

/** Draws imported PDF pages in the background: a whole-page picture first, then sharp detail where you look. */
class Pdfs(private val context: Context, private val ready: () -> Unit) {
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val open = HashMap<String, PdfRenderer>()
    private val whole = object : LruCache<String, Bitmap>(90 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val asked = HashSet<String>()

    /** A sharp picture of part of a page; [area] is in page units. */
    class Tile(val page: String, val area: RectF, val scale: Double, val bitmap: Bitmap)
    var tiles: List<Tile> = emptyList()
        private set
    @Volatile private var wanted = 0

    private val gone = HashMap<String, Boolean>()
    /** The file isn't on this device. */
    fun lacks(p: Page) = gone.getOrPut(p.pdf!!) { !file(context, p.pdf).exists() }

    fun page(p: Page, width: Int): Bitmap? {
        val key = "${p.pdf}/${p.pdfPage}/$width"
        whole.get(key)?.let { return it }
        if (asked.add(key)) work.execute {
            val b = runCatching { render(p, RectF(0f, 0f, PAGE_W.toFloat(), p.h.toFloat()), width / PAGE_W) }.getOrNull()
            main.post { if (b != null) { whole.put(key, b); asked.remove(key); ready() } }
        }
        return null
    }

    /** Asks for sharp pictures of what is on screen; older requests are dropped. */
    fun sharpen(parts: List<Pair<Page, RectF>>, scale: Double) {
        val turn = ++wanted
        work.execute {
            if (turn != wanted) return@execute
            val made = parts.mapNotNull { (p, r) -> runCatching { Tile(p.id, r, scale, render(p, r, scale)) }.getOrNull() }
            main.post { if (turn == wanted) { tiles = made; ready() } }
        }
    }

    private fun render(p: Page, area: RectF, scale: Double): Bitmap {
        val doc = open.getOrPut(p.pdf!!) { PdfRenderer(ParcelFileDescriptor.open(file(context, p.pdf), ParcelFileDescriptor.MODE_READ_ONLY)) }
        return draw(doc, p.pdfPage, area, scale)
    }

    fun close() { work.execute { open.values.forEach { it.close() }; open.clear() }; work.shutdown() }

    companion object {
        fun file(c: Context, id: String) = File(File(c.filesDir, "pdf").apply { mkdirs() }, "$id.pdf")

        fun draw(doc: PdfRenderer, index: Int, area: RectF, scale: Double): Bitmap {
            val b = Bitmap.createBitmap((area.width() * scale).toInt().coerceAtLeast(1), (area.height() * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            doc.openPage(index).use { q ->
                val m = Matrix()
                val f = (PAGE_W * scale / q.width).toFloat()
                m.setScale(f, f)
                m.postTranslate((-area.left * scale).toFloat(), (-area.top * scale).toFloat())
                q.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            return b
        }

        /** The sheets of a PDF, in order. Throws if the file is damaged or locked with a password. */
        fun sheets(c: Context, id: String): List<Page> =
            PdfRenderer(ParcelFileDescriptor.open(file(c, id), ParcelFileDescriptor.MODE_READ_ONLY)).use { d ->
                (0 until d.pageCount).map { n ->
                    d.openPage(n).use { Page(java.util.UUID.randomUUID().toString(), PAGE_W * it.height / it.width, pdf = id, pdfPage = n) }
                }
            }
    }
}
