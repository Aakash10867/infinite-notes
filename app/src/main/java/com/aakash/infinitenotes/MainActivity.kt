package com.aakash.infinitenotes

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import kotlin.math.min

private const val BLUE = 0xFF3E7BFA.toInt()
private const val INK = 0xFF252525.toInt()

class MainActivity : Activity() {
    lateinit var page: PageView
        private set
    private lateinit var store: Store
    private lateinit var bar: LinearLayout
    private lateinit var middle: LinearLayout
    private lateinit var depth: TextView
    private lateinit var undo: View
    private lateinit var redo: View
    private lateinit var back: View
    private val tools = HashMap<Tool, View>()
    private val prefs by lazy { getSharedPreferences("tools", Context.MODE_PRIVATE) }

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()

    private val penSizes = floatArrayOf(1.1f, 1.8f, 2.8f, 4.5f)
    private val highSizes = floatArrayOf(8f, 13f, 20f, 30f)
    private val eraserSizes = floatArrayOf(5f, 10f, 18f, 32f)
    private val penColors = intArrayOf(0xFF1A1A1A.toInt(), 0xFF1F5FE0.toInt(), 0xFFE5342B.toInt(),
        0xFF1E9E57.toInt(), 0xFFF07F13.toInt(), 0xFF8A3FD1.toInt())
    private val highColors = intArrayOf(0xFFFFE94A.toInt(), 0xFF9BF07A.toInt(), 0xFF7FE3F5.toInt(),
        0xFFFFB0D0.toInt(), 0xFFFFC46B.toInt(), 0xFFCDB4FF.toInt())
    private var penSlot = 0
    private var highSlot = 0
    private var penSize = 1
    private var highSize = 1
    private var eraserSize = 1

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(applicationContext)
        page = PageView(this, store, "first-page")
        restore()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setOnApplyWindowInsetsListener { v, i ->
                val b = if (android.os.Build.VERSION.SDK_INT >= 30)
                    i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { intArrayOf(it.left, it.top, it.right, it.bottom) }
                else @Suppress("DEPRECATION") intArrayOf(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
                v.setPadding(b[0], b[1], b[2], b[3])
                i
            }
        }
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(6), 0, px(6), 0) }
        buildBar()
        root.addView(bar, LinearLayout.LayoutParams(-1, px(52)))
        root.addView(View(this).apply { setBackgroundColor(0xFFE6E6E6.toInt()) }, LinearLayout.LayoutParams(-1, px(1)))
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        page.onChange = ::refresh
        refresh()
    }

    /**
     * Samsung tablets report the S Pen with its button held as private actions 211-214 instead of
     * the standard down/up/move/cancel. Translate them, or the button would do nothing.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val plain = when (ev.action) {
            211 -> MotionEvent.ACTION_DOWN
            212 -> MotionEvent.ACTION_UP
            213 -> MotionEvent.ACTION_MOVE
            214 -> MotionEvent.ACTION_CANCEL
            else -> return super.dispatchTouchEvent(ev)
        }
        val copy = MotionEvent.obtain(ev)
        copy.action = plain
        return super.dispatchTouchEvent(copy).also { copy.recycle() }
    }

    override fun onPause() { super.onPause(); page.save() }

    // ---------------------------------------------------------------- toolbar

    private fun buildBar() {
        undo = icon(R.drawable.ic_undo, "Undo") { page.undo() }
        redo = icon(R.drawable.ic_redo, "Redo") { page.redo() }
        bar.addView(undo); bar.addView(redo); bar.addView(divider())
        for ((t, r, n) in listOf(Triple(Tool.PEN, R.drawable.ic_pen, "Pen"),
            Triple(Tool.HIGHLIGHTER, R.drawable.ic_highlighter, "Highlighter"), Triple(Tool.ERASER, R.drawable.ic_eraser, "Eraser")))
            tools[t] = icon(r, n) { page.tool = t; applyTools() }.also { bar.addView(it) }
        bar.addView(divider())
        middle = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(middle, FrameLayout.LayoutParams(-2, -1))
        }, LinearLayout.LayoutParams(0, -1, 1f))
        depth = TextView(this).apply {
            textSize = 13f; setTextColor(0xFF6B6B6B.toInt()); setPadding(px(8), 0, px(8), 0); contentDescription = "Zoom"
        }
        bar.addView(depth)
        back = icon(R.drawable.ic_return, "Go back to where I was") { page.flyReturn() }.also { bar.addView(it) }
        bar.addView(icon(R.drawable.ic_fit, "See the whole page") { page.flyHome() })
        applyTools()
    }

    private fun applyTools() {
        page.penColor = penColors[penSlot]
        page.penWidth = penSizes[penSize] * dp
        page.highlighterColor = (highColors[highSlot] and 0xFFFFFF) or (0x8C shl 24)
        page.highlighterWidth = highSizes[highSize] * dp
        page.eraserRadius = eraserSizes[eraserSize] * dp
        for ((t, v) in tools) {
            val on = t == page.tool
            v.background = press(if (on) 0xFFE7EFFF.toInt() else Color.TRANSPARENT)
            (v as ImageView).imageTintList = ColorStateList.valueOf(if (on) BLUE else INK)
        }
        middle.removeAllViews()
        when (page.tool) {
            Tool.PEN -> inkOptions(penColors, penSlot, penSizes, penSize, { penSlot = it }, { penSize = it })
            Tool.HIGHLIGHTER -> inkOptions(highColors, highSlot, highSizes, highSize, { highSlot = it }, { highSize = it })
            Tool.ERASER -> {
                for ((whole, r, n) in listOf(Triple(false, R.drawable.ic_erase_area, "Erase where I rub"),
                    Triple(true, R.drawable.ic_erase_stroke, "Erase whole strokes")))
                    middle.addView(icon(r, n) { page.eraseWhole = whole; applyTools() }.apply {
                        if (page.eraseWhole == whole) background = press(0xFFE7EFFF.toInt())
                    })
                middle.addView(divider())
                sizes(eraserSizes, eraserSize, 0xFFBDBDBD.toInt()) { eraserSize = it }
            }
        }
        keep()
    }

    private fun inkOptions(colors: IntArray, slot: Int, widths: FloatArray, size: Int,
                           pickColor: (Int) -> Unit, pickSize: (Int) -> Unit) {
        colors.forEachIndexed { i, c ->
            middle.addView(Swatch(this, c, 11f, i == slot).apply {
                contentDescription = "Colour ${i + 1}"
                setOnClickListener { pickColor(i); applyTools() }
            }, LinearLayout.LayoutParams(px(38), px(48)))
        }
        middle.addView(icon(R.drawable.ic_palette, "More colours", tint = false) { showPalette(it, colors, slot) })
        middle.addView(divider())
        sizes(widths, size, colors[slot], pickSize)
    }

    private fun sizes(widths: FloatArray, size: Int, color: Int, pick: (Int) -> Unit) {
        widths.forEachIndexed { i, _ ->
            middle.addView(Swatch(this, color, 2.5f + i * 2.4f, i == size).apply {
                contentDescription = "Size ${i + 1}"
                setOnClickListener { pick(i); applyTools() }
            }, LinearLayout.LayoutParams(px(38), px(48)))
        }
    }

    /** The colour you pick replaces the one in the selected slot, so favourites stay on the bar. */
    private fun showPalette(anchor: View, colors: IntArray, slot: Int) {
        val light = colors === highColors
        val grid = GridLayout(this).apply { columnCount = 9; setPadding(px(10), px(10), px(10), px(10)) }
        val popup = PopupWindow(grid, -2, -2, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 20 * dp })
            elevation = 10 * dp
        }
        val hues = floatArrayOf(0f, 25f, 45f, 75f, 140f, 185f, 215f, 265f, 325f)
        val rows = if (light) listOf(.3f to 1f, .5f to 1f, .75f to 1f)
            else listOf(.35f to 1f, .6f to .97f, .85f to .88f, .9f to .65f, .9f to .4f)
        val all = ArrayList<Int>()
        if (!light) for (n in 0..8) all.add((n * 255 / 9).let { Color.rgb(it, it, it) })
        for ((s, v) in rows) for (h in hues) all.add(Color.HSVToColor(floatArrayOf(h, s, v)))
        for (c in all) grid.addView(Swatch(this, c, 13f, c == colors[slot]).apply {
            setOnClickListener { colors[slot] = c; applyTools(); popup.dismiss() }
        }, GridLayout.LayoutParams().apply { width = px(40); height = px(40) })
        popup.showAsDropDown(anchor, -px(160), px(4))
    }

    private fun refresh() {
        depth.text = page.depth()
        for ((v, on) in listOf(undo to page.canUndo, redo to page.canRedo, back to page.canReturn)) {
            v.isEnabled = on; v.alpha = if (on) 1f else 0.28f
        }
    }

    private fun press(color: Int) = RippleDrawable(ColorStateList.valueOf(0x22000000),
        GradientDrawable().apply { setColor(color); cornerRadius = 12 * dp },
        GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 12 * dp })

    private fun icon(res: Int, name: String, tint: Boolean = true, click: (View) -> Unit) = ImageView(this).apply {
        setImageResource(res)
        if (tint) imageTintList = ColorStateList.valueOf(INK)
        contentDescription = name
        tooltipText = name
        setPadding(px(9), px(9), px(9), px(9))
        background = press(Color.TRANSPARENT)
        layoutParams = LinearLayout.LayoutParams(px(42), px(42)).apply { marginStart = px(1); marginEnd = px(1) }
        setOnClickListener(click)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(0xFFDDDDDD.toInt())
        layoutParams = LinearLayout.LayoutParams(px(1), px(22)).apply { marginStart = px(7); marginEnd = px(7) }
    }

    private class Swatch(c: Context, val color: Int, val radius: Float, val on: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { isClickable = true }
        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val x = width / 2f; val y = height / 2f
            p.style = Paint.Style.FILL; p.color = color
            canvas.drawCircle(x, y, radius * d, p)
            p.style = Paint.Style.STROKE
            if (Color.luminance(color) > .8f) { p.color = 0x33000000; p.strokeWidth = d; canvas.drawCircle(x, y, radius * d, p) }
            if (on) { p.color = BLUE; p.strokeWidth = 2 * d; canvas.drawCircle(x, y, min(radius + 4, 17f) * d, p) }
        }
    }

    // ---------------------------------------------------------------- remembering the tools

    private fun keep() = prefs.edit().putString("pc", penColors.joinToString(",")).putString("hc", highColors.joinToString(","))
        .putInt("ps", penSlot).putInt("hs", highSlot).putInt("pw", penSize).putInt("hw", highSize).putInt("ew", eraserSize)
        .putBoolean("whole", page.eraseWhole).apply()

    private fun restore() {
        prefs.getString("pc", null)?.split(",")?.forEachIndexed { i, s -> penColors[i] = s.toInt() }
        prefs.getString("hc", null)?.split(",")?.forEachIndexed { i, s -> highColors[i] = s.toInt() }
        penSlot = prefs.getInt("ps", 0); highSlot = prefs.getInt("hs", 0)
        penSize = prefs.getInt("pw", 1); highSize = prefs.getInt("hw", 1); eraserSize = prefs.getInt("ew", 1)
        page.eraseWhole = prefs.getBoolean("whole", false)
    }
}
