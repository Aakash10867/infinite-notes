package com.aakash.infinitenotes

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
class MainActivity : Activity(), PenDesk {
    lateinit var page: PageView
        private set
    private lateinit var store: Store
    private lateinit var frame: FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var title: TextView
    private var sheet: TitleSheet? = null
    private var folder: String? = null
    val folderNow get() = folder ?: ""
    /** My notes and AI notes of one subject, and which of them is open. */
    lateinit var sides: Sides
        private set
    private lateinit var strip: FrameLayout
    private lateinit var tray: LinearLayout
    private lateinit var area: FrameLayout
    private lateinit var undo: View
    private lateinit var redo: View
    private lateinit var back: View
    private lateinit var fit: View
    private lateinit var pagesButton: View
    lateinit var soundButton: View
        private set
    private lateinit var readButton: ImageView
    private lateinit var exitFull: View
    private lateinit var tail: View
    private lateinit var pill: ZoomPill
    private var lastZoom = 1.0
    private var bar: PenBar? = null
    private var wheel: Wheel? = null
    private lateinit var choices: SelectBar
    private lateinit var padHead: LinearLayout
    private lateinit var padButton: ImageView
    private lateinit var clean: ImageView
    private lateinit var helping: ImageView
    private lateinit var toText: ImageView
    private lateinit var summer: ImageView
    private var solver: MathsPanel? = null
    private var shot: java.io.File? = null
    private lateinit var lock: ImageView
    private lateinit var shapes: ImageView
    private var pages: PagesPanel? = null
    private val tools = HashMap<Tool, ToolIcon>()
    private lateinit var colours: LinearLayout
    private lateinit var widths: LinearLayout
    private var savedTitle = ""
    private var fav = false
    private var sealed = false
    private var full = false
    /** A PDF from another app that is only being read, and whether it is being written on. */
    var reader = false
        private set
    var editing = false; private set
    private var keptAt = 0
    private var left = false
    private lateinit var under: TextView
    private lateinit var plusButton: View
    private lateinit var editButton: View
    private lateinit var findButton: View
    private lateinit var saveButton: View
    private lateinit var addTo: View
    private lateinit var kit: Tools
    lateinit var sounds: SoundDesk
        private set

    private val dp get() = resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    /** A phone held upright: some buttons of the title bar move into the menu. */
    private val narrow get() = resources.configuration.screenWidthDp < 600
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (::addTo.isInitialized && sides.desk == null) dress() }

    private val eraserSizes = floatArrayOf(5f, 10f, 18f, 32f)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store.get(this)
        page = PageView(this, store)
        kit = Tools(this)
        frame = FrameLayout(this).apply { setBackgroundColor(Color.WHITE); keepClearOfBars() }
        frame.viewTreeObserver.addOnGlobalLayoutListener { measureKeys() }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildHead(); buildStrip()
        root.addView(head, LinearLayout.LayoutParams(-1, px(56)))
        root.addView(slot, LinearLayout.LayoutParams(-1, -2)); root.addView(strip, LinearLayout.LayoutParams(-1, px(43)))
        area = FrameLayout(this).apply { addView(page, FrameLayout.LayoutParams(-1, -1)) }
        pill = ZoomPill(this) { page.fit() }
        choices = SelectBar(this)
        padHead = buildPadHead()
        area.addView(padHead, FrameLayout.LayoutParams(-1, px(44)))
        area.addView(choices, FrameLayout.LayoutParams(-2, px(42)))
        area.addView(pill, FrameLayout.LayoutParams(px(95), px(44), Gravity.TOP or Gravity.END).apply { setMargins(0, px(10), px(12), 0) })
        addTo = label("Add to note", 15.5f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = "Add to note"; setPadding(px(24), 0, px(24), 0); background = Ui.ripple(Ui.round(0xFF3A3A3C.toInt(), 27 * dp), 27 * dp); elevation = 6 * dp; visibility = View.GONE; springy(.95f); setOnClickListener { addToNote(it) } }
        area.addView(addTo, FrameLayout.LayoutParams(-2, px(54), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(14) })
        val neat = NeatBar(this, page.neat) { t -> if (t.isNotEmpty()) say(t) else snack("Done", "Undo") { page.undo() } }
        sides.area = area
        area.addView(neat, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(22) }); page.neat.onSweep = { neat.refresh(); if (::strip.isInitialized && ::toText.isInitialized) applyTools() }
        val findBar = FindBar(this, page.maths); area.addView(findBar, FrameLayout.LayoutParams(-2, px(48), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(24) })
        page.maths.store = store; page.maths.onAll = { page.maths.sums.firstOrNull { !it.solved }?.let { page.maths.choose(it); solver?.solveAll() } }
        page.maths.onState = { findBar.refresh(); solver?.refresh(); if (::strip.isInitialized && ::summer.isInitialized) applyTools() }; page.maths.onChosen = ::mathsOf
        dock = SideDock(this, area) { if (::strip.isInitialized && ::summer.isInitialized) applyTools() }
        sounds = SoundDesk(this, frame, area, page, store).also { root.addView(it.bar, LinearLayout.LayoutParams(-1, 0)) }
        root.addView(area, LinearLayout.LayoutParams(-1, 0, 1f))
        frame.addView(root)
        setContentView(frame)
        onBack(::goBack)
        page.onChange = ::refresh
        page.onPick = { b -> if (b == null && lent != null && page.picked.isEmpty()) giveBack(); if (b != null && toRead) { val shot = page.pictureOf(page.bounds().apply { inset(-8 * dp, -8 * dp) }, true); val at = RectF(b); page.post { putBack(); readText(shot, at) } } else if (b == null) choices.hide() else choices.show(b, listOf("Cut" to { _ -> page.copy(); page.deletePicked() }, "Copy" to { _ -> page.copy(); page.unpick() },
            "Paste" to { _ -> page.paste() }, "Delete" to { _ -> page.deletePicked() }, "Assist" to ::assistPicked, "Crop" to { _ -> crop() }, "Extract text" to { _ -> extract() }, "Lock" to { _ -> lockIt() }, "Change style" to { v -> stylePanel(v, true) }, "Convert to text" to { _ -> tidy(page.picked.toList(), Neat.Way.TEXT) }, "More" to ::moreChoices)
            .filter { when (it.first) { "Paste" -> page.canPaste; "Assist" -> page.picked.any { i -> !i.over }; "Crop", "Extract text" -> page.picked.singleOrNull()?.pictured == true; "Lock" -> page.picked.all { i -> i.pictured }; "Convert to text" -> page.picked.any(::byHand); "Change style" -> page.picked.any { i -> !i.pictured && !i.sticky && !i.table }; else -> true } }) }
        page.onArea = { r -> if (toRead) { val b = page.pictureOf(r); val at = RectF(r); page.post { page.unpick(); putBack(); readText(b, at) } } else choices.show(r, listOf("Extract text" to { _ -> val b = page.pictureOf(r); page.unpick(); readText(b, r) }, "Copy" to { _ -> page.copyArea(r); page.unpick(); say("Copied. Press and hold to paste") },
            "Share" to { _ -> Export.share(this, listOf(Export.write(this, page.pictureOf(r), savedTitle + " part"))) }, "Save as image" to { _ -> Export.gallery(this, listOf(Export.write(this, page.pictureOf(r), savedTitle + " part"))); page.unpick() })) }
        page.onWho = { r, i -> val q = Sync.person(i.by); val at = if (i.born > 0) " · " + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.ENGLISH).format(i.born) else ""; choices.show(r, listOf((q?.first ?: "Someone") + at to { _ -> choices.hide() })) }
        Sync.start(this); Sync.ears.add(heardSync); listen(); Sync.onNews = { n -> page.arrived(n); face() }; Sync.onFile = { n -> if (page.note == n && page.loaded) page.reload() }; Sync.onEnd = { n -> if (page.note == n) { page.reload(); follow(); say("No longer shared. Everything is still here") } }
        page.onPinned = { r, i -> choices.show(r, listOf("Unlock" to { _ -> page.unlock(i) })) }
        page.inform = { say(it) }
        page.onInserted = { snack("Page added", "Undo") { page.undo() } }
        page.onHold = { lend() }
        page.onPad = { y -> padHead.visibility = if (y == null) View.GONE else View.VISIBLE; if (y != null) padHead.translationY = y; bar?.visibility = if (y != null || page.reading) View.GONE else View.VISIBLE; applyTools() }
        // Resting on empty paper offers what can go there, as in Samsung Notes.
        page.onBlank = { x, y -> lent = null; choices.show(RectF(x, y + px(40), x, y + px(40)), listOfNotNull(if (page.canPaste) "Paste" to { _: View -> choices.hide(); lend(); page.paste(x, y) } else null, "Add text box" to { _: View -> choices.hide(); page.tool = Tool.TEXT; applyTools(); page.write(x, y) },
            if (page.anyInk) "Convert to text" to { _: View -> tidy(null, Neat.Way.TEXT) } else null, "Sticky note" to { _: View -> choices.hide(); page.memos.add(x, y) })) }
        inserts = Inserts(this, frame, area, page, kit, ::applyTools, ::pickColour)
        page.words.onText = { b -> if (b == null) choices.hide() else choices.show(b, listOfNotNull("Copy" to { _: View -> copyWords() }, if (page.reading) null else "Highlight" to { _: View -> val h = kit.high; choices.hide(); page.markWords(h.kind, h.ink) }, if (page.words.typed != null && !page.reading) "Edit" to { _: View -> val i = page.words.typed; choices.hide(); if (i != null) { page.words.close(); page.tool = Tool.TEXT; applyTools(); page.edit(i) } } else null,
            "Select all" to { _: View -> page.words.all() }, "Look up" to { _: View -> page.words.found?.text?.let { t -> runCatching { startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", t.take(300))) }.onFailure { web("https://www.google.com/search?q=" + android.net.Uri.encode(t.take(300))) } } }, "Share" to { _: View -> page.words.found?.text?.let { t -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)) } })) }
        page.onWeb = { web(it) }; page.memos.onMenu = { inserts.sticky(it) }; page.tables.onMenu = { what, r -> inserts.tableMenu(what, r) }
        page.onTyping = { v ->
            val keys = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            if (v != null) v.postDelayed({ keys.showSoftInput(v, 0) }, 60) else { page.covered = 0; keys.hideSoftInputFromWindow(page.windowToken, 0); page.requestFocus() }
        }
        page.isFocusableInTouchMode = true; page.defaultFocusHighlightEnabled = false
        page.onPicture = { pages?.redraw() }
        page.onLink = { sides.follow(it) }; Course.desk = this
        show(state?.getString("note") ?: intent.getStringExtra("note") ?: "", if (state == null) intent.getStringExtra("find") else null, intent.getBooleanExtra("reader", false))
    }

    private lateinit var inserts: Inserts
    /** The tool that was in hand before a long press selected something. It comes back once nothing is selected. */
    private var lent: Tool? = null
    private fun lend() { if (page.tool != Tool.LASSO) { val was = page.tool; page.tool = Tool.LASSO; lent = was; applyTools() } }
    private fun giveBack() { page.post { val t = lent; if (t != null && page.picked.isEmpty() && page.tool == Tool.LASSO && choices.visibility != View.VISIBLE) { lent = null; page.tool = t; applyTools() } } }
    private fun copyWords() { val t = page.words.found?.text ?: return; getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Notes", t)); page.words.close(); if (Build.VERSION.SDK_INT < 33) say("Copied") }
    private fun web(u: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u))) }.onFailure { say("No app can open this link") } }

    /** Tells the page how much of it the keyboard hides. */
    private fun measureKeys() {
        if (Build.VERSION.SDK_INT < 30 || !page.typing) return
        val i = frame.rootWindowInsets ?: return
        val keys = i.getInsets(WindowInsets.Type.ime()).bottom - i.getInsets(WindowInsets.Type.systemBars()).bottom
        if (keys.coerceAtLeast(0) != page.covered) page.covered = keys.coerceAtLeast(0)
    }

    /** While a note is open, what was written in it elsewhere arrives now and then. */
    private val drift: Runnable = object : Runnable { override fun run() { page.removeCallbacks(this); Drift.poke(this@MainActivity); page.postDelayed(this, 60_000) } }
    private fun show(note: String, find: String? = null, pdf: Boolean = false) {
        left = false; reading(pdf); store.isDraft(note) { d -> if (page.note == note && d != reader) { reading(d); read(d) } }
        if (finder != null) closeFinder(); if (::dock.isInitialized) dock.clear()
        recall?.end(); page.open(note); sides.at(note); if (!find.isNullOrBlank()) store.hits(note, find) { if (page.note == note) { if (it.isEmpty()) sides.search(find) else page.show(it) } };  lastZoom = page.zoom; if (::pill.isInitialized) pill.hide(now = true)
        sheet?.close()
        store.locked(note) { on -> if (page.note == note) sealed = on; if (on && page.note == note && Lock.passed != note) leave() }
        store.host(note) { h -> if (page.note == note) store.title(h ?: note) { t, f, d -> if (page.note == note) { named(t); fav = f; folder = d } } }
        read(pdf); if (::sounds.isInitialized) sounds.open(note); follow(); Drift.get(this).let { it.front = note; it.pictures(note) }; drift.run()
        refresh()
    }

    /**
     * Samsung tablets report the S Pen with its button held as private actions 211-214 instead of
     * the standard down/up/move/cancel. Translate them, or the button would do nothing.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.action == 211) {
            clicking = false
            if (choices.visibility == View.VISIBLE && page.picked.isEmpty() && page.tool != Tool.LASSO) { val at = IntArray(2); choices.getLocationInWindow(at); if (ev.x < at[0] || ev.x > at[0] + choices.width || ev.y < at[1] || ev.y > at[1] + choices.height) choices.hide() }
            // Touching the page puts the wheel away, and the stroke still lands.
            wheel?.let { w -> if (Panel.top(frame) == null && (ev.x < w.left || ev.x > w.right || ev.y < w.top || ev.y > w.bottom)) { w.close(); wheel = null } }
        }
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

    private var clicking = false
    private var pressedAt = 0L

    /** A click of the S Pen button while it hovers opens the quick tools at its tip. Holding it to erase does not. */
    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS && e.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER)) {
            val down = e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS || e.actionMasked != MotionEvent.ACTION_BUTTON_RELEASE && e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0
            if (down && !clicking) { clicking = true; pressedAt = e.eventTime }
            // The pen leaving the screen is not a click.
            else if (!down && clicking) { clicking = false; if (e.eventTime - pressedAt < 500 && e.actionMasked != MotionEvent.ACTION_HOVER_EXIT) quickTools(e.x, e.y) }
        }
        return super.dispatchGenericMotionEvent(e)
    }

    private fun quickTools(x: Float, y: Float) {
        if (wheel != null) { wheel!!.close(); wheel = null; return }
        if (!set.quick || page.reading || Panel.top(frame) != null || sheet != null) return
        if (page.tool != Tool.PEN && page.tool != Tool.HIGHLIGHTER) { page.tool = Tool.PEN; applyTools() }
        val at = IntArray(2); frame.getLocationInWindow(at)
        wheel = Wheel(this, this).also { it.open(frame, x - at[0], y - at[1]) }
    }

    override val current get() = inHand
    override val saved get() = kit.favourites
    override val undoable get() = page.canUndo
    override val redoable get() = page.canRedo
    override fun undoIt() = page.undo()
    override fun redoIt() = page.redo()
    override fun step(by: Int, among: Boolean) {
        if (among) { val f = kit.favourites; if (f.isEmpty()) return; val at = f.indexOfFirst { it.text() == inHand.text() }; use(f[Math.floorMod(at + if (at < 0) 1 else by, f.size)]) }
        else if (page.tool == Tool.HIGHLIGHTER) { kit.highAt = Math.floorMod(kit.highAt + by, kit.highs.size); applyTools() }
        else { kit.penAt = Math.floorMod(kit.penAt + by, kit.pens.size); applyTools() }
    }
    override fun openPens(anchor: View, saved: Boolean) = penPanel(anchor, saved)
    override fun openColours(anchor: View) {
        lateinit var panel: Panel
        val box = FrameLayout(this).apply { setPadding(0, px(20), 0, px(8)) }
        box.addView(ColourPager(this, inHand.color, kit.recent.toList(), { inHand.color = it; kit.used(it); applyTools() }, drop = { panel.close(); ColourPicker.pick(this, frame) { inHand.color = it; kit.used(it); applyTools() } }) { panel.close(); pickColour(colours, inHand.color) { inHand.color = it } }, FrameLayout.LayoutParams(-1, px(66)))
        panel = Panel.at(frame, anchor, box, 300)
    }
    override fun openSize(anchor: View) {
        val box = FrameLayout(this).apply { setPadding(px(10), px(20), px(10), px(20)); addView(Slider(context, inHand.size) { inHand.size = it; applyTools() }, FrameLayout.LayoutParams(-1, px(48))) }
        Panel.at(frame, anchor, box, 320)
    }

    /** Writes with a saved pen: its settings go to the matching pen in the row. */
    private fun use(f: Pen) {
        val high = f.tip.high; val set = if (high) kit.highs else kit.pens; val at = set.indexOfFirst { it.tip == f.tip }
        set[at].take(f); if (high) kit.highAt = at else kit.penAt = at; page.tool = if (high) Tool.HIGHLIGHTER else Tool.PEN; applyTools()
    }

    /** The pen panel as a small bar at the left edge. */
    private fun shrink(on: Boolean) {
        bar?.let { b -> bar = null; b.animate().alpha(0f).translationXBy(-px(60).toFloat()).setDuration(180).withEndAction { area.removeView(b) }.start() }
        if (!on) return
        bar = PenBar(this, this) { shrink(false) }.also { b ->
            area.addView(b, FrameLayout.LayoutParams(px(52), px(264), Gravity.START or Gravity.CENTER_VERTICAL))
            b.translationX = -px(60).toFloat(); b.animate().translationX(0f).setDuration(320).setInterpolator(Ui.EASE).start(); if (page.reading || page.padOpen) b.visibility = View.GONE
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun buildPadHead() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; isClickable = true; elevation = 3 * dp; setPadding(px(10), 0, px(14), 0)
        background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFFFCFCFC.toInt()); cornerRadii = floatArrayOf(8 * dp, 8 * dp, 8 * dp, 8 * dp, 0f, 0f, 0f, 0f); setStroke(px(1), 0xFFDCDDE0.toInt()) }
        addView(iconButton(R.drawable.ic_grip, "Move the pad", INK) {}.apply { var y = 0f
            setOnTouchListener { _, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> y = e.rawY; MotionEvent.ACTION_MOVE -> { page.liftPad(y - e.rawY); y = e.rawY } }; true } })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(iconButton(R.drawable.ic_back, "Box back", INK) { page.stepPad(-1) })
        addView(iconButton(R.drawable.ic_back, "Box forward", INK) { page.stepPad(1) }.apply { rotation = 180f })
        addView(iconButton(R.drawable.ic_enter, "Next line", INK) { page.linePad() })
    }

    private fun lockIt() { page.lockPicked(); say("Locked. Press and hold it to unlock") }

    /** Trims the selected picture. */
    private fun crop() {
        val i = page.picked.singleOrNull { it.pictured } ?: return
        choices.hide()
        frame.addView(Cropper(this, Photo.of(i)) { r -> if (r != null) page.crop(r) else page.unpick() }, FrameLayout.LayoutParams(-1, -1))
    }

    // ---------------------------------------------------------------- searching this note

    private var finder: LinearLayout? = null
    private var foundAt = 0
    private var found: List<Store.Hit> = emptyList()

    /** A search bar in place of the title; every match is marked and the arrows go from one to the next. */
    private fun openFinder() {
        if (finder != null) return; page.finishText(); page.unpick()
        val keys = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        val count = label("", 14.5f, 0xFF77777C.toInt()).apply { contentDescription = "Matches"; setPadding(px(8), 0, px(6), 0) }
        val field = android.widget.EditText(this).apply { hint = "Search this note"; setHintTextColor(0xFF9A9AA0.toInt()); setTextColor(INK); textSize = 17f; background = null; isSingleLine = true; contentDescription = "Search this note"; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        fun tell() { count.text = if (field.text.isBlank()) "" else if (found.isEmpty()) "0" else "${foundAt + 1} / ${found.size}" }
        fun hidden() = if (Build.VERSION.SDK_INT < 30) 0 else (frame.rootWindowInsets?.let { it.getInsets(WindowInsets.Type.ime()).bottom - it.getInsets(WindowInsets.Type.systemBars()).bottom } ?: 0).coerceAtLeast(0)
        fun aim() { val h = found.getOrNull(foundAt) ?: return; if (h.sound != null) { page.unmark(); sounds.reveal(h.sound, h.at.left.toLong()) } else page.show(found, foundAt) }
        fun go(by: Int) { if (found.isEmpty()) return; keys.hideSoftInputFromWindow(field.windowToken, 0); foundAt = Math.floorMod(foundAt + by, found.size); aim(); tell() }
        fun look(fresh: Boolean) { val t = field.text.toString().trim(); val note = page.note
            if (t.isEmpty()) { found = emptyList(); page.unmark(); tell(); return }
            store.hits(note, t) { h -> if (finder == null || page.note != note || field.text.toString().trim() != t) return@hits
                val had = found.isNotEmpty(); found = h; if (fresh || !had) foundAt = 0; foundAt = foundAt.coerceIn(0, maxOf(0, h.size - 1)); if (h.isEmpty()) page.unmark() else if (h[foundAt].sound != null) { if (fresh || !had) aim() } else page.show(h, foundAt, go = fresh || !had, under = hidden()); tell() } }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = look(true)
        })
        field.setOnEditorActionListener { _, _, _ -> go(0); true }
        finder = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); isClickable = true; setPadding(px(12), 0, px(10), 0)
            addView(iconButton(R.drawable.ic_back, "Close search", INK) { closeFinder() }); addView(field, LinearLayout.LayoutParams(0, -1, 1f)); addView(count)
            addView(iconButton(R.drawable.ic_up, "Previous match", INK) { go(-1) }); addView(iconButton(R.drawable.ic_up, "Next match", INK) { go(1) }.apply { rotation = 180f })
            alpha = 0f; animate().alpha(1f).setDuration(160).start()
        }.also { frame.addView(it, FrameLayout.LayoutParams(-1, px(56))) }
        // What was written a moment ago is read first, and the matches follow.
        Reader.news = { look(false) }; store.background { Reader.catchUp(applicationContext) }
        field.requestFocus(); field.postDelayed({ keys.showSoftInput(field, 0) }, 120)
    }

    private fun closeFinder() {
        val v = finder ?: return; finder = null; found = emptyList(); Reader.news = {}; page.unmark()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); page.requestFocus()
        v.animate().alpha(0f).setDuration(140).withEndAction { frame.removeView(v) }.start()
    }

    // ---------------------------------------------------------------- reading text

    /** The next thing chosen with the lasso is read at once. */
    private var toRead = false
    private var wasTool = Tool.PEN
    private var wasBox = false
    /** Choosing an area borrows the lasso; afterwards the tools are as they were. */
    private fun putBack() { if (!toRead) return; toRead = false; kit.lassoBox = wasBox; page.tool = wasTool; applyTools() }
    private fun extract() { val b = RectF(page.bounds()); readText(page.pictureOf(page.bounds().apply { inset(-8 * dp, -8 * dp) }, true), b) }
    private fun sheetFor(under: RectF?): ReadSheet { choices.hide(); val at = page.current; val note = page.note
        return ReadSheet(this, frame, { settings(SettingsSheet.AI) }) { t -> if (page.note == note) { page.addText(t, under, at); if (page.picked.isNotEmpty() && page.tool != Tool.LASSO) { page.tool = Tool.LASSO; applyTools() } } } }
    private fun readText(b: android.graphics.Bitmap, under: RectF?) = sheetFor(under).start(listOf({ listOf(b) }))

    /** Reads this page, or every page of the note, a few at a time. */
    private fun readPages(all: Boolean) {
        page.finishText(); page.unpick(); page.save(); val only = page.stack?.let { it.pages[page.current].id }; val s = sheetFor(null)
        Export.read(store, page.note) { n ->
            val ids = if (n.kind == INFINITE) listOf(null) else if (!all) listOf(only) else n.pages.map { it.id }
            s.start(ids.chunked(3).map { part -> { part.flatMap { Export.reading(this, n, it) } } })
        }
    }

    lateinit var dock: SideDock; private set
    /** Before something that needs the whole page: every window becomes small. */
    fun closeAssist() { if (::dock.isInitialized) dock.open?.let { dock.tuck(it) } }
    /** Shows the maths on this page; on the page it is open for, it makes the window small or large again. */
    private fun findMaths() {
        val m = page.maths; val s = solver
        if (m.state != MathsFind.State.OFF) { m.close(); return }
        if (s != null && m.here) { if (dock.open === s) dock.tuck(s) else dock.show(s); return }
        choices.hide(); page.closePad(); page.finishText(); page.unpick(); page.neat.close(); closeAssist(); m.open()
    }
    private fun maths() = solver ?: MathsPanel(this, frame, page) { solver = null; applyTools() }.also { solver = it }
    private fun mathsOf(s: Sum) { page.neat.close(); maths().let { it.show(s); dock.show(it) }; applyTools() }
    /** Opens the panel for one of the stars button's tasks, about the page or about what is selected. */
    private fun assist(task: AssistPanel.Task, chosen: List<Item>? = null) {
        val shot = if (chosen != null && chosen.any { !it.typed }) page.pictureOf(page.bounds().apply { inset(-8 * dp, -8 * dp) }, true) else null
        page.finishText(); page.unpick(); choices.hide(); page.save(); page.maths.close(); dock.waiting.plus(dock.open).find { it is AssistPanel && it.about == task }?.let { dock.drop(it, now = true) }; AssistPanel(this, frame, page, store, task, chosen, shot) {}.open()
    }
    private fun assist(v: View) = Panel.menu(frame, v, AssistPanel.Task.entries.map { t -> Choice(t.label, t.icon) { assist(t) } } + listOf(
        Choice("Extract text", R.drawable.ic_scan) { extracts(v) }, Choice("AI settings", R.drawable.ic_settings) { settings(SettingsSheet.AI) }))
    private fun extracts(v: View) = Panel.menu(frame, v, listOfNotNull(
        Choice("Text from this page", R.drawable.ic_text_page) { readPages(false) },
        if ((page.stack?.pages?.size ?: 1) > 1) Choice("Text from all pages", R.drawable.ic_pages) { readPages(true) } else null,
        Choice("Text from an area", R.drawable.ic_lasso) { wasTool = page.tool; wasBox = kit.lassoBox; kit.lassoBox = true; page.tool = Tool.LASSO; applyTools(); toRead = true; say("Draw around it") }))
    /** The same for a selection. */
    private fun assistPicked(v: View) { val chosen = page.picked.toList(); Panel.menu(frame, v, listOf(Choice("AI Maths", R.drawable.ic_maths) { if (page.picked.isNotEmpty()) { val r = page.bounds().apply { inset(-10 * dp, -10 * dp) }; page.unpick(); choices.hide(); page.maths.take(r) } }) + AssistPanel.Task.entries.filter { it != AssistPanel.Task.ASK }.map { t -> Choice(t.label, t.icon) { if (page.picked.isNotEmpty()) assist(t, chosen) } }) }

    /** Opens another note at one of its pages. */
    fun visit(note: String, n: Int) { page.finishText(); page.save(); show(note); var tries = 0; fun go() { if (page.note != note || tries++ > 60) return; if (!page.loaded) { page.postDelayed(::go, 80); return }; if (n > 0 && n < (page.stack?.pages?.size ?: 0)) page.goTo(n) }; page.postDelayed(::go, 120) }

    private fun byHand(i: com.aakash.infinitenotes.core.Item) = i.inked && (i.kind and 15).let { it != com.aakash.infinitenotes.core.HIGHLIGHTER && it != com.aakash.infinitenotes.core.ROUND_HIGHLIGHTER } && i.kind and 64 == 0

    private fun moreChoices(v: View) {
        val picture = { Export.write(this, page.pictureOf(page.bounds().apply { inset(-8 * dp, -8 * dp) }, true), "$savedTitle part") }
        Panel.menu(frame, v, listOfNotNull(if (page.picked.any { !it.typed && !it.over }) Choice("Extract text") { extract() } else null, if (page.picked.any(::byHand)) Choice("Align handwriting") { tidy(page.picked.toList(), Neat.Way.ALIGN) } else null, Choice("Duplicate") { page.duplicatePicked() }, Choice("Lock") { lockIt() }, Choice("Move forwards") { page.raise(true) }, Choice("Move backwards") { page.raise(false) },
            Choice("Share as image") { Export.share(this, listOf(picture())) }, Choice("Save as image") { Export.gallery(this, listOf(picture())) }))
    }

    private fun named(t: String) { savedTitle = t; title.text = t.ifEmpty { "Title" }; title.setTextColor(if (t.isEmpty()) 0xFF8E8E92.toInt() else INK) }

    /** The title bar opens into a sheet with the large title, star and folder. */
    private fun openTitle() {
        if (sheet != null) return
        val note = sides.subject; val open = page.note
        store.counts { c ->
            if (sheet != null || page.note != open) return@counts
            sheet = TitleSheet(this, frame, savedTitle, fav, c.folders.find { it.id == folder }, store, note, { openStyle(title, cover = true) }) { t, f, d ->
                sheet = null; if (t != savedTitle) store.rename(note, t)
                if (page.note == open) { named(t); fav = f; folder = d }
            }.also { it.open() }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        while (true) (Panel.top(frame) ?: break).close()
        wheel?.close(); wheel = null
        pages?.let { area.removeView(it); pages = null; pagesButton.isSelected = false }
        if (full) fullScreen(false)
        i.getStringExtra("note")?.let { show(it, i.getStringExtra("find"), i.getBooleanExtra("reader", false)) }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("note", if (answering != null) sides.subject else page.note) }

    /** Back to the library. This screen stays ready behind it, so the next note opens at once. */
    private fun leave() {
        if (reader) { leaveReader(); return }
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.home_in, R.anim.note_out)
    }

    override fun onPause() { super.onPause(); if (::page.isInitialized) { sheet?.close(); page.finishText(); page.save(); Reader.catchUp(applicationContext); sounds.leave(); Course.catchUp(applicationContext); Sync.rest(); Live.close(); page.removeCallbacks(drift); Drift.get(this).front = null; Drift.poke(this) } }
    override fun onStop() { super.onStop(); DriftJob.soon(this) }

    override fun onDestroy() { super.onDestroy(); Sync.ears.remove(heardSync); Sync.onEnd = {}; Sync.onNews = {}; Sync.onFile = {}; Live.onHere = { _, _ -> }; Live.onLook = { _, _ -> }; Live.onStop = { _, _ -> }; Live.onTogether = {}; Live.onPen = { _, _ -> }; Live.onNews = {}; if (Course.desk === this) Course.desk = null; if (::sides.isInitialized) sides.end(); if (::page.isInitialized) { page.pdfs.close(); sounds.close() } }
    override fun onRequestPermissionsResult(code: Int, what: Array<out String>, how: IntArray) { super.onRequestPermissionsResult(code, what, how); if (code == 16) sounds.allowed(); if (code == 19) { val f = heard; heard = null; if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) f?.invoke() else say("Allow the microphone to speak your answer") } }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = goBack()

    /** One step at a time: whatever opened last closes first, and only then the note itself. */
    fun goBack() {
        val top = Panel.top(frame)
        val dropper = (0 until frame.childCount).firstNotNullOfOrNull { frame.getChildAt(it) as? ColourPicker.Dropper }
        val cropper = (0 until frame.childCount).firstNotNullOfOrNull { frame.getChildAt(it) as? Cropper }
        when {
            browser != null -> browser!!.back()
            Viewer.close(frame) -> Unit
            top != null -> if (!SettingsSheet.back(top)) top.close()
            dropper != null -> dropper!!.cancel()
            sheet != null -> sheet!!.close()
            recall != null -> recall!!.end()
            sides.desk != null -> if (!sides.desk!!.back()) sides.shut()
            finder != null -> closeFinder()
            page.maths.state != MathsFind.State.OFF -> page.maths.close()
            page.words.active -> page.words.close()
            page.memos.open != null -> page.memos.close()
            page.tables.on != null -> page.tables.close()
            dock.back() -> Unit
            wheel != null -> { wheel!!.close(); wheel = null }
            cropper != null -> cropper!!.close(null)
            page.neat.sweep != null -> page.neat.close()
            page.typing -> page.finishText()
            page.picked.isNotEmpty() || choices.visibility == View.VISIBLE -> { page.unpick(); choices.hide() }
            page.padOpen -> page.closePad()
            pages != null -> pages!!.close()
            reader && editing && !changed() -> edit(false)
            reader -> leave()
            page.reading -> read(false)
            full -> fullScreen(false)
            set.blockBack -> say("Back is off while editing. Use the arrow at the top")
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
        sides = Sides(this, store, page, frame)
        faceView = Face(this, null).apply { visibility = View.GONE; springy(); setOnClickListener { meet() }; setOnLongClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); collaborate(); true } }
        cloud = ImageView(this).apply { setImageResource(R.drawable.ic_cloud_off); imageTintList = android.content.res.ColorStateList.valueOf(0xFF8E8E92.toInt()); contentDescription = "No connection"; visibility = View.GONE }
        whereView = label("", 13f, 0xFF3E7BFA.toInt(), true).apply { gravity = Gravity.CENTER; background = Ui.round(0x183E7BFA, 11 * dp); setPadding(px(7), 0, px(7), 0); visibility = View.GONE; setOnClickListener { meet() } }
        eyeButton = iconButton(R.drawable.ic_eye, "Whose writing", INK) { eyes(it) }.apply { visibility = View.GONE }
        head.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setOnClickListener { openTitle() }; under = label("PDF reader", 12.5f, 0xFF55555A.toInt()).apply { visibility = View.GONE; setPadding(px(4), 0, 0, px(5)) }
            addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; addView(title, LinearLayout.LayoutParams(-2, 0, 1f)); addView(under) }, LinearLayout.LayoutParams(-2, -1)); addView(sides.pill, LinearLayout.LayoutParams(-2, px(36)).apply { marginStart = px(4) })
            addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> val n = sides.pill.let { p -> if (p.visibility == View.GONE) 0 else (0 until p.childCount).sumOf { k -> p.getChildAt(k).let { if (it.visibility == View.GONE) 0 else it.layoutParams.width } } + p.paddingLeft + p.paddingRight + px(6) }; val w = (r - l - n).coerceAtLeast(1); if (r > l && title.maxWidth != w) title.post { title.maxWidth = w } } }, LinearLayout.LayoutParams(0, -1, 1f))
        head.addView(cloud, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(8) }); head.addView(whereView, LinearLayout.LayoutParams(-2, px(22)).apply { marginEnd = px(6) })
        head.addView(faceView, LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(6) }); head.addView(eyeButton)
        editButton = iconButton(R.drawable.ic_compose, "Write on it", INK) { edit(true) }.also { it.visibility = View.GONE; head.addView(it) }
        readButton = iconButton(R.drawable.ic_read, "Reading mode", INK) { if (reader) edit(false) else read(!page.reading) }.also { head.addView(it) }
        plusButton = iconButton(R.drawable.ic_plus, "Insert", INK) { insert(it) }.also { head.addView(it) }
        soundButton = iconButton(R.drawable.ic_mic, "Recordings", INK) { sounds.list(it) }.also { head.addView(it) }
        sides.list = iconButton(R.drawable.ic_list, "Sessions", INK) { sides.sessions(it) }.also { it.visibility = View.GONE; head.addView(it) }
        pagesButton = iconButton(R.drawable.ic_page_panel, "Pages", INK) { togglePages() }.also { head.addView(it) }
        fullButton = iconButton(R.drawable.ic_full, "Full screen", INK) { fullScreen(true) }.also { head.addView(it) }
        findButton = iconButton(R.drawable.ic_search, "Find", INK) { openFinder() }.also { it.visibility = View.GONE; head.addView(it) }
        saveButton = label("Save", 16f, INK, true).apply { gravity = Gravity.CENTER; contentDescription = "Save the PDF"; setPadding(px(12), 0, px(12), 0); background = Ui.ripple(null, 18 * dp, false); visibility = View.GONE; setOnClickListener { saveReader {} } }; head.addView(saveButton, LinearLayout.LayoutParams(-2, px(40)))
        moreButton = iconButton(R.drawable.ic_more, "More options", INK, 40) { if (reader) readerMenu(it) else more(it) }.also { head.addView(it) }
    }

    private fun camera(code: Int) {
        val f = java.io.File(Export.folder(this), "camera.jpg").also { it.delete(); shot = it }; val to = Export.uri(this, f)
        ask(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, to)
            .apply { clipData = android.content.ClipData.newRawUri("", to); addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION) }, code)
    }
    /** A photo of the board, for the notes of the lecture. */
    fun boardPhoto() = camera(17)
    fun aiSettings() = settings(SettingsSheet.AI)

    private fun insert(anchor: View) = Panel.menu(frame, anchor, listOf(
        Choice("PDF", R.drawable.ic_pdf_add) { ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE), 11) },
        Choice("Image", R.drawable.ic_image) {
            ask(photos(20), 12) },
        Choice("Camera", R.drawable.ic_camera) { camera(13) },
        Choice("Document scan", R.drawable.ic_scan) { scan() },
        Choice("Sticky note", R.drawable.ic_sticky) { page.memos.add(page.width * .55f, page.height * .2f) },
        Choice("Table", R.drawable.ic_table) { inserts.newTable() },
        Choice("Voice recording", R.drawable.ic_mic) { sounds.record() },
        Choice("Audio file", R.drawable.ic_audio) { ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*", "application/ogg")).addCategory(Intent.CATEGORY_OPENABLE), 15) }))

    private fun photos(most: Int) = if (Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*").apply { if (most > 1) putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, most) }
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, most > 1)

    @Suppress("DEPRECATION")
    private fun ask(i: Intent, code: Int) { page.finishText(); runCatching { startActivityForResult(i, code) }.onFailure { say("No app on this tablet can do that") } }

    @Suppress("DEPRECATION")
    private fun scan() {
        val o = com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(true)
            .setResultFormats(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_JPEG, com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(o).getStartScanIntent(this)
            .addOnSuccessListener { runCatching { startIntentSenderForResult(it, 14, null, 0, 0, 0) } }
            .addOnFailureListener { say("The scanner isn't ready. Check the internet once and try again.") }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == Permit.CODE) { Permit.answer(this, data); return }
        if (result != RESULT_OK) return
        when (code) {
            11 -> data?.data?.let(::takePdf)
            15 -> data?.data?.let(sounds::take)
            18 -> { val f = picked; picked = null; data?.data?.let { f?.invoke(it) } }
            17 -> shot?.let { sounds.shot(android.net.Uri.fromFile(it)) }
            12 -> takePictures(data?.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(data?.data))
            13 -> shot?.let { takePictures(listOf(android.net.Uri.fromFile(it))) }
            14 -> com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(data)?.let { r ->
                val pdf = r.pdf; if (page.stack != null && pdf != null) takePdf(pdf.uri) else takePictures(r.pages?.map { it.imageUri } ?: emptyList()) }
            NoteStyle.FILE -> data?.data?.let(::takeStyle)
            NoteStyle.PHOTO -> data?.data?.let { u -> kotlin.concurrent.thread { val p = runCatching { Photos.take(u) }.getOrNull(); runOnUiThread { if (p != null) style?.photo(p.id) else say("This picture can't be opened") } } }
            Export.PLACE -> Export.placed(this, code, data)
        }
    }

    fun takePictures(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        val note = page.note
        kotlin.concurrent.thread {
            val pics = uris.mapNotNull { u -> runCatching { Photos.take(u) }.getOrNull() }
            runOnUiThread { if (page.note != note) return@runOnUiThread
                if (pics.isEmpty()) say("This picture can't be opened") else { page.tool = Tool.LASSO; applyTools(); page.addPictures(pics) } }
        }
    }

    /** On sheets a PDF's pages become pages of the note; on an infinite page they are placed one below the other. */
    fun takePdf(uri: android.net.Uri) {
        val note = page.note; val sheets = page.stack != null; val id = java.util.UUID.randomUUID().toString()
        say("Adding the PDF…")
        kotlin.concurrent.thread {
            val file = Pdfs.file(this, id)
            runCatching { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.let { store.fileName(id, it.removeSuffix(".pdf")) }
            val made = runCatching {
                contentResolver.openInputStream(uri)!!.use { a -> file.outputStream().use { a.copyTo(it) } }
                val all = Pdfs.sheets(this, id)
                if (sheets) all to emptyList() else all to android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { d ->
                    all.take(60).map { p -> Photos.keep(Pdfs.draw(d, p.pdfPage, android.graphics.RectF(0f, 0f, PAGE_W.toFloat(), p.h.toFloat()), 1.8), sharp = false) } }
            }.getOrNull()
            if (made == null || !sheets) file.delete()
            runOnUiThread { when {
                made == null -> say("This PDF can't be opened. It may be locked with a password.")
                page.note != note -> Unit
                // The others have the note, but not this file.
                sheets -> { page.addSheets(made.first); if (page.shared) page.postDelayed({ snack("Others need this PDF too", "Send") { Together(this, frame).send(note) } }, 700) }
                else -> { page.tool = Tool.LASSO; applyTools(); page.addPictures(made.second, column = true); if (made.first.size > 60) say("Only the first 60 pages were added") }
            } }
        }
    }

    private fun export(build: (Export.Note) -> List<java.io.File>, then: (List<java.io.File>) -> Unit) { page.finishText(); page.save(); Export.make(this, store, listOf(page.note), build, then) }

    /** What a note can be turned into; the same choices for sharing and for saving. */
    private fun forms(anchor: View, pdf: (List<java.io.File>) -> Unit, pictures: (List<java.io.File>) -> Unit) {
        val n = page.stack?.pages?.size ?: 1; val at = page.current
        Panel.menu(frame, anchor, buildList {
            add(Choice("PDF", R.drawable.ic_pdf) { export({ listOf(Export.pdf(this@MainActivity, it)) }, pdf) })
            add(Choice(if (n > 1) "Image of this page" else "Image", R.drawable.ic_image) { export({ Export.pictures(this@MainActivity, it, at) }, pictures) })
            if (n > 1) add(Choice("Images of all $n pages", R.drawable.ic_pages) { export({ Export.pictures(this@MainActivity, it) }, pictures) })
        })
    }

    /** Writing in this note with others, from the menu or the face in the title bar. */
    private fun collaborate() { page.finishText(); page.save(); val note = sides.subject; if (page.note != note) { sides.mine { collaborate() }; return }; Together(this, frame).collaborate(note) { follow() } }
    /** Follows a shared book while it is open here. */
    private fun follow() { val note = page.note; Sync.start(this); store.share(note) { s -> if (s != null) joined(note, s, null) else store.host(note) { h -> if (h == null) joined(note, null, null) else store.share(h) { t -> joined(note, null, t) } } } }
    /** [beside]: AI notes are on screen, and the note they belong to is a shared one. The other stays in sight, and stays connected. */
    private fun joined(note: String, s: Store.Share?, beside: Store.Share?) { if (page.note != note || !::faceView.isInitialized) return; aside = beside; shared = s; val on = s ?: beside
        page.shared = s != null; page.strict = s != null && !s.free; if (on != null && Net.signed && !reader) { Sync.watch(on.note); Live.open(on.book); if (s != null) page.spot()?.let { Live.at(it, false) } } else { if (on == null) Sync.rest(); Live.close() }; face() }
    private var aside: Store.Share? = null; private var last: String? = null
    private var shared: Store.Share? = null; set(v) { if (v?.note != field?.note) { if (if (v != null) v.note != last else aside?.note != last) { met.clear(); offerStop = false; movedStop = false; alone = 0L; side = null; last = v?.note }; if (v != null) store.stop(v.note) { s -> if (shared?.note == v.note && s != null && s.after(page.stop)) { page.stop = s; nudge() } } }; field = v }
    private lateinit var faceView: Face
    private lateinit var cloud: ImageView
    private lateinit var whereView: TextView
    private lateinit var eyeButton: View
    private fun face() { if (!::faceView.isInitialized) return; val s = shared ?: aside; val g = Live.here.maxByOrNull { it.heard }; val q = Sync.person(g?.who) ?: Sync.others(s?.book).firstOrNull(); val on = s != null && !reader && q != null
        page.guests = if (!on || shared == null) emptyList() else Live.here.mapNotNull { h -> val p = Sync.person(h.who); val at = h.spot?.page; if (p == null || at.isNullOrEmpty()) null else p to at }; pages?.people(); whereabouts(if (on && shared != null) g else null)
        // Reading together while talking: the screen stays on.
        frame.keepScreenOn = on && g != null; quiet(on && (Sync.state == Sync.State.OFFLINE))
        show(eyeButton, on && shared != null && (page.anyTheirs || com.aakash.infinitenotes.core.Item.eye != 0))
        if (!on) { faceView.visibility = View.GONE; return }
        // Somebody new has come in.
        if (faceView.visibility != View.VISIBLE || faceView.person?.id != q!!.id) { faceView.visibility = View.VISIBLE; faceView.pop() }; faceView.person = q; faceView.busy = g == null && Sync.state == Sync.State.SENDING; faceView.tied = Live.together
        // In full colour with a green dot while the other is here, pale otherwise.
        val was = faceView.dot; faceView.dot = if (g != null) 0xFF35B45A.toInt() else 0; val pale = if (g != null) 1f else .45f
        if (g != null && was == 0) { faceView.pop(); faceView.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK) } else if (faceView.tag != pale) faceView.animate().alpha(pale).setDuration(240).start(); faceView.tag = pale }
    private fun show(v: View, on: Boolean) { if (on == (v.visibility == View.VISIBLE)) return; if (on) { v.visibility = View.VISIBLE; v.pop() } else v.visibility = View.GONE }
    /** The number of the other's page, as long as it is another one than mine. */
    private fun whereabouts(g: Live.Guest?) { val n = g?.spot?.let { o -> page.stack?.pages?.indexOfFirst { it.id == o.page } } ?: -1; if (n >= 0 && n != page.current) page.prepare(n); val on = n >= 0 && n != page.current && !page.inSight(g!!.spot!!) && !narrow; if (on) { val t = "${n + 1}"; if (whereView.text != t) { whereView.text = t; whereView.contentDescription = "They are on page $t" } }; show(whereView, on) }
    private val lostIt = Runnable { show(cloud, true) }
    /** A quiet sign when the internet is gone for more than a moment. Writing goes on. */
    private fun quiet(on: Boolean) { if (on == (cloud.tag == true)) return; cloud.tag = on; cloud.removeCallbacks(lostIt); if (on) cloud.postDelayed(lostIt, 2500) else show(cloud, false) }
    private val heardSync: () -> Unit = { face() }

    // ---- together

    /** A tap on the face: to where the other is, and the offer to turn pages together. Alone, it leads to inviting. */
    private fun meet() { val g = Live.here.maxByOrNull { it.heard }; if (g == null) { collaborate(); return }; if (shared == null) { sides.mine { Live.here.maxByOrNull { it.heard }?.spot?.let { if (!page.inSight(it)) page.goSee(it) } }; return }; if (!Live.together) g.spot?.let { if (!page.inSight(it)) page.goSee(it) }; offer() }
    private var offered: View? = null
    private fun unoffer() { val v = offered ?: return; offered = null; v.animate().alpha(0f).scaleX(.7f).scaleY(.7f).setDuration(150).withEndAction { area.removeView(v) }.start() }
    private fun offer() { offered?.let { unoffer(); return }; val on = Live.together
        val v = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.ripple(Ui.round(if (on) 0xF02F2F32.toInt() else 0xFF3E7BFA.toInt(), 22 * dp), 22 * dp); elevation = 8 * dp; setPadding(px(14), 0, px(18), 0); contentDescription = if (on) "Read freely" else "Turn pages together"; springy(.95f)
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_link); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(8) }); addView(label(if (on) "Read freely" else "Turn together", 15f, Color.WHITE, true))
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); unoffer(); Live.together(!on); tied() } }
        val a = IntArray(2); val b = IntArray(2); faceView.getLocationInWindow(a); area.getLocationInWindow(b); val right = (b[0] + area.width - a[0] - faceView.width / 2 - px(40)).coerceAtLeast(px(10))
        area.addView(v, FrameLayout.LayoutParams(-2, px(44), Gravity.TOP or Gravity.END).apply { topMargin = px(10); rightMargin = right }); v.post { v.pivotX = (v.width - px(40)).toFloat(); v.pivotY = 0f }; offered = v; v.pop(); v.postDelayed({ if (offered === v) unoffer() }, 5000) }
    private fun tied() { faceView.tied = Live.together; if (Live.together && shared != null) page.spot()?.let { Live.at(it, true) } }
    private val catchUp: Runnable = Runnable { led?.let { go(it) } }
    private var led: Live.Spot? = null
    /** Goes along, as soon as no hand is on the page here. */
    private fun go(o: Live.Spot) { page.removeCallbacks(catchUp); if (!Live.together || shared == null || page.inSight(o)) { led = null; return }; if (page.busyHere) { led = o; page.postDelayed(catchUp, 400); return }; led = null; page.goSee(o) }
    private var toldSpot: Live.Spot? = null
    private fun tellWhere() { if (shared == null || !page.loaded) return; val s = page.spot() ?: return; val w = toldSpot; if (w != null && w.page == s.page && kotlin.math.abs(w.y - s.y) * page.camera.scale < 2 && kotlin.math.abs(w.x - s.x) * page.camera.scale < 2 && w.scale == s.scale) return; toldSpot = s; if (page.led) { Live.at(s, false) } else { led = null; Live.at(s, true) }; whereabouts(Live.here.maxByOrNull { it.heard }) }
    private fun listen() {
        Live.onHere = { g, hand -> face(); company(); if (g != null && hand && Live.together && g.who != Net.me) g.spot?.let(::go) }
        Live.onTogether = { g -> faceView.tied = Live.together; if (g != null) { faceView.pop(); faceView.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); val n = Sync.person(g.who)?.first ?: "Someone"; if (Live.together) snack("$n turns pages with you", "Stop") { Live.together(false); tied() } } }
        Live.onLook = { g, j -> if (g.who != Net.me && shared != null) page.shownTo(g.who, j) }; page.onLook = { nudge() }
        Live.onStop = { _, j -> val s = Store.Stop(j.optString("p"), j.optDouble("y", 0.0), j.optInt("r")); if (s.page.isNotEmpty() && s.y.isFinite() && s.after(page.stop)) { keepStop(s, j.optInt("m") == 1); nudge() } }
        page.words.onShow = { on -> if (on && shared != null) { val l = page.words.lines(); val t = page.words.found?.text ?: ""; if (l.isNotEmpty()) Live.look { page.pointAt(l, page.words.on, this); put("t", t.replace(Regex("\\s+"), " ").trim().take(60)) } } else Live.lookAway() }
        page.onPoint = { l, round -> if (shared != null) Live.look { page.pointAt(l, page.pageAt(l[0]), this); put("o", 1); if (round) put("c", 1) } }
        Live.onPen = { g, j -> page.watched(g.who, j) }; Live.onNews = { (shared ?: aside)?.let { Sync.nudge(it.note) } }
        page.onFresh = { news() }; page.onEye = { face(); eyeButton.background = if (com.aakash.infinitenotes.core.Item.eye != 0) Ui.ripple(Ui.oval(0xFFD6D6DA.toInt()), 22 * dp, false) else Ui.ripple(null, 22 * dp, false) } }

    /** Whose writing is seen: both, mine, or that of the other. */
    private fun eyes(anchor: View) { val me = Sync.self ?: return; val q = Live.here.firstOrNull()?.let { Sync.person(it.who) } ?: Sync.others(shared?.book).firstOrNull() ?: return; lateinit var p: Panel
        val row = LinearLayout(this).apply { setPadding(px(10), px(10), px(10), px(10)) }; val now = com.aakash.infinitenotes.core.Item.eye
        for ((v, l) in listOf(0 to listOf(q, me), 1 to listOf(me), 2 to listOf(q))) { val w = if (l.size == 2) 86 else 60
            row.addView(FrameLayout(this).apply { contentDescription = if (v == 0) "Both" else if (v == 1) "Only mine" else "Only ${q.first}"; isSelected = v == now; background = Ui.ripple(if (v == now) Ui.round(0x443E7BFA, 18 * dp) else null, 18 * dp); springy(.93f)
                l.forEachIndexed { n, z -> addView(Face(this@MainActivity, z), FrameLayout.LayoutParams(px(40), px(40), Gravity.CENTER_VERTICAL).apply { leftMargin = px(if (l.size == 2) 10 + n * 26 else 10) }) }
                setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); p.close(); page.setEye(v) }; pop(30L + v * 40) }, LinearLayout.LayoutParams(px(w), px(60)).apply { if (v > 0) marginStart = px(4) }) }
        p = Panel.at(frame, anchor, row) }

    // ---- pointing, and where both stopped

    private val met = HashSet<String>(); private var alone = 0L; private var offerStop = false
    /** The place has moved on while both are here: then the line would only be in the way. */
    private var movedStop = false
    /** The page both have open, and since when. */
    private var side: Pair<String, Long>? = null
    private fun company() { val here = Live.here; val now = android.os.SystemClock.elapsedRealtime(); val had = met.isNotEmpty(); met.retainAll(here.map { it.device }.toSet())
        if (here.isEmpty()) { if (had) alone = now; side = null; movedStop = false; offerStop = false; if (page.lit != null) page.lookOver(); page.removeCallbacks(watch); nudge(); return }
        val first = met.isEmpty(); for (g in here) if (met.add(g.device)) page.stop?.let { Live.stop(it, false) }
        // Only when somebody really comes, not after a short break of the line.
        if (first) { if (alone == 0L || now - alone > 90_000) page.postDelayed({ if (Live.here.isNotEmpty()) { offerStop = true; nudge() } }, 1100); page.removeCallbacks(watch); page.postDelayed(watch, 1000) } }
    /** Both on the same page for a while: that is where they are. It only ever goes forward by itself. */
    private val watch: Runnable = object : Runnable { override fun run() { page.postDelayed(this, 1500); val g = Live.here.maxByOrNull { it.heard }; val mine = page.spot()?.page; val now = android.os.SystemClock.elapsedRealtime(); val both = if (g != null && !mine.isNullOrEmpty() && g.spot?.page == mine) mine else null
        if (both == null) { side = null; return }; if (side?.first != both) side = both to now
        if (now - side!!.second < settled || page.current <= page.stopPage || g!!.device < Live.device) return; val s = Store.Stop(both, 14.0, (page.stop?.rev ?: 0) + 1); keepStop(s, true); Live.stop(s, true); nudge() } }
    /** How long both have to stay on a page until it counts. */
    internal var settled = 30_000L
    private fun keepStop(s: Store.Stop, moved: Boolean) { val note = shared?.note ?: return; page.stop = s; store.putStop(note, s); if (moved) { movedStop = true; offerStop = false } }

    private val stopView by lazy { val me = Sync.self; val v = FrameLayout(this).apply { contentDescription = "Where we stopped"; visibility = View.GONE; for (n in 0..1) addView(Face(this@MainActivity, null).apply { elevation = 2 * dp }, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER_VERTICAL).apply { leftMargin = px(4 + n * 14) }) }
        (v.getChildAt(1) as Face).person = me; var from = 0f
        // It can be put at the exact line by hand.
        v.setOnTouchListener { _, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { from = e.rawY - v.translationY; v.parent.requestDisallowInterceptTouchEvent(true); v.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).start(); v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
            MotionEvent.ACTION_MOVE -> page.placeAt(e.rawY - from + v.height / 2f)?.let { (p, y) -> page.stop = Store.Stop(p, y, page.stop?.rev ?: 0); placeStop() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.animate().scaleX(1f).scaleY(1f).setDuration(Spring.LIVELY.time).setInterpolator(Spring.LIVELY).start(); page.stop?.let { s -> val n = Store.Stop(s.page, s.y, s.rev + 1); keepStop(n, false); Live.stop(n, false) } } }; true }
        area.addView(v, 1, FrameLayout.LayoutParams(px(44), px(40), Gravity.TOP or Gravity.START)); v }
    private fun placeStop() { val at = page.stopAt(); val on = shared != null && !reader && at != null && !movedStop && !page.padOpen && page.stopPage >= 0 && !(page.stopPage == 0 && page.stop!!.y <= 14.0); page.showStop(on); if (!on) { if (at == null || shared == null || reader) { if (stopView.visibility != View.GONE) stopView.visibility = View.GONE } else if (stopView.visibility == View.VISIBLE && stopView.alpha == 1f) stopView.animate().alpha(0f).scaleX(.4f).scaleY(.4f).setDuration(180).withEndAction { stopView.visibility = View.GONE }.start(); return }
        (stopView.getChildAt(0) as Face).person = Sync.others(shared?.book).firstOrNull(); (stopView.getChildAt(1) as Face).person = Sync.self; stopView.translationX = at!!.x - px(48); stopView.translationY = at.y - px(20); val seen = at.y > -px(20) && at.y < page.height + px(20); if (!seen) stopView.visibility = View.INVISIBLE else if (stopView.visibility == View.GONE) { stopView.visibility = View.VISIBLE; stopView.pop() } else stopView.visibility = View.VISIBLE }

    private var nudged: LinearLayout? = null; private var nudgeFor = ""
    /** One small card for both: somebody points at a line that can't be seen from here, or there is a place to go on from. A tap leads there, a swipe puts it away. */
    private fun nudge() { if (!::faceView.isInitialized || !::area.isInitialized) return; if (shared != null || nudged != null || stopView.visibility != View.GONE) placeStop(); val o = page.lit?.takeIf { it.seen == 0L && !page.lookInSight() }; val at = page.stopPage
        if (offerStop && (at < 0 || at == page.current)) offerStop = false
        val key = if (shared == null || reader) "" else if (o != null) "look" else if (offerStop && page.loaded && !(at == 0 && page.stop!!.y <= 14.0)) "stop" else ""
        if (key.isEmpty()) { if (nudged != null) unnudge(0f); return }
        if (nudged != null && nudgeFor != key) unnudge(0f); nudgeFor = key
        val v = nudged ?: card().also { nudged = it; if (o == null) page.prepare(at) }; val q = if (o != null) Sync.person(o.who) else Sync.others(shared?.book).firstOrNull(); val faces = v.getChildAt(0) as FrameLayout; (faces.getChildAt(0) as Face).person = q; (faces.getChildAt(1) as Face).apply { visibility = if (key == "stop") View.VISIBLE else View.GONE; person = Sync.self }
        val t = if (o != null) o.text.ifEmpty { page.lookPage().let { if (it >= 0) "Page ${it + 1}" else "" } } else "Page ${at + 1}"; (v.getChildAt(1) as TextView).apply { if (text != t) text = t; visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }; v.contentDescription = if (key == "look") "Look here: $t" else "Go on from page ${at + 1}"
        val way = if (o != null) page.lookWay() else if (at < page.current) 0f else 180f; (v.getChildAt(2) as ImageView).let { if (it.tag != way) { if (it.tag == null) it.rotation = way else it.animate().rotation(way).setDuration(220).start(); it.tag = way } }
        val top = px(if (newsView != null) 62 else 12); (v.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != top) { it.topMargin = top; v.requestLayout() } } }
    private fun unnudge(to: Float) { val v = nudged ?: return; nudged = null; if (to != 0f) v.animate().translationX(to).alpha(0f).setDuration(180).withEndAction { area.removeView(v) }.start() else v.animate().alpha(0f).scaleX(.7f).scaleY(.7f).setDuration(160).withEndAction { area.removeView(v) }.start() }
    private fun putAway() { if (nudgeFor == "look") page.lookOver() else offerStop = false }
    private fun card() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xF02F2F32.toInt(), 25 * dp); elevation = 9 * dp; setPadding(px(8), 0, px(12), 0)
        addView(FrameLayout(context).apply { for (n in 0..1) addView(Face(context, null), FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER_VERTICAL).apply { leftMargin = px(n * 20) }) }, LinearLayout.LayoutParams(-2, -1)); addView(label("", 15.5f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = px(if (narrow) 180 else 300) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(11) })
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_up); imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }, LinearLayout.LayoutParams(px(24), px(24)).apply { marginStart = px(8) })
        var x0 = 0f; var moved = false; val slop = 10 * dp; setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); if (nudgeFor == "look") page.goLook() else { page.goStop(); offerStop = false }; nudge() }
        setOnTouchListener { v, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.rawX; moved = false; v.animate().scaleX(.95f).scaleY(.95f).setDuration(90).start() }
            MotionEvent.ACTION_MOVE -> { if (kotlin.math.abs(e.rawX - x0) > slop) moved = true; if (moved) { v.translationX = e.rawX - x0; v.alpha = (1 - kotlin.math.abs(v.translationX) / (v.width * 1.3f)).coerceIn(.2f, 1f) } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.animate().scaleX(1f).scaleY(1f).setDuration(200).start(); if (!moved && e.actionMasked == MotionEvent.ACTION_UP) v.performClick() else if (kotlin.math.abs(v.translationX) > 70 * dp) { unnudge(kotlin.math.sign(v.translationX) * v.width * 1.6f); putAway() } else v.animate().translationX(0f).alpha(1f).setDuration(Spring.LIVELY.time).setInterpolator(Spring.LIVELY).start() } }; true }
        area.addView(this, FrameLayout.LayoutParams(-2, px(50), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(12) }); alpha = 0f; translationY = -34 * dp; scaleX = .8f; scaleY = .8f; animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(Spring.LIVELY.time).setInterpolator(Spring.LIVELY).start(); performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK) }

    // ---- what is new

    private var newsView: LinearLayout? = null
    /** "3 new" leads from one to the next. What lies on pages nobody has reached here is only counted. */
    private fun news() { val n = page.news.size; val far = page.ahead; val v = newsView
        if (n > 0 || hintFor != page.note) hintFor = null; v?.removeCallbacks(hintOver)
        if (n + far == 0 || reader || n == 0 && hintFor == page.note) { if (v != null) { newsView = null; v.animate().alpha(0f).translationY(-18 * dp).setStartDelay(500).setDuration(200).withEndAction { area.removeView(v) }.start() }; return }
        val box = v ?: LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.ripple(Ui.round(0xF02F2F32.toInt(), 20 * dp), 20 * dp); elevation = 8 * dp; setPadding(px(14), 0, px(16), 0); springy(.95f); addView(ImageView(this@MainActivity), LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(7) }); addView(label("", 14.5f, Color.WHITE, true)); addView(label("", 14.5f, 0xFFA9A9AE.toInt(), true))
            setOnClickListener { if (page.news.isNotEmpty()) page.visitNews() else animate().translationX(7 * dp).setDuration(60).withEndAction { animate().translationX(0f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(4f)).start() }.start() } }.also { newsView = it; area.addView(it, FrameLayout.LayoutParams(-2, px(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(12) }); it.alpha = 0f; it.translationY = -24 * dp; it.animate().alpha(1f).translationY(0f).setDuration(Spring.MOVE.time).setInterpolator(Spring.MOVE).start() }
        (box.getChildAt(0) as ImageView).apply { setImageResource(if (n == 0) R.drawable.ic_lock else R.drawable.ic_stars); imageTintList = android.content.res.ColorStateList.valueOf(if (n == 0) 0xFFA9A9AE.toInt() else 0xFFFFC93C.toInt()) }
        (box.getChildAt(1) as TextView).text = if (n > 0) "$n new" else ""; (box.getChildAt(2) as TextView).text = if (far > 0) (if (n > 0) "  +" else "") + "$far further on" else ""; box.contentDescription = "$n new, $far further on"; if (n == 0) box.postDelayed(hintOver, 4500) }
    /** What lies further on is mentioned once, and then out of the way. */
    private var hintFor: String? = null
    private val hintOver = Runnable { hintFor = page.note; news() }

    private fun more(anchor: View) = Panel.menu(frame, anchor, listOfNotNull(
        if (narrow) Choice(if (page.reading) "Write" else "Reading mode") { read(!page.reading) } else null, if (narrow) Choice("Full screen") { fullScreen(true) } else null, if (narrow) Choice("Insert", R.drawable.ic_plus) { insert(anchor) } else null,
        if (answering == null) Choice("Collaborate", R.drawable.ic_people) { collaborate() } else null,
        Choice("Search") { openFinder() }, if (page.anyLocked) Choice("Unlock all on this page") { page.unlockAll() } else null,
        Choice("Share") { forms(anchor, { Export.share(this, it) }, { Export.share(this, it) }) },
        Choice("Save as") { forms(anchor, { Export.saveAs(this, it[0]) }, { Export.gallery(this, it) }) },
        Choice("Print") { export({ listOf(Export.pdf(this, it, print = true)) }) { Export.print(this, it[0]) } },
        if (page.canEnd) Choice("End page here") { page.endPage(); snack("Page ended", "Undo") { page.undo() } } else if (page.canContinue) Choice("Make infinite again") { page.makeInfinite() } else null,
        Choice("Page view") { pageView(anchor) }, Choice("Note style") { openStyle(anchor) }, Choice("Page settings") { pageSettings(anchor) }, fingers(), Choice("Settings") { settings(SettingsSheet.HOME) },
        Choice(if (fav) "Remove from favourites" else "Add to favourites") { fav = !fav; store.favourite(sides.subject, fav) },
        Choice(if (sealed) "Unlock note" else "Lock note") { val on = !sealed; Lock.set(this, store, listOf(sides.subject), on) { sealed = on; Lock.passed = page.note } },
        Choice("Add tags") { inserts.tags(store, sides.subject) },
        Choice("Move to recycle bin") { sure(frame, "Move this note to the recycle bin?", "Move") { store.trash(sides.subject, true); leave() } }))

    /** Hides the tools; the pen then scrolls like a finger. */
    private fun read(on: Boolean) {
        if (on) { page.finishText(); page.unpick(); page.closePad(); choices.hide() }
        page.reading = on
        readButton.background = if (on) Ui.ripple(Ui.oval(0xFFD6D6DA.toInt()), 22 * dp, false) else Ui.ripple(null, 22 * dp, false)
        slide(strip, !on, 43)
        bar?.visibility = if (on) View.GONE else View.VISIBLE
    }

    fun slide(v: View, on: Boolean, height: Int) {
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
            if (on) it.hide(if (set.hideNav) WindowInsets.Type.systemBars() else WindowInsets.Type.statusBars()) else it.show(WindowInsets.Type.systemBars())
        }
    }

    private fun togglePages() {
        val p = pages
        if (p != null) { p.close(); return }
        if (page.stack == null) return
        pages = PagesPanel(frame, page) { v, n, save -> val id = page.stack?.pages?.getOrNull(n)?.id ?: return@PagesPanel; val name = "$savedTitle page ${n + 1}"
            Panel.menu(frame, v, listOf(Choice("PDF", R.drawable.ic_pdf) { export({ listOf(Export.pdf(this, Export.only(it, id, name))) }) { if (save) Export.saveAs(this, it[0]) else Export.share(this, it) } },
                Choice("Image", R.drawable.ic_image) { export({ Export.pictures(this, Export.only(it, id, name)) }) { if (save) Export.gallery(this, it) else Export.share(this, it) } })) }.also {
            it.closed = { pages = null; mark(false) }
            it.open(area)
        }
        mark(true)
    }

    private fun mark(on: Boolean) { pagesButton.background = if (on) Ui.ripple(Ui.oval(0xFFD6D6DA.toInt()), 22 * dp, false) else Ui.ripple(null, 22 * dp, false) }

    // ---------------------------------------------------------------- page styles

    private var style: NoteStyle? = null
    private fun openStyle(anchor: View, cover: Boolean = false) {
        page.finishText(); page.unpick()
        style = NoteStyle(this, frame, page, store, savedTitle, { ask -> if (ask == NoteStyle.PHOTO) ask(photos(1), NoteStyle.PHOTO)
            else ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*")).addCategory(Intent.CATEGORY_OPENABLE), NoteStyle.FILE) },
            { url -> browser = Browser(this, url, { style?.arrived() }, { browser = null }).also { frame.addView(it, FrameLayout.LayoutParams(-1, -1)) } }) { style = null }.also { it.open(anchor, cover) }
    }
    private var browser: Browser? = null

    /** A PDF or picture chosen as a page style. */
    fun takeStyle(uri: android.net.Uri) = kotlin.concurrent.thread {
        val name = runCatching { contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment ?: "My style"
        val f = java.io.File(cacheDir, "chosen.tmp")
        val got = runCatching { contentResolver.openInputStream(uri)!!.use { a -> f.outputStream().use { a.copyTo(it) } }; Styles.add(applicationContext, f, name) }.getOrNull(); f.delete()
        runOnUiThread { if (got != null) style?.arrived() else say("This file can't be used as a page style") }
    }

    /** How this note's pages follow each other, their size and their colour. */
    private fun pageSettings(anchor: View) {
        lateinit var panel: Panel; var all = true
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(22), px(18), px(22), px(16)) }
        box.addView(panelHead("Page settings") { panel }, LinearLayout.LayoutParams(-1, px(28)))
        fun part(name: String, make: (() -> Unit) -> View) {
            box.addView(Look.title(this, name), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(18); bottomMargin = px(10) })
            val holder = FrameLayout(this); box.addView(holder); fun fill() { holder.removeAllViews(); holder.addView(make { fill() }) }; fill()
        }
        val sheets = page.stack != null; fun now() = page.stack!!.pages[page.current]
        if (sheets) {
            part("Scrolling") { again -> Look.directions(this, page.view) { page.setView(it); again() } }
            box.addView(View(this).apply { setBackgroundColor(0xFF454548.toInt()) }, LinearLayout.LayoutParams(-1, px(1)).apply { topMargin = px(18) })
            box.addView(switchRow("All pages", true) { all = it }.apply { setPadding(0, 0, 0, 0) }, LinearLayout.LayoutParams(-1, px(50)))
            part("Page size") { again -> val p = now(); if (p.pdf != null && !Styles.own(p.pdf)) label("This page comes from a PDF and keeps its size", 14f, Ui.SOFT) else {
                val (w, h) = PaperSize.of(p)?.let { (z, side) -> z.shape(side) } ?: (p.mm to p.mm * p.h / PAGE_W); Look.sizes(this, frame, if (p.grow == GROWS) 210.0 else w, if (p.grow == GROWS) 297.0 else h, p.grow == GROWS, { page.makeInfinite(); again() }) { a, b -> page.setSize(a, b, all); again() } } }
        }
        part("Colour") { again -> Look.tints(this, if (sheets) now().tint else page.tint) { page.setTint(it, all); again() } }
        panel = Panel.at(frame, anchor, android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }, 380, over = true, color = Ui.PANEL)
    }

    // ---------------------------------------------------------------- settings

    private val set by lazy { Prefs.get(this) }
    private val toolViews = LinkedHashMap<String, View>()
    /** Puts the tools on the strip in the chosen order. */
    private fun arrange() {
        tray.removeAllViews(); val on = set.tools.takeWhile { it != Prefs.LINE }
        on.forEachIndexed { n, id -> if (id == "colours" && n > 0) tray.addView(divider()); toolViews[id]?.let { tray.addView(it) } }
        for (v in listOf(tail, back, fit, custom, exitFull)) tray.addView(v)
    }
    private lateinit var custom: View
    private fun applySettings() { page.hideStrip = set.hideStrip; page.hideBar = set.hideBar; arrange() }
    private fun settings(at: Int) { page.finishText(); page.unpick(); page.closePad(); SettingsSheet(this, frame, at) { applySettings() } }
    // ---------------------------------------------------------------- a PDF that is only read

    /** The title bar of Samsung's PDF reader, or the usual one. */
    private fun reading(on: Boolean) { reader = on; editing = false; keptAt = 0; if (!::addTo.isInitialized) return; dress() }
    private fun dress() { fun v(x: View, on: Boolean) { x.visibility = if (on) View.VISIBLE else View.GONE }
        v(under, reader); v(editButton, reader && !editing); v(readButton, (!reader || editing) && !narrow); v(fullButton, !narrow); face(); v(plusButton, !reader && !narrow); v(findButton, reader && !editing); v(saveButton, reader && editing); v(addTo, reader && !editing); if (reader) { v(soundButton, false); sides.hush() } else sides.fresh(); title.gravity = if (reader) Gravity.BOTTOM else Gravity.CENTER_VERTICAL }
    /** The study side covers the page; the buttons that belong to the page go away with it. */
    fun studying(on: Boolean) { closeAssist(); for (v in listOf(readButton, plusButton, pagesButton, fullButton, moreButton)) v.visibility = if (on || narrow && (v === readButton || v === fullButton || v === plusButton)) View.GONE else View.VISIBLE; if (!on) { pagesButton.visibility = if (page.stack != null) View.VISIBLE else View.GONE } }
    /** Answering a question on real pages: the sheet that is open, with the question above the toolbar. */
    var answering: String? = null; private set
    private var before: String? = null
    private val slot by lazy { FrameLayout(this).apply { visibility = View.GONE } }
    fun answer(sheet: String, question: View) { slot.removeAllViews(); slot.addView(question, FrameLayout.LayoutParams(-1, -2)); slot.visibility = View.VISIBLE
        if (answering == null) { before = page.note; page.finishText(); page.unpick(); page.save() }; val fresh = answering != sheet; answering = sheet; if (!fresh) return
        if (page.note != sheet) { page.finishText(); page.save(); dock.clear(); page.open(sheet) }; if (page.reading) read(false); if (page.tool == Tool.LASSO || page.tool == Tool.TEXT) { page.tool = Tool.PEN }; applyTools(); lastZoom = page.zoom; refresh() }
    /** The question is done; the sheet stays below until the study side is left. */
    fun answered() { if (answering == null) return; page.finishText(); page.unpick(); page.save(); while (true) (Panel.top(frame) ?: break).close(); pages?.close(); slot.visibility = View.GONE; slot.removeAllViews(); answering = null; refresh() }
    fun backToNote() { answered(); val b = before ?: return; before = null; if (page.note != b && page.note != "" ) store.isSheet(page.note) { s -> if (s && page.note != b) { page.open(b); refresh(); sides.fresh() } } }
    private var picked: ((android.net.Uri) -> Unit)? = null
    /** Lets him choose a file to read from. */
    fun bring(done: (android.net.Uri) -> Unit) { picked = done; ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "image/*", "text/plain", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).addCategory(Intent.CATEGORY_OPENABLE), 18) }
    private var recall: RecallBar? = null
    private var working: View? = null
    /** Shows that something is being worked on, until [idle]. The cross gives it up. */
    fun working(what: String, off: () -> Unit) { idle(); working = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Working"; background = Ui.round(0xF52A2A2D.toInt(), 32 * dp); elevation = 8 * dp; isClickable = true; setPadding(px(18), px(8), px(8), px(8)); addView(android.widget.ProgressBar(context), LinearLayout.LayoutParams(px(26), px(26)).apply { marginEnd = px(14) }); addView(label(what, 15.5f)); addView(iconButton(R.drawable.ic_close, "Stop waiting", Ui.SOFT, 44, 12) { idle(); off() }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = px(10) }); translationY = 90 * dp; animate().translationY(0f).setDuration(260).setInterpolator(Ui.EASE).start() }.also { area.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(22) }) } }
    fun idle() { working?.let { area.removeView(it) }; working = null }
    fun subject() = savedTitle.ifEmpty { "My course" }
    private var heard: (() -> Unit)? = null
    fun microphone(then: () -> Unit) { if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) then() else { heard = then; requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 19) } }
    /** Covers words of a session on the open AI notes. */
    fun recall(note: String, ses: Int, l: List<Quizzer.Veil>) { recall?.end(); if (l.isEmpty()) { say("Nothing to cover here"); return }; read(true); recall = RecallBar(this, store, page, note, ses, l) { recall = null; read(false) }.also { area.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(22) }) } }
    private lateinit var fullButton: View
    private lateinit var moreButton: View
    private fun edit(on: Boolean) { editing = on; read(!on); dress() }
    private fun changed() = reader && page.canUndo && page.edits != keptAt
    private fun saveReader(then: () -> Unit) { val n = page.edits; Export.kept = { keptAt = n; then() }; export({ listOf(Export.pdf(this, it)) }) { Export.saveAs(this, it[0]) } }
    private fun readerMenu(v: View) = Panel.menu(frame, v, listOfNotNull(if (editing) Choice("Insert") { insert(v) } else null, Choice("Page view") { pageView(v) }, Choice("Add to note") { addToNote(v) }, Choice("Save as") { saveReader {} }, if (editing) fingers() else null,
        Choice("Share") { export({ listOf(Export.pdf(this, it)) }) { Export.share(this, it) } }, if (!editing) Choice("Print") { export({ listOf(Export.pdf(this, it, print = true)) }) { Export.print(this, it[0]) } } else null))
    private fun pageView(v: View) = Panel.menu(frame, v, listOf(DOWN to "Vertical", SIDE to "Horizontal", PAIR to "2 pages").map { (k, n) -> Choice(n, checked = page.view == k) { page.setView(k) } })
    private fun fingers() = Choice(if (set.fingers) "Turn off finger drawing" else "Turn on finger drawing") { set.fingers = !set.fingers; page.fingerDraw = set.fingers; say(if (set.fingers) "One finger writes, two fingers scroll" else "Fingers only scroll now") }

    /** As a note of its own, like in Samsung Notes, or behind the pages of a subject that is there already. */
    private fun addToNote(v: View) { page.finishText(); page.save(); val id = page.note
        store.targets { l -> if (page.note != id) return@targets
            Panel.menu(frame, v, listOf(Choice("New note", R.drawable.ic_plus) { store.adopt(id); reading(false); read(false); snack("Added to your notes", "OK") {} }) + l.map { (n, t) -> Choice(t.ifEmpty { "Untitled" }.take(44), R.drawable.ic_notes) { putInto(n, id) } }, above = v === addTo) } }
    private fun putInto(target: String, draft: String) { kotlin.concurrent.thread { val n = store.part(draft, store.allPages(draft).toSet()); runOnUiThread { if (page.note != draft) return@runOnUiThread; page.save(); show(target); var tries = 0
        fun go() { if (page.note != target || tries++ > 100) return; if (!page.loaded) { page.postDelayed(::go, 80); return }
            // New names, so that throwing the draft away leaves these alone.
            val names = n.pages.associate { it.id to java.util.UUID.randomUUID().toString() }; page.take(n.pages.map { Page(names.getValue(it.id), it.h, it.paper, it.tint, it.pdf, it.pdfPage, it.mm, it.grow) }, n.items.map { it.with(page = names[it.page]) }); page.save(); store.dropDrafts(); snack("${n.pages.size} ${if (n.pages.size == 1) "page" else "pages"} added", "Undo") { page.undo() } }
        page.postDelayed(::go, 120) } } }

    /** Goes back to the app the PDF came from. What was written and not saved is asked about first. */
    private fun leaveReader() { page.finishText(); if (!changed()) { gone(); return }
        lateinit var p: Panel; val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(22), px(24), px(14)) }; box.addView(label("Keep what you wrote?", 19f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(12) })
        for ((t, f) in listOf<Pair<String, () -> Unit>>("Add to note" to { addToNote(title) }, "Save as file" to { saveReader { gone() } }, "Don't keep it" to { gone() })) box.addView(label(t, 16f, if (t[0] == 'D') 0xFFFF7D73.toInt() else Ui.TEXT, true).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = t; setPadding(px(10), 0, px(10), 0); background = Ui.ripple(null, 14 * dp); setOnClickListener { p.close(); f() } }, LinearLayout.LayoutParams(-1, px(48)))
        p = Panel.middle(frame, box, 340) }
    private fun gone() { left = true; store.dropDrafts(); if (!moveTaskToBack(true)) finish() }

    override fun onResume() { super.onResume(); page.fingerDraw = set.fingers; if (page.note.isNotEmpty()) { Drift.get(this).front = page.note; drift.run() }; if (left) { left = false; reader = false; leave() }; if (::custom.isInitialized) applySettings(); if (::sounds.isInitialized) sounds.come(); Speech.catchUp(applicationContext); Lecture.catchUp(applicationContext); if (::sides.isInitialized) sides.fresh(); Course.catchUp(applicationContext); if (::faceView.isInitialized) follow() }
    /** Whether this note is open to be written on. */
    fun writingIn(note: String) = hasWindowFocus() && page.note == note

    /** A short message with one thing to do about it. */
    fun snack(text: String, action: String, f: () -> Unit) = snack(text, listOf(action to f))
    fun snack(text: String, actions: List<Pair<String, () -> Unit>>) {
        (area.findViewWithTag<View>("snack"))?.let { area.removeView(it) }
        val v = LinearLayout(this).apply { tag = "snack"; gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xF02F2F32.toInt(), 22 * dp); elevation = 8 * dp; setPadding(px(20), 0, px(8), 0) }
        fun gone() = v.animate().alpha(0f).translationY(20 * dp).setDuration(180).withEndAction { area.removeView(v) }.start()
        v.addView(label(text, 14.5f)); for ((action, f) in actions) v.addView(label(action, 14.5f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = action + " add"; setPadding(px(14), 0, px(14), 0); background = Ui.ripple(null, 18 * dp); setOnClickListener { f(); gone() } }, LinearLayout.LayoutParams(-2, px(36)))
        area.addView(v, FrameLayout.LayoutParams(-2, px(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(28) })
        v.alpha = 0f; v.translationY = 20 * dp; v.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(Ui.EASE).start(); v.postDelayed({ if (v.parent != null) gone() }, if (actions.size > 1) 9000 else 4000)
    }

    // ---------------------------------------------------------------- tool strip

    private fun buildStrip() {
        strip = FrameLayout(this).apply { setBackgroundColor(Ui.STRIP) }
        tray = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), 0, px(12), 0) }
        for ((t, n) in listOf(Tool.TEXT to "Keyboard", Tool.PEN to "Pen", Tool.HIGHLIGHTER to "Highlighter", Tool.ERASER to "Eraser", Tool.LASSO to "Lasso"))
            tools[t] = ToolIcon(this, t).also { v -> v.contentDescription = n; v.setOnClickListener { take(t, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        tray.addView(divider())
        colours = LinearLayout(this).also { tray.addView(it) }
        undo = tool(R.drawable.ic_undo2, "Undo") { page.undo() }
        redo = tool(R.drawable.ic_redo2, "Redo") { page.redo() }
        tools[Tool.TAPE] = ToolIcon(this, Tool.TAPE).also { v -> v.contentDescription = "Tape"; v.setOnClickListener { take(Tool.TAPE, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        tools[Tool.STYLE] = ToolIcon(this, Tool.STYLE).also { v -> v.contentDescription = "Change style"; v.setOnClickListener { take(Tool.STYLE, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        tools[Tool.LASER] = ToolIcon(this, Tool.LASER).also { v -> v.contentDescription = "Laser pointer"; v.setOnClickListener { take(Tool.LASER, v) }; tray.addView(v, LinearLayout.LayoutParams(px(43), px(43))) }
        lock = tool(R.drawable.ic_unlock_page, "Lock canvas") { page.locked = !page.locked; applyTools(); say(if (page.locked) "Canvas locked" else "Canvas unlocked") } as ImageView
        widths = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.also { tray.addView(it) }
        clean = tool(R.drawable.ic_clean, "Clean up handwriting") { if (page.neat.sweep != null) page.neat.close() else tidy(null, Neat.Way.ALIGN) } as ImageView
        helping = tool(R.drawable.ic_help_write, "Handwriting help") { helpPanel(it) } as ImageView
        toText = tool(R.drawable.ic_to_text, "S Pen to text") { kit.toText = !kit.toText; if (kit.toText) page.tool = Tool.PEN; applyTools(); say(if (kit.toText) "Writing turns into text" else "Writing stays as it is") } as ImageView
        padButton = tool(R.drawable.ic_easy_pad, "Easy writing pad") {
            if (page.padOpen) page.closePad() else { if (page.tool == Tool.LASSO || page.tool == Tool.TEXT || page.tool == Tool.LASER) { page.tool = Tool.PEN; applyTools() }; page.openPad() }
        } as ImageView
        shapes = tool(R.drawable.ic_shapes, "Auto-fix shapes") { kit.fixShapes = !kit.fixShapes; applyTools(); say(if (kit.fixShapes) "Shapes are tidied as you draw" else "Shapes stay as you draw them") } as ImageView
        summer = tool(R.drawable.ic_maths, "AI Maths") { findMaths() } as ImageView
        val stars = tool(R.drawable.ic_stars, "Notes assist") { assist(it) }
        tail = divider().also { tray.addView(it) }
        back = tool(R.drawable.ic_return, "Go back to where I was") { page.flyReturn() }
        fit = tool(R.drawable.ic_fit, "See the whole page") { page.flyHome() }
        custom = tool(R.drawable.ic_tune, "Customise toolbar") { settings(SettingsSheet.TOOLBAR) }.apply { alpha = .7f }
        exitFull = tool(R.drawable.ic_full_exit, "Leave full screen") { fullScreen(false) }.apply { visibility = View.GONE }
        strip.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(px(28)); addView(tray, FrameLayout.LayoutParams(-2, -1))
        }, FrameLayout.LayoutParams(-1, -1))
        toolViews.putAll(listOf("text" to tools[Tool.TEXT]!!, "pen" to tools[Tool.PEN]!!, "high" to tools[Tool.HIGHLIGHTER]!!, "eraser" to tools[Tool.ERASER]!!, "lasso" to tools[Tool.LASSO]!!, "colours" to colours, "undo" to undo, "redo" to redo, "tape" to tools[Tool.TAPE]!!,
            "style" to tools[Tool.STYLE]!!, "laser" to tools[Tool.LASER]!!, "lock" to lock, "widths" to widths, "clean" to clean, "help" to helping, "totext" to toText, "pad" to padButton, "shapes" to shapes, "maths" to summer, "ai" to stars))
        arrange(); applyTools()
    }

    private fun tool(res: Int, name: String, click: (View) -> Unit) =
        iconButton(res, name, Ui.TEXT, 43, 11, click).also { tray.addView(it) }

    /** First tap takes the tool, second tap opens its panel. */
    private fun take(t: Tool, v: View) {
        choices.hide(); lent = null
        if (page.tool != t) { page.tool = t; applyTools(); if (t == Tool.STYLE) stylePanel(v, false) } else when (t) {
            Tool.TEXT -> Unit; Tool.LASSO -> lassoPanel(v); Tool.STYLE -> stylePanel(v, false)
            Tool.ERASER -> eraserPanel(v); Tool.LASER -> laserPanel(v); Tool.TAPE -> inserts.tape(v); else -> penPanel(v)
        }
    }

    fun say(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    /** The pen that the colours and thicknesses on the strip belong to. */
    private val inHand get() = if (page.tool == Tool.HIGHLIGHTER) kit.high else kit.pen

    private fun applyTools() {
        if (page.tool != Tool.LASSO && toRead) { toRead = false; kit.lassoBox = wasBox }
        bar?.invalidate(); wheel?.invalidate()
        val pen = inHand
        page.kind = pen.kind; page.color = pen.ink; page.thickness = pen.dp * dp
        page.straight = pen.straight; page.fitText = pen.fit; page.fixShapes = kit.fixShapes
        page.eraserRadius = eraserSizes[kit.eraserSize] * dp
        page.eraseWhole = kit.eraseWhole; page.eraseHighlighterOnly = kit.eraseHighlighterOnly; page.eraseTapeOnly = kit.eraseTapeOnly
        page.tapeColor = kit.tapeColor; page.tapePattern = kit.tapePattern; page.tapeWidth = 2f + kit.tapeSize * .74f; page.tapeStraight = kit.tapeStraight; page.tapeFit = kit.tapeFit
        page.lassoBox = kit.lassoBox; page.lassoPartly = kit.lassoPartly; page.styleColor = kit.styleColor; page.styleSize = kit.styleSize
        page.textColor = kit.textColor; page.textSize = kit.textSize
        page.laser.style = kit.laserStyle; page.laser.rainbow = kit.laserRainbow; page.laser.color = kit.laserColor
        for ((t, v) in tools) { v.tip = kit.pen.tip; v.show(t == page.tool, when (t) { Tool.PEN -> kit.pen.color; Tool.HIGHLIGHTER -> kit.high.color; Tool.LASER -> kit.laserColor; Tool.STYLE -> kit.styleColor; else -> Color.WHITE }) }
        fun lit(v: ImageView, on: Boolean) { v.background = if (on) Ui.ripple(Ui.oval(0xFF505052.toInt()), px(17).toFloat()).let { android.graphics.drawable.InsetDrawable(it, px(5)) } else Ui.ripple(null, px(21).toFloat()); v.setPadding(px(11), px(11), px(11), px(11)) }
        lock.setImageResource(if (page.locked) R.drawable.ic_lock_page else R.drawable.ic_unlock_page); lit(lock, page.locked); lit(shapes, kit.fixShapes); lit(padButton, page.padOpen)
        lit(clean, page.neat.sweep != null); lit(helping, kit.help); lit(toText, kit.toText); lit(summer, page.maths.state != MathsFind.State.OFF || solver.let { it != null && ::dock.isInitialized && dock.open === it })
        page.neat.let { it.guide = kit.helpGuide; it.align = kit.helpAlign; it.shape = kit.helpShape; it.text = kit.toText }; Reader.tongue = kit.tongue

        val writing = page.tool == Tool.PEN || page.tool == Tool.HIGHLIGHTER
        colours.removeAllViews()
        // The colour buttons serve whatever is in hand: a pen, the keyboard or Change style.
        val now = when (page.tool) { Tool.TEXT -> kit.textColor; Tool.STYLE -> kit.styleColor; Tool.PEN, Tool.HIGHLIGHTER -> pen.color; else -> null }
        fun same(a: Int, b: Int) = (a xor b) and 0xFFFFFF == 0
        fun give(c: Int) = when (page.tool) { Tool.TEXT -> { kit.textColor = c; page.textColor = c; page.styleText() }; Tool.STYLE -> kit.styleColor = c; else -> inHand.color = c }
        val lit = if (now == null) -1 else if (same(kit.slots[kit.slotAt], now)) kit.slotAt else kit.slots.indexOfFirst { same(it, now) }
        kit.slots.forEachIndexed { i, c -> colours.addView(ColorDot(this, c, 10.5f, i == lit, 0).apply {
            contentDescription = "Colour ${i + 1}"
            setOnClickListener {
                if (i == lit) { pickColour(colours, kit.slots[i]) { kit.slots[i] = it; give(it) }; return@setOnClickListener }
                if (now == null) page.tool = Tool.PEN
                kit.slotAt = i; give(kit.slots[i]); applyTools()
            }
        }, LinearLayout.LayoutParams(px(36), px(43))) }

        widths.removeAllViews()
        if (page.tool == Tool.TEXT) for ((n, by) in listOf("Smaller text" to -4, "Larger text" to 4)) widths.addView(label("A", if (by < 0) 13f else 20f, bold = true).apply {
            gravity = Gravity.CENTER; contentDescription = n; background = Ui.ripple(null, px(19).toFloat()); springy()
            setOnClickListener { kit.textSize = (kit.textSize + by).coerceIn(12, 96); applyTools(); page.styleText() }
        }, LinearLayout.LayoutParams(px(38), px(43)))
        val eraser = page.tool == Tool.ERASER
        val sizes = if (page.tool == Tool.HIGHLIGHTER) kit.highSizes else kit.penSizes
        if (page.tool != Tool.TEXT) for (i in if (eraser) 0..3 else 0..1) widths.addView(SizeIcon(this, if (eraser) 3f + i * 2.6f else (1f + sizes[i] * if (page.tool == Tool.HIGHLIGHTER) .075f else .11f).coerceAtMost(12f), if (eraser) i == kit.eraserSize else writing && sizes[i] == pen.size, eraser).apply {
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
    private fun penPanel(anchor: View, startSaved: Boolean = false) {
        bar?.animate()?.alpha(0f)?.setDuration(120)?.start()
        val high = page.tool == Tool.HIGHLIGHTER
        val set = if (high) kit.highs else kit.pens
        var listing = startSaved; var deleting = false
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, px(12)) }
        val below = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var rack: PenRack
        lateinit var fill: () -> Unit
        val list = iconButton(R.drawable.ic_pen_star, "Saved pens", Ui.TEXT, 40, 8) { listing = !listing; deleting = false; fill() }
        val star = iconButton(R.drawable.ic_star, "Save this pen", Ui.TEXT, 40, 9) {}
        val dots = iconButton(R.drawable.ic_more, "Saved pens menu", Ui.TEXT, 36, 8) { v -> Panel.menu(frame, v, listOf(Choice("Add") { keepPen(); deleting = false; fill() }, Choice("Delete") { deleting = true; fill() })) }
        fun starred() { val on = kit.favourites.any { it.text() == inHand.text() }; star.setImageResource(if (on) R.drawable.ic_star_on else R.drawable.ic_star); star.imageTintList = android.content.res.ColorStateList.valueOf(if (on) 0xFFFFAE00.toInt() else Ui.TEXT) }
        fun changed() { applyTools(); rack.invalidate(); starred() }
        star.setOnClickListener { val now = inHand.text(); if (!kit.favourites.removeIf { it.text() == now }) keepPen(); kit.save(); starred() }

        val rest = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun options() {
            rest.removeAllViews()
            val pen = inHand; val type = pen.lined
            var glass: Slider? = null
            rest.addView(Slider(this, pen.size) { pen.size = it; changed() }.apply { contentDescription = "Thickness" }, LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(17) })
            if (pen.clear) rest.addView(Slider(this, pen.opacity, pen.color) { pen.opacity = it; changed() }.apply { contentDescription = "Opacity"; glass = this }, LinearLayout.LayoutParams(-1, px(46)))
            if (type) rest.addView(Pills(this, intArrayOf(SOLID, TAPERED, DASHED, DOTTED), pen.line, rough = pen.tip == PENCIL) { pen.line = it; changed() }.apply { contentDescription = "Line type" },
                LinearLayout.LayoutParams(-1, px(32)).apply { topMargin = px(7); marginStart = px(24); marginEnd = px(24) })
            rest.addView(switchRow("Straighten lines", pen.straight) { pen.straight = it; starred() }, LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(if (type) 11 else 0) })
            if (high) rest.addView(switchRow("Adjust thickness to text", pen.fit) { pen.fit = it; starred() }, LinearLayout.LayoutParams(-1, px(50)))
            rest.addView(ColourPager(this, pen.color, kit.recent.toList(), { pen.color = it; kit.used(it); changed(); glass?.tone(it) }, drop = { panel.close(); ColourPicker.pick(this, frame) { pen.color = it; kit.used(it); applyTools() } }) {
                panel.close(); pickColour(anchor, pen.color) { pen.color = it }
            }, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(if (type) 8 else 6) })
            starred()
        }
        fun settings() {
            rack = PenRack(this, set, if (high) kit.highAt else kit.penAt) { if (high) kit.highAt = it else kit.penAt = it; applyTools(); options() }
            below.addView(rack, LinearLayout.LayoutParams(-1, px(97))); below.addView(rest); options()
        }

        fun favourites() {
            // Saved pens stand five to a row, and a plus after the last one keeps the pen in hand.
            val all: List<Pen?> = kit.favourites.toList() + null
            for (row in all.chunked(5)) below.addView(FrameLayout(this).apply {
                val pens = row.map { it ?: Pen(-1, 0, 1) }.let { g -> g + List(5 - g.size) { Pen(-1, 0, 1) } }
                addView(PenRack(context, pens, -1, allUp = true) { i -> row.getOrNull(i)?.let { f ->
                    if (deleting) { kit.favourites.remove(f); kit.save(); if (kit.favourites.isEmpty()) deleting = false; post { fill() } } else { use(f); panel.close() } } }, FrameLayout.LayoutParams(-1, -1))
                fun mid(i: Int) = px(52 + 49.2f * i)
                val plus = row.indexOf(null)
                if (plus >= 0) addView(iconButton(R.drawable.ic_plus, "Add this pen", Ui.TEXT, 40, 11) { keepPen(); fill() }.apply { background = Ui.ripple(Ui.oval(0xFF59595B.toInt()), 20 * dp) }, FrameLayout.LayoutParams(px(40), px(40), Gravity.BOTTOM).apply { marginStart = mid(plus) - px(20); bottomMargin = px(12) })
                if (deleting) for (i in row.indices) if (row[i] != null) addView(label("–", 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER; includeFontPadding = false; background = Ui.oval(0xFFE5342B.toInt()) }, FrameLayout.LayoutParams(px(18), px(18)).apply { marginStart = mid(i) - px(20); topMargin = px(18) })
            }, LinearLayout.LayoutParams(-1, px(113)))
        }

        fill = {
            below.removeAllViews()
            if (listing) favourites() else settings()
            star.visibility = if (listing) View.GONE else View.VISIBLE; dots.visibility = if (listing) View.VISIBLE else View.GONE
            list.background = if (listing) Ui.ripple(Ui.oval(0xFF58585A.toInt()), 20 * dp) else Ui.ripple(null, 20 * dp); list.setPadding(px(8), px(8), px(8), px(8))
            box.minimumHeight = if (listing) px(358) else 0
        }

        val top = FrameLayout(this)
        top.addView(LinearLayout(this).apply { addView(list); addView(star) }, FrameLayout.LayoutParams(-2, px(40), Gravity.CENTER_VERTICAL).apply { marginStart = px(17) })
        top.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; addView(dots); addView(iconButton(R.drawable.ic_shrink, "Shrink panel", Ui.TEXT, 40, 9) { panel.close(); shrink(true) })
            addView(closeButton { panel }, LinearLayout.LayoutParams(px(26), px(26)).apply { marginStart = px(9) })
        }, FrameLayout.LayoutParams(-2, px(40), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = px(24) })
        box.addView(top, LinearLayout.LayoutParams(-1, px(58)))
        box.addView(below); fill()
        panel = Panel.at(frame, anchor, android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }, 300) { bar?.animate()?.alpha(1f)?.setDuration(160)?.start() }
    }

    /** Saves the pen in hand among the favourites, unless it is there already. */
    private fun keepPen() { val now = inHand.text(); if (kit.favourites.none { it.text() == now }) { kit.favourites.add(Pen.of(now)); kit.save() } }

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
        pager = ColourPager(this, kit.laserColor, kit.recent.toList(), { kit.laserColor = it; kit.laserRainbow = false; applyTools(); fill() }, drop = { panel.close(); ColourPicker.pick(this, frame) { kit.laserColor = it; kit.laserRainbow = false; applyTools() } }) { panel.close(); pickColour(anchor, kit.laserColor) { kit.laserColor = it; kit.laserRainbow = false } }
        box.addView(pager, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(9) })
        panel = Panel.at(frame, anchor, box, 300)
    }

    private fun panelHead(name: String, panel: () -> Panel) = FrameLayout(this).apply {
        addView(label(name, 17f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL)); addView(closeButton(panel), FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END))
    }

    /** Colour and thickness for what is already written: the selection, or whatever the pen then touches. */
    private fun stylePanel(anchor: View, chosen: Boolean) {
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(17), 0, px(12)) }
        box.addView(panelHead("Change style") { panel }, LinearLayout.LayoutParams(-1, px(26)).apply { marginStart = px(24); marginEnd = px(24) })
        fun colour(c: Int) { kit.styleColor = c; kit.used(c); if (chosen) { styled = c; page.stylePicked(styled, sized) }; applyTools() }
        styled = null; sized = null
        box.addView(Slider(this, kit.styleSize) { kit.styleSize = it; if (chosen) { sized = it; page.stylePicked(styled, sized) }; applyTools() }.apply { contentDescription = "Thickness" }, LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(24) })
        box.addView(ColourPager(this, kit.styleColor, kit.recent.toList(), { colour(it) }, start = if (kit.recent.isEmpty()) 1 else 0, drop = { panel.close(); ColourPicker.pick(this, frame) { colour(it); page.keepStyle() } }) {
            panel.close(); pickColour(colours, kit.styleColor) { colour(it); page.keepStyle() }
        }, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(6) })
        val at = IntArray(2); page.getLocationInWindow(at)
        // What is being restyled stays in view.
        val keep = if (chosen && page.picked.isNotEmpty()) page.bounds().apply { offset(at[0].toFloat(), at[1].toFloat()) } else null
        panel = Panel.at(frame, anchor, box, 300, clear = keep) { page.keepStyle() }
    }
    private var styled: Int? = null
    private var sized: Int? = null

    private fun lassoPanel(anchor: View) {
        lateinit var panel: Panel
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(17), 0, px(10)) }
        box.addView(panelHead("Selection mode") { panel }, LinearLayout.LayoutParams(-1, px(26)).apply { marginStart = px(24); marginEnd = px(24); bottomMargin = px(12) })
        val radios = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() { radios.removeAllViews(); for ((b, n) in listOf(false to "Lasso", true to "Rectangle")) radios.addView(radio(n + " selection", kit.lassoBox == b, n) { kit.lassoBox = b; applyTools(); fill() }, LinearLayout.LayoutParams(-1, px(48)).apply { marginStart = px(24); marginEnd = px(24) }) }
        fill(); box.addView(radios)
        box.addView(switchRow("Include partly selected", kit.lassoPartly) { kit.lassoPartly = it }, LinearLayout.LayoutParams(-1, px(52)))
        panel = Panel.at(frame, anchor, box, 300)
    }

    private fun radio(name: String, on: Boolean, shown: String = name, f: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; contentDescription = name; background = Ui.ripple(null, 14 * dp)
        addView(Radio(this@MainActivity, on), LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(5); marginEnd = px(20) })
        addView(label(shown, 15.5f)); setOnClickListener { f() }
    }

    /** Straightens handwriting or turns it into text: the whole page, or what was selected. */
    private fun tidy(some: List<com.aakash.infinitenotes.core.Item>?, way: Neat.Way) {
        choices.hide(); page.closePad(); page.finishText(); page.unpick(); closeAssist(); page.maths.close(); if (!page.neat.open(way, some)) say("No handwriting here")
        applyTools()
    }

    private fun helpPanel(anchor: View) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(14), 0, px(10)) }; lateinit var panel: Panel
        box.addView(FrameLayout(this).apply { addView(label("Handwriting help", 17f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL)); addView(closeButton { panel }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END)) }, LinearLayout.LayoutParams(-1, px(42)).apply { marginStart = px(24); marginEnd = px(24) })
        box.addView(switchRow("Smart guideline", kit.helpGuide) { kit.helpGuide = it }, LinearLayout.LayoutParams(-1, px(50)))
        box.addView(switchRow("Align letters", kit.helpAlign) { kit.helpAlign = it }, LinearLayout.LayoutParams(-1, px(50)))
        box.addView(switchRow("Fix letter shapes", kit.helpShape) { kit.helpShape = it }, LinearLayout.LayoutParams(-1, px(50)))
        box.addView(View(this).apply { setBackgroundColor(0xFF4A4A4D.toInt()) }, LinearLayout.LayoutParams(-1, px(1)).apply { marginStart = px(24); marginEnd = px(24) })
        val now = label(Reader.TONGUES[kit.tongue] ?: "", 15f, 0xFF8DB1FF.toInt(), true)
        box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Writing language"; setPadding(px(24), 0, px(24), 0); background = Ui.ripple(null, 14 * dp); addView(label("Language", 15.5f), LinearLayout.LayoutParams(0, -2, 1f)); addView(now)
            setOnClickListener { v -> Panel.menu(frame, v, Reader.TONGUES.map { (t, n) -> Choice(n, checked = t == kit.tongue) { kit.tongue = t; now.text = n; applyTools(); Thread { if (!Reader.fetched()) { runOnUiThread { say("Getting $n, 20 MB, only once") }; Reader.fetch() } }.start() } }) } }, LinearLayout.LayoutParams(-1, px(52)))
        panel = Panel.at(frame, anchor, box, 300)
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
        val tapes = Toggle(this, kit.eraseTapeOnly) { kit.eraseTapeOnly = it; applyTools() }
        box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Erase tape only"; addView(label("Erase tape only", 15f), LinearLayout.LayoutParams(0, -2, 1f)); addView(tapes); setOnClickListener { tapes.flip() } }, LinearLayout.LayoutParams(-1, px(50)))
        box.addView(View(this).apply { setBackgroundColor(0xFF4A4A4D.toInt()) }, LinearLayout.LayoutParams(-1, px(1)))
        box.addView(label("Erase all handwriting", 17f, bold = true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 20 * dp); setOnClickListener { panel.close(); sure(frame, "Erase all handwriting on this page?", "Erase") { page.eraseAll() } } }, LinearLayout.LayoutParams(-1, px(58)))
        panel = Panel.at(frame, anchor, box, 300)
    }

    private fun refresh() {
        if (!::fit.isInitialized) return
        val sheets = page.stack != null
        val z = page.zoom
        if (page.loaded && kotlin.math.abs(z / lastZoom - 1) > 1e-6) {
            if (sheets) { if (kotlin.math.abs(z - 1) < .004) pill.hide() else pill.show("${Math.round(z * 100)}%", stay = true) } else pill.show(page.depth(), stay = false)
        }
        lastZoom = z; wheel?.invalidate()
        pagesButton.visibility = if (sheets && (sides.desk == null || answering != null)) View.VISIBLE else View.GONE
        back.visibility = if (sheets) View.GONE else View.VISIBLE
        fit.visibility = back.visibility; tail.visibility = back.visibility
        pages?.refresh(); tellWhere(); nudge()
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
        var tip = PEN
        init { springy() }
        fun show(on: Boolean, color: Int) { this.on = on; this.color = color; isSelected = on; invalidate() }
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            if (on) { p.style = Paint.Style.FILL; p.color = 0xFF505052.toInt(); c.drawCircle(m, height / 2f, 16.5f * dp, p) }
            if (t == Tool.TEXT || t == Tool.LASSO || t == Tool.TAPE) {
                val d = context.getDrawable(if (t == Tool.TEXT) R.drawable.ic_keyboard else if (t == Tool.TAPE) R.drawable.ic_tape else R.drawable.ic_lasso)!!.mutate(); d.setTint(0xFFEDEDED.toInt()); val r = (10.5f * dp).toInt()
                d.setBounds(m.toInt() - r, height / 2 - r, m.toInt() + r, height / 2 + r); d.draw(c); return
            }
            if (t == Tool.STYLE) {
                p.typeface = Ui.medium; p.textSize = 19 * dp; p.textAlign = Paint.Align.CENTER; val y = height / 2f + 6.8f * dp
                p.style = Paint.Style.STROKE; p.strokeWidth = 4.2f * dp; p.color = Color.WHITE; c.drawText("A", m, y, p); p.strokeWidth = 2f * dp; p.color = Ui.STRIP; c.drawText("A", m, y, p)
                p.style = Paint.Style.FILL; p.color = color; c.drawText("A", m, y, p); return
            }
            c.save(); c.translate(m, height / 2f); c.rotate(45f); c.scale(dp, dp)
            fun shape(fill: Int, vararg q: Float) {
                path.reset(); path.moveTo(q[0], q[1]); for (i in 2 until q.size step 2) path.lineTo(q[i], q[i + 1]); path.close()
                if (fill != 0) { p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p) }
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.WHITE; c.drawPath(path, p)
            }
            when (t) {
                Tool.PEN -> if (tip == FOUNTAIN || tip == CALLIGRAPHY) {
                    val e = if (tip == FOUNTAIN) .3f else 1.5f
                    shape(color, -2.9f, -11f, 2.9f, -11f, 2.9f, -2f, -2.9f, -2f); shape(0, -2.9f, -2f, 2.9f, -2f, 4f, 3f, e, 10.5f, -e, 10.5f, -4f, 3f)
                    p.strokeWidth = 1.1f; c.drawLine(0f, 9.5f, 0f, 4.5f, p); c.drawCircle(0f, 3.4f, .9f, p)
                } else if (tip == BRUSH) {
                    shape(color, -2.7f, -11f, 2.7f, -11f, 2.7f, .5f, -2.7f, .5f)
                    path.reset(); path.moveTo(-2.7f, .5f); path.cubicTo(-5f, 4f, -2.6f, 7f, -1f, 10.8f); path.cubicTo(3f, 9f, 5f, 4f, 2.7f, .5f); path.close(); c.drawPath(path, p)
                } else { shape(color, -3.2f, -10f, 3.2f, -10f, 3.2f, 2.5f, -3.2f, 2.5f); shape(0, -3.2f, 2.5f, 3.2f, 2.5f, .6f, 10f, -.6f, 10f) }
                Tool.HIGHLIGHTER -> { shape(color, -4f, -10f, 4f, -10f, 4f, 2f, -4f, 2f); shape(0, -4f, 2f, 4f, 2f, 2.4f, 6f, -2.4f, 6f); shape(0, -2.4f, 6f, 2.4f, 6f, 2.4f, 8.5f, -2.4f, 10.5f) }
                Tool.LASER -> { shape(color, -4.2f, -3.5f, 4.2f, -3.5f, 4.2f, 9.5f, -4.2f, 9.5f); shape(0, -4.2f, -3.5f, 4.2f, -3.5f, 2.6f, -7f, -2.6f, -7f)
                    p.color = Color.WHITE; p.strokeWidth = 1.4f; c.drawLine(0f, -9.6f, 0f, -11.6f, p); c.drawLine(-2.6f, -9.2f, -3.8f, -10.8f, p); c.drawLine(2.6f, -9.2f, 3.8f, -10.8f, p) }
                Tool.TEXT, Tool.LASSO, Tool.STYLE, Tool.TAPE -> Unit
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
