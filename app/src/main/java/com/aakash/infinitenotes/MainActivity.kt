package com.aakash.infinitenotes

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import com.aakash.infinitenotes.core.PAGE_W
import com.aakash.infinitenotes.core.Page

const val BLUE = 0xFF3E7BFA.toInt()
const val INK = 0xFF252525.toInt()

/** One open note: title bar, dark tool strip, and the page. */
class MainActivity : Activity() {
    lateinit var page: PageView
        private set
    private lateinit var store: Store
    private lateinit var frame: FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var title: EditText
    private lateinit var strip: FrameLayout
    private lateinit var tray: LinearLayout
    private lateinit var area: FrameLayout
    private lateinit var undo: View
    private lateinit var redo: View
    private lateinit var back: View
    private lateinit var fit: View
    private lateinit var pagesButton: View
    private lateinit var readButton: ImageView
    private lateinit var exitFull: View
    private lateinit var tail: View
    private var pages: PagesPanel? = null
    private val tools = HashMap<Tool, ToolIcon>()
    private lateinit var colours: LinearLayout
    private lateinit var widths: LinearLayout
    private var savedTitle = ""
    private var fav = false
    private var full = false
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
        store = Store.get(this)
        page = PageView(this, store)
        restore()
        frame = FrameLayout(this).apply { setBackgroundColor(Color.WHITE); keepClearOfBars() }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildHead(); buildStrip()
        root.addView(head, LinearLayout.LayoutParams(-1, px(56)))
        root.addView(strip, LinearLayout.LayoutParams(-1, px(43)))
        area = FrameLayout(this).apply { addView(page, FrameLayout.LayoutParams(-1, -1)) }
        root.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        frame.addView(root)
        setContentView(frame)
        onBack(::goBack)
        page.onChange = ::refresh
        page.onPicture = { pages?.redraw() }
        show(state?.getString("note") ?: intent.getStringExtra("note") ?: "")
    }

    private fun show(note: String) {
        page.open(note)
        store.title(note) { t, f -> if (page.note == note) { savedTitle = t; title.setText(t); fav = f } }
        read(false)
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
            else -> { doneTyping(ev); return super.dispatchTouchEvent(ev) }
        }
        val copy = MotionEvent.obtain(ev)
        copy.action = plain
        doneTyping(copy)
        return super.dispatchTouchEvent(copy).also { copy.recycle() }
    }

    /** Touching anywhere else finishes the title. */
    private fun doneTyping(e: MotionEvent) {
        if (e.actionMasked != MotionEvent.ACTION_DOWN || !title.hasFocus()) return
        val at = IntArray(2); title.getLocationInWindow(at)
        if (e.y > at[1] + title.height || e.x < at[0] || e.x > at[0] + title.width) saveTitle()
    }

    private fun saveTitle() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(title.windowToken, 0)
        title.clearFocus()
        val t = title.text.toString().trim()
        if (t != savedTitle && page.note.isNotEmpty()) { savedTitle = t; store.rename(page.note, t) }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        Panel.top(frame)?.close()
        pages?.let { area.removeView(it); pages = null; pagesButton.isSelected = false }
        if (full) fullScreen(false)
        i.getStringExtra("note")?.let(::show)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("note", page.note) }

    /** Back to the library. This screen stays ready behind it, so the next note opens at once. */
    private fun leave() {
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.home_in, R.anim.note_out)
    }

    override fun onPause() { super.onPause(); if (::page.isInitialized) { saveTitle(); page.save() } }

    override fun onDestroy() { super.onDestroy(); if (::page.isInitialized) page.pdfs.close() }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = goBack()

    /** One step at a time: whatever opened last closes first, and only then the note itself. */
    fun goBack() {
        val top = Panel.top(frame)
        when {
            top != null -> top.close()
            title.hasFocus() -> saveTitle()
            pages != null -> pages!!.close()
            page.reading -> read(false)
            full -> fullScreen(false)
            else -> leave()
        }
    }

    // ---------------------------------------------------------------- title bar

    private fun buildHead() {
        head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), 0, px(10), 0) }
        head.addView(iconButton(R.drawable.ic_back, "All notes", INK) { leave() })
        title = EditText(this).apply {
            hint = "Title"; setHintTextColor(0xFF8E8E92.toInt()); setTextColor(INK); textSize = 19f; typeface = Ui.medium
            background = null; isSingleLine = true; contentDescription = "Title"; setPadding(px(4), 0, px(8), 0)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ -> saveTitle(); true }
        }
        head.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
        // Takes focus back from the title, so the keyboard never opens by itself.
        head.isFocusableInTouchMode = true
        readButton = iconButton(R.drawable.ic_read, "Reading mode", INK) { read(!page.reading) }.also { head.addView(it) }
        pagesButton = iconButton(R.drawable.ic_page_panel, "Pages", INK) { togglePages() }.also { head.addView(it) }
        head.addView(iconButton(R.drawable.ic_full, "Full screen", INK) { fullScreen(true) })
        head.addView(iconButton(R.drawable.ic_more, "More options", INK, 40) { more(it) })
    }

    private fun more(anchor: View) = Panel.menu(frame, anchor, listOf(
        Choice("Note style") { showPapers(anchor) },
        Choice(if (fav) "Remove from favourites" else "Add to favourites") { fav = !fav; store.favourite(page.note, fav) },
        Choice("Move to recycle bin") { store.trash(page.note, true); leave() }))

    /** Hides the tools; the pen then scrolls like a finger. */
    private fun read(on: Boolean) {
        page.reading = on
        readButton.background = if (on) Ui.ripple(Ui.oval(0xFFD6D6DA.toInt()), 22 * dp, false) else Ui.ripple(null, 22 * dp, false)
        slide(strip, !on, 43)
    }

    private fun slide(v: View, on: Boolean, height: Int) {
        val to = if (on) px(height) else 0
        if (v.layoutParams.height == to) return
        // The page itself changes size once, at the end or the start, so writing is never disturbed.
        if (on) { v.layoutParams.height = to; v.requestLayout(); v.translationY = -to.toFloat(); v.alpha = 0f; v.animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(Ui.EASE).withEndAction(null).start() }
        else v.animate().translationY(-v.height.toFloat()).alpha(0f).setDuration(200).setInterpolator(Ui.EASE).withEndAction { v.layoutParams.height = 0; v.requestLayout() }.start()
    }

    private fun fullScreen(on: Boolean) {
        full = on
        slide(head, !on, 56)
        exitFull.visibility = if (on) View.VISIBLE else View.GONE
        if (on && page.reading) read(false)
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) it.hide(WindowInsets.Type.systemBars()) else it.show(WindowInsets.Type.systemBars())
        }
    }

    private fun togglePages() {
        val p = pages
        if (p != null) { p.close(); return }
        if (page.stack == null) return
        pages = PagesPanel(frame, page).also {
            it.closed = { pages = null; mark(false) }
            it.open(area)
        }
        mark(true)
    }

    private fun mark(on: Boolean) { pagesButton.background = if (on) Ui.ripple(Ui.oval(0xFFD6D6DA.toInt()), 22 * dp, false) else Ui.ripple(null, 22 * dp, false) }

    /** Paper choices as pictures. A tap changes this page; holding changes every page. */
    private fun showPapers(anchor: View) {
        val sheets = page.stack
        val now = sheets?.pages?.get(page.current)
        var tint = now?.tint ?: page.tint
        val paper = now?.paper ?: page.paper
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(20), px(18), px(16)) }
        lateinit var panel: Panel
        box.addView(label("Note style", 19f, bold = true).apply { setPadding(px(6), 0, 0, px(10)) })
        val grid = GridLayout(this).apply { columnCount = 4 }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun fill() {
            grid.removeAllViews(); row.removeAllViews()
            for (n in if (sheets == null) listOf(Papers.DOTS, Papers.GRID, Papers.BLANK) else (0 until Papers.COUNT).toList())
                grid.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; contentDescription = Papers.names[n]; springy(.94f)
                    addView(PaperSwatch(this@MainActivity, n, tint, n == paper), LinearLayout.LayoutParams(px(72), px(96)))
                    addView(label(Papers.names[n], 11.5f).apply { gravity = Gravity.CENTER; maxLines = 1 }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) })
                    setOnClickListener { page.setPaper(n, tint, false); panel.close() }
                    setOnLongClickListener { page.setPaper(n, tint, true); panel.close(); true }
                }, GridLayout.LayoutParams().apply { width = px(76); height = -2 })
            for (c in Papers.tints) row.addView(ColorDot(this, c, 13f, c == tint).apply { setOnClickListener { tint = c; fill() } }, LinearLayout.LayoutParams(px(46), px(46)))
        }
        fill()
        box.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL }); box.addView(row, LinearLayout.LayoutParams(-1, -2))
        panel = Panel.at(frame, anchor, android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }, 352, over = true, color = Ui.MENU)
    }

    // ---------------------------------------------------------------- tool strip

    private fun buildStrip() {
        strip = FrameLayout(this).apply { setBackgroundColor(Ui.STRIP) }
        tray = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), 0, px(12), 0) }
        for ((t, n) in listOf(Tool.PEN to "Pen", Tool.HIGHLIGHTER to "Highlighter", Tool.ERASER to "Eraser"))
            tools[t] = ToolIcon(this, t).also { v ->
                v.contentDescription = n
                v.setOnClickListener { if (page.tool == t && t == Tool.ERASER) eraserPanel(v) else if (page.tool == t) palette(v) else { page.tool = t; applyTools() } }
                tray.addView(v, LinearLayout.LayoutParams(px(43), px(43)))
            }
        tray.addView(divider())
        colours = LinearLayout(this).also { tray.addView(it) }
        undo = tool(R.drawable.ic_undo2, "Undo") { page.undo() }
        redo = tool(R.drawable.ic_redo2, "Redo") { page.redo() }
        widths = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.also { tray.addView(it) }
        tail = divider().also { tray.addView(it) }
        back = tool(R.drawable.ic_return, "Go back to where I was") { page.flyReturn() }
        fit = tool(R.drawable.ic_fit, "See the whole page") { page.flyHome() }
        exitFull = tool(R.drawable.ic_full_exit, "Leave full screen") { fullScreen(false) }.apply { visibility = View.GONE }
        strip.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(px(28)); addView(tray, FrameLayout.LayoutParams(-2, -1))
        }, FrameLayout.LayoutParams(-1, -1))
        applyTools()
    }

    private fun tool(res: Int, name: String, click: (View) -> Unit) =
        iconButton(res, name, Ui.TEXT, 43, 11, click).also { tray.addView(it) }

    private fun applyTools() {
        page.penColor = penColors[penSlot]
        page.penWidth = penSizes[penSize] * dp
        page.highlighterColor = (highColors[highSlot] and 0xFFFFFF) or (0x8C shl 24)
        page.highlighterWidth = highSizes[highSize] * dp
        page.eraserRadius = eraserSizes[eraserSize] * dp
        for ((t, v) in tools) v.show(t == page.tool, when (t) { Tool.PEN -> penColors[penSlot]; Tool.HIGHLIGHTER -> highColors[highSlot]; else -> Color.WHITE })
        val high = page.tool == Tool.HIGHLIGHTER
        val set = if (high) highColors else penColors; val slot = if (high) highSlot else penSlot
        colours.removeAllViews()
        set.forEachIndexed { i, c -> colours.addView(ColorDot(this, c, 10.5f, i == slot && page.tool != Tool.ERASER, Ui.STRIP).apply {
            contentDescription = "Colour ${i + 1}"
            setOnClickListener {
                if (page.tool == Tool.ERASER) page.tool = Tool.PEN
                else if (i == slot) { palette(this); return@setOnClickListener }
                if (high) highSlot = i else penSlot = i
                applyTools()
            }
        }, LinearLayout.LayoutParams(px(36), px(43))) }
        widths.removeAllViews()
        val sizes = when (page.tool) { Tool.PEN -> penSize; Tool.HIGHLIGHTER -> highSize; Tool.ERASER -> eraserSize }
        for (i in 0..3) widths.addView(SizeIcon(this, i, i == sizes, page.tool == Tool.ERASER).apply {
            contentDescription = "Size ${i + 1}"
            setOnClickListener { when (page.tool) { Tool.PEN -> penSize = i; Tool.HIGHLIGHTER -> highSize = i; Tool.ERASER -> eraserSize = i }; applyTools() }
        }, LinearLayout.LayoutParams(px(38), px(43)))
        keep()
    }

    /** The colour you pick replaces the one in the selected slot, so favourites stay on the strip. */
    private fun palette(anchor: View) {
        val high = page.tool == Tool.HIGHLIGHTER
        val set = if (high) highColors else penColors; val slot = if (high) highSlot else penSlot
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(18), px(18), px(18)) }
        box.addView(Swatches(this, set[slot]) { set[slot] = it; applyTools(); panel.close() }.apply { contentDescription = "Swatches" }, LinearLayout.LayoutParams(px(312), px(312)))
        panel = Panel.at(frame, anchor, box, 348)
    }

    private fun eraserPanel(anchor: View) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(14), px(24), px(8)) }
        lateinit var panel: Panel
        box.addView(FrameLayout(this).apply {
            addView(label("Handwriting eraser", 17f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
            addView(iconButton(R.drawable.ic_close, "Close", Ui.TEXT, 26, 7) { panel.close() }.apply { background = Ui.ripple(Ui.oval(0xFF454548.toInt()), 13 * dp) }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END))
        }, LinearLayout.LayoutParams(-1, px(42)))
        val radios = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            radios.removeAllViews()
            for ((whole, n) in listOf(true to "Stroke eraser", false to "Area eraser")) radios.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; contentDescription = n; background = Ui.ripple(null, 14 * dp)
                addView(Radio(this@MainActivity, page.eraseWhole == whole), LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(5); marginEnd = px(20) })
                addView(label(n, 15f)); setOnClickListener { page.eraseWhole = whole; keep(); fill() }
            }, LinearLayout.LayoutParams(-1, px(48)))
        }
        fill(); box.addView(radios)
        val toggle = Toggle(this, page.eraseHighlighterOnly) { page.eraseHighlighterOnly = it; keep() }
        box.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; addView(label("Erase highlighter only", 15f), LinearLayout.LayoutParams(0, -2, 1f)); addView(toggle); setOnClickListener { toggle.flip() }
        }, LinearLayout.LayoutParams(-1, px(50)))
        box.addView(View(this).apply { setBackgroundColor(0xFF4A4A4D.toInt()) }, LinearLayout.LayoutParams(-1, px(1)))
        box.addView(label("Erase all handwriting", 17f, bold = true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 20 * dp); setOnClickListener { page.eraseAll(); panel.close() } }, LinearLayout.LayoutParams(-1, px(58)))
        panel = Panel.at(frame, anchor, box, 300)
    }

    private fun refresh() {
        if (!::fit.isInitialized) return
        val sheets = page.stack != null
        pagesButton.visibility = if (sheets) View.VISIBLE else View.GONE
        back.visibility = if (sheets) View.GONE else View.VISIBLE
        fit.visibility = back.visibility; tail.visibility = back.visibility
        pages?.refresh()
        for ((v, on) in listOf(undo to page.canUndo, redo to page.canRedo, back to page.canReturn)) if (v.isEnabled != on || v.alpha == 1f != on) {
            v.isEnabled = on; v.alpha = if (on) 1f else 0.35f
        }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(0xFF6A6A6C.toInt())
        layoutParams = LinearLayout.LayoutParams(px(1), px(19)).apply { marginStart = px(8); marginEnd = px(8) }
    }

    /** Pen, highlighter or eraser, filled with the colour it will write in. */
    private class ToolIcon(c: Context, private val t: Tool) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        private val path = Path(); private var on = false; private var color = 0
        init { springy() }
        fun show(on: Boolean, color: Int) { this.on = on; this.color = color; isSelected = on; invalidate() }
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            if (on) { p.style = Paint.Style.FILL; p.color = 0xFF505052.toInt(); c.drawCircle(m, height / 2f, 16.5f * dp, p) }
            c.save(); c.translate(m, height / 2f); c.rotate(45f); c.scale(dp, dp)
            fun shape(fill: Int, vararg q: Float) {
                path.reset(); path.moveTo(q[0], q[1]); for (i in 2 until q.size step 2) path.lineTo(q[i], q[i + 1]); path.close()
                if (fill != 0) { p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p) }
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.WHITE; c.drawPath(path, p)
            }
            when (t) {
                Tool.PEN -> { shape(color, -3.2f, -10f, 3.2f, -10f, 3.2f, 2.5f, -3.2f, 2.5f); shape(0, -3.2f, 2.5f, 3.2f, 2.5f, .6f, 10f, -.6f, 10f) }
                Tool.HIGHLIGHTER -> { shape(color, -4f, -10f, 4f, -10f, 4f, 2f, -4f, 2f); shape(0, -4f, 2f, 4f, 2f, 2.4f, 6f, -2.4f, 6f); shape(0, -2.4f, 6f, 2.4f, 6f, 2.4f, 8.5f, -2.4f, 10.5f) }
                Tool.ERASER -> { p.style = Paint.Style.FILL; p.color = 0xFFEDEDED.toInt(); c.drawRoundRect(-4.6f, -9f, 4.6f, 9f, 2.6f, 2.6f, p)
                    p.color = Ui.STRIP; c.drawRect(-3.4f, 3.6f, 3.4f, 7.6f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.WHITE; c.drawRoundRect(-4.6f, -9f, 4.6f, 9f, 2.6f, 2.6f, p) }
            }
            c.restore()
        }
    }

    private class SizeIcon(c: Context, private val n: Int, private val on: Boolean, private val round: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        init { isClickable = true; springy() }
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f
            if (on) { p.color = 0xFF505052.toInt(); c.drawCircle(x, y, 16.5f * dp, p) }
            p.color = 0xFFEDEDED.toInt()
            if (round) c.drawCircle(x, y, (3f + n * 2.6f) * dp, p)
            else { p.strokeWidth = (1.4f + n * 1.7f) * dp; c.drawLine(x - 9 * dp, y, x + 9 * dp, y, p) }
        }
    }

    private class Radio(c: Context, private val on: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            p.style = Paint.Style.STROKE; p.strokeWidth = (if (on) 2.2f else 1.5f) * dp; p.color = if (on) BLUE else 0xFF77777B.toInt(); c.drawCircle(m, m, m - 1.5f * dp, p)
            if (on) { p.style = Paint.Style.FILL; c.drawCircle(m, m, 5 * dp, p) }
        }
    }

    /** 13 by 13 colours, light at the top and dark at the bottom. Slide over it and let go to choose. */
    private class Swatches(c: Context, now: Int, private val pick: (Int) -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val hues = floatArrayOf(0f, 25f, 42f, 56f, 95f, 145f, 172f, 210f, 226f, 268f, 302f, 338f)
        private var at = -1
        private fun color(col: Int, row: Int): Int {
            if (col == 0) return (255 - row * 255 / 12).let { Color.rgb(it, it, it) }
            val h = hues[col - 1]
            return if (row <= 6) Color.HSVToColor(floatArrayOf(h, .1f + .85f * row / 6f, 1f)) else Color.HSVToColor(floatArrayOf(h, 1f, 1f - .125f * (row - 6)))
        }
        init { at = (0 until 169).minByOrNull { val k = color(it % 13, it / 13)
            val r = Color.red(k) - Color.red(now); val g = Color.green(k) - Color.green(now); val b = Color.blue(k) - Color.blue(now); r * r + g * g + b * b } ?: -1 }
        override fun onDraw(c: Canvas) {
            val s = width / 13f
            p.style = Paint.Style.FILL
            c.save(); val path = Path().apply { addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 6 * dp, 6 * dp, Path.Direction.CW) }; c.clipPath(path)
            for (n in 0 until 169) { p.color = color(n % 13, n / 13); c.drawRect(n % 13 * s, n / 13 * s, n % 13 * s + s + 1, n / 13 * s + s + 1, p) }
            c.restore()
            if (at >= 0) {
                val x = at % 13 * s; val y = at / 13 * s; val o = 2 * dp
                p.color = color(at % 13, at / 13); c.drawRoundRect(x - o, y - o, x + s + o, y + s + o, 5 * dp, 5 * dp, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = Color.WHITE; c.drawRoundRect(x - o, y - o, x + s + o, y + s + o, 5 * dp, 5 * dp, p)
            }
        }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            parent.requestDisallowInterceptTouchEvent(true)
            val s = width / 13f
            at = (e.x / s).toInt().coerceIn(0, 12) + 13 * (e.y / s).toInt().coerceIn(0, 12); invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP) { performClick(); pick(color(at % 13, at / 13)) }
            return true
        }
    }

    private class PaperSwatch(c: Context, val paper: Int, val tint: Int, val on: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val m = 5 * dp; val s = ((width - 2 * m) / PAGE_W).toFloat()
            canvas.save()
            canvas.clipRect(m, m, width - m, height - m)
            // Drawn larger than life, so the pattern is easy to tell apart.
            Papers.draw(canvas, Page("", (height - 2 * m) / s.toDouble() / 2, paper, tint), m, m, s * 2, p)
            canvas.restore()
            p.style = Paint.Style.STROKE; p.color = if (on) BLUE else 0xFF5A5A5E.toInt(); p.strokeWidth = (if (on) 2.5f else 1f) * dp
            canvas.drawRoundRect(m, m, width - m, height - m, 4 * dp, 4 * dp, p)
            p.style = Paint.Style.FILL
        }
    }

    // ---------------------------------------------------------------- remembering the tools

    private fun keep() = prefs.edit().putString("pc", penColors.joinToString(",")).putString("hc", highColors.joinToString(","))
        .putInt("ps", penSlot).putInt("hs", highSlot).putInt("pw", penSize).putInt("hw", highSize).putInt("ew", eraserSize)
        .putBoolean("whole", page.eraseWhole).putBoolean("honly", page.eraseHighlighterOnly).apply()

    private fun restore() {
        prefs.getString("pc", null)?.split(",")?.forEachIndexed { i, s -> penColors[i] = s.toInt() }
        prefs.getString("hc", null)?.split(",")?.forEachIndexed { i, s -> highColors[i] = s.toInt() }
        penSlot = prefs.getInt("ps", 0); highSlot = prefs.getInt("hs", 0)
        penSize = prefs.getInt("pw", 1); highSize = prefs.getInt("hw", 1); eraserSize = prefs.getInt("ew", 1)
        page.eraseWhole = prefs.getBoolean("whole", false); page.eraseHighlighterOnly = prefs.getBoolean("honly", false)
    }
}

/** Pads a view so nothing sits under the status bar, camera or navigation bar. */
fun View.keepClearOfBars() = setOnApplyWindowInsetsListener { v, i ->
    if (Build.VERSION.SDK_INT >= 30) {
        val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(b.left, b.top, b.right, b.bottom)
    } else @Suppress("DEPRECATION") v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
    i
}

/** Android 13 and later deliver Back this way; from Android 16 the old onBackPressed is never called. */
fun Activity.onBack(step: () -> Unit) {
    if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { step() }
}
