package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.aakash.infinitenotes.core.PAGE_W
import java.io.File
import java.util.UUID

/** Page styles of your own: PDFs, pictures, or pages you made. Kept as PDFs whose names start with "t-". */
object Styles {
    class Own(val id: String, val name: String, val pages: Int)
    const val MARK = "t-"
    fun own(pdf: String?) = pdf != null && pdf.startsWith(MARK)

    private fun prefs(c: Context) = c.getSharedPreferences("styles", Context.MODE_PRIVATE)
    fun list(c: Context): List<Own> = (prefs(c).getString("own", "") ?: "").split('\n').mapNotNull { l -> l.split('|').takeIf { it.size == 3 }?.let { Own(it[0], it[1], it[2].toIntOrNull() ?: 1) } }
    private fun save(c: Context, l: List<Own>) = prefs(c).edit().putString("own", l.joinToString("\n") { "${it.id}|${it.name}|${it.pages}" }).apply()
    /** Takes it out of the list. Pages that already use it keep their look. */
    fun forget(c: Context, id: String) = save(c, list(c).filter { it.id != id })

    /** Adds a PDF or a picture. Returns null if the file is neither, or cannot be opened. Not for the main thread. */
    @Synchronized fun add(c: Context, from: File, name: String): Own? {
        val id = MARK + UUID.randomUUID(); val to = Pdfs.file(c, id)
        return runCatching {
            val start = from.inputStream().use { i -> ByteArray(1024).let { b -> String(b, 0, i.read(b).coerceAtLeast(0), Charsets.ISO_8859_1) } }
            if ("%PDF" in start) from.copyTo(to, true) else {
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(from)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = 2400f / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize((i.size.width * f).toInt().coerceAtLeast(1), (i.size.height * f).toInt().coerceAtLeast(1)) }
                val d = PdfDocument(); val h = 595 * b.height / b.width
                val pg = d.startPage(PdfDocument.PageInfo.Builder(595, h.coerceIn(60, 14000), 1).create()); pg.canvas.drawBitmap(b, null, RectF(0f, 0f, 595f, pg.info.pageHeight.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)); d.finishPage(pg)
                to.outputStream().use { d.writeTo(it) }; d.close()
            }
            val n = Pdfs.sheets(c, id).size
            Own(id, name.substringBeforeLast('.').replace(Regex("[|\n]"), " ").trim().take(40).ifEmpty { "My style" }, n).also { save(c, list(c) + it) }
        }.onFailure { to.delete() }.getOrNull()
    }
}
