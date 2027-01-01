package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Exam
import java.io.File
import kotlin.math.max

/** Brings in what stands in a file or a note as text: old papers, a task, his assignment. Runs on the thread that calls it. */
object Bring {
    private const val MOST = 60
    fun name(app: Context, uri: Uri) = runCatching { app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"

    fun file(app: Context, uri: Uri, tell: (Int, Int) -> Unit): String { val own = File.createTempFile("bring", null, app.cacheDir)
        try { (app.contentResolver.openInputStream(uri) ?: throw Trouble("This file can't be opened")).use { a -> own.outputStream().use { a.copyTo(it) } }; val head = own.inputStream().use { s -> ByteArray(5).also { s.read(it) } }; val t = head.toString(Charsets.ISO_8859_1)
            if (t.startsWith("%PDF")) return pdf(app, own, tell)
            if (t.startsWith("PK")) return own.inputStream().use { Exam.office(it) }?.takeIf { it.isNotBlank() } ?: throw Trouble("This kind of file can't be read")
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(own.path, o)
            if (o.outWidth > 0) { o.inJustDecodeBounds = false; o.inSampleSize = max(1, max(o.outWidth, o.outHeight) / 2000); val b = BitmapFactory.decodeFile(own.path, o) ?: throw Trouble("This picture can't be opened")
                val turn = runCatching { when (android.media.ExifInterface(own.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f } }.getOrDefault(0f)
                return read(app, 1, tell) { if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true) } }
            val b = own.readBytes(); if (b.size < 2_000_000 && b.none { it == 0.toByte() }) return b.toString(Charsets.UTF_8)
            throw Trouble("This kind of file can't be read")
        } finally { own.delete() } }

    private fun pdf(app: Context, f: File, tell: (Int, Int) -> Unit): String { val d = try { PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) } catch (e: SecurityException) { throw Trouble("This PDF is locked with a password") } catch (e: java.io.IOException) { throw Trouble("This PDF can't be opened") }
        return d.use { read(app, minOf(d.pageCount, MOST), tell) { n -> d.openPage(n).use { p -> val k = 1500f / max(p.width, p.height); Bitmap.createBitmap((p.width * k).toInt().coerceAtLeast(1), (p.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(Color.WHITE); p.render(b, null, Matrix().apply { setScale(k, k) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } } }

    /** A whole note: its pages with something on them. */
    fun note(app: Context, store: Store, id: String, tell: (Int, Int) -> Unit): String { val all = store.allPages(id).filter { p -> store.part(id, setOf(p)).let { n -> n.items.isNotEmpty() || n.pages.any { it.pdf != null } } }.take(MOST); if (all.isEmpty()) throw Trouble("This note is empty")
        return read(app, all.size, tell) { n -> Export.reading(app, store.part(id, setOf(all[n])), null).firstOrNull()?.let { small(it, 1500) } } }
    fun small(b: Bitmap, most: Int): Bitmap { val f = most / max(b.width, b.height).toFloat(); return if (f >= 1) b else Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true) }

    private fun read(app: Context, count: Int, tell: (Int, Int) -> Unit, page: (Int) -> Bitmap?): String { val out = java.util.TreeMap<Int, String>(); val ask = app.assets.open("read.txt").use { it.readBytes().toString(Charsets.UTF_8) }
        for (part in (0 until count).chunked(6)) { tell(part[0], count); var left = part; for (turn in 0..1) { if (left.isEmpty()) break
            val pics = left.mapNotNull { n -> page(n)?.let { n + 1 to it } }; if (pics.isEmpty()) break
            val got = Book.leaves(Ai.talk(app, "$ask\n\nTHE PAGES, in the order of the pictures: " + pics.joinToString { "${it.first}" }, pics.map { it.second }).text, pics.map { it.first }); for ((n, t) in got) out[n] = Book.leaf(t).let { l -> (if (l.title.isEmpty()) "" else l.title + "\n") + l.text }; left = left.filter { it + 1 !in out } } }
        tell(count, count); return out.entries.joinToString("\n\n") { (if (count > 1) "PAGE ${it.key}\n" else "") + it.value }.ifBlank { throw Trouble("Nothing could be read in it") } }
}
