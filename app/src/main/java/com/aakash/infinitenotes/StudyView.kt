package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.StaticLayout
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Quiz
import com.aakash.infinitenotes.core.Talk
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

private const val SKY = 0xFF3E7BFA.toInt()
private const val GROUND = 0xFF1B1B1D.toInt()
private const val CARD = 0xFF29292C.toInt()
private const val GREEN = 0xFF3FA65B.toInt()
private const val RED = 0xFFE5534B.toInt()
private const val AMBER = 0xFFE0A030.toInt()
private const val GREY = 0xFF55555A.toInt()
private fun Quiz.Tone.shade() = when (this) { Quiz.Tone.NEW -> GREY; Quiz.Tone.WEAK -> RED; Quiz.Tone.FAIR -> AMBER; Quiz.Tone.GOOD -> GREEN }
private fun shade(s: Double?) = if (s == null) GREY else if (s < .5) RED else if (s < .8) AMBER else GREEN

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

/** A sheet to answer on with the pen. */
@SuppressLint("ViewConstructor")
class AnswerPad(c: Context, private val ink: MutableList<Path>, private val changed: () -> Unit) : View(c) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = 0xFFF2F2F4.toInt() }
    private val line = Paint().apply { color = 0xFF36363A.toInt(); strokeWidth = dp }
    private var at: Path? = null; private var stylus = false; private var rub = false; private var lx = 0f; private var ly = 0f
    init { background = Ui.round(0xFF232326.toInt(), 16 * dp); contentDescription = "Answer sheet" }
    fun undo() { if (ink.isNotEmpty()) { ink.removeAt(ink.size - 1); invalidate(); changed() } }
    fun wipe() { ink.clear(); invalidate(); changed() }
    private fun to(x: Float, y: Float) { at?.quadTo(lx, ly, (lx + x) / 2, (ly + y) / 2); lx = x; ly = y }
    private fun rub(x: Float, y: Float) { val r = RectF(x - 9 * dp, y - 9 * dp, x + 9 * dp, y + 9 * dp); val p = FloatArray(2); if (ink.removeAll { s -> val m = android.graphics.PathMeasure(s, false); var d = 0f; var hit = false; while (!hit && d <= m.length) { m.getPosTan(d, p, null); hit = r.contains(p[0], p[1]); d += 5 * dp }; hit }) { invalidate(); changed() } }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { val s = e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER; if (s) stylus = true else if (stylus) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); rub = e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER || e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0; if (rub) rub(e.x, e.y) else { at = Path().apply { moveTo(e.x, e.y); lineTo(e.x + .1f, e.y) }.also(ink::add); lx = e.x; ly = e.y } }
            MotionEvent.ACTION_MOVE -> { for (h in 0 until e.historySize) if (rub) rub(e.getHistoricalX(h), e.getHistoricalY(h)) else to(e.getHistoricalX(h), e.getHistoricalY(h)); if (rub) rub(e.x, e.y) else to(e.x, e.y) }
            MotionEvent.ACTION_UP -> { at?.lineTo(e.x, e.y); at = null; changed() } }; invalidate(); return true }
    override fun onDraw(c: Canvas) { var y = 44 * dp; while (y < height - 8 * dp) { c.drawLine(16 * dp, y, width - 16 * dp, y, line); y += 38 * dp }; for (p in ink) c.drawPath(p, pen) }
    companion object { fun shot(ink: List<Path>, dp: Float): Bitmap { val r = RectF(); val q = RectF(); for (p in ink) { p.computeBounds(q, false); q.inset(-dp, -dp); r.union(q) }; r.inset(-16 * dp, -16 * dp); val f = minOf(1f, 2000 / max(r.width(), r.height()))
        val b = Bitmap.createBitmap((r.width() * f).toInt().coerceAtLeast(1), (r.height() * f).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val g = Canvas(b); g.drawColor(Color.WHITE); g.scale(f, f); g.translate(-r.left, -r.top)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.BLACK }; for (s in ink) g.drawPath(s, p); return b } }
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
class StudyView(private val act: MainActivity, private val store: Store, private val c: Store.Course, private val go: (String) -> Unit) : FrameLayout(act) {
    private val app = act.applicationContext
    private val note = c.note
    private var topics: List<Quizzer.Topic> = emptyList(); private var wrong: List<Quiz.Ask> = emptyList(); private var plan = Book.Plan(emptyList(), emptyList()); private var sheets: Map<String, Store.Sheet> = emptyMap()
    private var gone = false
    private var screen = 0 // 0 map, 1 setup, 2 questions, 3 result
    private var run: Run? = null
    private val lineH get() = LinearLayout.LayoutParams(-1, -2)

    /** One question with what he did with it. */
    private class Turn(val ask: Quiz.Ask) { var pick = -1; var typed = ""; val ink = ArrayList<Path>(); var score: Double? = null; var mark: Quiz.Mark? = null; var busy = false; var more: String? = null; var out = false; var padH = 420
        val open get() = when (ask.kind) { Quiz.Kind.MCQ -> pick < 0; Quiz.Kind.SUM -> typed.isBlank(); Quiz.Kind.WRITE -> typed.isBlank() && ink.isEmpty() } }
    private class Run(val note: String, val title: String, val test: Boolean, val count: Int, val seconds: Int, val cost: Double) { val turns = ArrayList<Turn>(); var at = 0; var making = false; var trouble: String? = null; var stop = false; var began = 0L; var used = 0L; var done = false; var review = false
        val left get() = seconds - ((used + if (began > 0) System.currentTimeMillis() - began else 0) / 1000).toInt() }
    private companion object { /** A quiz that was left in the middle can be taken up again. */ var paused: Run? = null }

    init { setBackgroundColor(GROUND); isClickable = true; elevation = 11 * dp; outlineProvider = null; contentDescription = "Study side"; load { home() } }
    fun end() { gone = true; removeCallbacks(tick); pause(); keys() }
    private fun pause() { val r = run ?: return; if (r.began > 0) { r.used += System.currentTimeMillis() - r.began; r.began = 0 }; if (screen == 2 && !r.done && r.turns.isNotEmpty()) paused = r else if (r.turns.isEmpty()) r.stop = true; run = null }
    private fun keys() = act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    /** Back goes one step: out of a question to the map, and from there out of the study side. */
    fun back(): Boolean { Panel.top(this)?.let { it.close(); return true }; return when { screen == 0 -> false; screen == 2 && run?.review == true -> { run!!.review = false; result(); true } else -> { pause(); keys(); load { home() }; true } } }

    private fun load(then: () -> Unit) { thread { val r = runCatching { val a = store.asked(note); val t = Quizzer.topics(store, note, a); val s = store.sheets(note).associateBy { it.id }; val p = store.courseNow(note)?.let(Course::planOf) ?: plan
        post { if (!gone) { topics = t; sheets = s; plan = p; wrong = a.filter { x -> x.scores.isNotEmpty() && x.scores.last() < .7 && x.ask.kind != Quiz.Kind.WRITE }.sortedBy { it.last }.map { it.ask }; then() } } }; r.onFailure { android.util.Log.e("AI", "study", it) } } }

    // ---- building blocks
    private fun column() = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private fun show(v: View, n: Int, wide: Int = 820) { screen = n; val old = (0 until childCount).map { getChildAt(it) }.filter { it !is Panel }
        val room = act.resources.displayMetrics.widthPixels; val s = ScrollView(act).apply { isFillViewport = true; clipToPadding = false; addView(FrameLayout(act).apply { setPadding(px(22), px(16), px(22), px(36)); addView(v, LayoutParams(minOf(px(wide), room - px(44)), -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP)) }) }
        addView(s, 0, LayoutParams(-1, -1)); s.alpha = 0f; s.animate().alpha(1f).setDuration(180).start(); old.forEach { removeView(it) } }
    private fun chip(t: String, color: Int, fill: Boolean = true, size: Float = 13.5f, click: (View) -> Unit) = act.label(t, size, if (fill) -1 else Ui.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = px(330); contentDescription = t; setPadding(px(13), px(7), px(13), px(7)); val b = GradientDrawable().apply { cornerRadius = 17 * dp; if (fill) setColor(color) else { setColor(0xFF333337.toInt()) } }; background = Ui.ripple(b, 17 * dp); setOnClickListener(click); layoutParams = ViewGroup.LayoutParams(-2, -2) }
    private fun button(t: String, main: Boolean = true, icon: Int = 0, click: (View) -> Unit) = LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = t; setPadding(px(22), 0, px(22), 0); minimumHeight = px(46); background = Ui.ripple(Ui.round(if (main) SKY else 0xFF38383C.toInt(), 23 * dp), 23 * dp); springy(.96f); setOnClickListener(click)
        if (icon != 0) addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(-1) }, LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(9) }); addView(act.label(t, 15.5f, -1, true)) }
    private fun space(h: Int) = View(act).apply { layoutParams = LinearLayout.LayoutParams(-1, px(h)) }
    private fun box(color: Int = CARD) = column().apply { background = Ui.round(color, 18 * dp); setPadding(px(18), px(15), px(18), px(15)) }

    // ---- the map
    private fun home() { val v = column(); val all = made()
        val tiles = LinearLayout(act); fun tile(name: String, icon: Int, color: Int, badge: Int = 0, click: () -> Unit) { tiles.addView(FrameLayout(act).apply { contentDescription = name; background = Ui.ripple(Ui.round(CARD, 20 * dp), 20 * dp); springy(.95f); setOnClickListener { click() }
            addView(column().apply { gravity = Gravity.CENTER; addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.oval(color); setPadding(px(12), px(12), px(12), px(12)) }, LinearLayout.LayoutParams(px(48), px(48)).apply { bottomMargin = px(9) }); addView(act.label(name, 14.5f, Ui.TEXT, true), LinearLayout.LayoutParams(-2, -2)) }, LayoutParams(-2, -2, Gravity.CENTER))
            if (badge > 0) addView(act.label("$badge", 12f, -1, true).apply { gravity = Gravity.CENTER; minWidth = px(22); setPadding(px(6), 0, px(6), 0); background = Ui.round(RED, 11 * dp) }, LayoutParams(-2, px(22), Gravity.TOP or Gravity.END).apply { topMargin = px(10); marginEnd = px(10) }) }, LinearLayout.LayoutParams(0, px(118), 1f).apply { if (tiles.childCount > 0) marginStart = px(12) }) }
        tile("Quick quiz", R.drawable.ic_bolt, SKY) { start("Quick quiz", Quizzer.Want(all, count = 5), false, 0, 0.0) }
        tile("MCQ test", R.drawable.ic_timer, 0xFF7C5CE0.toInt()) { setup(Set("MCQ test", all.toMutableSet(), count = 20, kind = Quiz.Kind.MCQ, test = true, each = 60)) }
        tile("Written", R.drawable.ic_write, 0xFF1F9E8F.toInt()) { setup(Set("Written", all.toMutableSet(), count = 2, kind = Quiz.Kind.WRITE)) }
        tile("Mistakes", R.drawable.ic_retry, 0xFFC7662B.toInt(), wrong.size) { if (wrong.isEmpty()) act.say("No mistakes to repeat") else again(wrong.take(20)) }
        v.addView(tiles, lineH)
        paused?.takeIf { it.note == note }?.let { r -> v.addView(space(12)); v.addView(button("Go on  ·  ${r.title}  ${r.at + 1}/${r.count}", icon = R.drawable.ic_after) { paused = null; run = r; if (!r.test || !r.making) r.began = System.currentTimeMillis(); ask() }, lineH) }
        // What the outline says about tests: a tap sets one up like it.
        if (plan.tests.isNotEmpty()) { v.addView(space(14)); val w = Wrap(act, px(10)); for (t in plan.tests.take(8)) w.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Practise for ${t.name}"; background = Ui.ripple(Ui.round(CARD, 16 * dp), 16 * dp); setPadding(px(14), px(10), px(16), px(10)); layoutParams = ViewGroup.LayoutParams(-2, -2)
            if (t.weight.isNotEmpty()) addView(act.label(t.weight, 13f, 0xFFB9A8FF.toInt(), true).apply { setPadding(0, 0, px(10), 0) }); addView(act.label(t.name, 14.5f).apply { maxLines = 1; maxWidth = px(260); ellipsize = TextUtils.TruncateAt.END }); if (t.from > 0) addView(act.label("  ${t.from}–${t.to}", 13f, Ui.SOFT))
            setOnClickListener { val s = all.filter { n -> t.from == 0 || n in t.from..t.to }.toMutableSet().ifEmpty { all.toMutableSet() }; val mcq = Regex("(?i)mcq|multiple|objective|quiz").containsMatchIn(t.name + " " + t.about); val n = if (mcq) 20 else 5; setup(Set(t.name, s, count = n, kind = if (mcq) Quiz.Kind.MCQ else Quiz.Kind.WRITE, test = true, each = if (t.minutes > 0 && mcq) (t.minutes * 60 / n).coerceIn(30, 120) else if (mcq) 60 else 0)) } }); v.addView(w, lineH) }
        v.addView(space(20)); if (topics.isNotEmpty()) v.addView(Bar(topics.groupingBy { it.tone }.eachCount()), LinearLayout.LayoutParams(-1, px(10)))
        val by = topics.groupBy { it.ses.n }; val rows = by.values.map { it[0].ses.rank to it as Any } + plan.sessions.filter { p -> by[p.n] == null }.map { it.n.toDouble() to it as Any }
        for ((_, x) in rows.sortedBy { it.first }) { v.addView(space(12)); if (x is Book.Planned) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Nothing yet for session ${x.n}"; setPadding(px(18), px(9), px(18), px(9)); background = GradientDrawable().apply { cornerRadius = 18 * dp; setStroke(px(1.2f), 0xFF3C3C40.toInt(), 5 * dp, 4 * dp) }
                addView(act.label("${x.n}", 14f, GREY, true).apply { minWidth = px(38) }); addView(act.label(x.title, 14.5f, 0xFF77777C.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)) }, lineH); continue }
            @Suppress("UNCHECKED_CAST") val l = x as List<Quizzer.Topic>; val s = l[0].ses
            v.addView(box().apply { background = Ui.ripple(Ui.round(CARD, 18 * dp), 18 * dp); contentDescription = "Quiz on ${s.title}"; setOnClickListener { setup(Set(s.title, mutableSetOf(s.n), count = 10)) }
                addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.label(Course.badge(s), 13.5f, -1, true).apply { gravity = Gravity.CENTER; background = Ui.oval(if (s.loose) 0xFF6B57D6.toInt() else SKY) }, LinearLayout.LayoutParams(px(28), px(28)).apply { marginEnd = px(12) }); addView(act.label(s.title, 16f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_open_out, "Read ${s.title}", Ui.SOFT, 36, 9) { go("ses:${s.n}") }) }, lineH)
                addView(space(10)); addView(Wrap(act, px(8)).apply { for (t in l) addView(chip(t.name, t.tone.shade()) { setup(Set(t.name, mutableSetOf(s.n), topic = t.name, count = 5)) }) }, lineH) }, lineH) }
        if (topics.isEmpty()) v.addView(act.label("The AI notes come first", 16f, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(0, px(60), 0, 0) }, lineH)
        show(v, 0) }
    private fun made() = topics.map { it.ses.n }.toSet()
    /** How much of the course sits, in colours. */
    private inner class Bar(val n: Map<Quiz.Tone, Int>) : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); init { contentDescription = "Course so far"; clipToOutline = true; background = Ui.round(GREY, 5 * dp) }
        override fun onDraw(c: Canvas) { val all = n.values.sum().toFloat(); var x = 0f; for (t in listOf(Quiz.Tone.GOOD, Quiz.Tone.FAIR, Quiz.Tone.WEAK)) { val w = width * (n[t] ?: 0) / all; p.color = t.shade(); c.drawRect(x, 0f, x + w, height.toFloat(), p); x += w } } }

    // ---- setting one up
    private class Set(val title: String, val ses: MutableSet<Int>, val topic: String? = null, var count: Int = 10, var kind: Quiz.Kind? = null, var level: Int = 0, var test: Boolean = false, var each: Int = 0, var cost: Double = 0.0)
    private fun setup(s: Set) { val v = column(); val first = screen != 1
        v.addView(act.label(s.title, 23f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, lineH); v.addView(space(16))
        fun again() = setup(s)
        fun <T> line(icon: Int, l: List<Pair<String, T>>, now: T, set: (T) -> Unit) { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(CARD, 18 * dp); setPadding(px(16), px(6), px(6), px(6))
            addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.SOFT) }, LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(12) })
            for ((t, x) in l) addView(act.label(t, 14.5f, if (x == now) -1 else Ui.SOFT, x == now).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(if (x == now) Ui.round(SKY, 14 * dp) else null, 14 * dp); setOnClickListener { set(x); again() } }, LinearLayout.LayoutParams(0, px(42), 1f)) }, lineH); v.addView(space(10)) }
        if (s.topic == null && made().size > 1) { v.addView(Wrap(act, px(8)).apply { addView(chip("All", if (s.ses.size == made().size) SKY else 0, s.ses.size == made().size, 14.5f) { if (s.ses.size == made().size) { val k = s.ses.first(); s.ses.clear(); s.ses.add(k) } else s.ses.addAll(made()); again() })
            for (t in topics.map { it.ses }.distinctBy { it.n }) { val on = t.n in s.ses; addView(chip((if (t.loose) "" else "${t.n}  ") + t.title.take(28), SKY, on, 14.5f) { if (on) { if (s.ses.size > 1) s.ses.remove(t.n) } else s.ses.add(t.n); again() }) } }, lineH); v.addView(space(14)) }
        line(R.drawable.ic_study, listOf("Practice" to false, "Test" to true), s.test) { s.test = it }
        line(R.drawable.ic_list, listOf("Mix" to null, "MCQ" to Quiz.Kind.MCQ, "Numbers" to Quiz.Kind.SUM, "Written" to Quiz.Kind.WRITE), s.kind) { if ((it == Quiz.Kind.WRITE) != (s.kind == Quiz.Kind.WRITE)) { s.count = if (it == Quiz.Kind.WRITE) 2 else 10; if (it == Quiz.Kind.WRITE) { s.each = 0; s.cost = 0.0 } }; s.kind = it }
        line(R.drawable.ic_pages, (if (s.kind == Quiz.Kind.WRITE) listOf(1, 2, 3, 5) else listOf(5, 10, 20, 30)).map { "$it" to it }, s.count) { s.count = it }
        line(R.drawable.ic_bolt, listOf("Mixed" to 0, "Easy" to 1, "Medium" to 2, "Hard" to 3), s.level) { s.level = it }
        if (s.test) { if (s.kind == Quiz.Kind.WRITE) line(R.drawable.ic_timer, listOf("No timer" to 0, "5 min each" to 300, "10 min each" to 600), s.each) { s.each = it } else { line(R.drawable.ic_timer, listOf("No timer" to 0, "30 s each" to 30, "1 min each" to 60, "1½ min" to 90).let { l -> if (l.any { it.second == s.each }) l else l + ("${s.each} s" to s.each) }, s.each) { s.each = it }
            line(R.drawable.ic_close, listOf("Wrong: 0" to 0.0, "−¼" to .25, "−⅓" to 1 / 3.0), s.cost) { s.cost = it } } }
        v.addView(space(8)); v.addView(button("Start") { start(s.title, Quizzer.Want(s.ses.toSet(), s.topic, s.count, s.kind, s.level), s.test, if (s.test) s.each * s.count else 0, if (s.test) s.cost else 0.0) }, LinearLayout.LayoutParams(-1, px(52)))
        val y = if (first) 0 else (getChildAt(0) as? ScrollView)?.scrollY ?: 0; show(v, 1, 640); if (!first) { (getChildAt(0) as ScrollView).let { it.animate().cancel(); it.alpha = 1f; it.post { it.scrollTo(0, y) } } } }

    // ---- asking
    private fun start(title: String, w: Quizzer.Want, test: Boolean, seconds: Int, cost: Double) { val r = Run(note, title, test, w.count, seconds, cost); run = r; r.making = true; ask()
        thread(name = "quiz") { val t = runCatching { Quizzer.make(app, store, note, w, { r.stop }) { l -> act.runOnUiThread { val none = r.turns.isEmpty(); for (a in l) r.turns.add(Turn(a)); if (run === r && screen == 2 && !gone) { if (none && !r.test) { r.began = System.currentTimeMillis(); ask() } else if (none || r.at >= r.turns.size - l.size) ask() else dots() } } } }.exceptionOrNull()
            if (t != null && t !is Trouble) android.util.Log.e("AI", "quiz", t)
            act.runOnUiThread { r.making = false; r.trouble = t?.let { if (it is Trouble) it.message else "That didn't work. Try again" }; if (run === r && !gone) { if (r.test && r.turns.isNotEmpty() && r.began == 0L && !r.done) { r.began = System.currentTimeMillis(); ask() } else if (!r.done && screen == 2 && (r.turns.isEmpty() || r.at >= r.turns.size)) ask() else dots(); if (r.trouble != null && r.turns.isNotEmpty()) act.say(r.trouble!!) } } } }
    private fun again(l: List<Quiz.Ask>) { val r = Run(note, "Mistakes", false, l.size, 0, 0.0); l.shuffled().forEach { r.turns.add(Turn(it)) }; r.began = System.currentTimeMillis(); run = r; ask() }

    private var clock: android.widget.TextView? = null; private var line: LinearLayout? = null
    private val tick = object : Runnable { override fun run() { val r = run ?: return; if (gone || r.done || screen != 2) return; if (r.seconds > 0 && r.began > 0) { val s = r.left; clock?.text = Talk.clock(max(0, s) * 1000L); clock?.setTextColor(if (s < 60) RED else Ui.TEXT); if (s <= 0) { act.say("Time is up"); finish(); return } }; postDelayed(this, 400) } }
    /** One dot for each question: done, here, or still to come. */
    private fun dots() { val r = run ?: return; val l = line ?: return; l.removeAllViews(); val n = if (r.review || !r.making && r.trouble != null) r.turns.size else max(r.count, r.turns.size)
        for (k in 0 until n) { val t = r.turns.getOrNull(k); val shown = !r.test || r.done; val col = if (t == null) 0xFF2E2E32.toInt() else if (shown && t.score != null) shade(t.score) else if (r.test && !t.open) SKY else GREY
            l.addView(FrameLayout(act).apply { contentDescription = "Question ${k + 1}"; addView(View(act).apply { background = Ui.round(col, 4 * dp) }, LayoutParams(-1, px(if (k == r.at) 9 else 5), Gravity.CENTER)); if (t != null && (r.test || r.review || t.score != null || k <= r.turns.count { it.score != null })) setOnClickListener { keys(); r.at = k; ask() } }, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(if (n > 20) 1 else 2); marginEnd = px(if (n > 20) 1 else 2) }) } }

    private fun ask() { val r = run ?: return; val v = column(); removeCallbacks(tick); val waiting = r.turns.isEmpty() || r.at >= r.turns.size || r.test && r.making && r.began == 0L
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.iconButton(R.drawable.ic_close, "Leave quiz", Ui.SOFT, 40, 10) { back() }); line = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }; addView(line, LinearLayout.LayoutParams(0, px(40), 1f).apply { marginStart = px(8); marginEnd = px(12) })
            clock = act.label(if (r.seconds > 0) Talk.clock(max(0, r.left) * 1000L) else if (waiting) "" else "${r.at + 1}/${max(r.count, r.turns.size)}", 15f, Ui.TEXT, true).apply { contentDescription = "Quiz clock" }; addView(clock) }, lineH); dots(); v.addView(space(14))
        if (waiting) { v.addView(column().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, px(110), 0, 0)
            if (r.trouble != null && !r.making || !r.making) { addView(act.label(r.trouble ?: "No more questions", 16.5f, Ui.TEXT).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2)); addView(space(20)); addView(button(if (r.turns.any { it.score != null }) "See the result" else "Back") { if (r.turns.any { it.score != null }) finish() else back() }, LinearLayout.LayoutParams(-2, px(48))) }
            else { addView(ProgressBar(act).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(SKY) }, LinearLayout.LayoutParams(px(46), px(46)).apply { gravity = Gravity.CENTER_HORIZONTAL }); addView(space(18)); addView(act.label(if (r.test && r.turns.isNotEmpty()) "${r.turns.size} of ${r.count} ready" else "Writing and checking questions", 15.5f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2)) } }, lineH); show(v, 2, 760); return }
        val t = r.turns[r.at]; val a = t.ask; val shown = t.score != null && (!r.test || r.done) || r.review
        v.addView(act.label(a.topic + if (a.kind == Quiz.Kind.WRITE) "  ·  ${a.marks} marks" else "", 13.5f, 0xFF8DB1FF.toInt(), true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lineH); v.addView(space(8)); v.addView(Said(act, a.q, 19f).apply { contentDescription = "Question: ${a.q}" }, lineH); v.addView(space(18))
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
        v.addView(space(18)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END; val last = r.at == (if (r.making || r.test && !r.done) max(r.turns.size, if (r.making) r.count else 0) else r.turns.size) - 1
            if ((r.test || r.review) && r.at > 0) addView(button("Before", false) { keys(); r.at--; ask() }, LinearLayout.LayoutParams(-2, px(48))); addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            if (r.review) { if (!last) addView(button("Next") { r.at++; ask() }, LinearLayout.LayoutParams(-2, px(48))) else addView(button("Done") { back() }, LinearLayout.LayoutParams(-2, px(48))) }
            else if (r.test) { if (!last) addView(button("Next") { keys(); r.at++; ask() }, LinearLayout.LayoutParams(-2, px(48))); addView(button("Hand in", last) { b -> keys(); val open = r.turns.count { it.open }; if (open == 0) finish() else Panel.menu(this@StudyView, b, listOf(Choice("Hand in with $open open", R.drawable.ic_check) { finish() }, Choice("Go on", R.drawable.ic_after) {}), above = true) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginStart = px(10) }) }
            else if (shown) addView(button(if (last) "See the result" else "Next") { keys(); if (last) finish() else { r.at++; ask() } }, LinearLayout.LayoutParams(-2, px(48)))
            else addView(button("Skip", false) { keys(); if (last) finish() else { r.at++; ask() } }, LinearLayout.LayoutParams(-2, px(48))) }, lineH)
        val y = if (shownAt === t && screen == 2) (getChildAt(0) as? ScrollView)?.scrollY ?: 0 else 0; val same = shownAt === t && screen == 2; shownAt = t; show(v, 2, 760); if (same) (getChildAt(0) as ScrollView).let { s -> s.animate().cancel(); s.alpha = 1f; s.post { s.scrollTo(0, y) } }; post(tick) }
    private var shownAt: Turn? = null

    private fun field(t: Turn, hint: String, long: Boolean, locked: Boolean) = EditText(act).apply { setText(t.typed); this.hint = hint; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 17f; contentDescription = hint; isEnabled = !locked; background = Ui.round(0xFF232326.toInt(), 16 * dp); setPadding(px(18), px(14), px(18), px(14)); gravity = if (long) Gravity.TOP else Gravity.CENTER_VERTICAL
        inputType = if (long) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT else InputType.TYPE_CLASS_TEXT; imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or if (long) 0 else android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun afterTextChanged(s: android.text.Editable?) { t.typed = s.toString(); dots() } }) }

    private var typing = false
    private fun written(v: LinearLayout, r: Run, t: Turn, shown: Boolean) { val a = t.ask
        if (shown || t.busy) { if (t.ink.isNotEmpty() && !typing) v.addView(ImageView(act).apply { setImageBitmap(AnswerPad.shot(t.ink, dp)); adjustViewBounds = true; maxHeight = px(320); contentDescription = "Your answer"; background = Ui.round(-1, 12 * dp); clipToOutline = true }, LinearLayout.LayoutParams(-1, -2)) else if (t.typed.isNotBlank()) v.addView(box(0xFF232326.toInt()).apply { addView(Said(act, t.typed, 16f)) }, lineH) }
        else { v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; for ((n, i, on) in listOf(Triple("Pen", R.drawable.ic_pen, !typing), Triple("Keyboard", R.drawable.ic_keyboard, typing))) addView(act.iconButton(i, "Answer with ${n.lowercase()}", if (on) -1 else Ui.SOFT, 40, 9) { typing = n == "Keyboard"; keys(); ask() }.apply { if (on) background = Ui.ripple(Ui.round(SKY, 20 * dp), 20 * dp) }); addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) }, lineH); val bar = v.getChildAt(v.childCount - 1) as LinearLayout; v.addView(space(8))
            if (typing) v.addView(field(t, "Your answer", true, false).apply { minimumHeight = px(220) }, lineH) else { val pad = AnswerPad(act, t.ink) { dots() }; val high = LinearLayout.LayoutParams(-1, px(t.padH)); v.addView(pad, high)
                bar.addView(act.iconButton(R.drawable.ic_undo, "Undo on sheet", Ui.TEXT, 40, 10) { pad.undo() }); bar.addView(act.iconButton(R.drawable.ic_trash, "Clear sheet", Ui.TEXT, 40, 10) { pad.wipe() }); bar.addView(act.iconButton(R.drawable.ic_plus, "More room", Ui.TEXT, 40, 10) { t.padH += 300; high.height = px(t.padH); pad.layoutParams = high }) }
            if (!r.test) { v.addView(space(12)); v.addView(button("Mark it") { if (t.open) act.say("Write an answer first") else { keys(); mark(t) { if (run === r && !gone && screen == 2) ask() }; ask() } }, LinearLayout.LayoutParams(-1, px(50))) } }
        if (t.busy) { v.addView(space(16)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(ProgressBar(act), LinearLayout.LayoutParams(px(26), px(26)).apply { marginEnd = px(12) }); addView(act.label("Marking", 15f, Ui.SOFT)) }, lineH) }
        t.mark?.takeIf { shown }?.let { m -> v.addView(space(14)); v.addView(box().apply { addView(act.label("${num(m.score * a.marks)} / ${a.marks}", 24f, shade(m.score), true).apply { contentDescription = "Marks" }); for ((l, col, sign) in listOf(Triple(m.got, GREEN, "✓"), Triple(m.miss, AMBER, "+"), Triple(m.wrong, RED, "✕"))) for (s in l) { addView(space(8)); addView(LinearLayout(act).apply { addView(act.label(sign, 16f, col, true), LinearLayout.LayoutParams(px(26), -2)); addView(Said(act, s, 15.5f), LinearLayout.LayoutParams(0, -2, 1f)) }, lineH) }
            if (m.tip.isNotEmpty()) { addView(space(12)); addView(Said(act, m.tip, 15.5f, 0xFF8DB1FF.toInt())) } }, lineH) } }
    private fun num(x: Double) = (x * 100).roundToInt().let { if (it % 100 == 0) "${it / 100}" else if (it % 10 == 0) "${it / 100.0}" else String.format(java.util.Locale.US, "%.2f", x) }
    private fun mark(t: Turn, then: () -> Unit) { t.busy = true; val pic = if (!typing && t.ink.isNotEmpty() || t.typed.isBlank()) AnswerPad.shot(t.ink, dp) else null
        thread(name = "mark") { val m = runCatching { Quizzer.mark(app, t.ask, t.typed, pic) }; act.runOnUiThread { t.busy = false; m.onSuccess { t.mark = it; score(t, it.score) }.onFailure { act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") }; then() } } }
    private fun score(t: Turn, s: Double) { t.score = s; thread { store.putReply(t.ask.id, s) } }

    /** Why the answer is right, where it stands, and a longer explanation if that isn't enough. */
    private fun why(v: LinearLayout, t: Turn) { val a = t.ask; v.addView(space(8)); v.addView(box().apply { if (a.kind == Quiz.Kind.WRITE) { addView(Said(act, a.right, 15.5f)); if (a.why.isNotEmpty()) addView(space(10)) }; if (a.why.isNotEmpty()) addView(Said(act, a.why, 15.5f, if (a.kind == Quiz.Kind.WRITE) Ui.SOFT else Ui.TEXT).apply { contentDescription = "Why: ${a.why}" }, lineH)
        t.more?.let { addView(space(12)); addView(Said(act, it, 15.5f, 0xFFB9CCFF.toInt()).apply { contentDescription = "Explained: $it" }, lineH) }; addView(space(12))
        addView(Wrap(act, px(8)).apply { for (l in a.links) source(l)?.let { (n, f) -> addView(chip(n, 0, false) { f() }) }
            if (t.more == null) addView(chip(if (t.busy) "…" else "Explain more", 0xFF3D4F86.toInt()) { if (!t.busy) { t.busy = true; ask(); val his = when (a.kind) { Quiz.Kind.MCQ -> if (t.score == 1.0) "" else a.choices().first.getOrNull(t.pick) ?: ""; else -> t.typed }
                thread { val e = runCatching { Quizzer.explain(app, a, his) }; act.runOnUiThread { t.busy = false; e.onSuccess { t.more = it }.onFailure { act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") }; if (!gone && screen == 2 && shownAt === t) ask() } } } })
            addView(chip(if (t.out) "Thrown out" else "Bad question", 0, false) { if (!t.out) { t.out = true; thread { store.dropAsk(a.id) }; ask() } }) }, lineH) }, lineH) }
    private fun source(l: String): Pair<String, () -> Unit>? = if (l.startsWith("p:")) sheets[l.substring(2)]?.let { s -> (if (s.pdf != null) "Slide ${s.pdfPage + 1}" else "My notes, page ${s.number}") to { peek(s) } } else if (l.startsWith("s:")) "▶ ${Talk.clock(l.substringAfterLast(':').toLongOrNull() ?: 0)}" to { go(l) } else null
    private fun peek(s: Store.Sheet) { val pic = ImageView(act).apply { adjustViewBounds = true; contentDescription = "Source page"; minimumHeight = px(300) }; lateinit var p: Panel; p = Panel.middle(this, ScrollView(act).apply { addView(column().apply { addView(pic, lineH); addView(button("Open in my notes", false, R.drawable.ic_open_out) { p.close(); go("p:${s.id}") }, LinearLayout.LayoutParams(-1, px(50)).apply { setMargins(px(12), px(12), px(12), px(12)) }) }) }, 640)
        thread { val b = runCatching { Export.reading(app, store.part(note, setOf(s.id)), null).firstOrNull() }.getOrNull(); post { pic.minimumHeight = 0; pic.setImageBitmap(b) } } }

    // ---- what came of it
    private fun finish() { val r = run ?: return; r.stop = true; if (r.began > 0) { r.used += System.currentTimeMillis() - r.began; r.began = 0 }; r.done = true; removeCallbacks(tick)
        if (r.test) for (t in r.turns) if (!t.open) when (t.ask.kind) { Quiz.Kind.MCQ -> score(t, if (t.pick == t.ask.choices().second) 1.0 else 0.0); Quiz.Kind.SUM -> score(t, if (Quiz.same(t.typed, t.ask.right)) 1.0 else 0.0)
            Quiz.Kind.WRITE -> t.busy = true }
        val todo = r.turns.filter { it.busy && it.ask.kind == Quiz.Kind.WRITE && it.mark == null }; fun next(n: Int) { val t = todo.getOrNull(n) ?: return; mark(t) { if (run === r && !gone && screen == 3) result(); next(n + 1) } }; if (r.test) next(0); result() }
    private fun result() { val r = run ?: return; val v = column().apply { gravity = Gravity.CENTER_HORIZONTAL }; val seen = r.turns.filter { !it.out && (r.test || it.score != null) }; val (got, of) = Quiz.total(seen.map { it.ask to it.score }, r.cost); val busy = r.turns.any { it.busy && it.ask.kind == Quiz.Kind.WRITE }; val part = if (of == 0) 0.0 else (got / of).coerceIn(0.0, 1.0)
        v.addView(space(20)); v.addView(if (busy) ProgressBar(act) else Ring(act, part.toFloat(), shade(part), "${(part * 100).roundToInt()}%"), LinearLayout.LayoutParams(px(170), px(170)).apply { gravity = Gravity.CENTER_HORIZONTAL }); v.addView(space(14))
        v.addView(act.label(if (busy) "Marking" else "${num(got)} / $of   ·   ${Talk.clock(r.used)}", 17f, Ui.TEXT, true).apply { contentDescription = "Points" }, LinearLayout.LayoutParams(-2, -2)); v.addView(space(22))
        val bad = seen.filter { (it.score ?: 0.0) < .7 && it.ask.kind != Quiz.Kind.WRITE }.map { it.ask }
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; if (bad.isNotEmpty()) addView(button("Practise mistakes", true, R.drawable.ic_retry) { again(bad) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginEnd = px(12) }); addView(button("Done", bad.isEmpty()) { back() }, LinearLayout.LayoutParams(-2, px(48))) }, lineH); v.addView(space(22))
        for (t in seen) { val k = r.turns.indexOf(t); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Review question ${k + 1}"; background = Ui.ripple(Ui.round(CARD, 16 * dp), 16 * dp); setPadding(px(14), px(11), px(16), px(11)); addView(View(act).apply { background = Ui.oval(if (t.busy) 0xFF444449.toInt() else shade(t.score)) }, LinearLayout.LayoutParams(px(12), px(12)).apply { marginEnd = px(14) })
            addView(Said(act, t.ask.q.replace('\n', ' ').let { if (it.length > 130 && "\\(" !in it) it.take(128) + "…" else it }, 15f), LinearLayout.LayoutParams(0, -2, 1f)); setOnClickListener { r.review = true; r.at = k; ask() } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8) }) }
        show(v, 3, 760) }
}
