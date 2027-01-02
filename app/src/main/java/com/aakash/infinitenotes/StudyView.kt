package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.StaticLayout
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Exam
import com.aakash.infinitenotes.core.Scope
import com.aakash.infinitenotes.core.Quiz
import com.aakash.infinitenotes.core.Talk
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

internal const val SKY = 0xFF3E7BFA.toInt()
internal const val GROUND = 0xFF1B1B1D.toInt()
internal const val CARD = 0xFF29292C.toInt()
internal const val GREEN = 0xFF3FA65B.toInt()
internal const val RED = 0xFFE5534B.toInt()
internal const val AMBER = 0xFFE0A030.toInt()
internal const val GREY = 0xFF55555A.toInt()
internal fun Quiz.Tone.shade() = when (this) { Quiz.Tone.NEW -> GREY; Quiz.Tone.WEAK -> RED; Quiz.Tone.FAIR -> AMBER; Quiz.Tone.GOOD -> GREEN }
internal fun shade(s: Double?) = if (s == null) GREY else if (s < .5) RED else if (s < .8) AMBER else GREEN

/** Text that may hold formulas. */
@SuppressLint("ViewConstructor")
class Said(c: Context, val text: String, private val size: Float, private val color: Int = Ui.TEXT, private val bold: Boolean = false) : View(c) {
    private var l: StaticLayout? = null
    init { contentDescription = text }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws) - paddingLeft - paddingRight; val s = size * resources.displayMetrics.density * resources.configuration.fontScale
        if (l?.width != w) l = Type.lay(text, s, color, w.toFloat(), s * 1.42f).also { if (bold) it.paint.isFakeBoldText = true }; setMeasuredDimension(MeasureSpec.getSize(ws), l!!.height + paddingTop + paddingBottom) }
    override fun onDraw(c: Canvas) { c.translate(paddingLeft.toFloat(), paddingTop.toFloat()); l?.draw(c) }
}

/** Puts its children side by side and goes on in the next line when there is no more room. */
class Wrap(c: Context, private val gap: Int) : ViewGroup(c) {
    private fun go(w: Int, put: Boolean): Int { var x = 0; var y = 0; var h = 0
        for (i in 0 until childCount) { val v = getChildAt(i); if (v.visibility == GONE) continue; if (x > 0 && x + v.measuredWidth > w) { x = 0; y += h + gap; h = 0 }; if (put) v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight); x += v.measuredWidth + gap; h = max(h, v.measuredHeight) }; return y + h }
    override fun onMeasure(ws: Int, hs: Int) { val w = MeasureSpec.getSize(ws); for (i in 0 until childCount) getChildAt(i).let { val p = it.layoutParams; it.measure(if (p.width > 0) MeasureSpec.makeMeasureSpec(p.width, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), if (p.height > 0) MeasureSpec.makeMeasureSpec(p.height, MeasureSpec.EXACTLY) else 0) }; setMeasuredDimension(w, go(w, false)) }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { go(r - l, true) }
}

/** A ring that fills up to the result. */
@SuppressLint("ViewConstructor")
class Ring(c: Context, private val part: Float, private val color: Int, private val text: String) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var at = 0f
    init { contentDescription = "Result $text"; android.animation.ValueAnimator.ofFloat(0f, part).apply { duration = 900; interpolator = Ui.EASE; addUpdateListener { at = it.animatedValue as Float; invalidate() } }.start() }
    override fun onDraw(c: Canvas) { val w = 12 * dp; val r = RectF(w, w, width - w, height - w); p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.color = 0xFF343438.toInt(); c.drawOval(r, p); if (at > 0) { p.color = color; c.drawArc(r, -90f, 360 * at, false, p) }
        p.style = Paint.Style.FILL; p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.typeface = Ui.medium; p.textSize = height * .24f; c.drawText(text, width / 2f, height / 2f + p.textSize * .36f, p) }
}

/** The study side of a subject: the map of the course, quizzes, tests and what came of them. [go] leaves it for a place in the notes. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class StudyView(val act: MainActivity, val store: Store, private val c: Store.Course, val go: (String) -> Unit) : FrameLayout(act) {
    val app = act.applicationContext
    val note = c.note
    /** What is being studied now; everything here starts with it until it is changed. */
    var scope = Scope.of(act.getSharedPreferences("scope", Context.MODE_PRIVATE).getString(note, null)); private set
    fun study(s: Scope) { scope = s; act.getSharedPreferences("scope", Context.MODE_PRIVATE).edit().putString(note, s.pack()).apply() }
    val picker by lazy { Picker(this) }; private val weak by lazy { Weak(this) }; private val deck by lazy { Deck(this) }; private val teach by lazy { Teach(this) }
    var badges = 0 to 0
    var topics: List<Quizzer.Topic> = emptyList(); private set
    var plan = Book.Plan(emptyList(), emptyList()); private set
    var wrong: List<Quiz.Ask> = emptyList(); private set
    private var sheets: Map<String, Store.Sheet> = emptyMap()
    var gone = false; private set
    var screen = 0 // 0 map, 1 setup, 2 questions, 3 result
    private var run: Run? = null
    val lineH get() = LinearLayout.LayoutParams(-1, -2)

    /** One question with what he did with it. [sheet] are the pages he wrote on, [said] what the marker answered. */
    private class Turn(val ask: Quiz.Ask) { var pick = -1; var typed = ""; var sheet = ""; var drawn = false; var byKeys = false; var score: Double? = null; var said = ""; var busy = false; var more: String? = null; var out = false
        val mark get() = if (said.isEmpty()) null else Quiz.mark(said, ask.marks)
        val open get() = when (ask.kind) { Quiz.Kind.MCQ -> pick < 0; Quiz.Kind.SUM -> typed.isBlank(); Quiz.Kind.WRITE -> typed.isBlank() && !drawn }
        fun pack() = JSONObject().put("id", ask.id).put("ask", ask.pack()).put("pick", pick).put("typed", typed).put("sheet", sheet).put("drawn", drawn).put("keys", byKeys).put("said", said).put("more", more ?: "").put("out", out).also { o -> score?.let { o.put("score", it) } }
        companion object { fun of(o: JSONObject) = Quiz.one(o.getString("id"), o.getString("ask"))?.let { a -> Turn(a).apply { pick = o.optInt("pick", -1); typed = o.optString("typed"); sheet = o.optString("sheet"); drawn = o.optBoolean("drawn"); byKeys = o.optBoolean("keys"); said = o.optString("said"); more = o.optString("more").ifEmpty { null }; out = o.optBoolean("out"); if (o.has("score")) score = o.getDouble("score") } } } }
    private class Run(val note: String, var title: String, val test: Boolean, var count: Int, var seconds: Int, val cost: Double, val exam: Boolean = false, var spot: String = "", val id: String = UUID.randomUUID().toString(), val made: Long = System.currentTimeMillis()) { val turns = ArrayList<Turn>(); var at = 0; var making = false; var trouble: String? = null; var stop = false; var began = 0L; var used = 0L; var done = false; var review = false; var rules = ""
        val left get() = seconds - ((used + if (began > 0) System.currentTimeMillis() - began else 0) / 1000).toInt()
        val seen get() = turns.filter { !it.out && (test || it.score != null) }
        /** What was reached, 0 to 1. */
        val part get() = Quiz.total(seen.map { it.ask to it.score }, cost).let { (g, o) -> if (o == 0) 0.0 else (g / o).coerceIn(0.0, 1.0) }
        fun pack() = Store.Paper(id, made, if (done) 1 else 0, JSONObject().put("title", title).put("test", test).put("count", count).put("seconds", seconds).put("cost", cost).put("exam", exam).put("spot", spot).put("at", at).put("rules", rules).put("used", used + if (began > 0) System.currentTimeMillis() - began else 0).put("turns", JSONArray().also { a -> turns.forEach { a.put(it.pack()) } }).toString())
        companion object { fun of(note: String, p: Store.Paper): Run? = runCatching { val o = JSONObject(p.text); Run(note, o.getString("title"), o.getBoolean("test"), o.getInt("count"), o.getInt("seconds"), o.getDouble("cost"), o.optBoolean("exam"), o.optString("spot"), p.id, p.made).apply { at = o.getInt("at"); used = o.getLong("used"); rules = o.optString("rules"); done = p.state == 1; val a = o.getJSONArray("turns"); for (n in 0 until a.length()) Turn.of(a.getJSONObject(n))?.let(turns::add); count = turns.size; at = at.coerceIn(0, maxOf(0, count - 1)) } }.getOrNull() } }
    /** An assignment that was looked at, with the results of each time. */
    private class Work(val id: String = UUID.randomUUID().toString()) { var made = System.currentTimeMillis(); var title = ""; var task = ""; var taskName = ""; var scheme = ""; var schemeName = ""; var work = ""; var workName = ""; val said = ArrayList<String>()
        val parts get() = said.mapNotNull { Exam.review(it) }.map { it.got / it.of }
        fun pack() = Store.Paper(id, made, 2, JSONObject().put("title", title).put("task", task).put("taskName", taskName).put("scheme", scheme).put("schemeName", schemeName).put("workName", workName).put("said", JSONArray(said)).toString())
        companion object { fun of(p: Store.Paper) = runCatching { val o = JSONObject(p.text); Work(p.id).apply { made = p.made; title = o.getString("title"); task = o.getString("task"); taskName = o.getString("taskName"); scheme = o.getString("scheme"); schemeName = o.getString("schemeName"); workName = o.getString("workName"); o.getJSONArray("said").let { a -> for (n in 0 until a.length()) said.add(a.getString(n)) } } }.getOrNull() } }
    private companion object { /** Runs that are still being written or marked go on when the study side is closed. */ val live = HashMap<String, Run>() }
    private var opens: List<Run> = emptyList(); private var dones: List<Run> = emptyList(); private var works: List<Work> = emptyList(); private var guides: List<Store.Guide> = emptyList()
    private fun keepRun(r: Run) { store.putPaper(note, r.pack()) }

    init { setBackgroundColor(GROUND); isClickable = true; elevation = 11 * dp; outlineProvider = null; contentDescription = "Study side"; load { home() } }
    fun end() { gone = true; removeCallbacks(tick); pause(); keys() }
    private fun pause() { collect(); val r = run ?: return; if (screen == 2 || screen == 3) { if (r.began > 0) { r.used += System.currentTimeMillis() - r.began; r.began = 0 }
            if (r.turns.isEmpty() && !(r.making && r.exam)) { r.stop = true; live.remove(r.id) } else if (r.done && !r.test && r.turns.none { it.ask.kind == Quiz.Kind.WRITE }) store.dropPaper(r.id) else if (r.turns.isNotEmpty()) keepRun(r) }; run = null }
    /** Remembers whether anything stands on the sheet that is open. */
    private fun collect() { val t = shownAt ?: return; if (act.answering != null && act.answering == t.sheet && act.page.note == t.sheet && act.page.loaded) { act.page.finishText(); t.drawn = act.page.scene.items.isNotEmpty(); act.page.save() } }
    private fun keys() = act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    /** Back goes one step: out of a question to the map, and from there out of the study side. */
    fun back(): Boolean { Panel.top(this)?.let { it.close(); return true }; return when { screen == 0 -> false; screen == 11 -> { deck.stop(); true }; screen == 2 && run?.review == true -> { run!!.review = false; result(); true } else -> { pause(); keys(); load { home() }; true } } }

    fun load(then: () -> Unit) { thread { val r = runCatching { val a = store.asked(note); val t = Quizzer.topics(store, note, a); val s = store.sheets(note).associateBy { it.id }; val p = store.courseNow(note)?.let(Course::planOf) ?: plan
            store.flush(); val kept = store.papers(note); val runs = kept.filter { it.state < 2 }.mapNotNull { live[it.id] ?: Run.of(note, it) }; val busy = live.values.filter { x -> x.note == note && runs.none { it.id == x.id } }; val open = busy + runs.filter { !it.done && it.turns.isNotEmpty() }; val done = runs.filter { it.done }
            // Of short quizzes only the last one can be taken up again; of the past only the last dozen is kept.
            val old = open.filter { !it.test && !it.making }.drop(1) + done.drop(12); for (x in old) { store.dropPaper(x.id); x.turns.forEach { if (it.sheet.isNotEmpty()) store.dropSheet(it.sheet) } }
            val w = kept.filter { it.state == 2 }.mapNotNull { Work.of(it) }; val own = store.leaves(note).filter { it.value.text.startsWith("kind: paper") }.let { m -> s.values.filter { it.id in m }.sortedBy { it.number }.groupBy { it.pdf ?: "own" }.map { (k, l) -> Store.Guide("note:$k", l[0].file ?: "Page ${l[0].number}", l.joinToString("\n\n") { Book.leaf(m.getValue(it.id).text).let { x -> x.title + "\n" + x.text } }) } }; val g = own + store.guides(note); val now = System.currentTimeMillis(); val b = store.spots(note).count { !it.fixed } to store.cards(note).count { it.state.reps > 0 && it.state.due <= now && scope.has(it.ses, it.topic) }
        post { if (!gone) { topics = t; badges = b; sheets = s; plan = p; opens = open - old.toSet(); dones = done - old.toSet(); works = w; guides = g; wrong = a.filter { x -> x.scores.isNotEmpty() && x.scores.last() < .7 && x.ask.kind != Quiz.Kind.WRITE && scope.has(x.ask.ses, x.ask.topic) }.sortedBy { it.last }.map { it.ask }; then() } } }; r.onFailure { android.util.Log.e("AI", "study", it) } } }

    // ---- building blocks
    fun column() = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    fun show(v: View, n: Int, wide: Int = 820) { act.answered(); visibility = VISIBLE; screen = n; val old = (0 until childCount).map { getChildAt(it) }.filter { it !is Panel }
        val room = act.resources.displayMetrics.widthPixels; val s = ScrollView(act).apply { isFillViewport = true; clipToPadding = false; addView(FrameLayout(act).apply { setPadding(px(22), px(16), px(22), px(36)); addView(v, LayoutParams(minOf(px(wide), room - px(44)), -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP)) }) }
        addView(s, 0, LayoutParams(-1, -1)); s.alpha = 0f; s.animate().alpha(1f).setDuration(180).start(); old.forEach { removeView(it) } }
    /** A screen that fills everything and looks after its own scrolling. */
    fun full(v: View, n: Int, wide: Int = 0) { act.answered(); visibility = VISIBLE; screen = n; val old = (0 until childCount).map { getChildAt(it) }.filter { it !is Panel }; val room = act.resources.displayMetrics.widthPixels; addView(v, 0, LayoutParams(if (wide == 0) -1 else minOf(px(wide), room), -1, Gravity.CENTER_HORIZONTAL)); v.alpha = 0f; v.animate().alpha(1f).setDuration(180).start(); old.forEach { removeView(it) } }
    fun chip(t: String, color: Int, fill: Boolean = true, size: Float = 13.5f, click: (View) -> Unit) = act.label(t, size, if (fill) -1 else Ui.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = px(330); contentDescription = t; setPadding(px(13), px(7), px(13), px(7)); val b = GradientDrawable().apply { cornerRadius = 17 * dp; if (fill) setColor(color) else { setColor(0xFF333337.toInt()) } }; background = Ui.ripple(b, 17 * dp); setOnClickListener(click); layoutParams = ViewGroup.LayoutParams(-2, -2) }
    fun button(t: String, main: Boolean = true, icon: Int = 0, click: (View) -> Unit) = LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = t; setPadding(px(22), 0, px(22), 0); minimumHeight = px(46); background = Ui.ripple(Ui.round(if (main) SKY else 0xFF38383C.toInt(), 23 * dp), 23 * dp); springy(.96f); setOnClickListener(click)
        if (icon != 0) addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(-1) }, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(9) }); addView(act.label(t, 15.5f, -1, true)) }
    fun space(h: Int) = View(act).apply { layoutParams = LinearLayout.LayoutParams(-1, px(h)) }
    fun box(color: Int = CARD) = column().apply { background = Ui.round(color, 18 * dp); setPadding(px(18), px(15), px(18), px(15)) }

    // ---- the map
    fun home() { val v = column(); val all = made()
        var tiles = LinearLayout(act); fun tile(name: String, icon: Int, color: Int, badge: Int = 0, click: () -> Unit) { tiles.addView(FrameLayout(act).apply { contentDescription = name; background = Ui.ripple(Ui.round(CARD, 20 * dp), 20 * dp); springy(.95f); setOnClickListener { click() }
            addView(column().apply { gravity = Gravity.CENTER; addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.oval(color); setPadding(px(12), px(12), px(12), px(12)) }, LinearLayout.LayoutParams(px(48), px(48)).apply { bottomMargin = px(9) }); addView(act.label(name, 14.5f, Ui.TEXT, true), LinearLayout.LayoutParams(-2, -2)) }, LayoutParams(-2, -2, Gravity.CENTER))
            if (badge > 0) addView(act.label("$badge", 12f, -1, true).apply { gravity = Gravity.CENTER; minWidth = px(22); setPadding(px(6), 0, px(6), 0); background = Ui.round(RED, 11 * dp) }, LayoutParams(-2, px(22), Gravity.TOP or Gravity.END).apply { topMargin = px(10); marginEnd = px(10) }) }, LinearLayout.LayoutParams(0, px(106), 1f).apply { if (tiles.childCount > 0) marginStart = px(12) }) }
        // What everything below is about: a tap changes it.
        if (topics.isNotEmpty()) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Choose what to study"; background = Ui.ripple(Ui.round(if (scope.all) CARD else 0xFF22345C.toInt(), 22 * dp), 22 * dp); setPadding(px(16), 0, px(14), 0); setOnClickListener { picker.open() }
            addView(ImageView(act).apply { setImageResource(R.drawable.ic_target); imageTintList = android.content.res.ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, LinearLayout.LayoutParams(px(19), px(19)).apply { marginEnd = px(10) }); addView(act.label(scope.name(topics.map { it.entry }), 15f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; contentDescription = "Scope" }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(8) })
            addView(ImageView(act).apply { setImageResource(R.drawable.ic_chevron); rotation = 180f; imageTintList = android.content.res.ColorStateList.valueOf(Ui.SOFT) }, LinearLayout.LayoutParams(px(18), px(18))) }, LinearLayout.LayoutParams(-2, px(44))); v.addView(space(12)) }
        tile("Quick quiz", R.drawable.ic_bolt, SKY) { start("Quick quiz", Quizzer.Want(scope, count = 5), false, 0, 0.0) }
        tile("MCQ test", R.drawable.ic_timer, 0xFF7C5CE0.toInt()) { setup(Set("MCQ test", scope, count = 20, kind = Quiz.Kind.MCQ, test = true, each = 60)) }
        tile("Written", R.drawable.ic_write, 0xFF1F9E8F.toInt()) { setup(Set("Written", scope, count = 2, kind = Quiz.Kind.WRITE)) }
        tile("Exam", R.drawable.ic_exam, 0xFFC0457E.toInt()) { exam(Plan("Practice exam", "", scope)) }
        v.addView(tiles, lineH); v.addView(space(12)); tiles = LinearLayout(act)
        tile("Weak spots", R.drawable.ic_target, 0xFFC93F3F.toInt(), badges.first) { weak.open() }
        tile("Explain it back", R.drawable.ic_teach, 0xFF2B8FB3.toInt()) { teach.explain() }
        tile("Hide and recall", R.drawable.ic_hide, 0xFF4C6FC9.toInt()) { weak.recall() }
        tile("Flashcards", R.drawable.ic_cards, 0xFFC7862B.toInt(), badges.second) { deck.open(scope) }
        v.addView(tiles, lineH); v.addView(space(12)); tiles = LinearLayout(act)
        tile("Mind map", R.drawable.ic_map, 0xFF8A5CC9.toInt()) { teach.map() }
        tile(if (Listen.on && Listen.note == note) "Listening" else "Listen", R.drawable.ic_listen, 0xFF2F9E62.toInt()) { teach.listen() }
        tile("Formula sheet", R.drawable.ic_sheet, 0xFFB0506A.toInt()) { teach.sheet() }
        tile("Check work", R.drawable.ic_work, 0xFF5B7A2E.toInt()) { work(Work()) }
        v.addView(tiles, lineH)
        for (r in opens.take(3)) { v.addView(space(12)); v.addView(button(if (r.turns.isEmpty()) "${r.title}  ·  being written" else "Go on  ·  ${r.title}  ${r.at + 1}/${r.count}", icon = R.drawable.ic_after) { run = r; if (r.turns.isNotEmpty() && !(r.test && r.making)) r.began = System.currentTimeMillis(); ask() }, lineH) }
        // What the outline says about tests: a tap sets one up like it.
        if (plan.tests.isNotEmpty()) { v.addView(space(14)); val w = Wrap(act, px(10)); for (t in plan.tests.take(8)) w.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Practise for ${t.name}"; background = Ui.ripple(Ui.round(CARD, 16 * dp), 16 * dp); setPadding(px(14), px(10), px(16), px(10)); layoutParams = ViewGroup.LayoutParams(-2, -2)
            if (t.weight.isNotEmpty()) addView(act.label(t.weight, 13f, 0xFFB9A8FF.toInt(), true).apply { setPadding(0, 0, px(10), 0) }); addView(act.label(t.name, 14.5f).apply { maxLines = 1; maxWidth = px(260); ellipsize = TextUtils.TruncateAt.END }); if (t.from > 0) addView(act.label("  ${t.from}–${t.to}", 13f, Ui.SOFT))
            setOnClickListener { val s = if (t.from == 0) scope else Scope(false, (t.from..t.to).toSet()); val mcq = Regex("(?i)mcq|multiple|objective|quiz").containsMatchIn(t.name + " " + t.about); if (!mcq) { exam(Plan(t.name, listOf(t.name, t.weight, if (t.minutes > 0) "${t.minutes} minutes" else "", t.about).filter { it.isNotEmpty() }.joinToString(", "), s, t.minutes, 0, Regex("(?i)open.?book").containsMatchIn(t.about))); return@setOnClickListener }; val n = 20; setup(Set(t.name, s, count = n, kind = Quiz.Kind.MCQ, test = true, each = if (t.minutes > 0) (t.minutes * 60 / n).coerceIn(30, 120) else 60)) } }); v.addView(w, lineH) }
        if (dones.any { it.test } || works.isNotEmpty()) { v.addView(space(10)); v.addView(Wrap(act, px(10)).apply { for ((n, p, f) in dones.filter { it.test }.take(6).map { Triple(it.title, it.part, { run = it; result() }) } + works.take(4).mapNotNull { w -> w.parts.lastOrNull()?.let { Triple(w.title, it, { report(w) }) } }) addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Result of $n"; background = Ui.ripple(Ui.round(0xFF232326.toInt(), 16 * dp), 16 * dp); setPadding(px(12), px(8), px(14), px(8)); layoutParams = ViewGroup.LayoutParams(-2, -2); setOnClickListener { f() }
            addView(act.label("${(p * 100).roundToInt()}%", 13f, shade(p), true).apply { setPadding(0, 0, px(8), 0) }); addView(act.label(n, 13.5f, Ui.SOFT).apply { maxLines = 1; maxWidth = px(200); ellipsize = TextUtils.TruncateAt.END }) }) }, lineH) }
        v.addView(space(20)); if (topics.isNotEmpty()) v.addView(Bar(topics.groupingBy { it.tone }.eachCount()), LinearLayout.LayoutParams(-1, px(10)))
        val by = topics.groupBy { it.ses.n }; val rows = by.values.map { it[0].ses.rank to it as Any } + plan.sessions.filter { p -> by[p.n] == null }.map { it.n.toDouble() to it as Any }
        for ((_, x) in rows.sortedBy { it.first }) { v.addView(space(12)); if (x is Book.Planned) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Nothing yet for session ${x.n}"; setPadding(px(18), px(9), px(18), px(9)); background = GradientDrawable().apply { cornerRadius = 18 * dp; setStroke(px(1.2f), 0xFF3C3C40.toInt(), 5 * dp, 4 * dp) }
                addView(act.label("${x.n}", 14f, GREY, true).apply { minWidth = px(38) }); addView(act.label(x.title, 14.5f, 0xFF77777C.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)) }, lineH); continue }
            @Suppress("UNCHECKED_CAST") val l = x as List<Quizzer.Topic>; val s = l[0].ses
            v.addView(box().apply { background = Ui.ripple(Ui.round(CARD, 18 * dp), 18 * dp); contentDescription = "Quiz on ${s.title}"; setOnClickListener { setup(Set(s.title, Scope.only(s.n), count = 10)) }
                addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.label(Course.badge(s), 13.5f, -1, true).apply { gravity = Gravity.CENTER; background = Ui.oval(if (s.loose) 0xFF6B57D6.toInt() else SKY) }, LinearLayout.LayoutParams(px(28), px(28)).apply { marginEnd = px(12) }); addView(act.label(s.title, 16f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_open_out, "Read ${s.title}", Ui.SOFT, 36, 9) { go("ses:${s.n}") }) }, lineH)
                addView(space(10)); addView(Wrap(act, px(8)).apply { for (t in l) addView(chip(t.name, t.tone.shade()) { setup(Set(t.name, only(t), count = 5)) }.apply { if (!scope.has(s.n, t.name)) alpha = .4f }) }, lineH) }, lineH) }
        if (topics.isEmpty()) v.addView(act.label("The AI notes come first", 16f, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(0, px(60), 0, 0) }, lineH)
        show(v, 0) }
    /** One topic alone. */
    fun only(t: Quizzer.Topic) = Scope(false, setOf(t.ses.n), topics.filter { it.ses.n == t.ses.n && it.name != t.name }.map { Scope.key(t.ses.n, it.name) }.toSet())
    fun made() = topics.map { it.ses.n }.toSet()
    /** How much of the course sits, in colours. */
    private inner class Bar(val n: Map<Quiz.Tone, Int>) : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); init { contentDescription = "Course so far"; clipToOutline = true; background = Ui.round(GREY, 5 * dp) }
        override fun onDraw(c: Canvas) { val all = n.values.sum().toFloat(); var x = 0f; for (t in listOf(Quiz.Tone.GOOD, Quiz.Tone.FAIR, Quiz.Tone.WEAK)) { val w = width * (n[t] ?: 0) / all; p.color = t.shade(); c.drawRect(x, 0f, x + w, height.toFloat(), p); x += w } } }

    // ---- setting one up
    private class Set(val title: String, var scope: Scope, var count: Int = 10, var kind: Quiz.Kind? = null, var level: Int = 0, var test: Boolean = false, var each: Int = 0, var cost: Double = 0.0)
    private fun setup(s: Set) { val v = column(); val first = screen != 1
        v.addView(act.label(s.title, 23f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, lineH); v.addView(space(16))
        fun again() = setup(s)
        fun <T> line(icon: Int, l: List<Pair<String, T>>, now: T, set: (T) -> Unit) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(CARD, 18 * dp); setPadding(px(16), px(6), px(6), px(6))
            addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.SOFT) }, LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(12) })
            for ((t, x) in l) addView(act.label(t, 14.5f, if (x == now) -1 else Ui.SOFT, x == now).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(if (x == now) Ui.round(SKY, 14 * dp) else null, 14 * dp); setOnClickListener { set(x); again() } }, LinearLayout.LayoutParams(0, px(42), 1f)) }, lineH); v.addView(space(10)) }
        v.addView(picker.block({ s.scope }) { s.scope = it }, lineH); v.addView(space(14))
        line(R.drawable.ic_study, listOf("Practice" to false, "Test" to true), s.test) { s.test = it }
        line(R.drawable.ic_list, listOf("Mix" to null, "MCQ" to Quiz.Kind.MCQ, "Numbers" to Quiz.Kind.SUM, "Written" to Quiz.Kind.WRITE), s.kind) { if ((it == Quiz.Kind.WRITE) != (s.kind == Quiz.Kind.WRITE)) { s.count = if (it == Quiz.Kind.WRITE) 2 else 10; if (it == Quiz.Kind.WRITE) { s.each = 0; s.cost = 0.0 } }; s.kind = it }
        line(R.drawable.ic_pages, (if (s.kind == Quiz.Kind.WRITE) listOf(1, 2, 3, 5) else listOf(5, 10, 20, 30)).map { "$it" to it }, s.count) { s.count = it }
        line(R.drawable.ic_bolt, listOf("Mixed" to 0, "Easy" to 1, "Medium" to 2, "Hard" to 3), s.level) { s.level = it }
        if (s.test) { if (s.kind == Quiz.Kind.WRITE) line(R.drawable.ic_timer, listOf("No timer" to 0, "5 min each" to 300, "10 min each" to 600), s.each) { s.each = it } else { line(R.drawable.ic_timer, listOf("No timer" to 0, "30 s each" to 30, "1 min each" to 60, "1½ min" to 90).let { l -> if (l.any { it.second == s.each }) l else l + ("${s.each} s" to s.each) }, s.each) { s.each = it }
            line(R.drawable.ic_close, listOf("Wrong: 0" to 0.0, "−¼" to .25, "−⅓" to 1 / 3.0), s.cost) { s.cost = it } } }
        v.addView(space(8)); v.addView(button("Start") { if (!picker.ok(s.scope)) return@button; start(s.title, Quizzer.Want(s.scope, s.count, s.kind, s.level), s.test, if (s.test) s.each * s.count else 0, if (s.test) s.cost else 0.0) }, LinearLayout.LayoutParams(-1, px(52)))
        val y = if (first) 0 else (getChildAt(0) as? ScrollView)?.scrollY ?: 0; show(v, 1, 640); if (!first) { (getChildAt(0) as ScrollView).let { it.animate().cancel(); it.alpha = 1f; it.post { it.scrollTo(0, y) } } } }

    // ---- an exam
    private class Plan(val title: String, val about: String, var scope: Scope, var minutes: Int = 0, var marks: Int = 0, var open: Boolean = false) { var use: MutableSet<String>? = null }
    private fun exam(s: Plan) { val use = s.use ?: guides.map { it.id }.toMutableSet().also { s.use = it }; fun again() { exam(s) }; val v = column(); val first = screen != 4
        v.addView(act.label(s.title, 23f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, lineH); v.addView(space(16))
        v.addView(picker.block({ s.scope }) { s.scope = it }, lineH); v.addView(space(14))
        // Old papers only show the style.
        v.addView(box().apply { addView(act.label("Old papers, for the style", 13.5f, Ui.SOFT)); addView(space(10)); addView(Wrap(act, px(8)).apply { for (g in guides) addView(chip(g.name.take(34), 0xFF7C5CE0.toInt(), g.id in use, 14f) { if (!use.add(g.id)) use.remove(g.id); again() }.apply { setOnLongClickListener { if (!g.id.startsWith("note:")) Panel.menu(this@StudyView, this, listOf(Choice("Remove", R.drawable.ic_trash) { sure(this@StudyView, "Remove ${g.name.take(40)}?", "Remove") { store.dropGuide(g.id); guides = guides.filter { it.id != g.id }; again() } })); true } })
            addView(chip("+  Add", 0xFF3D4F86.toInt(), true, 14f) { act.bring { u -> val name = Bring.name(app, u).substringBeforeLast('.'); reading("Reading $name", { tell -> Bring.file(app, u, tell) }) { t -> val g = Store.Guide(UUID.randomUUID().toString(), name, t); store.putGuide(note, g); guides = guides + g; use.add(g.id); again() } } }) }, lineH) }, lineH); v.addView(space(10))
        val own = use.isNotEmpty(); fun <T> line(icon: Int, l: List<Pair<String, T>>, now: T, set: (T) -> Unit) { v.addView(options(icon, l, now) { set(it); again() }, lineH); v.addView(space(10)) }
        line(R.drawable.ic_timer, (listOf((if (own) "As before" else "Usual") to 0, "30" to 30, "60" to 60, "90" to 90, "120" to 120) + if (s.minutes in listOf(0, 30, 60, 90, 120)) emptyList() else listOf("${s.minutes}" to s.minutes)).map { (t, n) -> (if (n > 0) "$t min" else t) to n }, s.minutes) { s.minutes = it }
        line(R.drawable.ic_star, listOf((if (own) "As before " else "Usual ") to 0, "20 marks" to 20, "40" to 40, "50" to 50, "100" to 100), s.marks) { s.marks = it }
        line(R.drawable.ic_read, listOf("Closed book" to false, "Open book" to true), s.open) { s.open = it }
        v.addView(space(8)); v.addView(button("Write the exam") { if (picker.ok(s.scope)) start(s) }, LinearLayout.LayoutParams(-1, px(52))); val y = if (first) 0 else (getChildAt(0) as? ScrollView)?.scrollY ?: 0; show(v, 4, 640); if (!first) calm(y) }
    private fun calm(y: Int) { (getChildAt(0) as ScrollView).let { it.animate().cancel(); it.alpha = 1f; it.post { it.scrollTo(0, y) } } }
    fun <T> options(icon: Int, l: List<Pair<String, T>>, now: T, set: (T) -> Unit) = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(CARD, 18 * dp); setPadding(px(16), px(6), px(6), px(6)); addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.SOFT) }, LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(12) })
        for ((t, x) in l) addView(act.label(t, 14.5f, if (x == now) -1 else Ui.SOFT, x == now).apply { gravity = Gravity.CENTER; contentDescription = t.trim(); background = Ui.ripple(if (x == now) Ui.round(SKY, 14 * dp) else null, 14 * dp); setOnClickListener { set(x) } }, LinearLayout.LayoutParams(0, px(42), 1f)) }
    /** Shows a quiet wait while something is read or checked, then goes on with what came out. */
    fun reading(what: String, f: ((Int, Int) -> Unit) -> String, then: (String) -> Unit) { val say = act.label(what, 15.5f, Ui.SOFT).apply { gravity = Gravity.CENTER }; val was = screen; show(column().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, px(140), 0, 0); addView(ProgressBar(act).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(SKY) }, LinearLayout.LayoutParams(px(46), px(46))); addView(space(18)); addView(say, lineH) }, 6)
        val turn = ++waits; thread(name = "bring") { val x = runCatching { f { a, b -> act.runOnUiThread { if (b > 6) say.text = "$what  ·  $a / $b" } } }; act.runOnUiThread { if (gone || turn != waits) return@runOnUiThread; screen = was; x.onSuccess(then).onFailure { android.util.Log.i("AI", "bring: $it"); act.say(if (it is Trouble) it.message!! else "That didn't work. Try again"); load { home() } } } } }
    private var waits = 0
    private fun start(s: Plan) { val r = Run(note, s.title, true, 5, s.minutes * 60, 0.0, true); run = r; r.making = true; live[r.id] = r; ask(); val g = guides.filter { it.id in (s.use ?: emptySet()) }
        thread(name = "exam") { val x = runCatching { Quizzer.exam(app, store, note, Quizzer.Exam(s.title, s.about, s.scope, s.minutes, s.marks, s.open, g)) }; x.exceptionOrNull()?.let { if (it !is Trouble) android.util.Log.e("AI", "exam", it) }
            act.runOnUiThread { r.making = false; live.remove(r.id); x.onSuccess { (h, l) -> l.forEach { r.turns.add(Turn(it)) }; r.count = l.size; r.rules = h.rules; if (r.seconds == 0) r.seconds = (if (h.minutes > 0) h.minutes else l.sumOf { it.marks } * 3) * 60 }.onFailure { r.trouble = if (it is Trouble) it.message else "That didn't work. Try again" }
                if (r.turns.isNotEmpty()) keepRun(r); if (gone) act.say(r.trouble ?: "${r.title} is ready") else if (run === r && screen == 2) { if (r.turns.isNotEmpty()) r.began = System.currentTimeMillis(); ask() } else if (screen == 0) load { home() } } } }

    // ---- an assignment before it is handed in
    private fun work(w: Work) { val v = column(); fun again() { work(w) }; v.addView(act.label("Check my assignment", 23f, Ui.TEXT, true), lineH); v.addView(space(16))
        fun slot(name: String, icon: Int, have: String, must: Boolean, got: (String, String) -> Unit) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = name; setPadding(px(18), px(15), px(16), px(15)); background = Ui.ripple(if (have.isEmpty()) GradientDrawable().apply { cornerRadius = 18 * dp; setColor(0xFF202022.toInt()); setStroke(px(1.3f), if (must) 0xFF5A6EA8.toInt() else 0xFF44444A.toInt(), 6 * dp, 4 * dp) } else Ui.round(CARD, 18 * dp), 18 * dp)
            addView(ImageView(act).apply { setImageResource(if (have.isEmpty()) icon else R.drawable.ic_check); imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.oval(if (have.isNotEmpty()) GREEN else if (must) SKY else GREY); setPadding(px(10), px(10), px(10), px(10)) }, LinearLayout.LayoutParams(px(42), px(42)).apply { marginEnd = px(14) })
            addView(column().apply { addView(act.label(name, 16.5f, Ui.TEXT, true)); if (have.isNotEmpty() || !must) addView(act.label(have.ifEmpty { "if there is one" }, 13.5f, Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }) }, LinearLayout.LayoutParams(0, -2, 1f))
            fun take(n: String, f: ((Int, Int) -> Unit) -> String) = reading("Reading $n", f) { got(n, it); again() }
            setOnClickListener { view -> store.targets { l -> if (gone) return@targets; Panel.menu(this@StudyView, view, listOf(Choice("From a file", R.drawable.ic_bring) { act.bring { u -> val n = Bring.name(app, u); take(n) { tell -> Bring.file(app, u, tell) } } }) + (if (name == "My work") emptyList() else guides.map { g -> Choice(g.name.take(40), R.drawable.ic_exam) { got(g.name, g.text); again() } }) + l.filter { name != "My work" || it.first != note }.take(25).map { (id, n) -> Choice(n.ifEmpty { "Untitled" }.take(40), R.drawable.ic_notes) { take(n.ifEmpty { "Untitled" }) { tell -> Bring.note(app, store, id, tell) } } } + if (have.isEmpty()) emptyList() else listOf(Choice("Remove", R.drawable.ic_trash) { got("", ""); again() })) } } }, lineH); v.addView(space(12)) }
        slot("The task", R.drawable.ic_exam, w.taskName, true) { n, t -> w.taskName = n; w.task = t }; slot("Marking scheme", R.drawable.ic_list, w.schemeName, false) { n, t -> w.schemeName = n; w.scheme = t }; slot("My work", R.drawable.ic_write, if (w.work.isEmpty()) "" else w.workName, true) { n, t -> w.workName = n; w.work = t }
        v.addView(space(8)); v.addView(button("Check it") { if (w.work.isEmpty()) act.say("Add your work first") else { if (w.title.isEmpty()) w.title = w.workName.substringBeforeLast('.').take(40); reading("Reading it like an examiner. This takes a minute or two", { Quizzer.assess(app, store, note, w.task, w.scheme, w.work) }) { t -> w.said.add(t); w.made = System.currentTimeMillis(); store.putPaper(note, w.pack()); report(w) } } }.apply { alpha = if (w.work.isEmpty()) .5f else 1f }, LinearLayout.LayoutParams(-1, px(52))); show(v, 5, 640) }
    private fun report(w: Work) { val x = w.said.lastOrNull()?.let { Exam.review(it) } ?: return work(w); val v = column().apply { gravity = Gravity.CENTER_HORIZONTAL }; val p = x.got / x.of; val before = w.parts.dropLast(1).lastOrNull()
        v.addView(space(14)); v.addView(Ring(act, p.toFloat(), shade(p), "${num(x.got)}/${num(x.of)}"), LinearLayout.LayoutParams(px(160), px(160))); v.addView(space(10)); v.addView(act.label(w.title, 16f, Ui.TEXT, true), LinearLayout.LayoutParams(-2, -2)); if (before != null) { val d = ((p - before) * 100).roundToInt(); v.addView(act.label(if (d == 0) "same as last time" else if (d > 0) "▲ $d% since last time" else "▼ ${-d}% since last time", 14f, if (d > 0) GREEN else if (d < 0) RED else Ui.SOFT), LinearLayout.LayoutParams(-2, -2)) }; v.addView(space(18))
        v.addView(box().apply { x.parts.forEachIndexed { k, c -> if (k > 0) addView(space(12)); val q = c.got / c.of.coerceAtLeast(.01); addView(LinearLayout(act).apply { addView(act.label(c.name, 15f), LinearLayout.LayoutParams(0, -2, 1f)); addView(act.label("${num(c.got)}/${num(c.of)}", 14.5f, shade(q), true)) }, lineH); addView(space(5)); addView(FrameLayout(act).apply { background = Ui.round(0xFF3A3A3E.toInt(), 3 * dp); addView(Meter(q.toFloat(), shade(q)), LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(-1, px(6))); if (c.why.isNotEmpty() && q < .99) addView(act.label(c.why, 13.5f, Ui.SOFT).apply { setPadding(0, px(5), 0, 0) }, lineH) } }, lineH)
        fun card(color: Int, sign: String, head: String, quote: String, body: String) { v.addView(space(10)); v.addView(box().apply { addView(LinearLayout(act).apply { addView(act.label(sign, 16f, color, true), LinearLayout.LayoutParams(px(28), -2)); addView(column().apply { addView(Said(act, head, 15.5f), lineH); if (quote.isNotEmpty()) addView(act.label("“$quote”", 13.5f, Ui.SOFT).apply { setPadding(0, px(4), 0, 0) }, lineH); if (body.isNotEmpty()) { addView(space(5)); addView(Said(act, body, 15f, 0xFFB9CCFF.toInt()), lineH) } }, LinearLayout.LayoutParams(0, -2, 1f)) }, lineH) }, lineH) }
        if (x.tip.isNotEmpty()) card(0xFF8DB1FF.toInt(), "★", x.tip, "", ""); x.fixes.forEachIndexed { k, f -> card(AMBER, "${k + 1}", f.what, f.where, f.how) }; for (m in x.missing) card(AMBER, "+", m, "", ""); for ((a, b) in x.wrong) card(RED, "✕", a, "", b); for (g in x.good) card(GREEN, "✓", g, "", "")
        v.addView(space(18)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(button("Check a new version", true, R.drawable.ic_retry) { w.work = ""; work(w) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginEnd = px(12) }); addView(button("Done", false) { back() }, LinearLayout.LayoutParams(-2, px(48))) }, lineH); show(v, 7, 720) }
    private inner class Meter(private val q: Float, private val color: Int) : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); override fun onDraw(c: Canvas) { p.color = color; c.drawRoundRect(0f, 0f, width * q.coerceIn(0f, 1f), height.toFloat(), height / 2f, height / 2f, p) } }

    // ---- asking
    /** He explains a topic; what he leaves out comes back to him. */
    fun explain(t: Quizzer.Topic) { val r = Run(note, "Explain it back", false, 1, 0, 0.0); r.turns.add(Turn(Quizzer.tell(t)).apply { byKeys = true }); r.began = System.currentTimeMillis(); run = r; ask() }
    private fun speak(r: Run, t: Turn) { keys(); collect(); if (Tape.id != null) { act.say("A recording is running. Stop it first"); return }; act.microphone { Speak(this) { x -> t.typed = listOf(t.typed.trim(), x).filter { it.isNotEmpty() }.joinToString(" "); t.byKeys = true; if (run === r && screen == 2) ask() } } }
    fun start(title: String, w: Quizzer.Want, test: Boolean, seconds: Int, cost: Double, spot: String = "") { val r = Run(note, title, test, w.count, seconds, cost, spot = spot); run = r; r.making = true; live[r.id] = r; ask()
        thread(name = "quiz") { val t = runCatching { Quizzer.make(app, store, note, w, { r.stop }) { l -> act.runOnUiThread { val none = r.turns.isEmpty(); for (a in l) r.turns.add(Turn(a)); if (run === r && screen == 2 && !gone) { if (none && !r.test) { r.began = System.currentTimeMillis(); ask() } else if (none || r.at >= r.turns.size - l.size) ask() else dots() } } } }.exceptionOrNull()
            if (t != null && t !is Trouble) android.util.Log.e("AI", "quiz", t)
            act.runOnUiThread { r.making = false; live.remove(r.id); if (r.turns.isNotEmpty() && (run !== r || gone) && !r.stop) keepRun(r); r.trouble = t?.let { if (it is Trouble) it.message else "That didn't work. Try again" }; if (run === r && !gone) { if (r.test && r.turns.isNotEmpty() && r.began == 0L && !r.done) { r.began = System.currentTimeMillis(); ask() } else if (!r.done && screen == 2 && (r.turns.isEmpty() || r.at >= r.turns.size)) ask() else dots(); if (r.trouble != null && r.turns.isNotEmpty()) act.say(r.trouble!!) } } } }
    fun again(l: List<Quiz.Ask>) { val r = Run(note, "Mistakes", false, l.size, 0, 0.0); l.shuffled().forEach { r.turns.add(Turn(it)) }; r.began = System.currentTimeMillis(); run = r; ask() }

    private var clock: android.widget.TextView? = null; private var line: LinearLayout? = null
    private val tick = object : Runnable { override fun run() { val r = run ?: return; if (gone || r.done || screen != 2) return; if (r.seconds > 0 && r.began > 0) { val s = r.left; clock?.text = Talk.clock(max(0, s) * 1000L); clock?.setTextColor(if (s < 60) RED else Ui.TEXT); if (s <= 0) { act.say("Time is up"); finish(); return } }; postDelayed(this, 400) } }
    /** One dot for each question: done, here, or still to come. */
    private fun dots() { val r = run ?: return; val l = line ?: return; l.removeAllViews(); val n = if (r.review || !r.making && r.trouble != null) r.turns.size else max(r.count, r.turns.size)
        for (k in 0 until n) { val t = r.turns.getOrNull(k); val shown = !r.test || r.done; val col = if (t == null) 0xFF2E2E32.toInt() else if (shown && t.score != null) shade(t.score) else if (r.test && !t.open) SKY else GREY
            l.addView(FrameLayout(act).apply { contentDescription = "Question ${k + 1}"; addView(View(act).apply { background = Ui.round(col, 4 * dp) }, LayoutParams(-1, px(if (k == r.at) 9 else 5), Gravity.CENTER)); if (t != null && (r.test || r.review || t.score != null || k <= r.turns.count { it.score != null })) setOnClickListener { keys(); r.at = k; ask() } }, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(if (n > 20) 1 else 2); marginEnd = px(if (n > 20) 1 else 2) }) } }

    private fun ask() { collect(); val r = run ?: return; val v = column(); removeCallbacks(tick); if (r.turns.isNotEmpty()) keepRun(r); val waiting = r.turns.isEmpty() || r.at >= r.turns.size || r.test && r.making && r.began == 0L
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.iconButton(R.drawable.ic_close, "Leave quiz", Ui.SOFT, 40, 10) { back() }); line = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }; addView(line, LinearLayout.LayoutParams(0, px(40), 1f).apply { marginStart = px(8); marginEnd = px(12) })
            clock = act.label(if (r.seconds > 0 && !r.done) Talk.clock(max(0, r.left) * 1000L) else if (waiting) "" else "${r.at + 1}/${max(r.count, r.turns.size)}", 15f, Ui.TEXT, true).apply { contentDescription = "Quiz clock" }; addView(clock) }, lineH); dots(); v.addView(space(14))
        if (waiting) { v.addView(column().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, px(110), 0, 0)
            if (r.trouble != null && !r.making || !r.making) { addView(act.label(r.trouble ?: "No more questions", 16.5f, Ui.TEXT).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2)); addView(space(20)); addView(button(if (r.turns.any { it.score != null }) "See the result" else "Back") { if (r.turns.any { it.score != null }) finish() else back() }, LinearLayout.LayoutParams(-2, px(48))) }
            else { addView(ProgressBar(act).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(SKY) }, LinearLayout.LayoutParams(px(46), px(46)).apply { gravity = Gravity.CENTER_HORIZONTAL }); addView(space(18)); addView(act.label(if (r.exam) "Writing your exam. This takes a few minutes" else if (r.test && r.turns.isNotEmpty()) "${r.turns.size} of ${r.count} ready" else "Writing and checking questions", 15.5f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2)) } }, lineH); show(v, 2, 760); return }
        if (r.turns[r.at].let { it.ask.kind == Quiz.Kind.WRITE && it.score == null && !it.busy && !it.byKeys } && !r.done) { sheet(r, r.turns[r.at]); return }
        val t = r.turns[r.at]; val a = t.ask; val shown = t.score != null && (!r.test || r.done) || r.review
        v.addView(act.label(a.topic + if (a.kind == Quiz.Kind.WRITE) "  ·  ${a.marks} marks" else "", 13.5f, 0xFF8DB1FF.toInt(), true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lineH); v.addView(space(8)); said(v, a.q, if (a.q.length > 260) 17f else 19f, "Question: ${a.q}"); v.addView(space(18))
        when (a.kind) {
            Quiz.Kind.MCQ -> { val (l, right) = a.choices(); l.forEachIndexed { k, s -> val good = shown && k == right; val bad = shown && k == t.pick && k != right; val on = !shown && k == t.pick
                v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Choice ${'A' + k}"; setPadding(px(14), px(12), px(16), px(12)); background = Ui.ripple(GradientDrawable().apply { cornerRadius = 16 * dp; setColor(if (good) 0xFF1F3D29.toInt() else if (bad) 0xFF4A2523.toInt() else if (on) 0xFF22345C.toInt() else CARD); setStroke(px(1.5f), if (good) GREEN else if (bad) RED else if (on) SKY else 0xFF38383C.toInt()) }, 16 * dp)
                    addView(act.label("${'A' + k}", 14f, -1, true).apply { gravity = Gravity.CENTER; background = Ui.oval(if (good) GREEN else if (bad) RED else if (on) SKY else 0xFF444449.toInt()) }, LinearLayout.LayoutParams(px(28), px(28)).apply { marginEnd = px(14) }); addView(Said(act, s, 16.5f), LinearLayout.LayoutParams(0, -2, 1f))
                    if (!shown) setOnClickListener { if (r.test) { t.pick = if (t.pick == k) -1 else k } else { t.pick = k; score(t, if (k == right) 1.0 else 0.0) }; ask() } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) }) } }
            Quiz.Kind.SUM -> { val f = field(t, "Your number", false, shown); v.addView(f, LinearLayout.LayoutParams(-1, px(56))); v.addView(space(12)); fun check() { if (t.typed.isBlank()) return; if (Quiz.number(t.typed) == null) { act.say("Write a number"); return }; keys(); score(t, if (Quiz.same(t.typed, a.right)) 1.0 else 0.0); ask() }
                f.setOnEditorActionListener { _, _, _ -> if (!r.test && !shown) check() else keys(); true }
                if (shown) v.addView(box(if (t.score == 1.0) 0xFF1F3D29.toInt() else 0xFF4A2523.toInt()).apply { addView(Said(act, a.right, 17f)) }, lineH) else if (!r.test) v.addView(button("Check") { check() }, LinearLayout.LayoutParams(-1, px(50))) }
            Quiz.Kind.WRITE -> written(v, r, t, shown) }
        if (shown && (a.kind != Quiz.Kind.WRITE || t.mark != null || r.review)) why(v, t)
        if (shown && Quizzer.told(a) && !r.review && r.turns.last() === t && r.turns.size < 5) Quizzer.back(t.said)?.let { q -> v.addView(space(12)); v.addView(box(0xFF22345C.toInt()).apply { contentDescription = "A question back"; addView(Said(act, q, 17f)); addView(space(12)); addView(button("Answer it", icon = R.drawable.ic_teach) { topics.find { it.ses.n == a.ses && it.name == a.topic }?.let { x -> r.turns.add(Turn(Quizzer.tell(x, q, 5)).apply { byKeys = true }); r.count = r.turns.size; r.at = r.turns.size - 1; ask() } }, LinearLayout.LayoutParams(-2, px(46))) }, lineH) }
        v.addView(space(18)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; val last = r.at == (if (r.making || r.test && !r.done) max(r.turns.size, if (r.making) r.count else 0) else r.turns.size) - 1
            if ((r.test || r.review) && r.at > 0) addView(button("Before", false) { keys(); r.at--; ask() }, LinearLayout.LayoutParams(-2, px(48))); addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            if (r.review) { if (!last) addView(button("Next") { r.at++; ask() }, LinearLayout.LayoutParams(-2, px(48))) else addView(button("Done") { back() }, LinearLayout.LayoutParams(-2, px(48))) }
            else if (r.test) { if (!last) addView(button("Next") { keys(); r.at++; ask() }, LinearLayout.LayoutParams(-2, px(48))); addView(button("Hand in", last) { b -> keys(); hand(r, b, this@StudyView) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginStart = px(10) }) }
            else if (shown) addView(button(if (last) "See the result" else "Next") { keys(); if (last) finish() else { r.at++; ask() } }, LinearLayout.LayoutParams(-2, px(48)))
            else addView(button("Skip", false) { keys(); if (last) finish() else { r.at++; ask() } }, LinearLayout.LayoutParams(-2, px(48))) }, lineH)
        val y = if (shownAt === t && screen == 2) (getChildAt(0) as? ScrollView)?.scrollY ?: 0 else 0; val same = shownAt === t && screen == 2; shownAt = t; show(v, 2, 760); if (same) (getChildAt(0) as ScrollView).let { s -> s.animate().cancel(); s.alpha = 1f; s.post { s.scrollTo(0, y) } }; post(tick) }
    private var shownAt: Turn? = null

    private fun field(t: Turn, hint: String, long: Boolean, locked: Boolean) = EditText(act).apply { setText(t.typed); this.hint = hint; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 17f; contentDescription = hint; isEnabled = !locked; background = Ui.round(0xFF232326.toInt(), 16 * dp); setPadding(px(18), px(14), px(18), px(14)); gravity = if (long) Gravity.TOP else Gravity.CENTER_VERTICAL
        inputType = if (long) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT else InputType.TYPE_CLASS_TEXT; imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or if (long) 0 else android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun afterTextChanged(s: android.text.Editable?) { t.typed = s.toString(); dots() } }) }

    private fun hand(r: Run, b: View, host: FrameLayout) { val open = r.turns.count { it.open }; if (open == 0) finish() else Panel.menu(host, b, listOf(Choice("Hand in with $open open", R.drawable.ic_check) { finish() }, Choice("Go on", R.drawable.ic_after) {}), above = host === this) }

    /** A question above real pages with the whole toolbar: pens, colours, widths, eraser, as many pages as he needs. */
    private var folded = false
    private fun sheet(r: Run, t: Turn) { if (t.sheet.isEmpty()) { t.sheet = store.answerSheet(); keepRun(r) }; shownAt = t; screen = 2; val a = t.ask; val last = r.at == (if (r.making) max(r.turns.size, r.count) else r.turns.size) - 1; val host = parent as FrameLayout; val last0 = r.turns.size - 1
        val bar = column().apply { contentDescription = "Question sheet"; setBackgroundColor(GROUND); setPadding(px(14), px(6), px(14), px(8)); isClickable = true }
        line = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }; clock = act.label(if (r.seconds > 0) Talk.clock(max(0, r.left) * 1000L) else "${r.at + 1}/${max(r.count, r.turns.size)}", 15f, Ui.TEXT, true).apply { contentDescription = "Quiz clock" }
        bar.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.iconButton(R.drawable.ic_close, "Leave quiz", Ui.SOFT, 38, 10) { back() }); addView(line, LinearLayout.LayoutParams(0, px(36), 1f).apply { marginStart = px(6); marginEnd = px(10) }); addView(clock)
            addView(act.iconButton(R.drawable.ic_keyboard, "Answer with keyboard", Ui.SOFT, 38, 9) { collect(); t.byKeys = true; ask() }); addView(act.iconButton(R.drawable.ic_mic, "Speak the answer", Ui.SOFT, 38, 9) { speak(r, t) })
            fun next() { collect(); if (r.at < last0 || r.making) { r.at++; ask() } else finish() }
            if (r.test) { if (r.at > 0) addView(act.iconButton(R.drawable.ic_before, "Before", Ui.TEXT, 38, 9) { collect(); r.at--; ask() }); if (!last) addView(act.iconButton(R.drawable.ic_after, "Next", Ui.TEXT, 38, 9) { next() }); addView(button("Hand in", last) { b -> collect(); hand(r, b, host) }.apply { minimumHeight = px(38); setPadding(px(16), 0, px(16), 0) }, LinearLayout.LayoutParams(-2, px(38)).apply { marginStart = px(8) }) }
            else { addView(button("Skip", false) { next() }.apply { minimumHeight = px(38); setPadding(px(14), 0, px(14), 0) }, LinearLayout.LayoutParams(-2, px(38)).apply { marginStart = px(4) })
                addView(button("Mark it") { collect(); if (t.open) act.say("Write an answer first") else { mark(r, t, false) { if (run === r && !gone && screen == 2) ask() }; ask() } }.apply { minimumHeight = px(38); setPadding(px(16), 0, px(16), 0) }, LinearLayout.LayoutParams(-2, px(38)).apply { marginStart = px(8) }) } }, lineH)
        val text = column().apply { addView(act.label(a.topic + "  ·  ${a.marks} marks", 12.5f, 0xFF8DB1FF.toInt(), true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lineH); addView(space(4)); said(this, a.q, 16f, "Question: ${a.q}") }
        val most = act.resources.displayMetrics.heightPixels * 3 / 10; val scroll = object : ScrollView(act) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(if (folded) px(44) else most, MeasureSpec.AT_MOST)) }.apply { addView(text) }
        bar.addView(LinearLayout(act).apply { addView(scroll, LinearLayout.LayoutParams(0, -2, 1f)); lateinit var c: ImageView; c = act.iconButton(R.drawable.ic_chevron, "Fold the question", Ui.SOFT, 36, 8) { folded = !folded; c.animate().rotation(if (folded) 180f else 0f).setDuration(200).start(); scroll.scrollTo(0, 0); scroll.requestLayout() }; c.rotation = if (folded) 180f else 0f; addView(c) }, lineH)
        removeAllViewsButPanels(); visibility = GONE; act.answer(t.sheet, bar); dots(); post(tick) }
    private fun removeAllViewsButPanels() { (0 until childCount).map { getChildAt(it) }.filter { it !is Panel }.forEach { removeView(it) } }

    /** Paragraphs and tables of a text. */
    fun said(v: LinearLayout, t: String, size: Float, name: String? = null) { Exam.blocks(t).forEachIndexed { n, b -> if (n > 0) v.addView(space(8)); if (b is String) v.addView(Said(act, b, size).apply { if (n == 0 && name != null) contentDescription = name }, lineH) else { @Suppress("UNCHECKED_CAST") val rows = b as List<List<String>>
            v.addView(column().apply { background = GradientDrawable().apply { cornerRadius = 10 * dp; setStroke(px(1), 0xFF44444A.toInt()) }; clipToOutline = true; contentDescription = "Table"; rows.forEachIndexed { k, r -> addView(LinearLayout(act).apply { if (k == 0) setBackgroundColor(0xFF303035.toInt()) else if (k % 2 == 0) setBackgroundColor(0xFF242427.toInt()); for (c in r) addView(Said(act, c, size - 2.5f, if (k == 0) 0xFFC9D6FF.toInt() else Ui.TEXT, k == 0).apply { setPadding(px(10), px(6), px(8), px(6)) }, LinearLayout.LayoutParams(0, -2, 1f)) }, lineH) } }, lineH) } } }

    private fun written(v: LinearLayout, r: Run, t: Turn, shown: Boolean) { val a = t.ask
        if (shown || t.busy) { if (t.drawn && t.sheet.isNotEmpty()) { val box = column().apply { contentDescription = "Your answer" }; v.addView(box, lineH); thread { val l = runCatching { pictures(t) }.getOrDefault(emptyList()); post { if (!gone) for (b in l) box.addView(ImageView(act).apply { setImageBitmap(b); adjustViewBounds = true; background = Ui.round(-1, 12 * dp); clipToOutline = true; setOnClickListener { Viewer.show(act.window.decorView.findViewById(android.R.id.content), b) } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) }) } } }
            if (t.typed.isNotBlank()) v.addView(box(0xFF232326.toInt()).apply { addView(Said(act, t.typed, 16f)) }, lineH) }
        else { v.addView(LinearLayout(act).apply { addView(act.iconButton(R.drawable.ic_pen, "Answer with pen", Ui.SOFT, 40, 9) { t.byKeys = false; keys(); ask() }); addView(act.iconButton(R.drawable.ic_keyboard, "Answer with keyboard", -1, 40, 9) {}.apply { background = Ui.ripple(Ui.round(SKY, 20 * dp), 20 * dp) }); if (!Quizzer.told(a)) addView(act.iconButton(R.drawable.ic_mic, "Speak the answer", Ui.SOFT, 40, 9) { speak(r, t) }) }, lineH)
            // Explaining is done best by talking.
            if (Quizzer.told(a)) { v.addView(space(8)); v.addView(button(if (t.typed.isBlank()) "Speak" else "Say more", t.typed.isBlank(), R.drawable.ic_mic) { speak(r, t) }.apply { contentDescription = "Speak the answer" }, LinearLayout.LayoutParams(-1, px(60))) }; v.addView(space(8)); v.addView(field(t, "Your answer", true, false).apply { minimumHeight = px(220) }, lineH)
            if (!r.test) { v.addView(space(12)); v.addView(button("Mark it") { if (t.open) act.say("Write an answer first") else { keys(); mark(r, t, false) { if (run === r && !gone && screen == 2) ask() }; ask() } }, LinearLayout.LayoutParams(-1, px(50))) } }
        if (t.busy) { v.addView(space(16)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(ProgressBar(act), LinearLayout.LayoutParams(px(26), px(26)).apply { marginEnd = px(12) }); addView(act.label("Marking", 15f, Ui.SOFT)) }, lineH) }
        t.mark?.takeIf { shown }?.let { m -> v.addView(space(14)); v.addView(box().apply { addView(act.label("${num(m.score * a.marks)} / ${a.marks}", 24f, shade(m.score), true).apply { contentDescription = "Marks" }); for ((l, col, sign) in listOf(Triple(m.got, GREEN, "✓"), Triple(m.miss, AMBER, "+"), Triple(m.wrong, RED, "✕"))) for (s in l) { addView(space(8)); addView(LinearLayout(act).apply { addView(act.label(sign, 16f, col, true), LinearLayout.LayoutParams(px(26), -2)); addView(Said(act, s, 15.5f), LinearLayout.LayoutParams(0, -2, 1f)) }, lineH) }
            if (m.tip.isNotEmpty()) { addView(space(12)); addView(Said(act, m.tip, 15.5f, 0xFF8DB1FF.toInt())) } }, lineH) } }
    private fun num(x: Double) = (x * 100).roundToInt().let { if (it % 100 == 0) "${it / 100}" else if (it % 10 == 0) "${it / 100.0}" else String.format(java.util.Locale.US, "%.2f", x) }
    /** The pages he wrote on, cut off below the last line. */
    private fun pictures(t: Turn): List<android.graphics.Bitmap> { store.flush(); return store.allPages(t.sheet).mapNotNull { p -> val n = store.part(t.sheet, setOf(p)); val foot = n.items.maxOfOrNull { (it.y - com.aakash.infinitenotes.core.Big.ZERO) + it.bottom / it.scale } ?: return@mapNotNull null; val b = Export.reading(app, n, null).firstOrNull() ?: return@mapNotNull null
            val h = (b.height * (foot + 50) / n.pages[0].h).toInt().coerceIn(1, b.height); Bring.small(if (h < b.height) android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, h) else b, 1500) }.take(14) }
    private fun mark(r: Run, t: Turn, patient: Boolean, then: () -> Unit) { t.busy = true
        thread(name = "mark") { val m = runCatching { Quizzer.mark(app, t.ask, t.typed, if (t.drawn) pictures(t) else emptyList(), patient) }; act.runOnUiThread { t.busy = false; m.onSuccess { t.said = it; score(t, t.mark!!.score); keepRun(r) }.onFailure { android.util.Log.i("AI", "mark: $it"); act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") }; then() } } }
    private fun score(t: Turn, s: Double) { t.score = s; val a = t.ask; val his = when (a.kind) { Quiz.Kind.MCQ -> a.choices().first.getOrNull(t.pick) ?: ""; Quiz.Kind.SUM -> t.typed; Quiz.Kind.WRITE -> t.mark?.let { m -> (m.wrong.map { "wrong: $it" } + m.miss.map { "left out: $it" }).joinToString("; ") } ?: "" }; thread { if (Quizzer.told(a)) store.putSign(note, Store.Sign(a.ses, a.topic, System.currentTimeMillis(), s, if (a.marks > 5) 2.0 else 1.0, if (his.isEmpty()) "" else "when he explained it he $his")) else store.putReply(a.id, s, his) } }

    /** Why the answer is right, where it stands, and a longer explanation if that isn't enough. */
    private fun why(v: LinearLayout, t: Turn) { val a = t.ask; v.addView(space(8)); v.addView(box().apply { if (Quizzer.told(a)) { if (t.more == null) addView(act.label(a.topic, 15f, Ui.TEXT, true)) } else if (a.kind == Quiz.Kind.WRITE) { said(this, a.right, 15.5f); if (a.why.isNotEmpty()) addView(space(10)) }; if (a.why.isNotEmpty()) addView(Said(act, a.why, 15.5f, if (a.kind == Quiz.Kind.WRITE) Ui.SOFT else Ui.TEXT).apply { contentDescription = "Why: ${a.why}" }, lineH)
        t.more?.let { addView(space(12)); addView(Said(act, it, 15.5f, 0xFFB9CCFF.toInt()).apply { contentDescription = "Explained: $it" }, lineH) }; addView(space(12))
        addView(Wrap(act, px(8)).apply { for (l in a.links) source(l)?.let { (n, f) -> addView(chip(n, 0, false) { f() }) }
            if (t.more == null) addView(chip(if (t.busy) "…" else "Explain more", 0xFF3D4F86.toInt()) { if (!t.busy) { t.busy = true; ask(); val his = when (a.kind) { Quiz.Kind.MCQ -> if (t.score == 1.0) "" else a.choices().first.getOrNull(t.pick) ?: ""; else -> t.typed }
                thread { val e = runCatching { Quizzer.explain(app, a, his) }; act.runOnUiThread { t.busy = false; e.onSuccess { t.more = it }.onFailure { act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") }; if (!gone && screen == 2 && shownAt === t) ask() } } } })
            if (Quizzer.told(a)) addView(chip("Read it", 0, false) { go("top:${a.ses}:${a.topic}") }) else addView(chip(if (t.out) "Thrown out" else "Bad question", 0, false) { if (!t.out) { t.out = true; thread { store.dropAsk(a.id) }; ask() } }) }, lineH) }, lineH) }
    fun source(l: String): Pair<String, () -> Unit>? = if (l.startsWith("p:")) sheets[l.substring(2)]?.let { s -> (if (s.pdf != null) "Slide ${s.pdfPage + 1}" else "My notes, page ${s.number}") to { peek(s) } } else if (l.startsWith("s:")) "▶ ${Talk.clock(l.substringAfterLast(':').toLongOrNull() ?: 0)}" to { go(l) } else null
    private fun peek(s: Store.Sheet) { val pic = ImageView(act).apply { adjustViewBounds = true; contentDescription = "Source page"; minimumHeight = px(300) }; lateinit var p: Panel; p = Panel.middle(this, ScrollView(act).apply { addView(column().apply { addView(pic, lineH); addView(button("Open in my notes", false, R.drawable.ic_open_out) { p.close(); go("p:${s.id}") }, LinearLayout.LayoutParams(-1, px(50)).apply { setMargins(px(12), px(12), px(12), px(12)) }) }) }, 640)
        thread { val b = runCatching { Export.reading(app, store.part(note, setOf(s.id)), null).firstOrNull() }.getOrNull(); post { pic.minimumHeight = 0; pic.setImageBitmap(b) } } }

    // ---- what came of it
    private fun finish() { collect(); val r = run ?: return; r.stop = true; if (r.began > 0) { r.used += System.currentTimeMillis() - r.began; r.began = 0 }; r.done = true; removeCallbacks(tick)
        if (r.test) for (t in r.turns) if (!t.open) when (t.ask.kind) { Quiz.Kind.MCQ -> score(t, if (t.pick == t.ask.choices().second) 1.0 else 0.0); Quiz.Kind.SUM -> score(t, if (Quiz.same(t.typed, t.ask.right)) 1.0 else 0.0); Quiz.Kind.WRITE -> Unit }
        // A weak spot is repaired when a quiz about it went well.
        if (r.spot.isNotEmpty() && r.seen.size >= 3 && r.part >= .8) { val id = r.spot; r.spot = ""; thread { store.fixSpot(id) }; act.say("Weak spot repaired") }
        keepRun(r); if (r.test) markAll(r); result() }
    private fun toMark(r: Run) = r.turns.filter { it.ask.kind == Quiz.Kind.WRITE && !it.open && it.score == null && !it.out }
    /** Marks the written answers one after the other. It goes on when he looks at something else. */
    private fun markAll(r: Run) { val todo = toMark(r); if (todo.isEmpty()) return; todo.forEach { it.busy = true }; live[r.id] = r
        fun next(n: Int) { val t = todo.getOrNull(n); if (t == null) { live.remove(r.id); return }; mark(r, t, true) { if (run === r && !gone && screen == 3) result(); next(n + 1) } }; next(0) }
    private fun result() { val r = run ?: return; val v = column().apply { gravity = Gravity.CENTER_HORIZONTAL }; val seen = r.seen; val (got, of) = Quiz.total(seen.map { it.ask to it.score }, r.cost); val busy = r.turns.any { it.busy && it.ask.kind == Quiz.Kind.WRITE }; val part = if (of == 0) 0.0 else (got / of).coerceIn(0.0, 1.0)
        v.addView(space(20)); v.addView(if (busy) ProgressBar(act) else Ring(act, part.toFloat(), shade(part), "${(part * 100).roundToInt()}%"), LinearLayout.LayoutParams(px(170), px(170)).apply { gravity = Gravity.CENTER_HORIZONTAL }); v.addView(space(14))
        v.addView(act.label(if (busy) "Marking ${seen.count { it.ask.kind == Quiz.Kind.WRITE && !it.busy && it.score != null } + 1} of ${seen.count { it.ask.kind == Quiz.Kind.WRITE && !it.open }}" else "${num(got)} / $of   ·   ${Talk.clock(r.used)}", 17f, Ui.TEXT, true).apply { contentDescription = "Points" }, LinearLayout.LayoutParams(-2, -2)); v.addView(space(22))
        val bad = seen.filter { (it.score ?: 0.0) < .7 && it.ask.kind != Quiz.Kind.WRITE }.map { it.ask }
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; if (bad.isNotEmpty()) addView(button("Practise mistakes", true, R.drawable.ic_retry) { again(bad) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginEnd = px(12) }); addView(button("Done", bad.isEmpty()) { back() }, LinearLayout.LayoutParams(-2, px(48))) }, lineH); v.addView(space(22))
        if (!busy && toMark(r).isNotEmpty()) { v.addView(button("Mark the rest", true, R.drawable.ic_retry) { markAll(r); result() }, LinearLayout.LayoutParams(-2, px(48)).apply { gravity = Gravity.CENTER_HORIZONTAL }); v.addView(space(18)) }
        // What to look at next: the topics where marks were lost.
        val weak = seen.filter { (it.score ?: 0.0) < .6 }.map { it.ask.ses to it.ask.topic }.distinct().mapNotNull { (s, n) -> topics.find { it.ses.n == s && it.name == n } }; if (!busy && r.test && weak.isNotEmpty()) { v.addView(Wrap(act, px(8)).apply { contentDescription = "Topics to repeat"; for (t in weak.take(8)) addView(chip(t.name, RED) { setup(Set(t.name, only(t), count = 5)) }) }, lineH); v.addView(space(18)) }
        for (t in seen) { val k = r.turns.indexOf(t); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Review question ${k + 1}"; background = Ui.ripple(Ui.round(CARD, 16 * dp), 16 * dp); setPadding(px(14), px(11), px(16), px(11)); addView(View(act).apply { background = Ui.oval(if (t.busy) 0xFF444449.toInt() else shade(t.score)) }, LinearLayout.LayoutParams(px(12), px(12)).apply { marginEnd = px(14) })
            addView(Said(act, t.ask.q.replace('\n', ' ').let { if (it.length > 130 && "\\(" !in it) it.take(128) + "…" else it }, 15f), LinearLayout.LayoutParams(0, -2, 1f)); if (t.ask.kind == Quiz.Kind.WRITE || r.exam) addView(act.label("${t.score?.let { num(it * t.ask.marks) } ?: "–"}/${t.ask.marks}", 14f, if (t.busy) Ui.SOFT else shade(t.score), true).apply { setPadding(px(12), 0, 0, 0) }); setOnClickListener { r.review = true; r.at = k; ask() } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) }) }
        show(v, 3, 760) }
}
