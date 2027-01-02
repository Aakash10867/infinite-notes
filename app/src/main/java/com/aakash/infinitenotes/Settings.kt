package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aakash.infinitenotes.core.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Everything chosen on the settings screen. */
class Prefs private constructor(c: Context) {
    private val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun put(f: android.content.SharedPreferences.Editor.() -> Unit) = p.edit().apply(f).apply()

    // What a new note looks like.
    var view get() = p.getInt("view", DOWN).let { if (it == ENDLESS) DOWN else it }; set(v) = put { val e = endless; putInt("view", v); putBoolean("endless", e) }
    var wide get() = p.getFloat("wide", 210f).toDouble(); set(v) = put { putFloat("wide", v.toFloat()) }
    var tall get() = p.getFloat("tall", 297f).toDouble(); set(v) = put { putFloat("tall", v.toFloat()) }
    var paper get() = p.getInt("paper", Papers.LINED); set(v) = put { putInt("paper", v) }
    var tint get() = p.getInt("tint", -1); set(v) = put { putInt("tint", v) }
    /** New notes start with an infinite page. */
    var endless get() = p.getBoolean("endless", p.getInt("view", DOWN) == ENDLESS); set(v) = put { putBoolean("endless", v) }
    fun newPage(): Page = UUID.randomUUID().toString().let { if (endless) Page(it, 2 * A4_H, paper, tint, grow = GROWS) else Page(it, PaperSize.height(wide, tall), paper, tint, mm = wide) }

    var quick get() = p.getBoolean("quick", true); set(v) = put { putBoolean("quick", v) }
    var hideStrip get() = p.getBoolean("hideStrip", false); set(v) = put { putBoolean("hideStrip", v) }
    var hideBar get() = p.getBoolean("hideBar", false); set(v) = put { putBoolean("hideBar", v) }
    var blockBack get() = p.getBoolean("blockBack", false); set(v) = put { putBoolean("blockBack", v) }
    /** Notes are made while a lecture is being recorded. */
    var lecture get() = p.getBoolean("lecture", true); set(v) = put { putBoolean("lecture", v) }
    var language: String get() = p.getString("language", "Hindi")!!; set(v) = put { putString("language", v) }
    /** The paper that lecture notes are set on; -1 for the same as the note. */
    /** One finger writes, two move the page. */
    var fingers get() = p.getBoolean("fingers", false); set(v) = put { putBoolean("fingers", v) }
    /** Lecture notes go onto the note's own pages, not into its AI notes. */
    var lectureHere get() = p.getBoolean("lectureHere", false); set(v) = put { putBoolean("lectureHere", v) }
    var lecturePaper get() = p.getInt("lecturePaper", -1); set(v) = put { putInt("lecturePaper", v) }
    var hideNav get() = p.getBoolean("hideNav", true); set(v) = put { putBoolean("hideNav", v) }

    /** The tools in their order; those after [LINE] are off the toolbar. */
    var tools: List<String>
        get() { val l = (p.getString("tools", null) ?: return TOOLS.keys.toList() + LINE).split(",").filter { it == LINE || it in TOOLS }.distinct(); val new = TOOLS.keys.filter { it !in l }
            // Tools that came with a newer version stand next to their usual neighbour.
            val all = TOOLS.keys.toList()
            return l.toMutableList().apply { for (t in new) { var k = all.indexOf(t) - 1; while (k >= 0 && (indexOf(all[k]).let { it < 0 || it > indexOf(LINE) && LINE in this })) k--; add(if (k >= 0) indexOf(all[k]) + 1 else indexOf(LINE).coerceAtLeast(0), t) } } }
        set(v) = put { putString("tools", v.joinToString(",")) }
    fun resetTools() = put { remove("tools") }

    companion object {
        const val LINE = "-"
        val TOOLS = linkedMapOf("text" to ("Keyboard" to R.drawable.ic_keyboard), "pen" to ("Pen" to R.drawable.ic_pen), "high" to ("Highlighter" to R.drawable.ic_highlighter), "eraser" to ("Eraser" to R.drawable.ic_eraser),
            "lasso" to ("Lasso" to R.drawable.ic_lasso), "colours" to ("Colours" to R.drawable.ic_palette), "undo" to ("Undo" to R.drawable.ic_undo2), "redo" to ("Redo" to R.drawable.ic_redo2), "tape" to ("Tape" to R.drawable.ic_tape), "style" to ("Change style" to R.drawable.ic_style),
            "laser" to ("Laser pointer" to R.drawable.ic_laser), "lock" to ("Lock canvas" to R.drawable.ic_lock_page), "widths" to ("Pen thickness" to R.drawable.ic_widths), "clean" to ("Clean up handwriting" to R.drawable.ic_clean), "help" to ("Handwriting help" to R.drawable.ic_help_write), "totext" to ("S Pen to text" to R.drawable.ic_to_text), "pad" to ("Easy writing pad" to R.drawable.ic_easy_pad), "shapes" to ("Auto-fix shapes" to R.drawable.ic_shapes), "maths" to ("AI Maths" to R.drawable.ic_maths), "ai" to ("Notes assist" to R.drawable.ic_stars))
        @SuppressLint("StaticFieldLeak") private var one: Prefs? = null
        fun get(c: Context) = one ?: Prefs(c.applicationContext).also { one = it }
    }
}

/** Pictures to choose a page's look from, shared by the settings screen and a note's Page settings. */
object Look {
    private const val ON = 0xFF6C9BFF.toInt()
    private const val OFF = 0xFFB4B4B8.toInt()

    /** A picture with a name under it, blue when chosen. */
    @SuppressLint("ViewConstructor")
    private class Tile(c: Context, private val on: Boolean, private val draw: Tile.(Canvas, Paint, Int) -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        override fun onDraw(c: Canvas) {
            val r = 14 * dp; p.style = Paint.Style.FILL; p.color = if (on) 0xFF2C3A58.toInt() else 0xFF3A3A3D.toInt(); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            if (on) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * dp; p.color = 0xFF3E7BFA.toInt(); c.drawRoundRect(dp, dp, width - dp, height - dp, r - dp, r - dp, p) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.7f * dp; p.color = if (on) ON else OFF
            draw(c, p, if (on) ON else OFF)
        }
        /** A sheet with a hint of writing on it. */
        fun sheet(c: Canvas, p: Paint, l: Float, t: Float, r: Float, b: Float, lines: Int = 0) {
            c.drawRoundRect(l, t, r, b, 2.5f * dp, 2.5f * dp, p); val a = p.alpha; p.alpha = a / 2
            for (n in 1..lines) c.drawLine(l + 5 * dp, t + n * 6 * dp, r - (if (n % 3 == 0) 13 else 5) * dp, t + n * 6 * dp, p); p.alpha = a
        }
    }
    private fun named(c: Context, tile: View, name: String, on: Boolean, high: Int, f: () -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = name; isSelected = on; springy(.95f); setOnClickListener { f() }
        addView(tile, LinearLayout.LayoutParams(-1, px(high))); addView(c.label(name, 12.5f, if (on) Ui.TEXT else Ui.SOFT).apply { gravity = Gravity.CENTER; maxLines = 1 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })
    }
    private fun row(c: Context, all: List<View>, n: Int) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL
        for ((k, part) in all.chunked(n).withIndex()) addView(LinearLayout(c).apply { for (i in 0 until n) addView(part.getOrNull(i) ?: View(c), LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = px(9) }) }, LinearLayout.LayoutParams(-1, -2).apply { if (k > 0) topMargin = px(12) }) }

    fun directions(c: Context, now: Int, pick: (Int) -> Unit): View = row(c, listOf(DOWN to "Vertical", SIDE to "Horizontal", PAIR to "2 pages").map { (v, name) ->
        named(c, Tile(c, now == v) { k, p, _ ->
            val x = width / 2f; val y = height / 2f; val w = 13 * dp; val h = 18 * dp; val far = height + 10 * dp
            when (v) {
                DOWN -> { sheet(k, p, x - w, y - h, x + w, y + h, 4); p.alpha = 120; sheet(k, p, x - w, -10 * dp, x + w, y - h - 5 * dp); sheet(k, p, x - w, y + h + 5 * dp, x + w, far) }
                SIDE -> { sheet(k, p, x - w, y - h, x + w, y + h, 4); p.alpha = 120; k.save(); k.clipRect(4 * dp, 0f, width - 4 * dp, height.toFloat()); sheet(k, p, -30 * dp, y - h, x - w - 5 * dp, y + h); sheet(k, p, x + w + 5 * dp, y - h, width + 30 * dp, y + h); k.restore() }
                PAIR -> { val q = w * .9f; sheet(k, p, x - 2 * q, y - h, x - 1 * dp, y + h, 4); sheet(k, p, x + 1 * dp, y - h, x + 2 * q, y + h, 4) }
                else -> Unit
            }
        }, name, now == v, 74) { pick(v) }
    }, 3)

    /** Paper sizes drawn to scale, a switch to lay them on their side, and a size of your own. */
    fun sizes(c: Context, host: FrameLayout, wide: Double, tall: Double, endless: Boolean, forever: () -> Unit, pick: (Double, Double) -> Unit): View {
        val mine = if (endless) null else PaperSize.of(Page("", PaperSize.height(wide, tall), mm = wide)); val own1 = !endless && mine == null; val side = mine?.second ?: (wide > tall)
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun shape(w: Double, h: Double, on: Boolean) = Tile(c, on) { k, p, col ->
            val f = (min(54f / h, 54f / w) * .62 * (max(w, h) / 297.0).coerceIn(.72, 1.55)).toFloat() * dp; val a = (w * f / 2).toFloat(); val b = (h * f / 2).toFloat(); val x = width / 2f; val y = height / 2f
            p.style = Paint.Style.FILL; p.color = col; p.alpha = 50; k.drawRoundRect(x - a, y - b, x + a, y + b, 2.5f * dp, 2.5f * dp, p); p.alpha = 255; p.style = Paint.Style.STROKE; k.drawRoundRect(x - a, y - b, x + a, y + b, 2.5f * dp, 2.5f * dp, p)
        }
        val tiles = PaperSize.all.map { z -> val on = mine?.first === z; val lie = if (z.name.startsWith("Slide") && !on) true else side; val (w, h) = z.shape(lie); named(c, shape(w, h, on), z.name, on, 74) { pick(w, h) } }
        val own = named(c, if (own1) shape(wide, tall, true) else Tile(c, false) { k, p, _ -> val x = width / 2f; val y = height / 2f; k.drawLine(x - 8 * dp, y, x + 8 * dp, y, p); k.drawLine(x, y - 8 * dp, x, y + 8 * dp, p) }, if (own1) "${Math.round(wide)}×${Math.round(tall)}" else "Your size", own1, 74) { askSize(host, wide, tall, pick) }
        own.contentDescription = "Your size"
        // A sheet whose sides run on and on.
        val on = named(c, Tile(c, endless) { k, p, col -> val x = width / 2f; val w = 13 * dp; val t = 12 * dp; val b = height - 4 * dp
            p.style = Paint.Style.FILL; p.color = col; p.alpha = 50; k.drawRect(x - w, t, x + w, b, p); p.alpha = 255; p.style = Paint.Style.STROKE
            k.drawLine(x - w, t, x + w, t, p); k.drawLine(x - w, t, x - w, b, p); k.drawLine(x + w, t, x + w, b, p); val m = height / 2f + 2 * dp
            k.drawLine(x, m - 11 * dp, x, m + 11 * dp, p); k.drawLine(x, m + 11 * dp, x - 5 * dp, m + 6 * dp, p); k.drawLine(x, m + 11 * dp, x + 5 * dp, m + 6 * dp, p)
        }, "Infinite", endless, 74, forever)
        box.addView(row(c, listOf(tiles[0], on) + tiles.drop(1) + own, 4))
        if (!endless && wide != tall) box.addView(switch(c, "Turn sideways", side) { pick(tall, wide) }, LinearLayout.LayoutParams(-1, c.dpx(46)).apply { topMargin = c.dpx(4) })
        return box
    }

    private fun askSize(host: FrameLayout, w: Double, h: Double, pick: (Double, Double) -> Unit) {
        val c = host.context; val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(22), px(24), px(12)) }
        box.addView(c.label("Your size, in mm", 19f, bold = true)); val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        fun field(v: Double, name: String) = EditText(c).apply { setText("${Math.round(v)}"); setTextColor(Ui.TEXT); textSize = 19f; isSingleLine = true; gravity = Gravity.CENTER; contentDescription = name; inputType = InputType.TYPE_CLASS_NUMBER; setSelectAllOnFocus(true); backgroundTintList = ColorStateList.valueOf(ON) }
        val a = field(w, "Width"); val b = field(h, "Height")
        row.addView(a, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(c.label("×", 19f, Ui.SOFT).apply { setPadding(px(14), 0, px(14), 0) }); row.addView(b, LinearLayout.LayoutParams(0, -2, 1f)); box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dpx(12) })
        lateinit var panel: Panel; val keys = c.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        val foot = LinearLayout(c); for ((n, ok) in listOf("Cancel" to false, "Done" to true)) foot.addView(c.label(n, 16f, bold = true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 20 * dp); setOnClickListener {
            keys.hideSoftInputFromWindow(a.windowToken, 0); panel.close(); val x = a.text.toString().toDoubleOrNull(); val y = b.text.toString().toDoubleOrNull(); if (ok && x != null && y != null) { val q = x.coerceIn(40.0, 1200.0); pick(q, y.coerceIn(q / 5, q * 5)) } } }, LinearLayout.LayoutParams(0, c.dpx(48), 1f))
        box.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dpx(10) })
        panel = Panel.middle(host, box, 340, high = true); a.requestFocus(); a.postDelayed({ keys.showSoftInput(a, 0) }, 120)
    }

    /** Samsung's 18 page colours in three rows. */
    fun tints(c: Context, now: Int, pick: (Int) -> Unit): View = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL
        for (r in 0..2) addView(LinearLayout(c).apply { clipToOutline = true; background = Ui.round(0, 10 * dp); for (i in 0..5) { val t = Papers.tints[r * 6 + i]
            addView(FrameLayout(c).apply { setBackgroundColor(t); contentDescription = "Page colour ${r * 6 + i + 1}"; setOnClickListener { pick(t) }
                if (t == now) addView(ImageView(c).apply { setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(if (Papers.dark(t)) Color.WHITE else INK) }, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, px(46), 1f)) } }, LinearLayout.LayoutParams(-1, -2).apply { if (r > 0) topMargin = px(10) }) }

    fun Context.dpx(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()
    fun switch(c: Context, text: String, on: Boolean, set: (Boolean) -> Unit): View { val t = Toggle(c, on, set); return LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = text; addView(c.label(text, 16f), LinearLayout.LayoutParams(0, -2, 1f)); addView(t); setOnClickListener { t.flip() } } }
    fun title(c: Context, t: String) = c.label(t, 13.5f, Ui.SOFT, true)
}

/** The settings screen: a card over the app, with pages that slide in and out. */
class SettingsSheet(private val act: Activity, private val host: FrameLayout, private val start: Int = HOME, private val changed: () -> Unit) {
    private val set = Prefs.get(act)
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    private val stage = FrameLayout(act)
    private lateinit var panel: Panel
    private var at = start
    private var template = false
    private var tab = 0
    /** What the server said about each service, once it has. */
    private var state: Map<Service, Ai.State>? = null

    init {
        val h = min(780f, (host.height - host.paddingTop - host.paddingBottom) / dp - 40)
        val box = FrameLayout(act).apply { addView(stage, FrameLayout.LayoutParams(-1, px(h))) }
        panel = Panel.middle(host, box, 460) { if (now === this) now = null }; now = this; show(start, 0)
    }

    /** One page back; false when this is where it started. */
    private fun up(): Boolean { if (at == start) return false; show(HOME, -1); return true }

    private fun show(what: Int, way: Int) {
        at = what
        val old = stage.getChildAt(stage.childCount - 1)
        val page = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF111113.toInt()); isClickable = true }
        val head = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(if (what == start) 26 else 12), px(10), px(14), 0) }
        if (what != start) head.addView(act.iconButton(R.drawable.ic_back, "Back in settings", Ui.TEXT) { up() })
        head.addView(act.label(when (what) { STYLE -> "New notes"; TOOLBAR -> "Toolbar"; AI -> "AI"; PEOPLE -> "People"; SYNC -> "Sync"; else -> "Settings" }, 21f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        if (what == TOOLBAR) head.addView(act.label("Reset", 15f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = "Reset"; background = Ui.ripple(Ui.round(0xFF3A3A3D.toInt(), 18 * dp), 18 * dp); setOnClickListener { set.resetTools(); changed(); show(TOOLBAR, 0) } }, LinearLayout.LayoutParams(px(76), px(36)).apply { marginEnd = px(8) })
        if (what == start) head.addView(act.iconButton(R.drawable.ic_close, "Close settings", Ui.TEXT, 40, 11) { panel.close() })
        page.addView(head, LinearLayout.LayoutParams(-1, px(66)))
        when (what) { STYLE -> style(page); TOOLBAR -> toolbar(page); AI -> ai(page); PEOPLE -> people(page); SYNC -> sync(page); else -> home(page) }
        stage.addView(page, FrameLayout.LayoutParams(-1, -1))
        if (way == 0) { old?.let(stage::removeView); return }
        val w = stage.width.toFloat()
        page.translationX = w * way; page.animate().translationX(0f).setDuration(300).setInterpolator(Ui.EASE).start()
        old?.animate()?.translationX(-w * way * .3f)?.setDuration(300)?.setInterpolator(Ui.EASE)?.withEndAction { stage.removeView(old) }?.start()
    }

    private fun card(into: LinearLayout, title: String?, vararg rows: View) {
        if (title != null) into.addView(Look.title(act, title), LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(14); topMargin = px(18); bottomMargin = px(8) })
        into.addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = Ui.round(0xFF232325.toInt(), 24 * dp); clipToOutline = true
            rows.forEachIndexed { n, r -> if (n > 0) addView(View(act).apply { setBackgroundColor(0xFF3A3A3C.toInt()) }, LinearLayout.LayoutParams(-1, px(1)).apply { marginStart = px(20); marginEnd = px(20) }); addView(r) } }, LinearLayout.LayoutParams(-1, -2).apply { if (title == null) topMargin = px(12) })
    }
    private fun link(name: String, icon: Int, to: Int) = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = name; setPadding(px(20), 0, px(16), 0); minimumHeight = px(60); background = Ui.ripple(null, 0f); setOnClickListener { show(to, 1) }
        addView(ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(16) })
        addView(act.label(name, 16.5f), LinearLayout.LayoutParams(0, -2, 1f)); addView(ImageView(act).apply { setImageResource(R.drawable.ic_back); rotation = 180f; imageTintList = ColorStateList.valueOf(Ui.SOFT) }, LinearLayout.LayoutParams(px(18), px(18))) }
    private fun flip(name: String, on: Boolean, f: (Boolean) -> Unit) = Look.switch(act, name, on) { f(it); changed() }.apply { setPadding(px(20), 0, px(20), 0); minimumHeight = px(58) }
    private fun pick(name: String, now: String, all: List<Choice>) = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = name; setPadding(px(20), 0, px(20), 0); minimumHeight = px(58); background = Ui.ripple(null, 0f)
        addView(act.label(name, 16.5f), LinearLayout.LayoutParams(0, -2, 1f)); val v = act.label(now, 15f, 0xFF8DB1FF.toInt()); addView(v); setOnClickListener { Panel.menu(host, v, all) } }
    private fun body(page: LinearLayout): LinearLayout { val l = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), 0, px(14), px(24)) }
        page.addView(ScrollView(act).apply { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(20)); addView(l) }, LinearLayout.LayoutParams(-1, 0, 1f)); return l }

    private fun home(page: LinearLayout) {
        val l = body(page)
        card(l, null, link("New notes", R.drawable.ic_paper, STYLE), link("Toolbar", R.drawable.ic_tune, TOOLBAR), link("AI", R.drawable.ic_stars, AI), link("People", R.drawable.ic_people, PEOPLE), link("Sync", R.drawable.ic_cloud, SYNC))
        card(l, "Pages", flip("Hide strip between pages", set.hideStrip) { set.hideStrip = it }, flip("Hide scroll bar while editing", set.hideBar) { set.hideBar = it })
        card(l, "Controls", flip("S Pen quick tools", set.quick) { set.quick = it }, flip("Block Back button while editing", set.blockBack) { set.blockBack = it }, flip("Hide navigation bar in full screen", set.hideNav) { set.hideNav = it })
    }

    /** Who is signed in here, and who is connected. */
    private fun people(page: LinearLayout) { val l = body(page); fun fill() { if (at != PEOPLE) return; l.removeAllViews(); Together(act, host).people(l, { t, rows -> card(l, t, *rows) }, ::fill) }; fill() }

    /** His notes on all his devices, through his own Google Drive. */
    private fun sync(page: LinearLayout) { val l = body(page); val d = Drift.get(act); Sync.start(act); var used: Long? = null
        fun say(t: String) = android.widget.Toast.makeText(act, t, android.widget.Toast.LENGTH_LONG).show()
        fun allow() = Together(act, host).signed { Permit.ask(act) { t -> if (t == null) d.start(Net.mail ?: Net.me ?: "") else if (t.isNotEmpty()) say(t); if (at == SYNC) show(SYNC, 0) } }
        val cloud = CloudView(act, R.drawable.ic_cloud, Ui.TEXT, 0xFF3A3A3D.toInt(), 4f).apply { setPadding(px(30), px(30), px(30), px(30)) }; val word = act.label("", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER; contentDescription = "Sync state" }
        l.addView(cloud, LinearLayout.LayoutParams(px(120), px(120)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(10) }); l.addView(word, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12); bottomMargin = px(10) })
        card(l, null, flip("Google Drive", d.on) { on -> if (on) allow() else { d.stop(); show(SYNC, 0) } })
        val size = act.label("", 15f, Ui.SOFT); val again = act.label("", 16.5f)
        fun row(name: TextView, end: View?, f: (() -> Unit)?) = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), 0, px(20), 0); minimumHeight = px(58); addView(name, LinearLayout.LayoutParams(0, -2, 1f)); end?.let { addView(it) }; if (f != null) { background = Ui.ripple(null, 0f); setOnClickListener { f() } } }
        if (d.on) card(l, null, flip("Books only on Wi-Fi", d.wifiOnly) { d.wifiOnly = it }, row(act.label("Space used", 16.5f), size, null), row(again, null) { if (d.state == Drift.State.OUT) allow() else { d.come(); d.send() } })
        fun fill() { val p = d.part; cloud.part = when { !d.on -> null; p >= 0 -> p; d.state == Drift.State.BUSY -> -1f; else -> null }; cloud.icon(if (d.state == Drift.State.OFFLINE || d.state == Drift.State.OUT) R.drawable.ic_cloud_off else R.drawable.ic_cloud); cloud.tint(if (!d.on) Ui.SOFT else if (d.state == Drift.State.OUT || d.state == Drift.State.FULL) 0xFFFF8A34.toInt() else Ui.TEXT)
            word.text = when { !d.on -> "Your notes on all your devices"; d.state == Drift.State.OUT -> "Google needs your OK again"; d.state == Drift.State.FULL -> "Your Google Drive is full"; d.state == Drift.State.OFFLINE -> "Waiting for internet"
                p >= 0 -> "${(p * 100).toInt()}%"; d.state == Drift.State.BUSY -> "Syncing"; d.waiting > 0 && d.wifiOnly -> "${d.waiting} ${if (d.waiting == 1) "book waits" else "books wait"} for Wi-Fi"; d.last > 0 -> "Up to date, " + android.text.format.DateUtils.getRelativeTimeSpanString(d.last, System.currentTimeMillis(), 60_000).toString().lowercase(); else -> "Syncing" }
            again.text = if (d.state == Drift.State.OUT) "Allow again" else "Sync now"; size.text = used?.let { android.text.format.Formatter.formatShortFileSize(act, it) } ?: "…" }
        fill(); if (d.on) d.used { used = it; fill() }
        val ear: () -> Unit = { fill() }; l.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener { override fun onViewAttachedToWindow(v: View) { d.ears.add(ear) }; override fun onViewDetachedFromWindow(v: View) { d.ears.remove(ear) } }) }

    // ---- the AI services, and how much of the free allowance is used today

    private fun ai(page: LinearLayout) {
        val l = body(page); var trouble: String? = null; var asking = true
        fun fill() {
            l.removeAllViews()
            card(l, null, *Service.entries.map { service(it, asking) }.toTypedArray())
            trouble?.let { l.addView(act.label(it, 14f, 0xFFFF8A7E.toInt()).apply { contentDescription = "AI trouble" }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = px(14); topMargin = px(12) }) }
            card(l, "Recordings", flip("Lecture notes", set.lecture) { set.lecture = it }, flip("Put them in AI notes", !set.lectureHere) { set.lectureHere = !it }, pick("Pages for them", LECTURE.first { it.first == set.lecturePaper || it.first == -1 }.second.let { if (set.lecturePaper < 0) "Same as the note" else Papers.name(set.lecturePaper) }, LECTURE.map { (v, n) -> Choice(n, checked = v == set.lecturePaper) { set.lecturePaper = v; fill() } }))
            val used = Ai.used(act).filter { it.second > 0 }.sortedByDescending { it.second.toFloat() / Ladder.limits(it.first).second }
            if (used.isNotEmpty()) card(l, "Used today", *used.map { (m, n) -> meter(m, n, Ladder.limits(m).second) }.toTypedArray())
        }
        fill()
        kotlin.concurrent.thread {
            val got = runCatching { Ai.status(act.applicationContext) }
            act.runOnUiThread { asking = false; state = got.getOrNull(); trouble = got.exceptionOrNull()?.let { if (it is Trouble) it.message else "No internet" }; if (at == AI) fill() }
        }
    }

    private fun service(s: Service, asking: Boolean): View {
        val (word, tone) = when (state?.get(s)) { Ai.State.GOOD -> "Ready" to 0xFF5CC46B.toInt(); Ai.State.WRONG -> "Wrong key" to 0xFFFF6B5E.toInt(); Ai.State.MISSING -> "No key" to 0xFFFF8A34.toInt(); else -> (if (asking) "Checking" else "Unknown") to Ui.SOFT }
        return LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "${s.label}: $word"; setPadding(px(20), 0, px(18), 0); minimumHeight = px(66)
            addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label(s.label, 16.5f)); addView(act.label(s.job, 13f, Ui.SOFT)) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(act).apply { background = Ui.oval(tone) }, LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(8) })
            addView(act.label(word, 14.5f)) }
    }

    /** How much of a model's free day is gone. */
    private fun meter(m: String, n: Int, most: Int) = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(12), px(20), px(14))
        val part = (n / most.toFloat()).coerceIn(0f, 1f)
        addView(LinearLayout(act).apply { addView(act.label(m.removePrefix("gemini-").removeSuffix("-preview"), 14.5f), LinearLayout.LayoutParams(0, -2, 1f)); addView(act.label("$n / $most", 13.5f, Ui.SOFT)) })
        addView(LinearLayout(act).apply { background = Ui.round(0xFF3F3F42.toInt(), 3 * dp); clipToOutline = true
            addView(View(act).apply { setBackgroundColor(if (part < .8f) 0xFF3E7BFA.toInt() else 0xFFFF8A34.toInt()) }, LinearLayout.LayoutParams(0, -1, part.coerceAtLeast(.012f))); addView(View(act), LinearLayout.LayoutParams(0, -1, 1f - part.coerceIn(0f, .988f))) }, LinearLayout.LayoutParams(-1, px(6)).apply { topMargin = px(8) }) }

    // ---- what new notes look like

    private fun style(page: LinearLayout) {
        val room = FrameLayout(act); page.addView(room, LinearLayout.LayoutParams(-1, 0, 1f))
        val tabs = LinearLayout(act).apply { background = Ui.round(0xFF38383A.toInt(), 25 * dp); setPadding(px(4), px(4), px(4), px(4)) }
        fun fill() {
            val was = ((room.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? ScrollView)?.scrollY ?: 0
            room.removeAllViews(); val inner = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }; room.addView(inner, FrameLayout.LayoutParams(-1, -1))
            if (template) templates(inner) else {
                val l = body(inner)
                fun part(t: String, v: View) { card(l, t, FrameLayout(act).apply { setPadding(px(14), px(14), px(14), px(14)); addView(v) }) }
                part("Scrolling", Look.directions(act, set.view) { set.view = it; fill() })
                part("Page size", Look.sizes(act, host, set.wide, set.tall, set.endless, { set.endless = true; fill() }) { w, h -> set.endless = false; set.wide = w; set.tall = h; fill() })
                part("Colour", Look.tints(act, set.tint) { set.tint = it; fill() })
                (inner.getChildAt(0) as ScrollView).post { (inner.getChildAt(0) as ScrollView).scrollTo(0, was) }
            }
            tabs.removeAllViews()
            for ((n, t) in listOf("Page" to false, "Template" to true)) tabs.addView(act.label(n, 14.5f, if (t == template) Ui.TEXT else Ui.SOFT, true).apply { gravity = Gravity.CENTER; contentDescription = "$n tab"; background = if (t == template) Ui.round(0xFF5A5A5D.toInt(), 21 * dp) else null
                setOnClickListener { if (t != template) { template = t; fill() } } }, LinearLayout.LayoutParams(px(112), px(42)))
        }
        fill(); page.addView(tabs, LinearLayout.LayoutParams(-2, px(50)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = px(8); bottomMargin = px(14) })
    }

    private fun templates(into: LinearLayout) {
        val names = LinearLayout(act).apply { setPadding(px(10), 0, px(10), 0) }; val rail = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(names) }; into.addView(rail, LinearLayout.LayoutParams(-1, px(44)))
        val l = body(into)
        fun fill() {
            names.removeAllViews(); Templates.groups.forEachIndexed { n, (t, _) -> names.addView(act.label(t, 15.5f, if (n == tab) Ui.TEXT else Ui.SOFT, n == tab).apply { gravity = Gravity.CENTER; contentDescription = "Tab $t"; setPadding(px(15), 0, px(15), 0); background = if (n == tab) Ui.round(0xFF38383A.toInt(), 20 * dp) else null; setOnClickListener { tab = n; fill() } }, LinearLayout.LayoutParams(-2, px(40))) }
            l.removeAllViews(); (l.parent as ScrollView).scrollTo(0, 0); val grid = GridLayout(act).apply { columnCount = 3; setPadding(0, px(12), 0, 0) }
            for (id in Templates.groups[tab].second) grid.addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = Papers.name(id); springy(.95f)
                addView(Sample(id), LinearLayout.LayoutParams(px(104), px(147))); addView(act.label(Papers.name(id), 13f, if (id == set.paper) Ui.TEXT else Ui.SOFT).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2 }, LinearLayout.LayoutParams(-1, px(38)).apply { topMargin = px(7) })
                setOnClickListener { set.paper = id; val y = (l.parent as ScrollView).scrollY; fill(); l.post { (l.parent as ScrollView).scrollTo(0, y) } } }, GridLayout.LayoutParams().apply { width = px(144); height = -2; bottomMargin = px(8) })
            l.addView(grid)
        }
        fill()
    }

    @SuppressLint("ViewConstructor")
    private inner class Sample(private val id: Int) : View(act) {
        private var done: Bitmap? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        override fun onDraw(c: Canvas) {
            val m = 4 * dp; val b = done ?: still(width - 2 * m, height - 2 * m) { k -> val s = k.width / PAGE_W.toFloat(); Papers.draw(k, Page("", k.height / s.toDouble(), id, set.tint, mm = set.wide), 0f, 0f, s, p) }.also { done = it }
            c.drawBitmap(b, m, m, null)
            if (id == set.paper) { p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = 2.4f * dp; c.drawRoundRect(1.5f * dp, 1.5f * dp, width - 1.5f * dp, height - 1.5f * dp, 5 * dp, 5 * dp, p); p.style = Paint.Style.FILL }
        }
    }

    // ---- the toolbar

    private class Row(val v: LinearLayout) : RecyclerView.ViewHolder(v)

    /** Drag a tool to move it; below the line it leaves the toolbar. The toolbar behind changes as you go. */
    @SuppressLint("ClickableViewAccessibility", "NotifyDataSetChanged")
    private fun toolbar(page: LinearLayout) {
        val list = set.tools.toMutableList()
        val view = RecyclerView(act).apply { layoutManager = LinearLayoutManager(act); setPadding(px(14), px(4), px(14), px(20)); clipToPadding = false; contentDescription = "Tools" }
        lateinit var drag: ItemTouchHelper
        val rows = object : RecyclerView.Adapter<Row>() {
            override fun getItemCount() = list.size
            override fun getItemViewType(n: Int) = if (list[n] == Prefs.LINE) 1 else 0
            override fun onCreateViewHolder(p: ViewGroup, t: Int) = Row(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; layoutParams = RecyclerView.LayoutParams(-1, px(if (t == 1) 46 else 54)).apply { bottomMargin = px(5) } })
            override fun onBindViewHolder(h: Row, n: Int) {
                val v = h.v; v.removeAllViews(); val id = list[n]
                if (id == Prefs.LINE) {
                    val bar = { v.addView(View(act).apply { setBackgroundColor(0xFF55555A.toInt()) }, LinearLayout.LayoutParams(0, px(1), 1f)) }
                    bar(); v.addView(act.label("Drag below to remove", 13.5f, Ui.SOFT, true).apply { setPadding(px(14), 0, px(14), 0) }); bar(); return }
                val (name, icon) = Prefs.TOOLS[id]!!; val off = n > list.indexOf(Prefs.LINE)
                v.background = Ui.round(0xFF232325.toInt(), 17 * dp); v.contentDescription = "$name row"; v.setPadding(px(18), 0, px(6), 0); v.alpha = if (off) .5f else 1f
                v.addView(ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(18) })
                v.addView(act.label(name, 16f), LinearLayout.LayoutParams(0, -2, 1f))
                v.addView(ImageView(act).apply { setImageResource(R.drawable.ic_grip); imageTintList = ColorStateList.valueOf(Ui.SOFT); contentDescription = "Drag $name"; setPadding(px(13), px(13), px(13), px(13))
                    setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) { view.parent.requestDisallowInterceptTouchEvent(true); drag.startDrag(h) }; true } }, LinearLayout.LayoutParams(px(48), px(48)))
            }
        }
        drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun getDragDirs(r: RecyclerView, h: RecyclerView.ViewHolder) = if (h.itemViewType == 1) 0 else super.getDragDirs(r, h)
            override fun onMove(r: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
                val from = a.bindingAdapterPosition; val to = b.bindingAdapterPosition; if (from < 0 || to < 0) return false
                list.add(to, list.removeAt(from)); rows.notifyItemMoved(from, to); set.tools = list; changed()
                a.itemView.alpha = if (to > list.indexOf(Prefs.LINE)) .5f else 1f; return true
            }
            override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) = Unit
            override fun onSelectedChanged(h: RecyclerView.ViewHolder?, s: Int) { super.onSelectedChanged(h, s); h?.itemView?.apply { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); animate().scaleX(1.03f).scaleY(1.03f).setDuration(140).start() } }
            override fun clearView(r: RecyclerView, h: RecyclerView.ViewHolder) { super.clearView(r, h); h.itemView.animate().scaleX(1f).scaleY(1f).setDuration(160).start() }
        })
        view.adapter = rows; drag.attachToRecyclerView(view); page.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    companion object {
        private val LECTURE = listOf(-1 to "Same as the note", Papers.LINED to "Lined", 15 to "Grid", 18 to "Dot", Papers.BLANK to "Blank")
        const val HOME = 0; const val STYLE = 1; const val TOOLBAR = 2; const val AI = 3; const val PEOPLE = 4; const val SYNC = 5
        @SuppressLint("StaticFieldLeak") private var now: SettingsSheet? = null
        /** The Back button goes one page back inside the settings before it closes them. */
        fun back(top: Panel): Boolean { val s = now ?: return false; return s.panel === top && s.up() }
    }
}
