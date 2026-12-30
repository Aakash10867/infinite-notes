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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aakash.infinitenotes.core.*

const val BLUE = 0xFF3E7BFA.toInt()
const val INK = 0xFF252525.toInt()

/** One open note: title bar, dark tool strip, and the page. */
class MainActivity : Activity() {
    lateinit var page: PageView
        private set
    private lateinit var store: Store
    private lateinit var frame: FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var title: TextView
    private var sheet: TitleSheet? = null
    private var folder: String? = null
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
    private lateinit var lock: ImageView
    private lateinit var shapes: ImageView
    private var pages: PagesPanel? = null
    private val tools = HashMap<Tool, ToolIcon>()
    private lateinit var colours: LinearLayout
    private lateinit var widths: LinearLayout
    private var savedTitle = ""
    private var fav = false
    private var full = false
    private lateinit var kit: Tools

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()

    private val eraserSizes = floatArrayOf(5f, 10f, 18f, 32f)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store.get(this)
        page = PageView(this, store)
        kit = Tools(this)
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
        sheet?.close()
        store.title(note) { t, f, d -> if (page.note == note) { named(t); fav = f; folder = d } }
        read(false)
        refresh()
    }

    /**
     * Samsung tablets report the S Pen with its button held as private actions 211-214 instead of
     * the standard down/up/move/cancel. Translate them, or the button would do nothing.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.action == 211) android.util.Log.d("INK", "screen down ${ev.x.toInt()},${ev.y.toInt()} over " + (0 until frame.childCount).joinToString { frame.getChildAt(it).javaClass.simpleName + if (frame.getChildAt(it).isShown) "" else "(hidden)" })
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

    private fun named(t: String) { savedTitle = t; title.text = t.ifEmpty { "Title" }; title.setTextColor(if (t.isEmpty()) 0xFF8E8E92.toInt() else INK) }

    /** The title bar opens into a sheet with the large title, star and folder. */
    private fun openTitle() {
        if (sheet != null) return
        val note = page.note
        store.counts { c ->
            if (sheet != null || page.note != note) return@counts
            sheet = TitleSheet(this, frame, savedTitle, fav, c.folders.find { it.id == folder }, store, note) { t, f, d ->
                sheet = null; if (t != savedTitle) store.rename(note, t)
                if (page.note == note) { named(t); fav = f; folder = d }
            }.also { it.open() }
        }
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

    override fun onPause() { super.onPause(); if (::page.isInitialized) { sheet?.close(); page.save() } }

    override fun onDestroy() { super.onDestroy(); if (::page.isInitialized) page.pdfs.close() }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = goBack()

    /** One step at a time: whatever opened last closes first, and only then the note itself. */
    fun goBack() {
        val top = Panel.top(frame)
        val dropper = (0 until frame.childCount).firstNotNullOfOrNull { frame.getChildAt(it) as? ColourPicker.Dropper }
        when {
            top != null -> top.close()
            dropper != null -> dropper!!.cancel()
            sheet != null -> sheet!!.close()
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
        title = label("Title", 19f, 0xFF8E8E92.toInt(), true).apply {
            gravity = Gravity.CENTER_VERTICAL; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; contentDescription = "Title"; setPadding(px(4), 0, px(8), 0)
            setOnClickListener { openTitle() }
        }
        head.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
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
            tools[t] = ToolIcon(this, t).also { v -> v.contentDescription = n; v.setOnClickListener { take(t, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        tray.addView(divider())
        colours = LinearLayout(this).also { tray.addView(it) }
        undo = tool(R.drawable.ic_undo2, "Undo") { page.undo() }
        redo = tool(R.drawable.ic_redo2, "Redo") { page.redo() }
        tools[Tool.LASER] = ToolIcon(this, Tool.LASER).also { v -> v.contentDescription = "Laser pointer"; v.setOnClickListener { take(Tool.LASER, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        lock = tool(R.drawable.ic_unlock_page, "Lock canvas") { page.locked = !page.locked; applyTools(); say(if (page.locked) "Canvas locked" else "Canvas unlocked") } as ImageView
        widths = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.also { tray.addView(it) }
        shapes = tool(R.drawable.ic_shapes, "Auto-fix shapes") { kit.fixShapes = !kit.fixShapes; applyTools(); say(if (kit.fixShapes) "Shapes are tidied as you draw" else "Shapes stay as you draw them") } as ImageView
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

    /** First tap takes the tool, second tap opens its panel. */
    private fun take(t: Tool, v: View) {
        if (page.tool != t) { page.tool = t; applyTools() } else when (t) {
            Tool.ERASER -> eraserPanel(v); Tool.LASER -> laserPanel(v); else -> penPanel(v)
        }
    }

    private fun say(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    /** The pen that the colours and thicknesses on the strip belong to. */
    private val inHand get() = if (page.tool == Tool.HIGHLIGHTER) kit.high else kit.pen

    private fun applyTools() {
        val pen = inHand
        page.kind = pen.kind; page.color = pen.ink; page.thickness = pen.dp * dp
        page.straight = pen.straight; page.fitText = pen.fit; page.fixShapes = kit.fixShapes
        page.eraserRadius = eraserSizes[kit.eraserSize] * dp
        page.eraseWhole = kit.eraseWhole; page.eraseHighlighterOnly = kit.eraseHighlighterOnly
        page.laser.style = kit.laserStyle; page.laser.rainbow = kit.laserRainbow; page.laser.color = kit.laserColor
        for ((t, v) in tools) v.show(t == page.tool, when (t) { Tool.PEN -> kit.pen.color; Tool.HIGHLIGHTER -> kit.high.color; Tool.LASER -> kit.laserColor; else -> Color.WHITE })
        fun lit(v: ImageView, on: Boolean) { v.background = if (on) Ui.ripple(Ui.oval(0xFF505052.toInt()), px(17).toFloat()).let { android.graphics.drawable.InsetDrawable(it, px(5)) } else Ui.ripple(null, px(21).toFloat()) }
        lock.setImageResource(if (page.locked) R.drawable.ic_lock_page else R.drawable.ic_unlock_page); lit(lock, page.locked); lit(shapes, kit.fixShapes)

        val writing = page.tool == Tool.PEN || page.tool == Tool.HIGHLIGHTER
        colours.removeAllViews()
        kit.slots.forEachIndexed { i, c -> colours.addView(ColorDot(this, c, 10.5f, writing && (c xor pen.color) and 0xFFFFFF == 0, Ui.STRIP).apply {
            contentDescription = "Colour ${i + 1}"
            setOnClickListener {
                if (writing && (kit.slots[i] xor pen.color) and 0xFFFFFF == 0) { pickColour(colours, kit.slots[i]) { kit.slots[i] = it; pen.color = it }; return@setOnClickListener }
                if (!writing) page.tool = Tool.PEN
                inHand.color = kit.slots[i]; applyTools()
            }
        }, LinearLayout.LayoutParams(px(36), px(43))) }

        widths.removeAllViews()
        val eraser = page.tool == Tool.ERASER
        val sizes = if (page.tool == Tool.HIGHLIGHTER) kit.highSizes else kit.penSizes
        for (i in if (eraser) 0..3 else 0..1) widths.addView(SizeIcon(this, if (eraser) 3f + i * 2.6f else (1f + sizes[i] * if (page.tool == Tool.HIGHLIGHTER) .075f else .11f).coerceAtMost(12f), if (eraser) i == kit.eraserSize else writing && sizes[i] == pen.size, eraser).apply {
            contentDescription = if (eraser) "Size ${i + 1}" else "Thickness ${i + 1}"
            setOnClickListener {
                if (eraser) { kit.eraserSize = i; applyTools(); return@setOnClickListener }
                if (writing && sizes[i] == pen.size) { sizePopup(i); return@setOnClickListener }
                if (!writing) page.tool = Tool.PEN
                inHand.size = (if (page.tool == Tool.HIGHLIGHTER) kit.highSizes else kit.penSizes)[i]; applyTools()
            }
        }, LinearLayout.LayoutParams(px(38), px(43)))
        kit.save()
    }

    private fun pickColour(anchor: View, now: Int, use: (Int) -> Unit) =
        ColourPicker(this, frame, anchor, now, kit.recent.toList()) { use(it); kit.used(it); applyTools() }.open()

    /** Tapping the chosen thickness again changes what that button stands for. */
    private fun sizePopup(i: Int) {
        val sizes = if (page.tool == Tool.HIGHLIGHTER) kit.highSizes else kit.penSizes
        val box = FrameLayout(this).apply { setPadding(px(10), px(20), px(10), px(20)); addView(Slider(context, sizes[i]) { sizes[i] = it; inHand.size = it; applyTools() }.apply { contentDescription = "Thickness" }, FrameLayout.LayoutParams(-1, px(48))) }
        // The strip's buttons are redrawn while the slider moves, so the popup hangs from the row.
        Panel.at(frame, widths, box, 320)
    }

    private fun closeButton(panel: () -> Panel) = iconButton(R.drawable.ic_close, "Close", Ui.TEXT, 26, 7) { panel().close() }.apply { background = Ui.ripple(Ui.oval(0xFF454548.toInt()), 13 * dp) }

    private fun switchRow(text: String, on: Boolean, set: (Boolean) -> Unit): View {
        val toggle = Toggle(this, on) { set(it); applyTools() }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; contentDescription = text; setPadding(px(24), 0, px(24), 0)
            addView(label(text, 15.5f), LinearLayout.LayoutParams(0, -2, 1f)); addView(toggle); setOnClickListener { toggle.flip() }
        }
    }

    /** Pens or highlighters, with everything that can be set for the one in use. */
    private fun penPanel(anchor: View) {
        val high = page.tool == Tool.HIGHLIGHTER
        val set = if (high) kit.highs else kit.pens
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, px(12)) }
        val below = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var rack: PenRack
        val star = iconButton(R.drawable.ic_star, "Save this pen", Ui.TEXT, 40, 9) {}
        fun starred() { val on = kit.favourites.any { it.text() == inHand.text() }; star.setImageResource(if (on) R.drawable.ic_star_on else R.drawable.ic_star); star.imageTintList = android.content.res.ColorStateList.valueOf(if (on) 0xFFFFC83D.toInt() else Ui.TEXT) }
        fun changed() { applyTools(); rack.invalidate(); starred() }
        star.setOnClickListener { v -> val now = inHand.text(); val had = kit.favourites.find { it.text() == now }
            if (had != null) kit.favourites.remove(had) else kit.favourites.add(0, Pen.of(now)); kit.save(); starred() }

        fun fill() {
            below.removeAllViews()
            val pen = inHand
            below.addView(Slider(this, pen.size) { pen.size = it; changed() }.apply { contentDescription = "Thickness" }, LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(17) })
            if (high) below.addView(Slider(this, pen.opacity, pen.color) { pen.opacity = it; changed() }.apply { contentDescription = "Opacity" }, LinearLayout.LayoutParams(-1, px(46)))
            else below.addView(Pills(this, intArrayOf(SOLID, TAPERED, DASHED, DOTTED), pen.line) { pen.line = it; changed() }.apply { contentDescription = "Line type" },
                LinearLayout.LayoutParams(-1, px(32)).apply { topMargin = px(7); marginStart = px(24); marginEnd = px(24) })
            below.addView(switchRow("Straighten lines", pen.straight) { pen.straight = it; starred() }, LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(if (high) 0 else 11) })
            if (high) below.addView(switchRow("Adjust thickness to text", pen.fit) { pen.fit = it; starred() }, LinearLayout.LayoutParams(-1, px(50)))
            below.addView(ColourPager(this, pen.color, kit.recent.toList(), { pen.color = it; kit.used(it); changed(); if (high) fill() }) {
                panel.close(); pickColour(anchor, pen.color) { pen.color = it }
            }, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(if (high) 6 else 8) })
        }

        val top = FrameLayout(this)
        val left = LinearLayout(this).apply {
            addView(iconButton(R.drawable.ic_pen_star, "Saved pens", Ui.TEXT, 40, 8) { v -> panel.close(); savedPens(anchor) }); addView(star)
        }
        top.addView(left, FrameLayout.LayoutParams(-2, px(40), Gravity.CENTER_VERTICAL).apply { marginStart = px(17) })
        top.addView(closeButton { panel }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = px(24) })
        box.addView(top, LinearLayout.LayoutParams(-1, px(58)))
        rack = PenRack(this, set, if (high) kit.highAt else kit.penAt) { if (high) kit.highAt = it else kit.penAt = it; applyTools(); starred(); fill() }
        box.addView(rack, LinearLayout.LayoutParams(-1, px(97)))
        fill(); starred(); box.addView(below)
        panel = Panel.at(frame, anchor, box, 300)
    }

    /** Pens you starred. Tap to write with one, hold to remove it. */
    private fun savedPens(anchor: View) {
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(16), 0, px(16)) }
        box.addView(FrameLayout(this).apply { addView(label("Favourite pens", 17f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL)); addView(closeButton { panel }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END)) },
            LinearLayout.LayoutParams(-1, px(38)).apply { marginStart = px(24); marginEnd = px(24); bottomMargin = px(6) })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            rows.removeAllViews()
            if (kit.favourites.isEmpty()) rows.addView(label("Tap the star to keep a pen here", 14f, Ui.SOFT).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, px(70)))
            for (group in kit.favourites.chunked(5)) rows.addView(PenRack(this, List(5) { group.getOrNull(it) }.filterNotNull().let { g -> if (g.size == 5) g else g + List(5 - g.size) { Pen(-1, 0, 1) } }, -1) { i -> group.getOrNull(i)?.let { f ->
                val high = f.tip.high; val set = if (high) kit.highs else kit.pens; val at = set.indexOfFirst { it.tip == f.tip }
                set[at].take(f); if (high) kit.highAt = at else kit.penAt = at; page.tool = if (high) Tool.HIGHLIGHTER else Tool.PEN; applyTools(); panel.close() } }
                .apply { onHold = { i -> group.getOrNull(i)?.let { kit.favourites.remove(it); kit.save(); fill() } } }, LinearLayout.LayoutParams(-1, px(90)))
        }
        fill(); box.addView(rows)
        panel = Panel.at(frame, anchor, android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }, 300)
    }

    private fun laserPanel(anchor: View) {
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(17), 0, px(12)) }
        box.addView(FrameLayout(this).apply { addView(label("Laser pointer", 17f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL)); addView(closeButton { panel }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END)) },
            LinearLayout.LayoutParams(-1, px(26)).apply { marginStart = px(24); marginEnd = px(24) })
        box.addView(Pills(this, intArrayOf(LASER_LINE, LASER_OUTLINE, LASER_DOT), kit.laserStyle, laser = true) { kit.laserStyle = it; applyTools() }.apply { contentDescription = "Laser style" },
            LinearLayout.LayoutParams(-1, px(32)).apply { marginStart = px(24); marginEnd = px(24); topMargin = px(29); bottomMargin = px(16) })
        val radios = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var pager: ColourPager
        fun fill() {
            radios.removeAllViews()
            for ((rainbow, n) in listOf(true to "Rainbow", false to "Single colour")) radios.addView(radio(n, kit.laserRainbow == rainbow) { kit.laserRainbow = rainbow; applyTools(); fill() }, LinearLayout.LayoutParams(-1, px(48)).apply { marginStart = px(24); marginEnd = px(24) })
        }
        fill(); box.addView(radios)
        pager = ColourPager(this, kit.laserColor, kit.recent.toList(), { kit.laserColor = it; kit.laserRainbow = false; applyTools(); fill() }) { panel.close(); pickColour(anchor, kit.laserColor) { kit.laserColor = it; kit.laserRainbow = false } }
        box.addView(pager, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(9) })
        panel = Panel.at(frame, anchor, box, 300)
    }

    private fun radio(name: String, on: Boolean, f: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; contentDescription = name; background = Ui.ripple(null, 14 * dp)
        addView(Radio(this@MainActivity, on), LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(5); marginEnd = px(20) })
        addView(label(name, 15.5f)); setOnClickListener { f() }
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
            for ((whole, n) in listOf(true to "Stroke eraser", false to "Area eraser")) radios.addView(radio(n, kit.eraseWhole == whole) { kit.eraseWhole = whole; applyTools(); fill() }, LinearLayout.LayoutParams(-1, px(48)))
        }
        fill(); box.addView(radios)
        val toggle = Toggle(this, kit.eraseHighlighterOnly) { kit.eraseHighlighterOnly = it; applyTools() }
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
                Tool.LASER -> { shape(color, -4.2f, -3.5f, 4.2f, -3.5f, 4.2f, 9.5f, -4.2f, 9.5f); shape(0, -4.2f, -3.5f, 4.2f, -3.5f, 2.6f, -7f, -2.6f, -7f)
                    p.color = Color.WHITE; p.strokeWidth = 1.4f; c.drawLine(0f, -9.6f, 0f, -11.6f, p); c.drawLine(-2.6f, -9.2f, -3.8f, -10.8f, p); c.drawLine(2.6f, -9.2f, 3.8f, -10.8f, p) }
                Tool.ERASER -> { p.style = Paint.Style.FILL; p.color = 0xFFEDEDED.toInt(); c.drawRoundRect(-4.6f, -9f, 4.6f, 9f, 2.6f, 2.6f, p)
                    p.color = Ui.STRIP; c.drawRect(-3.4f, 3.6f, 3.4f, 7.6f, p); p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.WHITE; c.drawRoundRect(-4.6f, -9f, 4.6f, 9f, 2.6f, 2.6f, p) }
            }
            c.restore()
        }
    }

    private class SizeIcon(c: Context, private val w: Float, private val on: Boolean, private val round: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        init { isClickable = true; springy() }
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f
            if (on) { p.color = 0xFF505052.toInt(); c.drawCircle(x, y, 16.5f * dp, p) }
            p.color = 0xFFEDEDED.toInt()
            if (round) c.drawCircle(x, y, w * dp, p)
            else { p.strokeWidth = w * dp; c.drawLine(x - 9 * dp, y, x + 9 * dp, y, p) }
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
