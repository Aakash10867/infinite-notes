package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.aakash.infinitenotes.core.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Which picture file an item shows, and the part of it that is kept, as fractions of its width and height. */
class Photo(val id: String, val crop: RectF = RectF(0f, 0f, 1f, 1f)) {
    fun text() = "$id|${crop.left},${crop.top},${crop.right},${crop.bottom}"
    companion object {
        fun of(text: String): Photo {
            val f = text.substringAfter('|', "").split(',').mapNotNull { it.toFloatOrNull() }
            return Photo(text.substringBefore('|'), if (f.size == 4) RectF(f[0], f[1], f[2], f[3]) else RectF(0f, 0f, 1f, 1f))
        }
        fun of(i: Item) = i.mesh as? Photo ?: of(i.text ?: "").also { i.mesh = it }
    }
}

/** Pictures placed on pages. Files are kept once and shared by copies; screen-sized versions are loaded as needed. */
@SuppressLint("StaticFieldLeak")
object Photos {
    /** A picture file, or with [crop] the part of it that is [w] by [h]. */
    class Pic(val id: String, val w: Int, val h: Int, val crop: RectF? = null)

    lateinit var app: Context
    fun begin(c: Context) { if (!::app.isInitialized) app = c }
    /** A picture that was missing on screen has been loaded. */
    var ready: () -> Unit = {}
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(170 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val asked = HashSet<String>()
    private val levels = intArrayOf(500, 1200, 3000)

    /** Names that come from other devices must be plain file names. */
    fun safe(id: String) = Regex("[A-Za-z0-9-]{8,60}(\\.[a-z]{3,4})?").matches(id)
    /** Pictures that were missing have arrived. */
    fun came() = main.post { asked.clear(); ready() }
    fun file(id: String) = File(File(app.filesDir, "images").apply { mkdirs() }, id)

    /** Copies a picture in, the right way up and no larger than is useful. */
    fun take(uri: Uri): Pic = keep(ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
        val f = 3000f / max(info.size.width, info.size.height)
        if (f < 1) d.setTargetSize((info.size.width * f).roundToInt().coerceAtLeast(1), (info.size.height * f).roundToInt().coerceAtLeast(1))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    })
    fun keep(b: Bitmap, sharp: Boolean = b.hasAlpha()): Pic {
        val id = UUID.randomUUID().toString() + if (sharp) ".png" else ".jpg"
        file(id).outputStream().use { b.compress(if (sharp) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 93, it) }
        return Pic(id, b.width, b.height)
    }

    private fun load(id: String, level: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file(id).path, o)
        val big = max(o.outWidth, o.outHeight); if (big <= 0) return null
        var n = 1; while (big / (n * 2) >= levels[level]) n *= 2
        return BitmapFactory.decodeFile(file(id).path, BitmapFactory.Options().apply { inSampleSize = n })
    }

    /** The picture, at least [px] pixels on its long side if it has that many. On the main thread it may come later. */
    fun get(id: String, px: Float): Bitmap? {
        val level = levels.indexOfFirst { it >= px }.let { if (it < 0) levels.size - 1 else it }; val key = "$id/$level"
        cache.get(key)?.let { return it }
        if (Looper.myLooper() != Looper.getMainLooper()) return runCatching { load(id, level) }.getOrNull()
        if (asked.add(key)) work.execute {
            val b = runCatching { load(id, level) }.getOrNull()
            // A file that cannot be read is not asked for again.
            main.post { if (b != null) { cache.put(key, b); asked.remove(key); ready() } }
        }
        return levels.indices.reversed().firstNotNullOfOrNull { cache.get("$id/$it") }
    }

    private val from = FloatArray(6)
    private val to = FloatArray(6)

    /** Draws a picture item whose corner is at ([ox], [oy]), [k] times its size. [sharp] asks for more pixels than the canvas seems to need. */
    @Synchronized fun draw(c: Canvas, i: Item, ox: Float, oy: Float, k: Float, sharp: Float = 1f) {
        val photo = Photo.of(i); val r = photo.crop; val p = i.pts
        val wide = hypot(p.x[1] - p.x[0], p.y[1] - p.y[0]) * k; val high = hypot(p.x[3] - p.x[0], p.y[3] - p.y[0]) * k
        for ((n, at) in intArrayOf(0, 1, 3).withIndex()) { to[n * 2] = ox + p.x[at] * k; to[n * 2 + 1] = oy + p.y[at] * k }
        val b = get(photo.id, max(wide / r.width(), high / r.height()) * sharp)
        val w = b?.width?.toFloat() ?: 1f; val h = b?.height?.toFloat() ?: 1f
        from[0] = r.left * w; from[1] = r.top * h; from[2] = r.right * w; from[3] = from[1]; from[4] = from[0]; from[5] = r.bottom * h
        val m = Matrix(); if (!m.setPolyToPoly(from, 0, to, 0, 3)) return
        c.save(); c.concat(m)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val part = RectF(from[0], from[1], from[2], from[5])
        if (b == null) { paint.color = 0xFFE9EAEC.toInt(); c.drawRect(part, paint) }
        else c.drawBitmap(b, Rect(part.left.roundToInt(), part.top.roundToInt(), part.right.roundToInt().coerceAtLeast(1), part.bottom.roundToInt().coerceAtLeast(1)), part, paint)
        c.restore()
    }

    /** The points of a picture item: its corners, clockwise from the top left. */
    fun corners(w: Float, h: Float) = Points(floatArrayOf(0f, w, w, 0f), floatArrayOf(0f, 0f, h, h), IntArray(4), FloatArray(4) { -1f }, FloatArray(4) { -1f }, FloatArray(4) { -1f })

    /** The same picture, still in the same place, showing only [now] of the file. */
    fun trim(i: Item, now: RectF): Item {
        val was = Photo.of(i); val r = was.crop; val p = i.pts
        val u = floatArrayOf(now.left, now.right, now.right, now.left); val v = floatArrayOf(now.top, now.top, now.bottom, now.bottom)
        fun at(a: FloatArray, n: Int): Float { val s = (u[n] - r.left) / r.width(); val t = (v[n] - r.top) / r.height(); return a[0] + (a[1] - a[0]) * s + (a[3] - a[0]) * t }
        return i.with(pts = Points(FloatArray(4) { at(p.x, it) }, FloatArray(4) { at(p.y, it) }, p.t, p.pressure, p.tilt, p.orient), text = Photo(was.id, now).text())
    }
}
