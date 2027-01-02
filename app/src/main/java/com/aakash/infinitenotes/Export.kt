package com.aakash.infinitenotes

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.aakash.infinitenotes.core.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/** Turns notes into PDFs and pictures, to share, save or print. Ink stays as outlines in a PDF, so it is sharp at any size. */
@OptIn(ExperimentalInkCustomBrushApi::class)
@Suppress("RestrictedApi")
object Export {
    class Note(val title: String, val kind: Int, val tint: Int, val pages: List<Page>, val items: List<Item>)
    private val work = Executors.newSingleThreadExecutor()
    /** Draws ink on any canvas, not only the screen's. Used from one thread at a time. */
    private val renderer by lazy { CanvasStrokeRenderer.create(true, Ink.textures) }

    fun folder(c: Context) = File(c.cacheDir, "share").apply { mkdirs() }
    private fun clean(t: String) = t.replace(Regex("[^\\p{L}\\p{M}\\p{N} ._-]+"), " ").trim().take(80).ifEmpty { "Note" }

    fun read(store: Store, id: String, done: (Note) -> Unit) = store.title(id) { t, _, _ ->
        var head: NoteHead? = null; val items = ArrayList<Item>()
        store.load(id, { head = it }, { items.addAll(it) }) { val h = head ?: return@load; work.execute { done(Note(t, h.kind, h.tint, h.pages, items)) } }
    }

    @Synchronized fun ink(c: Canvas, items: List<Item>, s: Float, x: (Item) -> Float, y: (Item) -> Float, k: (Item) -> Float) {
        val m = Matrix()
        for (i in items) if (i.table) Extras.draw(c, i, x(i), y(i), k(i)) else if (i.pictured) Photos.draw(c, i, x(i), y(i), k(i), s)
        for (high in booleanArrayOf(true, false)) for (i in items) {
            if (i.under || i.over || i.kind.high != high) continue
            val f = k(i); if (max(i.right - i.left, i.bottom - i.top) * f * s < .3f) continue
            if (i.typed) { Type.lay(i).let { l -> c.save(); c.translate(x(i), y(i)); c.scale(f, f); l.draw(c); c.restore() }; continue }
            if (i.mesh == null) Ink.shape(i)
            val stroke = i.mesh as? Stroke ?: continue
            m.setScale(f, f); m.postTranslate(x(i), y(i))
            val was = c.save(); c.concat(m)
            val fine = runCatching { renderer.draw(c, stroke, m) }.isSuccess
            c.restoreToCount(was)
            if (!fine) Papers.sketch(c, i, x(i), y(i), f, Paint(Paint.ANTI_ALIAS_FLAG))
        }
        for (i in items) if (i.over) Extras.draw(c, i, x(i), y(i), k(i))
    }

    /** One sheet, a unit being one canvas unit; [s] is how many real pixels that is worth. */
    private fun sheet(app: Context, c: Canvas, p: Page, items: List<Item>, s: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Papers.draw(c, p, 0f, 0f, 1f, paint)
        if (p.pdf != null) PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(app, p.pdf), ParcelFileDescriptor.MODE_READ_ONLY)).use {
            val all = RectF(0f, 0f, PAGE_W.toFloat(), p.h.toFloat())
            c.drawBitmap(Pdfs.draw(it, p.pdfPage, all, s.toDouble()), null, all, paint)
        }
        ink(c, items, s, { (it.x - Big.ZERO).toFloat() }, { (it.y - Big.ZERO).toFloat() }, { (1 / it.scale).toFloat() })
    }

    /** The pages as they go out: an infinite page stops below its writing, and for the printer long pages are cut into A4 sheets. */
    private fun ready(n: Note, print: Boolean): Note {
        if (n.kind == INFINITE) return n
        val by = n.items.groupBy { it.page }; val pages = ArrayList<Page>(); val items = ArrayList<Item>()
        for (q in n.pages) {
            val ink = by[q.id] ?: emptyList(); val end = ink.maxOfOrNull { it.foot } ?: 0.0; val p = if (q.grow == GROWS) Papers.ended(q, end) else q
            val tall = PAGE_W * 297 / 210
            if (!print || p.grow == 0 || p.h < tall * 1.03) { pages.add(p); items.addAll(ink); continue }
            val cuts = Cuts.of(end, tall, ink.map { it.head to it.foot })
            cuts.forEachIndexed { k, _ -> pages.add(Page("${p.id} $k", A4_H, p.paper, p.tint, mm = p.mm)) }
            ink.mapTo(items) { val k = Cuts.sheet(cuts, it.head); it.with(y = it.y + Big.of(-cuts[k]), page = "${p.id} $k") }
        }
        return Note(n.title, n.kind, n.tint, pages, items)
    }

    /** Everything on an infinite page, laid out to fit. */
    private class Whole(n: Note) {
        val scene = Scene().apply { n.items.forEach(::add) }
        val l: Float; val t: Float; val w: Float; val h: Float; val seen: List<Item>
        init {
            scene.look(scene.fit(scene.items, 1000.0, 1400.0))
            seen = scene.items.filter { val k = scene.k(it); k < 200 && max(it.right - it.left, it.bottom - it.top) * k > .3 }
            var a = 0f; var b = 0f; var c = 200f; var d = 200f
            if (seen.isNotEmpty()) { a = 1e9f; b = 1e9f; c = -1e9f; d = -1e9f }
            for (i in seen) { val k = scene.k(i); val x = scene.ox(i); val y = scene.oy(i)
                a = minOf(a, (x + i.left * k).toFloat()); b = minOf(b, (y + i.top * k).toFloat()); c = maxOf(c, (x + i.right * k).toFloat()); d = maxOf(d, (y + i.bottom * k).toFloat()) }
            l = a - 40; t = b - 40; w = c - a + 80; h = d - b + 80
        }
        fun draw(c: Canvas, tint: Int, s: Float) { c.drawColor(tint); ink(c, seen, s, { (scene.ox(it) - l).toFloat() }, { (scene.oy(it) - t).toFloat() }, { scene.k(it).toFloat() }) }
    }

    /** The file itself when nothing was changed in an imported PDF: its text stays text. */
    private fun original(app: Context, n: Note): File? { val id = n.pages.firstOrNull()?.pdf ?: return null; if (n.kind == INFINITE || Styles.own(id) || n.items.isNotEmpty() || n.pages.withIndex().any { (k, p) -> p.pdf != id || p.pdfPage != k }) return null
        val f = Pdfs.file(app, id); val all = runCatching { PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount } }.getOrDefault(0); return if (all == n.pages.size) f.copyTo(File(folder(app), clean(n.title) + ".pdf"), true) else null }
    /** Only some of a note's pages. */
    fun only(n: Note, page: String, title: String) = Note(title, n.kind, n.tint, n.pages.filter { it.id == page }, n.items.filter { it.page == page })

    fun pdf(app: Context, note: Note, print: Boolean = false): File {
        original(app, note)?.let { return it }
        val n = ready(note, print)
        val out = File(folder(app), clean(n.title) + ".pdf"); val doc = PdfDocument()
        fun page(w: Float, h: Float, at: Int, size: Int = 595, f: (Canvas) -> Unit) {
            // A PDF page can be five metres long at most; anything longer is scaled down.
            val wide = minOf(size, (14000 * w / h).toInt()).coerceAtLeast(20); val s = wide / w
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(wide, (h * s).toInt().coerceIn(1, 14000), at).create())
            pg.canvas.scale(s, s); f(pg.canvas); doc.finishPage(pg)
        }
        try {
            if (n.kind == INFINITE) Whole(n).let { a -> page(a.w, a.h, 1) { a.draw(it, n.tint, 2.5f) } }
            else { val by = n.items.groupBy { it.page }; n.pages.forEachIndexed { at, p -> page(PAGE_W.toFloat(), p.h.toFloat(), at + 1, Math.round(p.mm / 25.4 * 72).toInt().coerceIn(100, 3400)) { c -> c.clipRect(0f, 0f, PAGE_W.toFloat(), p.h.toFloat()); sheet(app, c, p, by[p.id] ?: emptyList(), 1.7f) } } }
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
        return out
    }

    /** Pictures of all pages, or of one. */
    fun pictures(app: Context, note: Note, only: Int? = null): List<File> {
        val n = ready(note, false)
        fun shot(w: Float, h: Float, name: String, f: (Canvas, Float) -> Unit): File {
            val s = if (h > w * 2.5f) minOf(2000f / w, 16000f / h, kotlin.math.sqrt(5e7f / (w * h))) else 2000f / max(w, h * .7f)
            val b = Bitmap.createBitmap((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.scale(s, s); f(c, s)
            return write(app, b, name)
        }
        if (n.kind == INFINITE) return Whole(n).let { a -> listOf(shot(a.w, a.h, clean(n.title)) { c, s -> a.draw(c, n.tint, s) }) }
        val by = n.items.groupBy { it.page }
        return n.pages.indices.filter { only == null || it == only }.map { at -> val p = n.pages[at]
            shot(PAGE_W.toFloat(), p.h.toFloat(), clean(n.title) + if (n.pages.size > 1) " - page ${at + 1}" else "") { c, s -> sheet(app, c, p, by[p.id] ?: emptyList(), s) } }
    }

    /** A note, or one page of it, as pictures to be read: long pages are cut between lines and empty ones left out. */
    @Synchronized fun reading(app: Context, note: Note, only: String? = null): List<Bitmap> {
        // What tape covers is there to be read; notes folded up say nothing.
        val n = ready(if (only == null) Note(note.title, note.kind, note.tint, note.pages, note.items.filter { !it.over }) else Note(note.title, note.kind, note.tint, note.pages.filter { it.id == only }, note.items.filter { it.page == only && !it.over }), true)
        fun shot(w: Float, h: Float, f: (Canvas, Float) -> Unit): Bitmap {
            val s = minOf(5000f / max(w, h), kotlin.math.sqrt(4.5e6f / (w * h))); val b = Bitmap.createBitmap((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.scale(s, s); f(c, s); return b
        }
        if (n.kind == INFINITE) return if (n.items.isEmpty()) emptyList() else Whole(n).let { a -> listOf(shot(a.w, a.h) { c, s -> a.draw(c, n.tint, s) }) }
        val by = n.items.groupBy { it.page }
        return n.pages.filter { it.pdf != null && !Styles.own(it.pdf) || by[it.id] != null }.map { p -> shot(PAGE_W.toFloat(), p.h.toFloat()) { c, s -> sheet(app, c, p, by[p.id] ?: emptyList(), s) } }
    }

    fun write(app: Context, b: Bitmap, name: String) = File(folder(app), "${clean(name)}.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 95, it) } }

    // ---------------------------------------------------------------- where it goes

    /** One note as a PDF, without a word about it. On whatever thread; null if it can't be made. */
    fun quietly(act: Activity, store: Store, id: String, then: (File?) -> Unit) = act.runOnUiThread { read(store, id) { n -> then(runCatching { pdf(act, n) }.onFailure { android.util.Log.e("INK", "export", it) }.getOrNull()) } }

    /** Prepares files in the background, then hands them over on the main thread. */
    fun make(act: Activity, store: Store, ids: List<String>, build: (Note) -> List<File>, then: (List<File>) -> Unit) {
        val files = ArrayList<File>()
        fun next(at: Int) {
            if (at == ids.size) { act.runOnUiThread { then(files) }; return }
            read(store, ids[at]) { n ->
                val made = runCatching { build(n) }.onFailure { android.util.Log.e("INK", "export", it) }.getOrNull()
                if (made == null) act.runOnUiThread { android.widget.Toast.makeText(act, "This note couldn't be turned into a file", android.widget.Toast.LENGTH_LONG).show() }
                else {
                    // Two notes may have the same name.
                    for (f in made) files.add(if (files.none { it.path == f.path }) f else File(f.parentFile, "${f.nameWithoutExtension} ${files.size + 1}.${f.extension}").also { f.copyTo(it, true) })
                    next(at + 1)
                }
            }
        }
        android.widget.Toast.makeText(act, "Getting it ready…", android.widget.Toast.LENGTH_SHORT).show()
        next(0)
    }

    fun uri(c: Context, f: File) = FileProvider.getUriForFile(c, "com.aakash.infinitenotes.files", f)

    fun share(act: Activity, files: List<File>) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uri(act, it) }); val type = if (files[0].extension == "pdf") "application/pdf" else "image/png"
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.type = type; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(files[0].name, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        act.startActivity(Intent.createChooser(i, null))
    }

    /** Puts pictures in the tablet's Gallery. */
    fun gallery(c: Context, files: List<File>) {
        for (f in files) {
            val to = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, f.name); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Infinite Notes")
            }) ?: continue
            c.contentResolver.openOutputStream(to)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        }
        android.widget.Toast.makeText(c, "Saved to Gallery", android.widget.Toast.LENGTH_SHORT).show()
    }

    private var waiting: File? = null
    /** Told once when the file has been saved. */
    var kept: () -> Unit = {}
    /** Asks where to put a PDF; [placed] finishes the job when the answer comes back. */
    @Suppress("DEPRECATION")
    fun saveAs(act: Activity, f: File) {
        waiting = f
        act.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE, f.name), PLACE)
    }
    const val PLACE = 41
    fun placed(act: Activity, code: Int, data: Intent?) {
        val f = waiting; val to = data?.data; if (code != PLACE || f == null || to == null) return
        waiting = null
        work.execute {
            val ok = runCatching { act.contentResolver.openOutputStream(to, "wt")!!.use { o -> f.inputStream().use { it.copyTo(o) } } }.isSuccess
            act.runOnUiThread { android.widget.Toast.makeText(act, if (ok) "Saved" else "This couldn't be saved there", android.widget.Toast.LENGTH_SHORT).show(); if (ok) kept(); kept = {} }
        }
    }

    fun print(act: Activity, f: File) {
        (act.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(f.nameWithoutExtension, object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?, back: LayoutResultCallback, extras: Bundle?) =
                back.onLayoutFinished(PrintDocumentInfo.Builder(f.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true)
            override fun onWrite(pages: Array<out PageRange>?, to: ParcelFileDescriptor, cancel: CancellationSignal?, back: WriteResultCallback) {
                runCatching { ParcelFileDescriptor.AutoCloseOutputStream(to).use { o -> f.inputStream().use { it.copyTo(o) } } }
                    .onSuccess { back.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }.onFailure { back.onWriteFailed(it.message) }
            }
        }, null)
    }
}
