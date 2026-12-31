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
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Tex
import kotlin.concurrent.thread

/** One problem: how it was read, with a way to put every symbol right, and all that was worked out about it. */
@SuppressLint("ViewConstructor")
class MathsPanel(private val act: MainActivity, private val host: FrameLayout, private val page: PageView, private val spot: MathsFind.Spot, private val shot: Bitmap, private val closed: () -> Unit) : LinearLayout(act) {
    private val solver = Solver(act.applicationContext); private val views = LessonView(act, {}, {}, {}, {}, {})
    private val wide get() = minOf(px(440), (host.width * .62f).toInt())
    private val body = LinearLayout(act).apply { orientation = VERTICAL; setPadding(0, 0, 0, px(24)) }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(18)); addView(body) }
    private val read = LinearLayout(act).apply { orientation = VERTICAL; background = Ui.round(0xFF212124.toInt(), 18 * dp); setPadding(px(6), px(8), px(6), px(8)) }
    private val fix = LinearLayout(act).apply { orientation = VERTICAL; visibility = View.GONE }
    private val chips = LinearLayout(act).apply { setPadding(px(14), px(12), px(14), px(4)) }
    private val answers = LinearLayout(act).apply { orientation = VERTICAL }
    private val field = EditText(act)

    private var kind = ""
    private val rows = ArrayList<Tex.Row>()
    private val formulas = HashMap<Int, EquationView>()
    /** The line being changed, or -1. */
    private var line = -1
    private var turn = 0; private var open = true; private var busy = false
    private val past = ArrayList<Pair<String, String>>()

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF171717.toInt()); isClickable = true; elevation = 10 * dp; contentDescription = "Maths panel"
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), 0, px(8), 0); addView(ImageView(act).apply { setImageResource(R.drawable.ic_maths); imageTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, LayoutParams(px(21), px(21)).apply { marginEnd = px(10) })
            addView(act.label("AI Maths", 17f, bold = true), LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_close, "Close maths", Ui.TEXT, 40, 11) { close() }) }, LayoutParams(-1, px(56)))
        body.addView(read, LayoutParams(-1, -2).apply { setMargins(px(12), 0, px(12), 0) }); body.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LayoutParams(-1, -2)); body.addView(answers, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, 0, 1f)); question()
        if (Build.VERSION.SDK_INT >= 30) viewTreeObserver.addOnGlobalLayoutListener { val i = host.rootWindowInsets ?: return@addOnGlobalLayoutListener; val k = (i.getInsets(WindowInsets.Type.ime()).bottom - i.getInsets(WindowInsets.Type.systemBars()).bottom).coerceAtLeast(0); if (paddingBottom != k) setPadding(0, 0, 0, k) }
    }

    fun open(area: FrameLayout) { area.addView(this, FrameLayout.LayoutParams(wide, -1, Gravity.END)); translationX = wide.toFloat(); animate().translationX(0f).setDuration(320).setInterpolator(Ui.EASE).start(); if (spot.read != null) took(spot.read) else look() }
    fun close(now: Boolean = false) { if (!open) return; open = false; turn++; act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); page.maths.kept = null; closed(); if (now) { (parent as? ViewGroup)?.removeView(this); return }
        animate().translationX(width.toFloat()).setDuration(240).setInterpolator(Ui.EASE).withEndAction { (parent as? ViewGroup)?.removeView(this) }.start() }
    /** Back closes the keys first. */
    fun back(): Boolean { if (line < 0) return false; select(-1); return true }

    // ---------------------------------------------------------------- what was read

    private fun picture() = ImageView(act).apply { setImageBitmap(shot); adjustViewBounds = true; maxHeight = px(104); scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.round(-1, 12 * dp); clipToOutline = true; contentDescription = "The place on the page"; setOnClickListener { Viewer.show(host, shot) } }
    private fun look() { val mine = ++turn; read.removeAllViews(); chips.removeAllViews(); read.addView(picture(), LayoutParams(-1, -2).apply { setMargins(px(6), px(2), px(6), px(8)) }); read.addView(shimmer(), LayoutParams(-1, px(70)))
        thread(name = "read maths") { val got = runCatching { solver.find(shot) }; post { if (!open || turn != mine) return@post
            got.onSuccess { l -> if (l.isEmpty()) { took(Tex.Problem("equation", listOf(Tex.Row(intArrayOf(0, 0, 1000, 1000), "", emptyMap(), false)))); select(0) } else took(Tex.Problem(if (l.size == 1) l[0].kind else if (l.any { "word" in it.kind }) "words" else l[0].kind, l.flatMap { it.rows })) }
                .onFailure { android.util.Log.e("AI", "read maths", it); read.removeViewAt(1); read.addView(sorry(it) { look() }) } } } }
    private fun took(p: Tex.Problem) { kind = p.kind; rows.clear(); rows.addAll(p.rows); if (spot.whole == null) spot.whole = spot.at; paint(); offer() }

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
        if (e.tex != r.text) { rows[n] = Tex.Row(r.box, e.tex, r.doubt.filterKeys { k -> e.pieces.any { it.text == k } }, false); undo.add(n to r); offer() }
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
                thread(name = "read symbol") { val got = runCatching { solver.piece(b, around, if (at.after) "" else p?.text?.takeIf { it != Tex.HOLE } ?: "") }; post { if (!open || line != n) return@post; wait.visibility = View.GONE; s.wipe(); got.onSuccess { x -> if (x.isNotEmpty() && formulas[n]!!.edit.tex == at.tex) { pen = false; set(Tex.put(at, x)) } }.onFailure { act.say((it as? Trouble)?.message ?: "Couldn't read that") } } } }
            addView(s, FrameLayout.LayoutParams(-1, px(150))); addView(wait, FrameLayout.LayoutParams(px(30), px(30), Gravity.TOP or Gravity.END).apply { setMargins(0, px(8), px(8), 0) }) }, LayoutParams(-1, -2).apply { setMargins(px(6), px(4), px(6), px(6)) })
    }
    /** After a swap the new symbol stays marked, so that a wrong guess can be swapped again. */
    private fun keep() { val v = formulas[line] ?: return; set(Tex.Edit(v.edit.tex, v.edit.on, false)) }

    /** Words are changed with the ordinary keyboard. */
    private fun type(n: Int) { select(-1); val i = read.indexOfChild(read.findViewWithDescription("Read line ${n + 1}") ?: return); read.removeViewAt(i)
        read.addView(EditText(act).apply { setText(rows[n].text); setTextColor(Ui.TEXT); textSize = 15.5f; background = Ui.round(0xFF2C2C31.toInt(), 10 * dp); setPadding(px(10), px(8), px(10), px(8)); contentDescription = "Change line ${n + 1}"; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI; setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); setHorizontallyScrolling(false); maxLines = 6
            var done = false; fun end() { if (done) return; done = true; val r = rows[n]; rows[n] = Tex.Row(r.box, text.toString().trim(), r.doubt, true); post { paint() } }
            setOnEditorActionListener { _, _, _ -> end(); act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); true }; setOnFocusChangeListener { _, on -> if (!on) end() }; post { requestFocus(); act.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0) } }, i, LayoutParams(-1, -2).apply { setMargins(px(4), px(3), px(4), px(3)) }) }
    private fun ViewGroup.findViewWithDescription(t: String) = (0 until childCount).map { getChildAt(it) }.find { it.contentDescription == t }

    // ---------------------------------------------------------------- what can be done with it

    private fun offer() { chips.removeAllViews(); val all = solver.jobs(kind, rows.size); val first = all.take(if (all[0] == Solver.Job.CHECK) 4 else 3)
        for ((n, j) in first.withIndex()) chip(j.label, n == 0) { run(j) }
        chip("More  ▾", false, "More maths") { v -> Panel.menu(host, v, (all - first.toSet() + (if (past.isEmpty()) emptyList() else listOf(Solver.Job.OTHER))).map { j -> Choice(j.label) { run(j) } }) } }
    private fun chip(t: String, main: Boolean, name: String = t, f: (View) -> Unit) = chips.addView(act.label(t, 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER; contentDescription = name; setPadding(px(18), 0, px(18), 0); background = Ui.ripple(Ui.round(if (main) Neat.BLUE else 0xFF2E2E32.toInt(), 21 * dp), 21 * dp); springy(.95f); setOnClickListener(f) }, LayoutParams(-2, px(42)).apply { marginEnd = px(8) })

    private fun run(j: Solver.Job) {
        if (busy) return; select(-1); if (rows.all { it.text.isBlank() || it.text == Tex.HOLE }) { act.say("Write the formula first"); select(0); return }; if (rows.any { Tex.HOLE in it.text }) { act.say("There is still an empty square"); return }
        when (j) { Solver.Job.SUBJECT -> { val l = rows.filter { !it.words }.flatMap { Tex.letters(it.text) }.distinct(); if (l.isEmpty()) { act.say("There are no letters here"); return }; letters(l) }; Solver.Job.CHECK -> check(); else -> go(j, "") } }
    /** Which letter should stand alone. */
    private fun letters(l: List<String>) { answers.addView(HorizontalScrollView(act).apply { tag = "letters"; isHorizontalScrollBarEnabled = false; addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(20), px(10), px(14), px(6)); addView(act.label("Solve for", 15f, Ui.SOFT), LayoutParams(-2, -2).apply { marginEnd = px(12) })
        for (x in l) addView(act.label("", 18f, Color.WHITE).apply { gravity = Gravity.CENTER; text = Maths.rich("\\($x\\)", textSize, Color.WHITE, px(80).toFloat()); contentDescription = "Solve for $x"; minWidth = px(46); setPadding(px(10), 0, px(10), 0); background = Ui.ripple(Ui.round(0xFF33415F.toInt(), 13 * dp), 13 * dp); setOnClickListener { answers.findViewWithTag<View>("letters")?.let { answers.removeView(it) }; go(Solver.Job.SUBJECT, x) } }, LayoutParams(-2, px(44)).apply { marginEnd = px(8) }) }) }); down() }

    private fun head(t: String) = act.label(t, 13.5f, Ui.SOFT, true).apply { setPadding(px(20), px(18), px(20), px(4)) }
    private fun shimmer() = FrameLayout(act).apply { contentDescription = "Working"; setPadding(px(14), px(8), px(14), 0); addView(ReadSheet.Shimmer(act), FrameLayout.LayoutParams(-1, -1)) }
    private fun sorry(e: Throwable, again: () -> Unit) = LinearLayout(act).apply { orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(px(20), px(14), px(20), px(10)); contentDescription = "Maths trouble"; addView(act.label((e as? Trouble)?.message ?: "This didn't work", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }); addView(act.label("Try again", 15f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 18 * dp); setPadding(px(18), 0, px(18), 0); setOnClickListener { again() } }, LayoutParams(-2, px(42))) }
    private fun down(v: View? = null) = scroll.post { if (v == null) scroll.fullScroll(View.FOCUS_DOWN) else scroll.smoothScrollTo(0, (answers.top + v.top - px(6)).coerceAtLeast(0)) }

    /** Works off the main thread, under a heading, and drops what is no longer wanted. */
    private fun <T> work(title: String, again: () -> Unit, f: () -> T, done: (LinearLayout, T) -> Unit) {
        busy = true; val mine = ++turn; val box = LinearLayout(act).apply { orientation = VERTICAL }; box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; tag = "head"; setPadding(0, 0, px(16), 0); addView(head(title).apply { setPadding(px(20), px(16), px(12), px(6)); maxLines = 2 }, LayoutParams(0, -2, 1f)) }); val wait = shimmer(); box.addView(wait, LayoutParams(-1, px(120))); answers.addView(box); down()
        thread(name = "maths") { val got = runCatching(f); post { if (!open || turn != mine) return@post; busy = false; box.removeView(wait); got.onSuccess { done(box, it) }.onFailure { android.util.Log.e("AI", "maths", it); box.addView(sorry(it) { answers.removeView(box); again() }) }; down(box) } } }

    private fun go(j: Solver.Job, x: String, strong: Boolean = false, note: String = "") {
        val now = rows.toList(); val title = if (j == Solver.Job.SUBJECT) "Solve for" else j.label
        // A plain sum needs no professor; the few answers a day of the strongest models are for the rest.
        val easy = j == Solver.Job.EXPLAIN || j == Solver.Job.HINT || j in setOf(Solver.Job.SOLVE, Solver.Job.SIMPLIFY, Solver.Job.SUBJECT) && now.size <= 3 && now.count { !it.words } <= 2 && now.none { it.words && it.text.length > 30 } && now.sumOf { Tex.pieces(it.text).size } < 26
        val before = if (note.isEmpty()) past.toList() else past + ("Is that right?" to "A program tested it and says no: $note")
        work(title, { go(j, x, strong, note) }, { solver.work(j, now, shot, strong || !easy, before, x, deep = strong) }) { box, r -> past.add((if (x.isEmpty()) title else "$title $x") to r.raw); show(box, title, r)
            if (j != Solver.Job.HINT && j != Solver.Job.EXPLAIN) prove(box, now, r, j, x, strong || !easy, note.isNotEmpty()) else if (j == Solver.Job.HINT) box.addView(link("Next hint") { v -> v.visibility = View.GONE; go(Solver.Job.HINT, "") })
            if (!strong && j != Solver.Job.HINT && j != Solver.Job.EXPLAIN) again(box) { go(j, x, true) }; offer() }
    }
    /** The strongest model, with all the time it wants. */
    private fun again(box: LinearLayout, f: () -> Unit) = box.findViewWithTag<LinearLayout>("row")?.addView(act.iconButton(R.drawable.ic_stars, "Think harder", Ui.SOFT, 36, 9) { if (!busy) { act.say("Thinking harder. This can take a minute or two"); f() } })
    private fun link(t: String, f: (View) -> Unit) = act.label(t, 15f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(Ui.round(0xFF26262A.toInt(), 19 * dp), 19 * dp); setPadding(px(18), 0, px(18), 0); setOnClickListener { f(it) }; layoutParams = LayoutParams(-2, px(38)).apply { setMargins(px(20), px(6), 0, 0) } }
    private fun show(box: LinearLayout, title: String, r: Solver.Reply) { box.addView(views.still(r.lines, wide))
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; tag = "row"; setPadding(px(10), px(2), px(16), 0); addView(act.iconButton(R.drawable.ic_copy, "Copy maths", Ui.SOFT, 36, 9) { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Maths", Lesson.plain(r.lines))); act.say("Copied") })
            addView(act.iconButton(R.drawable.ic_plus, "Add maths to note", Ui.SOFT, 36, 8) { val given = rows.filter { it.text.isNotBlank() }.map { Lesson.Line(0, if (it.words) Lesson.Kind.TEXT else Lesson.Kind.MATHS, it.text) }; val p = page.addLesson(title, "", given + r.lines, emptyMap()); act.snack("Added", listOf("Open" to { close(); page.goTo(p) }, "Undo" to { page.takeBack(p) })) }) }) }

    /** The badge under a result: tested by a program, or not. */
    private fun prove(box: LinearLayout, now: List<Tex.Row>, r: Solver.Reply, j: Solver.Job, x: String, strong: Boolean, second: Boolean) {
        val row = box.findViewWithTag<LinearLayout>("head") ?: return; val badge = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), 0, px(14), 0); background = Ui.round(0xFF26262A.toInt(), 16 * dp) }; row.addView(badge, LayoutParams(-2, px(32)).apply { topMargin = px(10) })
        val how = act.label("", 13.5f, Ui.SOFT).apply { setPadding(px(20), px(2), px(20), px(8)); setLineSpacing(0f, 1.15f); visibility = View.GONE }; box.addView(how, 1)
        fun say(t: String, tone: Int, icon: Int, spin: Boolean = false) { badge.removeAllViews(); badge.contentDescription = "Badge $t"; if (spin) badge.addView(ProgressBar(act).apply { indeterminateTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(15), px(15)).apply { marginEnd = px(7) }) else if (icon != 0) badge.addView(ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(16), px(16)).apply { marginEnd = px(6) }); badge.addView(act.label(t, 13.5f, tone, true)) }
        say("Checking…", Ui.SOFT, 0, true)
        thread(name = "verify") { val v = runCatching { solver.verify(now, r) }.onFailure { android.util.Log.i("AI", "verify $it") }.getOrDefault(Solver.Verdict(Solver.Truth.OPEN, "")); post { if (!open) return@post
            val steps = j == Solver.Job.PROVE || j == Solver.Job.DERIVE
            when (v.truth) { Solver.Truth.YES -> say(if (steps) "Result checked" else "Checked", 0xFF5CC46B.toInt(), R.drawable.ic_check); Solver.Truth.NO -> say("Doesn't add up", 0xFFFFB454.toInt(), 0); Solver.Truth.OPEN -> say("Not checked", Ui.SOFT, 0) }
            how.text = listOf(when (v.truth) { Solver.Truth.YES -> if (steps) "A maths program tested the result, but not each step." else "A maths program tested this."; Solver.Truth.NO -> "A maths program came to something else. Don't rely on this."; Solver.Truth.OPEN -> "No program could test this. Look at it critically." }, v.how).filter { it.isNotEmpty() }.joinToString(" ")
            badge.setOnClickListener { how.visibility = if (how.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
            if (v.truth == Solver.Truth.NO) { how.visibility = View.VISIBLE; if (!second && !busy) go(j, x, true, v.how.ifEmpty { "the result does not hold" }) } } }
    }

    private fun check(hard: Boolean = false) { val now = rows.toList(); page.maths.marks = emptyMap()
        work("Check my work", { check(hard) }, { solver.marks(now, shot, hard) }) { box, (m, r) -> past.add("Check my work" to r.raw); page.maths.marks = m.associate { it.line to it.state }
            for (x in m) box.addView(LinearLayout(act).apply { setPadding(px(18), px(6), px(18), px(6)); contentDescription = "Line ${x.line + 1} " + listOf("right", "wrong", "follows")[x.state]; val tone = when (x.state) { Solver.Mark.FINE -> 0xFF5CC46B.toInt(); Solver.Mark.WRONG -> 0xFFFF7D73.toInt(); else -> 0xFF9A9AA0.toInt() }
                addView(ImageView(act).apply { setImageResource(when (x.state) { Solver.Mark.FINE -> R.drawable.ic_check; Solver.Mark.WRONG -> R.drawable.ic_close; else -> R.drawable.ic_more }); imageTintList = ColorStateList.valueOf(tone) }, LayoutParams(px(20), px(20)).apply { topMargin = px(3); marginEnd = px(12) })
                addView(LinearLayout(act).apply { orientation = VERTICAL; val q = now[x.line]; fun f(t: String, c: Int) = addView(act.label("", 16f, c).apply { text = Maths.rich(t, textSize, c, (wide - px(84)).toFloat()); setLineSpacing(0f, 1.18f) }, LayoutParams(-2, -2).apply { bottomMargin = px(3) })
                    f(if (q.words) q.text else "\\(${q.text}\\)", if (x.state == Solver.Mark.AFTER) Ui.SOFT else Ui.TEXT)
                    if (x.state == Solver.Mark.WRONG) { if (x.why.isNotEmpty()) f(x.why, 0xFFFFC2BD.toInt()); if (x.right.isNotEmpty()) f("\\(${Tex.clean(x.right)}\\)", 0xFF5CC46B.toInt()) } }, LayoutParams(0, -2, 1f)) }, LayoutParams(-1, -2))
            if (r.lines.isNotEmpty()) { show(box, "Check my work", r); if (!hard) again(box) { check(true) } }; offer() } }

    // ---------------------------------------------------------------- asking on

    private fun question() {
        field.apply { hint = "Ask about it"; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 16f; background = null; contentDescription = "Maths question"; maxLines = 4; imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT; setHorizontallyScrolling(false); setPadding(px(18), px(10), px(4), px(10)); setOnEditorActionListener { _, _, _ -> send(); true } }
        addView(LinearLayout(act).apply { setPadding(px(10), px(6), px(10), px(12)); addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xFF2A2A2D.toInt(), 24 * dp); addView(field, LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_up, "Send maths question", Ui.TEXT, 40, 9) { send() }.apply { background = Ui.ripple(Ui.oval(Neat.BLUE), 20 * dp) }, LayoutParams(px(38), px(38)).apply { setMargins(px(4), px(5), px(5), px(5)) }) }, LayoutParams(-1, -2)) }, LayoutParams(-1, -2))
    }
    private fun send() { val q = field.text.toString().trim(); if (q.isEmpty() || busy || rows.isEmpty()) return; field.setText(""); act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); select(-1); val now = rows.toList(); val before = past.toList()
        fun ask() { work(q, { ask() }, { solver.ask(q, now, shot, before) }) { box, r -> past.add(q to r.raw); show(box, q, r) } }; ask() }
}
