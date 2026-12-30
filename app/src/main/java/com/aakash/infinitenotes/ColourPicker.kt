package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** The full colour picker: swatches or spectrum, exact values, recent colours, and a dropper for any colour on the page. */
class ColourPicker(private val act: Activity, private val host: FrameLayout, private val anchor: View, private val old: Int,
                   private val recent: List<Int>, private val spectrum: Boolean = false, private val done: (Int) -> Unit) {
    private fun px(v: Number) = host.px(v)
    private var now = old or (255 shl 24)
    private lateinit var panel: Panel
    private val swatches = Swatches(act, now) { set(it, true) }
    private val field = Spectrum(act) { h, s -> hue = h; sat = s; set(Color.HSVToColor(floatArrayOf(hue, sat, bright)), true) }
    private val light = Light(act) { bright = it; set(Color.HSVToColor(floatArrayOf(hue, sat, bright)), true) }
    private val percent = act.label("100%", 15f).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val pair = Pair(act)
    private val values = ArrayList<EditText>()
    private var hue = 0f
    private var sat = 1f
    private var bright = 1f

    private fun set(c: Int, fromHsv: Boolean = false) {
        now = c or (255 shl 24)
        if (!fromHsv || swatches.visibility == View.VISIBLE) { val h = FloatArray(3); Color.colorToHSV(now, h); hue = h[0]; sat = h[1]; bright = h[2] }
        field.show(hue, sat, now); light.show(hue, sat, bright); percent.text = "${Math.round(bright * 100)}%"
        swatches.show(now); pair.show(old, now)
        if (values.size == 4) {
            values[0].setText(String.format("%06X", now and 0xFFFFFF)); values[1].setText("${Color.red(now)}"); values[2].setText("${Color.green(now)}"); values[3].setText("${Color.blue(now)}")
        }
    }

    private fun typed() {
        val v = values.map { it.text.toString().trim() }
        val was = String.format("%06X", now and 0xFFFFFF)
        val c = if (v[0].uppercase() != was) v[0].toIntOrNull(16) else { val n = (1..3).map { v[it].toIntOrNull()?.coerceIn(0, 255) }; if (n.any { it == null }) null else Color.rgb(n[0]!!, n[1]!!, n[2]!!) }
        set(if (c != null) c and 0xFFFFFF else now)
    }

    fun open() {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(19), px(24), px(14)) }
        // Tabs with a pill that slides between them.
        val tabs = FrameLayout(act)
        val pill = View(act).apply { background = Ui.round(0xFF505053.toInt(), px(20).toFloat()) }
        tabs.addView(pill, FrameLayout.LayoutParams(px(156), -1))
        val spectrumBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; visibility = View.INVISIBLE; alpha = 0f }
        val names = LinearLayout(act)
        fun show(second: Boolean, move: Boolean) {
            for (i in 0..1) (names.getChildAt(i) as android.widget.TextView).setTextColor(if ((i == 1) == second) Ui.TEXT else Ui.SOFT)
            val to = if (second) px(156).toFloat() else 0f
            if (move) pill.animate().translationX(to).setDuration(280).setInterpolator(Ui.EASE).start() else pill.translationX = to
            for ((v, on) in listOf(swatches to !second, spectrumBox to second)) {
                if (on) v.visibility = View.VISIBLE
                v.animate().alpha(if (on) 1f else 0f).setDuration(if (move) 180 else 0).withEndAction { if (!on) v.visibility = View.INVISIBLE }.start()
            }
        }
        for ((i, n) in listOf("Swatches", "Spectrum").withIndex()) names.addView(act.label(n, 15f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = "$n tab"; setOnClickListener { show(i == 1, true) } }, LinearLayout.LayoutParams(px(156), -1))
        tabs.addView(names); box.addView(tabs, LinearLayout.LayoutParams(px(312), px(40)))

        val area = FrameLayout(act)
        swatches.contentDescription = "Swatches"; field.contentDescription = "Spectrum"
        area.addView(swatches, FrameLayout.LayoutParams(px(312), px(312)))
        spectrumBox.addView(field, LinearLayout.LayoutParams(-1, px(252)))
        spectrumBox.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(light, LinearLayout.LayoutParams(0, px(40), 1f)); addView(percent, LinearLayout.LayoutParams(px(56), px(40))) }, LinearLayout.LayoutParams(-1, px(44)).apply { topMargin = px(14) })
        area.addView(spectrumBox, FrameLayout.LayoutParams(px(312), px(312)))
        box.addView(area, LinearLayout.LayoutParams(px(312), px(312)).apply { topMargin = px(20) })

        val row = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(pair, LinearLayout.LayoutParams(px(57), px(36)))
        for ((n, w) in listOf("Hex" to 1.7f, "Red" to 1f, "Green" to 1f, "Blue" to 1f)) {
            val e = EditText(act).apply {
                setTextColor(Ui.TEXT); textSize = 15f; background = null; gravity = Gravity.CENTER; setPadding(0, px(1), 0, 0); isSingleLine = true; setSelectAllOnFocus(true); contentDescription = n
                inputType = if (n == "Hex") InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else InputType.TYPE_CLASS_NUMBER
                imeOptions = EditorInfo.IME_ACTION_DONE
                setOnEditorActionListener { v, _, _ -> typed(); v.clearFocus(); act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); true }
            }
            values.add(e)
            row.addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label(n, 13f, Ui.SOFT, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2)); addView(e, LinearLayout.LayoutParams(-1, -2)) }, LinearLayout.LayoutParams(0, -2, w))
        }
        box.addView(row, LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(22) })
        box.addView(Dotted(act), LinearLayout.LayoutParams(-1, px(2)).apply { topMargin = px(16) })

        val last = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        for (i in 0..4) { val k = recent.getOrNull(i)
            last.addView(View(act).apply { background = Ui.oval(k?.or(255 shl 24) ?: 0xFF3C3C3E.toInt()).apply { setStroke(px(1.2f), if (k == null) 0 else 0xFF101011.toInt()) }; if (k != null) { springy(); setOnClickListener { set(k) } } },
                LinearLayout.LayoutParams(px(41), px(41)).apply { marginEnd = px(13.5f) }) }
        last.addView(act.iconButton(R.drawable.ic_dropper, "Pick a colour from the page", Ui.TEXT, 41, 9) { dropper() })
        box.addView(last, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(19) })

        val ends = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        fun end(n: String, f: () -> Unit) = act.label(n, 16f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = n; background = Ui.ripple(null, px(20).toFloat()); setOnClickListener { panel.close(); f() } }
        ends.addView(end("Cancel") {}, LinearLayout.LayoutParams(0, px(42), 1f)); ends.addView(View(act).apply { setBackgroundColor(0xFF77777B.toInt()) }, LinearLayout.LayoutParams(px(1), px(15)))
        ends.addView(end("Done") { typed(); done(now) }, LinearLayout.LayoutParams(0, px(42), 1f))
        box.addView(ends, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
        box.isFocusableInTouchMode = true
        set(old); show(spectrum, false)
        panel = Panel.at(host, anchor, box, 360, over = true)
    }

    /** Hides the picker, lets you slide a magnifier over the page, and comes back with the colour under it. */
    private fun dropper() { panel.close(); pick(act, host) { c -> ColourPicker(act, host, anchor, old, recent, spectrum, done).apply { now = c; open(); set(c) } } }

    private class Pair(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private var a = 0; private var b = 0
        fun show(a: Int, b: Int) { this.a = a or (255 shl 24); this.b = b; invalidate() }
        override fun onDraw(c: Canvas) {
            path.reset(); path.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 7 * dp, 7 * dp, Path.Direction.CW); c.clipPath(path)
            p.color = a; c.drawRect(0f, 0f, width / 2f - dp / 2, height.toFloat(), p); p.color = b; c.drawRect(width / 2f + dp / 2, 0f, width.toFloat(), height.toFloat(), p)
        }
    }

    private class Dotted(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5C5C60.toInt() }
        override fun onDraw(c: Canvas) { var x = dp; while (x < width) { c.drawCircle(x, height / 2f, .75f * dp, p); x += 4.2f * dp } }
    }

    /** The same 13 by 13 colours as Samsung Notes. Slide over them and let go. */
    private class Swatches(c: Context, now: Int, private val pick: (Int) -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var at = -1
        init { show(now) }
        fun show(now: Int) { val n = GRID.indexOfFirst { (it xor now) and 0xFFFFFF == 0 }; if (n != at) { at = n; invalidate() } }
        override fun onDraw(c: Canvas) {
            val s = width / 13f
            p.style = Paint.Style.FILL
            c.save(); val path = Path().apply { addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 5 * dp, 5 * dp, Path.Direction.CW) }; c.clipPath(path)
            for (n in 0 until 169) { p.color = GRID[n]; c.drawRect(n % 13 * s, n / 13 * s, n % 13 * s + s + 1, n / 13 * s + s + 1, p) }
            c.restore()
            if (at >= 0) {
                val o = 1.5f * dp; val x = (at % 13 * s).coerceIn(o + dp, width - s - o - dp); val y = (at / 13 * s).coerceIn(o + dp, height - s - o - dp)
                p.color = GRID[at]; c.drawRoundRect(x - o, y - o, x + s + o, y + s + o, 4 * dp, 4 * dp, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = Color.WHITE; c.drawRoundRect(x - o, y - o, x + s + o, y + s + o, 4 * dp, 4 * dp, p)
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent.requestDisallowInterceptTouchEvent(true)
            val s = width / 13f
            at = (e.x / s).toInt().coerceIn(0, 12) + 13 * (e.y / s).toInt().coerceIn(0, 12); invalidate(); pick(GRID[at])
            return true
        }
    }

    /** Hue across, from white at the top to full colour at the bottom. */
    private class Spectrum(c: Context, private val pick: (Float, Float) -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var h = 0f; private var s = 0f; private var now = 0
        private val m get() = 16 * dp
        private var field: Bitmap? = null
        fun show(h: Float, s: Float, now: Int) { this.h = h; this.s = s; this.now = now; invalidate() }
        override fun onSizeChanged(w: Int, hh: Int, a: Int, b: Int) {
            val hues = LinearGradient(m, 0f, w - m, 0f, IntArray(7) { Color.HSVToColor(floatArrayOf(if (it == 6) 359.9f else it * 60f, 1f, 1f)) }, null, Shader.TileMode.CLAMP)
            val white = LinearGradient(0f, m, 0f, hh - m, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
            field = still(w.toFloat(), hh.toFloat()) { c -> for (s in listOf(hues, white)) { p.shader = s; c.drawRoundRect(m, m, w - m, hh - m, 5 * dp, 5 * dp, p) } }
        }
        private val q = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            q.color = Color.WHITE; field?.let { c.drawBitmap(it, 0f, 0f, q) }
            val x = m + (width - 2 * m) * h / 360; val y = m + (height - 2 * m) * s
            q.color = 0x30000000; c.drawCircle(x, y + dp, 15.5f * dp, q); q.color = Color.WHITE; c.drawCircle(x, y, 15 * dp, q); q.color = now; c.drawCircle(x, y, 12.8f * dp, q)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent.requestDisallowInterceptTouchEvent(true)
            pick(((e.x - m) / (width - 2 * m)).coerceIn(0f, 1f) * 359.9f, ((e.y - m) / (height - 2 * m)).coerceIn(0f, 1f)); return true
        }
    }

    private class Light(c: Context, private val pick: (Float) -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var b = 1f; private var full = 0
        fun show(h: Float, s: Float, b: Float) { full = Color.HSVToColor(floatArrayOf(h, s, 1f)); this.b = b; invalidate() }
        override fun onDraw(c: Canvas) {
            val y = height / 2f; val r = 10 * dp; val l = 10 * dp
            p.shader = LinearGradient(l, 0f, width.toFloat(), 0f, Color.BLACK, full, Shader.TileMode.CLAMP); c.drawRoundRect(l, y - r, width.toFloat(), y + r, r, r, p); p.shader = null
            p.color = Color.WHITE; c.drawCircle(l + r + (width - l - 2 * r) * b, y, 6.5f * dp, p)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { parent.requestDisallowInterceptTouchEvent(true); pick(((e.x - 20 * dp) / (width - 30 * dp)).coerceIn(0f, 1f)); return true }
    }

    /** A magnifier that follows the pen or finger; its ring shows the colour under the cross. */
    @SuppressLint("ViewConstructor")
    class Dropper(c: Context, private val shot: Bitmap, private val got: (Int) -> Unit) : View(c) {
        private var x = shot.width / 2f; private var y = shot.height * .45f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val glass = BitmapShader(shot, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode() }
        private val m = Matrix()
        private fun BitmapShader.filterMode() { if (android.os.Build.VERSION.SDK_INT >= 33) filterMode = BitmapShader.FILTER_MODE_NEAREST }
        private val color get() = shot.getPixel(x.toInt().coerceIn(0, shot.width - 1), y.toInt().coerceIn(0, shot.height - 1))
        init { contentDescription = "Colour dropper"; elevation = 30 * dp }
        override fun onDraw(c: Canvas) {
            val r = 54 * dp; val cy = if (y > 130 * dp) y - 78 * dp else y + 78 * dp; val z = 7f
            m.setScale(z, z); m.postTranslate(x - x * z, cy - y * z); glass.setLocalMatrix(m)
            p.style = Paint.Style.FILL; p.color = 0x33000000; c.drawCircle(x, cy + 2 * dp, r + 9 * dp, p)
            p.color = 0xFF8A8A8E.toInt(); c.drawCircle(x, cy, r + 9 * dp, p); p.color = Color.WHITE; c.drawCircle(x, cy, r + 8 * dp, p); p.color = color; c.drawCircle(x, cy, r + 6.5f * dp, p)
            p.color = 0xFF8A8A8E.toInt(); c.drawCircle(x, cy, r - dp, p); p.color = Color.WHITE; p.shader = glass; c.drawCircle(x, cy, r - 2 * dp, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dp; p.color = Color.WHITE; c.drawRect(x - z / 2 - dp, cy - z / 2 - dp, x + z / 2 + dp, cy + z / 2 + dp, p)
            p.strokeWidth = dp; p.color = 0xFF333333.toInt(); c.drawRect(x - z / 2 - 2 * dp, cy - z / 2 - 2 * dp, x + z / 2 + 2 * dp, cy + z / 2 + 2 * dp, p)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            x = e.x.coerceIn(0f, shot.width - 1f); y = e.y.coerceIn(0f, shot.height - 1f); invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP) finish(color)
            return true
        }
        private fun finish(c: Int) { (parent as? FrameLayout)?.removeView(this); got(c) }
        fun cancel() { (parent as? FrameLayout)?.removeView(this) }
    }

    companion object {
        /** Slides a magnifier over the page and gives back the colour under it. */
        fun pick(act: Activity, host: FrameLayout, got: (Int) -> Unit) { host.postDelayed({
            val at = IntArray(2); host.getLocationInWindow(at)
            val shot = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(act.window, Rect(at[0], at[1], at[0] + host.width, at[1] + host.height), shot, { ok ->
                if (ok == PixelCopy.SUCCESS) host.addView(Dropper(act, shot, got), FrameLayout.LayoutParams(-1, -1))
            }, Handler(Looper.getMainLooper()))
        }, 230) }

        val GRID: IntArray = ("FFFFFF FFE3E2 FFECDE FFF5DA FFFDDC F0FFE8 E4FCEE E2FFFB DBECFE DBE2FF EFDBFF FFE2FE FFE3EF " +
            "E6E6E6 FFC9C9 FFDEC3 FFEEC0 FEFCBF E6FFD8 CDF9DE CCFFF8 BFDDFF BFCCFF E6C9FF FFD0FE FFCDE0 " +
            "CCCCCC FFA2A2 FFCBA3 FFE699 FEFA99 D7FFC1 B1FACD ADFFF3 98CAFF 99B0FF D4A6FF FFB3FD FEADCD " +
            "B3B3B3 FE817D FFB882 FEDB73 FFF873 CAFFAC 94F8BC 8FFFEF 73B7FE 7391FF C684FF FF96FB FF8EBA " +
            "999999 FF5959 FFA45E FED557 FEF64D BEFF99 7DF5AD 78FFEE 4EA3FF 4E73FF B56BFF FF78F9 FF70A6 " +
            "808080 FE3636 FF913C FFCB31 FBF519 9FFF67 4FF591 33FFE4 3396FE 335FFE A74EFE FF67FA FF5D99 " +
            "666666 FE1212 FF7D1B F7BA00 F7EB00 9DF762 47ED87 31F7DC 0F87FF 1547FF 9933FF FE40F8 FF458C " +
            "4D4D4D E81011 EA7317 ECB000 EBDF00 90EB5F 38DE7A 2FEBD2 0071EB 0738EC 8B17FE EB3BE4 EC3B7F " +
            "404040 D31111 D96B16 D9A400 D9CE00 86D957 34CF73 2BD9C2 0069D9 002ED9 7500EC DA36D3 DA2B6E " +
            "333333 B70D0D B85A12 B88A00 B8AE00 72B848 2CAF5F 23B8A4 0058B9 0028B8 6600CD B72EB2 B8255C " +
            "252525 990B0A 994200 987300 999100 5E993D 249150 1E9582 014A99 01219A 5200A3 A629A1 9E2050 " +
            "1A1A1A 6E0708 6E3001 6E4801 6D6800 426A2B 1A693A 136358 01356E 00186E 410080 6E1B6B 7D193F " +
            "000000 400404 512301 513600 514E00 2D4A1C 124828 0E4A42 002752 011053 2F0060 4B1249 5E1230").split(" ").map { it.toInt(16) or (255 shl 24) }.toIntArray()
    }
}
