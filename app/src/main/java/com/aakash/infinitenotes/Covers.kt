package com.aakash.infinitenotes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Note covers, drawn from a short description: a colour theme, a design and a sticker, or a photo. */
object Covers {
    class Cover(val theme: Int = 0, val design: Int = 0, val sticker: String = "", val photo: String = "") {
        fun text() = "$theme;$design;$sticker;$photo"
        fun with(theme: Int = this.theme, design: Int = this.design, sticker: String = this.sticker, photo: String = this.photo) = Cover(theme, design, sticker, photo)
    }
    fun of(t: String?): Cover? { val p = (t ?: return null).split(';'); return Cover(p.getOrNull(0)?.toIntOrNull() ?: 0, p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2) ?: "", p.getOrNull(3) ?: "") }

    // Paper, light, deep, accent.
    val themes = arrayOf(
        intArrayOf(0xFFF4EEE3.toInt(), 0xFFC9D8F7.toInt(), 0xFF3B4FA3.toInt(), 0xFFF2B84B.toInt()), intArrayOf(0xFFF1EFE6.toInt(), 0xFFD8C6E8.toInt(), 0xFF2F6B5B.toInt(), 0xFFE58F6B.toInt()),
        intArrayOf(0xFFF7ECE8.toInt(), 0xFFF3B0AE.toInt(), 0xFF6B3A63.toInt(), 0xFFE4574C.toInt()), intArrayOf(0xFFF2EFDD.toInt(), 0xFFBFD3A6.toInt(), 0xFF4B4776.toInt(), 0xFFD9A441.toInt()),
        intArrayOf(0xFFF3F1EE.toInt(), 0xFFD9CFC6.toInt(), 0xFF4A4543.toInt(), 0xFFC98B6B.toInt()), intArrayOf(0xFFEDF4F7.toInt(), 0xFFF5B9C6.toInt(), 0xFF1F6F94.toInt(), 0xFFFFD166.toInt()),
        intArrayOf(0xFFE6ECFB.toInt(), 0xFFAFC1F0.toInt(), 0xFF5B6EC2.toInt(), 0xFFFFFFFF.toInt()), intArrayOf(0xFF23252B.toInt(), 0xFF3D414D.toInt(), 0xFF8FA6FF.toInt(), 0xFFFFC857.toInt()),
        intArrayOf(0xFFFFF1D6.toInt(), 0xFFFFCB77.toInt(), 0xFFFE6D73.toInt(), 0xFF227C9D.toInt()), intArrayOf(0xFFE8F6EF.toInt(), 0xFF9FD8BE.toInt(), 0xFF14746F.toInt(), 0xFFFF9F6B.toInt()))
    const val DESIGNS = 20
    val stickers = "📝 💼 🏫 📖 🛒 📅 ✈️ 🗓️ 🏋️ 💵 🍲 🎓 🧪 📐 🧮 🔭 ⚛️ 🧠 💡 📊 📈 🎯 ⏰ 🎵 🎨 📷 🎬 🎮 ⚽ 🏏 🏀 🚲 🚗 🏠 🌱 🌸 🌙 ⭐ 🔥 🌊 ⛰️ 🐶 🐱 🦉 ☕ 🍕 🎂 🎁 ❤️ ✅ 🔒 📌 🧳 🗺️ 💻 📱".split(' ')

    fun draw(c: Canvas, w: Float, h: Float, v: Cover, title: String = "") {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); val t = themes[v.theme.coerceIn(themes.indices)]; val (paper, light, deep) = t; val accent = t[3]
        fun rect(l: Float, a: Float, r: Float, b: Float, k: Int) { p.color = k; c.drawRect(l * w, a * h, r * w, b * h, p) }
        fun spot(x: Float, y: Float, r: Float, k: Int) { p.color = k; c.drawCircle(x * w, y * h, r * w, p) }
        fun shape(k: Int, f: Path.() -> Unit) { p.color = k; c.drawPath(Path().apply(f), p) }
        c.save(); c.clipRect(0f, 0f, w, h)
        val shot = if (v.photo.isNotEmpty()) Photos.get(v.photo, max(w, h)) else null
        if (v.photo.isNotEmpty()) { c.drawColor(light); if (shot != null) { val f = max(w / shot.width, h / shot.height); val a = w / f; val b = h / f; val x = (shot.width - a) / 2; val y = (shot.height - b) / 2; c.drawBitmap(shot, Rect(x.toInt(), y.toInt(), (x + a).toInt(), (y + b).toInt()), RectF(0f, 0f, w, h), p) } }
        else { c.drawColor(paper); when (v.design) {
            1 -> for (i in 0..13) { spot(.045f, (i + .5f) / 14, .016f, deep) }
            2 -> { c.drawColor(light); rect(0f, 0f, .07f, 1f, deep) }
            3 -> { rect(0f, 0f, .3f, .35f, light); rect(.3f, 0f, 1f, .35f, deep) }
            4 -> { shape(deep) { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h * .16f); cubicTo(w * .7f, h * .6f, w * .5f, h * .12f, 0f, h * .42f); close() }; shape(light) { moveTo(0f, 0f); lineTo(w * .55f, 0f); cubicTo(w * .4f, h * .25f, w * .2f, h * .1f, 0f, h * .3f); close() } }
            5 -> rect(0f, 0f, 1f, .34f, deep)
            6 -> { rect(0f, 0f, 1f, .34f, light); rect(.8f, 0f, .83f, .34f, deep) }
            7 -> { rect(0f, 0f, .3f, .34f, light); rect(.3f, 0f, .8f, .34f, deep); rect(.83f, 0f, 1f, .34f, deep) }
            8 -> { c.drawColor(deep); for (i in 0..5) rect(0f, .1f + i * .16f, 1f, .13f + i * .16f, light) }
            9 -> { c.drawColor(light); for (i in 0..6) for (j in 0..6) spot((i + if (j % 2 == 0) .25f else .75f) / 6.5f, (j + .5f) / 7, .03f, if ((i + j) % 3 == 0) accent else deep) }
            10 -> { c.drawColor(light); spot(.72f, .3f, .16f, accent); shape(deep) { moveTo(0f, h); lineTo(0f, h * .7f); lineTo(w * .3f, h * .42f); lineTo(w * .52f, h * .68f); lineTo(w * .7f, h * .52f); lineTo(w, h * .78f); lineTo(w, h); close() }; shape(paper) { moveTo(w * .3f, h * .42f); lineTo(w * .38f, h * .51f); lineTo(w * .31f, h * .54f); lineTo(w * .23f, h * .49f); close() } }
            11 -> { c.drawColor(paper); for (i in 5 downTo 1) spot(.5f, 1f, i * .13f, if (i % 2 == 0) light else if (i == 1) accent else deep) }
            12 -> { c.drawColor(accent); for (i in 0..11 step 2) shape(light) { val a = i * PI / 12 + PI; val b = (i + 1) * PI / 12 + PI; moveTo(w / 2, h); lineTo(w / 2 + 2 * w * cos(a).toFloat(), h + 2 * h * sin(a).toFloat()); lineTo(w / 2 + 2 * w * cos(b).toFloat(), h + 2 * h * sin(b).toFloat()); close() }; spot(.5f, 1f, .24f, deep) }
            13 -> { val r = java.util.Random(4); for (i in 0..34) { val x = r.nextFloat(); val y = r.nextFloat(); val q = .02f + r.nextFloat() * .04f; shape(intArrayOf(light, deep, accent)[i % 3]) { moveTo((x - q) * w, y * h); lineTo(x * w, (y - q * 1.3f) * h); lineTo((x + q * 1.2f) * w, (y + q * .3f) * h); lineTo((x + q * .2f) * w, (y + q) * h); close() } } }
            14 -> { p.shader = LinearGradient(0f, 0f, 0f, h, deep, light, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, p); p.shader = null; val r = java.util.Random(9); for (i in 0..40) spot(r.nextFloat(), r.nextFloat() * .7f, .003f + r.nextFloat() * .005f, 0xFFFFFFFF.toInt()); spot(.76f, .22f, .09f, 0xFFFFF6DC.toInt()) }
            15 -> { p.style = Paint.Style.STROKE; p.strokeWidth = w * .004f; p.color = light; for (i in 1..13) { c.drawLine(w * i / 14, 0f, w * i / 14, h, p); c.drawLine(0f, h * i / 14, w, h * i / 14, p) }; p.style = Paint.Style.FILL; rect(0f, 0f, .07f, 1f, deep) }
            16 -> { for (i in 0..4) for (j in 0..4) { val k = (i * 3 + j) % 4; val l = i * w / 5; val b = j * h / 5; p.color = intArrayOf(light, deep, paper, accent)[k]; if (k % 2 == 0) c.drawRect(l, b, l + w / 5, b + h / 5, p) else c.drawArc(l - w / 5, b, l + w / 5, b + h * 2 / 5, -90f, 90f, true, p) } }
            17 -> { c.drawColor(light); for (i in 0..5) shape(if (i % 2 == 0) deep else light) { val y = h * (.45f + i * .1f); moveTo(0f, y); for (k in 0..3) { rQuadTo(w / 16, -h * .06f, w / 8, 0f); rQuadTo(w / 16, h * .06f, w / 8, 0f) }; lineTo(w, h); lineTo(0f, h); close() } }
            18 -> { shape(deep) { moveTo(0f, 0f); lineTo(w, 0f); lineTo(0f, h); close() }; shape(light) { moveTo(w, 0f); lineTo(w, h * .5f); lineTo(w * .5f, h * .5f); close() } }
            19 -> { c.drawColor(deep); p.color = accent; p.style = Paint.Style.STROKE; p.strokeWidth = w * .012f; c.drawRect(w * .08f, h * .06f, w * .92f, h * .94f, p); p.strokeWidth = w * .004f; c.drawRect(w * .1f, h * .08f, w * .9f, h * .92f, p); p.style = Paint.Style.FILL }
        } }
        if (v.sticker.isNotEmpty()) { p.color = Color.BLACK; p.textSize = w * .2f; p.typeface = Typeface.DEFAULT; p.textAlign = Paint.Align.LEFT; c.drawText(v.sticker, w * .12f, h * .4f, p) }
        if (title.isNotEmpty()) {
            val q = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = w * .085f; typeface = Ui.medium; color = 0xFF2C2C30.toInt() }
            val t1 = TextUtils.ellipsize(title, q, w * .68f, TextUtils.TruncateAt.END).toString(); val y = h * .78f
            // A label keeps the title readable on any design.
            p.color = 0xEEFFFFFF.toInt(); c.drawRoundRect(w * .1f, y - w * .095f, w * .16f + q.measureText(t1), y + w * .045f, w * .03f, w * .03f, p); c.drawText(t1, w * .13f, y, q)
        }
        // The fold beside the spine.
        p.shader = LinearGradient(0f, 0f, w * .06f, 0f, intArrayOf(0x22000000, 0x05000000, 0x1A000000, 0), floatArrayOf(0f, .5f, .75f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w * .06f, h, p); p.shader = null
        c.restore()
    }
    fun picture(v: Cover, w: Int, h: Int, title: String): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), w.toFloat(), h.toFloat(), v, title) }
}
