package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import com.aakash.infinitenotes.core.Graph
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Tex
import kotlin.concurrent.thread

/** The window for a page's problems: goes from one to the next, and each is found as it was left. */
@SuppressLint("ViewConstructor")
class MathsPanel(private val act: MainActivity, private val host: FrameLayout, private val page: PageView, private val closed: () -> Unit) : LinearLayout(act), Side {
    override val sideName get() = "AI Maths"; override val sideIcon get() = R.drawable.ic_maths; override val sideWide get() = minOf(px(440), (host.width * .62f).toInt())
    private val views = HashMap<Sum, SumView>(); private val stage = FrameLayout(act); private var now: SumView? = null; private val field = EditText(act)
    private val bar = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, px(12), px(8)) }
    private val count = act.label("", 14.5f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; minWidth = px(58) }
    private fun arrow(icon: Int, name: String, by: Int) = act.iconButton(icon, name, 0xFFD8D8DC.toInt(), 38, 9) { step(by) }.apply { background = Ui.ripple(null, 19 * dp) }
    private val pager = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xFF26262A.toInt(), 19 * dp); addView(arrow(R.drawable.ic_before, "Problem before", -1)); addView(count); addView(arrow(R.drawable.ic_after, "Next problem", 1)) }
    private val all = act.label("Solve all", 14.5f, 0xFFA9C4FF.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = "Solve all problems"; setPadding(px(14), 0, px(14), 0); background = Ui.ripple(Ui.round(0xFF26262A.toInt(), 19 * dp), 19 * dp); setOnClickListener { if (queue.isEmpty()) solveAll() else { queue.clear(); refresh() } } }
    private val queue = ArrayDeque<Sum>()

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF171717.toInt()); isClickable = true; elevation = 10 * dp; contentDescription = "Maths panel"
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), 0, px(8), 0); addView(ImageView(act).apply { setImageResource(R.drawable.ic_maths); imageTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, LayoutParams(px(21), px(21)).apply { marginEnd = px(10) })
            addView(act.label("AI Maths", 17f, bold = true), LayoutParams(0, -2, 1f)); sideButtons(act, this@MathsPanel, "Close maths") { act.dock.drop(this@MathsPanel) } }, LayoutParams(-1, px(56)))
        bar.addView(pager, LayoutParams(-2, px(38))); bar.addView(act.iconButton(R.drawable.ic_plus, "Add a problem", 0xFFD8D8DC.toInt(), 38, 9) { page.maths.add() }.apply { background = Ui.ripple(Ui.round(0xFF26262A.toInt(), 19 * dp), 19 * dp) }, LayoutParams(px(38), px(38)).apply { marginStart = px(8) }); bar.addView(View(act), LayoutParams(0, 1, 1f)); bar.addView(all, LayoutParams(-2, px(38)))
        addView(bar, LayoutParams(-1, -2)); addView(stage, LayoutParams(-1, 0, 1f)); question()
        if (Build.VERSION.SDK_INT >= 30) viewTreeObserver.addOnGlobalLayoutListener { val i = host.rootWindowInsets ?: return@addOnGlobalLayoutListener; val k = (i.getInsets(WindowInsets.Type.ime()).bottom - i.getInsets(WindowInsets.Type.systemBars()).bottom).coerceAtLeast(0); if (paddingBottom != k) setPadding(0, 0, 0, k) }
    }
    override fun sideGone() { queue.clear(); page.maths.leave(); closed() }
    /** Its own problems are outlined again, even if another page was looked at meanwhile. */
    override fun sideShown() { now?.let { page.maths.focus(it.sum) }; refresh() }
    override fun sideBack() = now?.back() == true

    private fun view(s: Sum) = views.getOrPut(s) { SumView(act, host, page, s, sideWide) { idle(s) }.also { stage.addView(it, FrameLayout.LayoutParams(-1, -1)); it.visibility = View.GONE } }
    /** Shows a problem; the way it slides in tells whether it stands before or after the last one. */
    fun show(s: Sum) {
        val was = now; val v = view(s); if (v !== was) { was?.back(); val way = if (was == null) 0 else if (page.maths.sums.indexOf(s) > page.maths.sums.indexOf(was.sum)) 1 else -1; now = v; v.visibility = View.VISIBLE; v.animate().cancel(); v.translationX = way * px(70).toFloat(); v.alpha = if (way == 0) 1f else 0f; v.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(Ui.EASE).start()
            was?.let { it.animate().cancel(); it.visibility = View.GONE } }
        v.begin(); page.maths.reveal(s, 0f); refresh()
    }
    private fun step(by: Int) { val l = page.maths.sums; val n = l.indexOf(now?.sum); if (l.size > 1 && n >= 0) page.maths.choose(l[(n + by + l.size) % l.size]) }
    fun refresh() { val l = page.maths.sums; val n = l.indexOf(now?.sum); count.text = "${n + 1} of ${l.size}"; count.contentDescription = count.text; pager.visibility = if (l.size > 1 && n >= 0) View.VISIBLE else View.GONE
        val left = l.count { !it.solved && !it.busy }; all.visibility = if (queue.isNotEmpty() || l.size > 1 && left > 1) View.VISIBLE else View.GONE; all.text = if (queue.isEmpty()) "Solve all" else "Stop" }

    /** One after the other, so that a page full of them does not use up the minute's share at once. */
    fun solveAll() { queue.clear(); queue.addAll(page.maths.sums.filter { !it.solved && !it.busy }); if (now?.sum?.busy != true) next(); refresh() }
    private fun next() { while (queue.isNotEmpty()) { val s = queue.removeFirst(); val v = view(s); v.begin(); if (v.auto()) break }; refresh() }
    private fun idle(s: Sum) { act.dock.ready(this); if (queue.isNotEmpty()) next() else refresh() }

    private fun question() {
        field.apply { hint = "Ask about it"; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 16f; background = null; contentDescription = "Maths question"; maxLines = 4; imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT; setHorizontallyScrolling(false); setPadding(px(18), px(10), px(4), px(10)); setOnEditorActionListener { _, _, _ -> send(); true } }
        addView(LinearLayout(act).apply { setPadding(px(10), px(6), px(10), px(12)); addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xFF2A2A2D.toInt(), 24 * dp); addView(field, LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_up, "Send maths question", Ui.TEXT, 40, 9) { send() }.apply { background = Ui.ripple(Ui.oval(Neat.BLUE), 20 * dp) }, LayoutParams(px(38), px(38)).apply { setMargins(px(4), px(5), px(5), px(5)) }) }, LayoutParams(-1, -2)) }, LayoutParams(-1, -2))
    }
    private fun send() { val q = field.text.toString().trim(); if (q.isEmpty()) return; if (now?.ask(q) == true) { field.setText(""); act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) } }
}

/** One problem: how it was read, with a way to put every symbol right, and all that was worked out about it. */
@SuppressLint("ViewConstructor")
class SumView(private val act: MainActivity, private val host: FrameLayout, private val page: PageView, val sum: Sum, private val wide: Int, private val idle: () -> Unit) : LinearLayout(act) {
    private val solver = Solver(act.applicationContext); private val views = LessonView(act, {}, {}, {}, {}, {}); private val shot: Bitmap? = page.maths.shot(sum)
    private val body = LinearLayout(act).apply { orientation = VERTICAL; setPadding(0, 0, 0, px(24)) }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(18)); addView(body) }
    private val read = LinearLayout(act).apply { orientation = VERTICAL; background = Ui.round(0xFF212124.toInt(), 18 * dp); setPadding(px(6), px(8), px(6), px(8)) }
    private val fix = LinearLayout(act).apply { orientation = VERTICAL; visibility = View.GONE }
    private val chips = LinearLayout(act).apply { setPadding(px(14), px(12), px(14), px(4)) }
    private val answers = LinearLayout(act).apply { orientation = VERTICAL }

    private var kind get() = sum.kind; set(k) { sum.kind = k }
    private val rows get() = sum.rows
    private val formulas = HashMap<Int, EquationView>()
    /** The line being changed, or -1. */
    private var line = -1
    private var busy get() = sum.busy; set(b) { sum.busy = b }
    private val past get() = sum.found.filter { it.job != "GRAPH" && it.job != "PRACTICE" }.map { (if (it.x.isEmpty()) it.title else "${it.title} ${it.x}") to it.raw }
    private fun changed() = page.maths.changed(sum)
    /** Answers arrive even while this view is out of sight. */
    private fun main(f: () -> Unit) = act.runOnUiThread { if (!act.isDestroyed) f() }

    init { orientation = VERTICAL; body.addView(read, LayoutParams(-1, -2).apply { setMargins(px(12), 0, px(12), 0) }); body.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LayoutParams(-1, -2)); body.addView(answers, LayoutParams(-1, -2)); addView(scroll, LayoutParams(-1, 0, 1f)) }
    private var begun = false
    fun begin() { if (begun) return; begun = true; if (sum.read) { paint(); offer(); for (f in sum.found) put(f, false) } else look() }
    /** Back closes the keys first. */
    fun back(): Boolean { if (line < 0) return false; select(-1); return true }
    /** What "Solve all" does here. False when there is nothing to start. */
    fun auto(): Boolean { if (busy) return false; val j = if (sum.read) solver.plain(kind) else return false; if (j == null || sum.solved || rows.all { it.text.isBlank() }) return false; run(j); return busy }

    // ---------------------------------------------------------------- what was read

    private fun picture() = ImageView(act).apply { if (shot != null) setImageBitmap(shot); adjustViewBounds = true; maxHeight = px(104); scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.round(-1, 12 * dp); clipToOutline = true; contentDescription = "The place on the page"; setOnClickListener { if (shot != null) Viewer.show(host, shot) } }
    private fun look() { read.removeAllViews(); chips.removeAllViews(); read.addView(picture(), LayoutParams(-1, -2).apply { setMargins(px(6), px(2), px(6), px(8)) }); read.addView(shimmer(), LayoutParams(-1, px(70))); val p = shot ?: return
        thread(name = "read maths") { val got = runCatching { solver.find(p) }; main {
            got.onSuccess { l -> if (l.isEmpty()) { took(Tex.Problem("equation", listOf(Tex.Row(intArrayOf(0, 0, 1000, 1000), "", emptyMap(), false)))); select(0) } else took(Tex.Problem(if (l.size == 1) l[0].kind else if (l.any { "word" in it.kind }) "words" else l[0].kind, l.flatMap { it.rows })) }
                .onFailure { android.util.Log.e("AI", "read maths", it); read.removeViewAt(1); read.addView(sorry(it) { look() }) } } } }
    private fun took(p: Tex.Problem) { kind = p.kind; rows.clear(); rows.addAll(p.rows); sum.read = true; paint(); offer(); changed() }

    /** The picture of what was written, and under it the same in print. */
    private fun paint() {
        read.removeAllViews(); formulas.clear(); (fix.parent as? ViewGroup)?.removeView(fix); read.addView(picture(), LayoutParams(-1, -2).apply { setMargins(px(6), px(2), px(6), px(6)) })
        rows.forEachIndexed { n, r ->
            if (r.words) read.addView(act.label("", 15.5f).apply { text = Maths.rich(r.text, textSize, Ui.TEXT, (wide - px(56)).toFloat()); setLineSpacing(0f, 1.18f); setPadding(px(10), px(5), px(10), px(5)); contentDescription = "Read line ${n + 1}"; background = Ui.ripple(null, 10 * dp); setOnClickListener { type(n) } })
            else { val v = EquationView(act, wide - px(36)) { k -> tap(n, k) }; formulas[n] = v; v.contentDescription = "Formula ${n + 1}"; v.show(Tex.Edit(r.text, -1, true), r.doubt.keys, false); read.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(v) }, LayoutParams(-1, -2)) } }
        read.addView(fix); if (rows.none { it.words }) read.addView(act.label(if (rows.any { it.doubt.isNotEmpty() }) "Orange: not sure. Tap a symbol to change it" else "Tap a symbol to change it", 12.5f, 0xFF85858B.toInt()).apply { tag = "tip"; setPadding(px(10), px(3), px(10), px(3)) })
    }

    // ---- putting it right

    private fun tap(n: Int, k: Int) { val v = formulas[n] ?: return; val again = line == n && v.edit.on == k && !v.edit.after; if (line >= 0 && line != n) formulas[line]?.let { it.show(Tex.Edit(it.edit.tex, -1, true), rows[line].doubt.keys, false) }; line = n; set(Tex.Edit(v.edit.tex, k, again)) }
    private fun select(n: Int) { formulas[line]?.let { it.show(Tex.Edit(it.edit.tex, -1, true), rows[line].doubt.keys, false) }; line = n; if (n < 0) { fix.visibility = View.GONE; read.findViewWithTag<View>("tip")?.visibility = View.VISIBLE } else { keys = true; val v = formulas[n] ?: return; set(Tex.Edit(v.edit.tex, v.edit.pieces.size - 1, true)) } }
    private var keys = false; private var pen = false
    private fun set(e: Tex.Edit) { val n = line; val v = formulas[n] ?: return; val r = rows[n]
        if (e.tex != r.text) { rows[n] = Tex.Row(r.box, e.tex, r.doubt.filterKeys { k -> e.pieces.any { it.text == k } }, false); undo.add(n to r); offer(); changed() }
        v.show(e, rows[n].doubt.keys, true); tools(e) }
    private val undo = ArrayList<Pair<Int, Tex.Row>>()

    /** Look-alikes for one tap, then the keyboard, the pen and the bin. */
    private fun tools(e: Tex.Edit) {
        fix.removeAllViews(); fix.visibility = View.VISIBLE; read.findViewWithTag<View>("tip")?.visibility = View.GONE; val n = line
        val t = e.piece?.text; val like = if (e.after || t == null || t == Tex.HOLE) emptyList() else Tex.alike(t, rows[n].doubt[t] ?: emptyList())
        if (like.isNotEmpty()) fix.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(act).apply { setPadding(px(6), px(4), px(6), px(2)); contentDescription = "Look-alikes"
            for (x in like) addView(FrameLayout(act).apply { contentDescription = "Change to $x"; background = Ui.ripple(Ui.round(0xFF33415F.toInt(), 13 * dp), 13 * dp); springy(.94f); val a = Maths.art(x, 21 * dp, Color.WHITE); addView(object : View(act) { override fun onDraw(c: android.graphics.Canvas) { a?.let { c.save(); val k = minOf(1f, (height - 8 * dp) / it.intrinsicHeight); c.translate((width - it.intrinsicWidth * k) / 2, (height - it.intrinsicHeight * k) / 2); c.scale(k, k); Maths.paint(it, c); c.restore() } } }, FrameLayout.LayoutParams(-1, -1)); setOnClickListener { set(Tex.put(formulas[n]!!.edit, x)); keep() } }, LayoutParams(px(50), px(46)).apply { marginEnd = px(7) }) }) })
        fix.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(4), px(4), px(4), px(4))
            fun b(icon: Int, name: String, on: Boolean = false, f: () -> Unit) = addView(act.iconButton(icon, name, if (on) Color.WHITE else 0xFFC8C8CC.toInt(), 42, 10) { f() }.apply { background = Ui.ripple(if (on) Ui.round(0xFF3A4A70.toInt(), 12 * dp) else null, 12 * dp) }, LayoutParams(px(44), px(40)).apply { marginEnd = px(4) })
            b(R.drawable.ic_keyboard, "Maths keys", keys) { keys = !keys; pen = false; tools(formulas[n]!!.edit) }; b(R.drawable.ic_pen, "Write the symbol", pen) { pen = !pen; keys = false; tools(formulas[n]!!.edit) }
            b(R.drawable.ic_erase_stroke, "Delete the symbol") { set(Tex.drop(formulas[n]!!.edit)) }; if (undo.isNotEmpty()) b(R.drawable.ic_undo2, "Undo the change") { val (k, r) = undo.removeAt(undo.size - 1); rows[k] = r; val ed = Tex.Edit(r.text, Tex.pieces(r.text).size - 1, true); if (k == line) { formulas[k]?.show(ed, r.doubt.keys, true); tools(ed) } else formulas[k]?.show(Tex.Edit(r.text, -1, true), r.doubt.keys, false); offer() }
            addView(View(act), LayoutParams(0, 1, 1f)); b(R.drawable.ic_check, "Formula is right", true) { select(-1) } }, LayoutParams(-1, -2))
        if (keys) fix.addView(MathsKeys(act, wide - px(40), { x -> set(Tex.put(formulas[n]!!.edit, x)) }) { f -> val now = formulas[n]!!.edit; set(when (f) { "over" -> Tex.over(now); "power" -> Tex.power(now); "index" -> Tex.index(now); "root" -> Tex.root(now); else -> Tex.accent(now, "\\$f") }) }, LayoutParams(-1, -2).apply { setMargins(px(2), px(2), px(2), px(4)) })
        if (pen) fix.addView(FrameLayout(act).apply { val wait = ProgressBar(act).apply { visibility = View.GONE; indeterminateTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt()) }; lateinit var s: Scrawl
            s = Scrawl(act) { b -> wait.visibility = View.VISIBLE; val at = formulas[n]!!.edit; val p = at.piece; val around = if (p == null) "" else if (at.after) at.tex.substring(0, p.to) + "[HERE]" + at.tex.substring(p.to) else at.tex.substring(0, p.from) + "[HERE]" + at.tex.substring(p.to)
                thread(name = "read symbol") { val got = runCatching { solver.piece(b, around, if (at.after) "" else p?.text?.takeIf { it != Tex.HOLE } ?: "") }; post { if (line != n) return@post; wait.visibility = View.GONE; s.wipe(); got.onSuccess { x -> if (x.isNotEmpty() && formulas[n]!!.edit.tex == at.tex) { pen = false; set(Tex.put(at, x)) } }.onFailure { act.say((it as? Trouble)?.message ?: "Couldn't read that") } } } }
            addView(s, FrameLayout.LayoutParams(-1, px(150))); addView(wait, FrameLayout.LayoutParams(px(30), px(30), Gravity.TOP or Gravity.END).apply { setMargins(0, px(8), px(8), 0) }) }, LayoutParams(-1, -2).apply { setMargins(px(6), px(4), px(6), px(6)) })
    }
    /** After a swap the new symbol stays marked, so that a wrong guess can be swapped again. */
    private fun keep() { val v = formulas[line] ?: return; set(Tex.Edit(v.edit.tex, v.edit.on, false)) }

    /** Words are changed with the ordinary keyboard. */
    private fun type(n: Int) { select(-1); val i = read.indexOfChild(read.findViewWithDescription("Read line ${n + 1}") ?: return); read.removeViewAt(i)
        read.addView(EditText(act).apply { setText(rows[n].text); setTextColor(Ui.TEXT); textSize = 15.5f; background = Ui.round(0xFF2C2C31.toInt(), 10 * dp); setPadding(px(10), px(8), px(10), px(8)); contentDescription = "Change line ${n + 1}"; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI; setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); setHorizontallyScrolling(false); maxLines = 6
            var done = false; fun end() { if (done) return; done = true; val r = rows[n]; rows[n] = Tex.Row(r.box, text.toString().trim(), r.doubt, true); changed(); post { paint() } }
            setOnEditorActionListener { _, _, _ -> end(); act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); true }; setOnFocusChangeListener { _, on -> if (!on) end() }; post { requestFocus(); act.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0) } }, i, LayoutParams(-1, -2).apply { setMargins(px(4), px(3), px(4), px(3)) }) }
    private fun ViewGroup.findViewWithDescription(t: String) = (0 until childCount).map { getChildAt(it) }.find { it.contentDescription == t }

    // ---------------------------------------------------------------- what can be done with it

    private fun offer() { chips.removeAllViews(); val all = solver.jobs(kind, rows.size); val first = all.take(4)
        for ((n, j) in first.withIndex()) chip(j.label, n == 0) { run(j) }
        chip("More  ▾", false, "More maths") { v -> Panel.menu(host, v, (all - first.toSet() + (if (sum.found.isEmpty()) emptyList() else listOf(Solver.Job.OTHER))).map { j -> Choice(j.label) { run(j) } }) } }
    private fun chip(t: String, main: Boolean, name: String = t, f: (View) -> Unit) = chips.addView(act.label(t, 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER; contentDescription = name; setPadding(px(18), 0, px(18), 0); background = Ui.ripple(Ui.round(if (main) Neat.BLUE else 0xFF2E2E32.toInt(), 21 * dp), 21 * dp); springy(.95f); setOnClickListener(f) }, LayoutParams(-2, px(42)).apply { marginEnd = px(8) })

    private fun run(j: Solver.Job) {
        if (busy) return; select(-1); if (rows.all { it.text.isBlank() || it.text == Tex.HOLE }) { act.say("Write the formula first"); select(0); return }; if (rows.any { Tex.HOLE in it.text }) { act.say("There is still an empty square"); return }
        when (j) { Solver.Job.SUBJECT -> { val l = rows.filter { !it.words }.flatMap { Tex.letters(it.text) }.distinct(); if (l.isEmpty()) { act.say("There are no letters here"); return }; letters(l) }; Solver.Job.CHECK -> check(); Solver.Job.GRAPH -> graph(""); Solver.Job.PRACTICE -> practice(""); else -> go(j, "") } }
    /** Which letter should stand alone. */
    private fun letters(l: List<String>) { answers.addView(HorizontalScrollView(act).apply { tag = "letters"; isHorizontalScrollBarEnabled = false; addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), px(10), px(14), px(6)); addView(act.label("Solve for", 15f, Ui.SOFT), LayoutParams(-2, -2).apply { marginEnd = px(12) })
        for (x in l) addView(act.label("", 18f, Color.WHITE).apply { gravity = Gravity.CENTER; text = Maths.rich("\\($x\\)", textSize, Color.WHITE, px(80).toFloat()); contentDescription = "Solve for $x"; minWidth = px(46); setPadding(px(10), 0, px(10), 0); background = Ui.ripple(Ui.round(0xFF33415F.toInt(), 13 * dp), 13 * dp); setOnClickListener { answers.findViewWithTag<View>("letters")?.let { answers.removeView(it) }; go(Solver.Job.SUBJECT, x) } }, LayoutParams(-2, px(44)).apply { marginEnd = px(8) }) }) }); down() }

    private fun head(t: String) = act.label(t, 13.5f, Ui.SOFT, true).apply { setPadding(px(20), px(18), px(20), px(4)) }
    private fun shimmer() = FrameLayout(act).apply { contentDescription = "Working"; setPadding(px(14), px(8), px(14), 0); addView(ReadSheet.Shimmer(act), FrameLayout.LayoutParams(-1, -1)) }
    private fun sorry(e: Throwable, again: () -> Unit) = LinearLayout(act).apply { orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(px(20), px(14), px(20), px(10)); contentDescription = "Maths trouble"; addView(act.label((e as? Trouble)?.message ?: "This didn't work", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }); addView(act.label("Try again", 15f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 18 * dp); setPadding(px(18), 0, px(18), 0); setOnClickListener { again() } }, LayoutParams(-2, px(42))) }
    private fun down(v: View? = null) = scroll.post { if (v == null) scroll.fullScroll(View.FOCUS_DOWN) else scroll.smoothScrollTo(0, (answers.top + v.top - px(6)).coerceAtLeast(0)) }

    private fun box(title: String) = LinearLayout(act).apply { orientation = VERTICAL; addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; tag = "head"; setPadding(0, 0, px(16), 0); addView(head(title).apply { setPadding(px(20), px(16), px(12), px(6)); maxLines = 2 }, LayoutParams(0, -2, 1f)) }) }
    /** Works off the main thread, under a heading. What comes out is kept with the problem. */
    private fun work(title: String, again: () -> Unit, f: () -> String, made: (String) -> Found) {
        busy = true; changed(); val wait = box(title).apply { addView(shimmer(), LayoutParams(-1, px(120))) }; answers.addView(wait); down()
        thread(name = "maths") { val got = runCatching(f); main { busy = false; answers.removeView(wait)
            got.onSuccess { val e = made(it); sum.found.add(e); val b = put(e, true); offer(); down(b) }.onFailure { android.util.Log.e("AI", "maths", it); val b = box(title); b.addView(sorry(it) { answers.removeView(b); again() }); answers.addView(b); down(b) }; changed(); idle() } } }

    /** Shows something that was worked out, just now or in another session. */
    private fun put(e: Found, fresh: Boolean): View {
        val b = box(e.title); answers.addView(b); val j = Solver.Job.entries.find { it.name == e.job }
        when (j) {
            Solver.Job.CHECK -> checked(b, e, fresh)
            Solver.Job.GRAPH -> drawn(b, e)
            Solver.Job.PRACTICE -> practised(b, e, fresh)
            else -> { show(b, e.title, solver.reply(e.raw).lines, e.rows)
                if (j == Solver.Job.HINT) { if (sum.found.lastOrNull { it.job == "HINT" } === e) b.addView(link("Next hint") { v -> v.visibility = View.GONE; go(Solver.Job.HINT, "") }) }
                else if (j != null && j != Solver.Job.EXPLAIN) { badge(b, e, solver.reply(e.raw), e.rows, fresh) { why -> go(j, e.x, true, why) }; if (!e.strong) again(b) { go(j, e.x, true) } } }
        }
        return b
    }

    private fun go(j: Solver.Job, x: String, strong: Boolean = false, note: String = "") {
        val now = rows.toList(); val title = if (j == Solver.Job.SUBJECT) "Solve for" else j.label; val p = shot
        // A plain sum needs no professor; the few answers a day of the strongest models are for the rest.
        val easy = j == Solver.Job.EXPLAIN || j == Solver.Job.HINT || j in setOf(Solver.Job.SOLVE, Solver.Job.SIMPLIFY, Solver.Job.SUBJECT) && now.sumOf { if (it.words) it.text.length / 8 else Tex.pieces(it.text).size } < 60
        val before = if (note.isEmpty()) past else past + ("Is that right?" to "A program tested it and says no: $note")
        work(title, { go(j, x, strong, note) }, { solver.work(j, now, p, strong || !easy, before, x, deep = strong).raw }) { Found(j.name, title, x, it, now, strong || !easy || note.isNotEmpty()) }
    }
    /** The strongest model, with all the time it wants. */
    private fun again(box: LinearLayout, f: () -> Unit) = box.findViewWithTag<LinearLayout>("row")?.addView(act.iconButton(R.drawable.ic_stars, "Think harder", Ui.SOFT, 36, 9) { if (!busy) { act.say("Thinking harder. This can take a minute or two"); f() } })
    private fun link(t: String, f: (View) -> Unit) = act.label(t, 15f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(Ui.round(0xFF26262A.toInt(), 19 * dp), 19 * dp); setPadding(px(18), 0, px(18), 0); setOnClickListener { f(it) }; layoutParams = LayoutParams(-2, px(38)).apply { setMargins(px(20), px(6), 0, 0) } }
    private fun show(box: LinearLayout, title: String, lines: List<Lesson.Line>, about: List<Tex.Row>) { box.addView(views.still(lines, wide))
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; tag = "row"; setPadding(px(10), px(2), px(16), 0); addView(act.iconButton(R.drawable.ic_copy, "Copy maths", Ui.SOFT, 36, 9) { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Maths", Lesson.plain(lines))); act.say("Copied") })
            addView(act.iconButton(R.drawable.ic_plus, "Add maths to note", Ui.SOFT, 36, 8) { val given = about.filter { it.text.isNotBlank() }.map { Lesson.Line(0, if (it.words) Lesson.Kind.TEXT else Lesson.Kind.MATHS, it.text) }; val p = page.addLesson(title, "", given + lines, emptyMap()); act.snack("Added", listOf("Open" to { page.goTo(p) }, "Undo" to { page.takeBack(p) })) }) }) }

    /** The badge beside a result: tested by a program, or not. */
    private fun badge(box: LinearLayout, e: Found, r: Solver.Reply, about: List<Tex.Row>, fresh: Boolean, wrong: (String) -> Unit) {
        val row = box.findViewWithTag<LinearLayout>("head") ?: return; val badge = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), 0, px(14), 0); background = Ui.round(0xFF26262A.toInt(), 16 * dp) }; row.addView(badge, LayoutParams(-2, px(32)).apply { topMargin = px(10) })
        val how = act.label("", 13.5f, Ui.SOFT).apply { setPadding(px(20), px(2), px(20), px(8)); setLineSpacing(0f, 1.15f); visibility = View.GONE }; box.addView(how, 1)
        fun say(t: String, tone: Int, icon: Int, spin: Boolean = false) { badge.removeAllViews(); badge.contentDescription = "Badge $t"; if (spin) badge.addView(ProgressBar(act).apply { indeterminateTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(15), px(15)).apply { marginEnd = px(7) }) else if (icon != 0) badge.addView(ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(16), px(16)).apply { marginEnd = px(6) }); badge.addView(act.label(t, 13.5f, tone, true)) }
        val steps = e.job == "PROVE" || e.job == "DERIVE"
        fun told() { val t = Solver.Truth.entries.getOrElse(e.truth) { Solver.Truth.OPEN }
            when (t) { Solver.Truth.YES -> say(if (steps) "Result checked" else "Checked", 0xFF5CC46B.toInt(), R.drawable.ic_check); Solver.Truth.NO -> say("Doesn't add up", 0xFFFFB454.toInt(), 0); Solver.Truth.OPEN -> say("Not checked", Ui.SOFT, 0) }
            how.text = listOf(when (t) { Solver.Truth.YES -> if (steps) "A maths program tested the result, but not each step." else "A maths program tested this."; Solver.Truth.NO -> "A maths program came to something else. Don't rely on this."; Solver.Truth.OPEN -> "No program could test this. Look at it critically." }, e.how).filter { it.isNotEmpty() }.joinToString(" ")
            badge.setOnClickListener { how.visibility = if (how.visibility == View.VISIBLE) View.GONE else View.VISIBLE }; if (t == Solver.Truth.NO) how.visibility = View.VISIBLE }
        if (e.truth >= 0 || !fresh) { told(); return }
        say("Checking…", Ui.SOFT, 0, true)
        thread(name = "verify") { val v = runCatching { solver.verify(about, r) }.onFailure { android.util.Log.i("AI", "verify $it") }.getOrDefault(Solver.Verdict(Solver.Truth.OPEN, "")); main { e.truth = v.truth.ordinal; e.how = v.how; told(); changed()
            if (v.truth == Solver.Truth.NO && !e.strong && !busy) wrong(v.how.ifEmpty { "the result does not hold" }) } }
    }

    private fun check(hard: Boolean = false) { val now = rows.toList(); sum.marks = emptyMap(); val p = shot; work("Check my work", { check(hard) }, { solver.marks(now, p, hard) }) { Found("CHECK", "Check my work", "", it, now, hard) } }
    private fun checked(box: LinearLayout, e: Found, fresh: Boolean) { val now = e.rows; val (m, r) = solver.marks(now, e.raw); if (now.map { it.text } == rows.map { it.text }) { sum.marks = m.associate { it.line to it.state }; page.redraw() }
        for (x in m) box.addView(LinearLayout(act).apply { setPadding(px(18), px(6), px(18), px(6)); contentDescription = "Line ${x.line + 1} " + listOf("right", "wrong", "follows")[x.state]; val tone = when (x.state) { Solver.Mark.FINE -> 0xFF5CC46B.toInt(); Solver.Mark.WRONG -> 0xFFFF7D73.toInt(); else -> 0xFF9A9AA0.toInt() }
            addView(ImageView(act).apply { setImageResource(when (x.state) { Solver.Mark.FINE -> R.drawable.ic_check; Solver.Mark.WRONG -> R.drawable.ic_close; else -> R.drawable.ic_more }); imageTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(20), px(20)).apply { topMargin = px(3); marginEnd = px(12) })
            addView(LinearLayout(act).apply { orientation = VERTICAL; val q = now[x.line]
                fun f(t: String, c: Int) = addView(act.label("", 16f, c).apply { text = Maths.rich(t, textSize, c, (wide - px(84)).toFloat()); setLineSpacing(0f, 1.18f) }, LayoutParams(-2, -2).apply { bottomMargin = px(3) })
                f(if (q.words) q.text else "\\(${q.text}\\)", if (x.state == Solver.Mark.AFTER) Ui.SOFT else Ui.TEXT)
                if (x.state == Solver.Mark.WRONG) { if (x.why.isNotEmpty()) f(x.why, 0xFFFFC2BD.toInt()); if (x.right.isNotEmpty()) f("\\(${Tex.clean(x.right)}\\)", 0xFF5CC46B.toInt()) } }, LayoutParams(0, -2, 1f)) }, LayoutParams(-1, -2))
        if (r.lines.isNotEmpty()) { show(box, "Check my work", r.lines, now); if (!e.strong) again(box) { check(true) } } }

    // ---------------------------------------------------------------- graphs

    private fun graph(wish: String) { val now = rows.toList(); val p = shot; work("Graph", { graph(wish) }, { solver.graph(now, p, wish) }) { Found("GRAPH", "Graph", "", it, now, false) } }
    private fun drawn(box: LinearLayout, e: Found) { val g = Graph.of(e.raw); if (g == null) { box.addView(act.label(Regex("""NONE\W+(.+)""").find(e.raw)?.groupValues?.get(1)?.trim() ?: "There is nothing here to draw", 15f, Ui.SOFT).apply { setPadding(px(20), px(4), px(20), px(8)) }); return }
        val v = GraphView(act, g); if (g.title.isNotEmpty()) box.addView(act.label(g.title, 15.5f, Ui.TEXT, true).apply { setPadding(px(20), 0, px(20), px(8)) }); box.addView(v, LayoutParams(-1, px(290)).apply { setMargins(px(12), 0, px(12), 0) })
        for (s in g.sliders) { val said = act.label("", 14.5f, Ui.TEXT, true).apply { gravity = Gravity.END; minWidth = px(56) }; fun tell() { said.text = Graph.say(s.now, s.to - s.from) }; tell()
            box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), px(2), px(20), px(2)); addView(LinearLayout(act).apply { orientation = VERTICAL; addView(act.label("", 15.5f).apply { text = Maths.rich("\\(${Regex("^([A-Za-z]+?)([0-9]+)$").replace(if (s.name == "lam") "lambda" else s.name) { "${it.groupValues[1]}_{${it.groupValues[2]}}" }.let { if (it in GREEK) "\\$it" else it }}\\)", textSize, Ui.TEXT, px(80).toFloat()) }); if (s.what.isNotEmpty()) addView(act.label(s.what, 11.5f, 0xFF85858B.toInt()).apply { maxLines = 2 }) }, LayoutParams(px(104), -2))
                addView(android.widget.SeekBar(act).apply { contentDescription = "Slider ${s.name}"; max = 400; progress = ((s.now - s.from) / (s.to - s.from) * 400).toInt(); progressTintList = ColorStateList.valueOf(Neat.BLUE); thumbTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt())
                    setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(b: android.widget.SeekBar, n: Int, by: Boolean) { val step = Graph.ticks(s.from, s.to, 200).let { if (it.size > 1) it[1] - it[0] else 0.0 }; val x = s.from + (s.to - s.from) * n / 400; s.now = if (step > 0) Math.rint(x / step) * step else x; tell(); v.moved() }
                        override fun onStartTrackingTouch(b: android.widget.SeekBar) { scroll.requestDisallowInterceptTouchEvent(true) }; override fun onStopTrackingTouch(b: android.widget.SeekBar) { v.settle() } }) }, LayoutParams(0, px(44), 1f)); addView(said) }, LayoutParams(-1, -2)) }
        box.addView(LinearLayout(act).apply { setPadding(px(10), px(2), px(16), 0); addView(act.iconButton(R.drawable.ic_undo2, "Graph as it was", Ui.SOFT, 36, 9) { v.home() }); addView(act.iconButton(R.drawable.ic_plus, "Add graph to note", Ui.SOFT, 36, 8) { val b = v.picture(); thread(name = "graph") { val pic = Photos.keep(b, true); main { val p = page.addLesson(g.title.ifEmpty { "Graph" }, "", e.rows.filter { it.text.isNotBlank() }.map { Lesson.Line(0, if (it.words) Lesson.Kind.TEXT else Lesson.Kind.MATHS, it.text) } + Lesson.Line(0, Lesson.Kind.PHOTO, "", 1), mapOf(1 to pic)); act.snack("Added", listOf("Open" to { page.goTo(p) }, "Undo" to { page.takeBack(p) })) } } }) }) }

    // ---------------------------------------------------------------- practice

    private fun practice(level: String) { val now = rows.toList(); val last = sum.found.filter { it.job == "PRACTICE" }.map { it.raw }; val from = sum.found.lastOrNull { it.job == "PRACTICE" }?.let { solver.practice(it.raw)?.first } ?: now
        work("Practice", { practice(level) }, { solver.practice(from, level, last).also { solver.practice(it) ?: throw Trouble("The problem came out incomplete") } }) { Found("PRACTICE", "Practice", level, it, now, false) } }
    private fun practised(box: LinearLayout, e: Found, fresh: Boolean) { val (q, r) = solver.practice(e.raw) ?: return; val given = q.map { Lesson.Line(0, if (it.words) Lesson.Kind.TEXT else Lesson.Kind.MATHS, it.text) }
        box.addView(LinearLayout(act).apply { orientation = VERTICAL; background = Ui.round(0xFF212124.toInt(), 16 * dp); setPadding(0, px(6), 0, px(6)); addView(views.still(given, wide - px(24))) }, LayoutParams(-1, -2).apply { setMargins(px(12), 0, px(12), px(4)) })
        val answer = LinearLayout(act).apply { orientation = VERTICAL; visibility = View.GONE }; badge(box, e, r, q, fresh) { practice(e.x) }; val line = LinearLayout(act).apply { setPadding(px(4), 0, px(12), 0) }
        line.addView(link("Show answer") { v -> v.visibility = View.GONE; answer.visibility = View.VISIBLE; down(answer.parent as View) })
        line.addView(link("Write it on a page") { val p = page.addLesson("Practice", "", given, emptyMap()); page.goTo(p); act.snack("Write your solution under it", "Undo") { page.takeBack(p) } }.apply { (layoutParams as LayoutParams).marginStart = px(8) })
        box.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(line) }); show(answer, "Practice", r.lines, q); box.addView(answer)
        val more = LinearLayout(act).apply { setPadding(px(4), px(2), px(12), px(4)) }; for ((n, t) in listOf("Easier" to "easier", "Another" to "", "Harder" to "harder").withIndex()) more.addView(link(t.first) { if (!busy) practice(t.second) }.apply { if (n > 0) (layoutParams as LayoutParams).marginStart = px(8) }); box.addView(more) }

    // ---------------------------------------------------------------- asking on

    fun ask(q: String): Boolean { if (busy || rows.isEmpty()) return false; select(-1); val now = rows.toList(); val before = past; val p = shot
        // A graph is asked for in many words.
        if (Regex("\\b(graph|plot|draw)\\b", RegexOption.IGNORE_CASE).containsMatchIn(q)) { graph(q); return true }
        work(q, { ask(q) }, { solver.ask(q, now, p, before).raw }) { Found("ASK", q, "", it, now, true) }; return true }
    companion object { private val GREEK = setOf("alpha", "beta", "gamma", "delta", "epsilon", "theta", "lambda", "mu", "nu", "rho", "sigma", "tau", "phi", "omega", "Omega", "Delta", "pi") }
}
