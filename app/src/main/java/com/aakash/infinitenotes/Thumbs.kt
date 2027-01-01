package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.aakash.infinitenotes.core.*
import java.io.File

/** Small pictures of notes for the library. */
object Thumbs {
    class Placed(val item: Item, val x: Float, val y: Float, val k: Float)

    fun sheet(c: Context, p: Page, ink: List<Item>, w: Int, h: Int, out: File) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(b); val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val s = (w / PAGE_W).toFloat()
        canvas.drawColor(p.tint)
        Papers.draw(canvas, p, 0f, 0f, s, paint)
        if (p.pdf != null) PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(c, p.pdf), ParcelFileDescriptor.MODE_READ_ONLY)).use {
            canvas.drawBitmap(Pdfs.draw(it, p.pdfPage, RectF(0f, 0f, PAGE_W.toFloat(), p.h.toFloat()), s.toDouble()), 0f, 0f, null)
        }
        Papers.inkOf(canvas, ink, 0f, 0f, s, paint)
        write(b, out)
    }

    fun free(ink: List<Placed>, tint: Int, w: Int, h: Int, out: File) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(b); val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(tint)
        for (i in ink) if (i.item.table) Extras.draw(canvas, i.item, i.x, i.y, i.k) else if (i.item.pictured) Photos.draw(canvas, i.item, i.x, i.y, i.k)
        for (high in booleanArrayOf(true, false)) for (i in ink) if (i.item.kind.high == high && !i.item.under && !i.item.over) Papers.sketch(canvas, i.item, i.x, i.y, i.k, paint)
        for (i in ink) if (i.item.over) Extras.draw(canvas, i.item, i.x, i.y, i.k)
        write(b, out)
    }

    private fun write(b: Bitmap, out: File) {
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        tmp.renameTo(out)
    }
}
