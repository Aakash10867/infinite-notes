package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Fsrs
import com.aakash.infinitenotes.core.Quiz
import com.aakash.infinitenotes.core.Scope
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

/** The numbers of the sessions as a field of dots: tap one, or slide over many. */
@SuppressLint("ViewConstructor")
class Dots(private val act: MainActivity, private val cells: List<Cell>, private val how: (Int) -> Int, private val pick: (List<Int>, Boolean) -> Unit) : View(act) {
    class Cell(val n: Int, val text: String, val name: String, val there: Boolean)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val d = 44 * dp; private val gap = 8 * dp; private var wide = 1
    private var from = -1; private var to = -1; private var on = true; private var x0 = 0f; private var y0 = 0f; private val slop = ViewConfiguration.get(act).scaledTouchSlop
    init { contentDescription = "Sessions" }
    override fun onMeasure(w: Int, h: Int) { val a = MeasureSpec.getSize(w); wide = max(1, ((a + gap) / (d + gap)).toInt()); val rows = (cells.size + wide - 1) / wide; setMeasuredDimension(a, (rows * (d + gap) - gap).toInt().coerceAtLeast(1)) }
    private fun at(x: Float, y: Float): Int { val c = ((x + gap / 2) / (d + gap)).toInt().coerceIn(0, wide - 1); val r = ((y + gap / 2) / (d + gap)).toInt().coerceAtLeast(0); return (r * wide + c).coerceIn(0, cells.size - 1) }
    /** The middle of a session's dot. */
    fun spot(n: Int): Pair<Float, Float>? { val k = cells.indexOfFirst { it.n == n }; return if (k < 0) null else k % wide * (d + gap) + d / 2 to k / wide * (d + gap) + d / 2 }
    override fun onDraw(c: Canvas) { p.textAlign = Paint.Align.CENTER; p.typeface = Ui.medium
        cells.forEachIndexed { k, s -> val x = k % wide * (d + gap) + d / 2; val y = k / wide * (d + gap) + d / 2; val sweep = from >= 0 && k in minOf(from, to)..max(from, to); val h = if (sweep) (if (on) 2 else 0) else how(s.n)
            p.style = Paint.Style.FILL; p.color = if (h == 2) SKY else 0xFF333338.toInt(); c.drawCircle(x, y, d / 2, p)
            // Half full: only some of its topics.
            if (h == 1) { p.color = SKY; c.drawArc(RectF(x - d / 2, y - d / 2, x + d / 2, y + d / 2), 90f, 180f, true, p) }
            if (!s.there) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.4f * dp; p.color = if (h == 0) 0xFF5A5A60.toInt() else 0xFFBFD0F7.toInt(); p.pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f); c.drawCircle(x, y, d / 2 - dp, p); p.pathEffect = null; p.style = Paint.Style.FILL }
            p.color = if (h > 0) -1 else if (s.there) 0xFFC8C8CE.toInt() else 0xFF7C7C82.toInt(); p.textSize = 15.5f * dp; c.drawText(s.text, x, y + 5.5f * dp, p) } }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; from = at(e.x, e.y); to = from; on = how(cells[from].n) != 2; invalidate() }
        MotionEvent.ACTION_MOVE -> if (from >= 0) { if (abs(e.x - x0) > slop && abs(e.x - x0) > abs(e.y - y0)) parent.requestDisallowInterceptTouchEvent(true); val k = at(e.x, e.y); if (k != to) { to = k; performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); invalidate() } }
        MotionEvent.ACTION_UP -> if (from >= 0) { val l = (minOf(from, to)..max(from, to)).map { cells[it].n }; from = -1; pick(l, on); invalidate() }
        MotionEvent.ACTION_CANCEL -> { from = -1; invalidate() } }; return true }
}

/** Choosing what to practise: sessions, their topics, and smaller topics inside them. */
class Picker(private val d: StudyView) {
    private val act = d.act; private fun px(v: Number) = d.px(v)
    private val list get() = d.topics.map { it.entry }
    private val known get() = d.made() + d.plan.sessions.map { it.n }
    fun ok(s: Scope): Boolean { val good = d.topics.any { it.within(s) != null }; if (!good) act.say(if (s.ses.isEmpty() && !s.all) "Choose a session first" else "There are no notes for this yet"); return good }

    fun block(get: () -> Scope, set: (Scope) -> Unit): View { val box = d.box().apply { setPadding(px(16), px(14), px(16), px(12)); contentDescription = "What to practise" }; var open = false; val parts = HashSet<String>()
        fun fill() { box.removeAllViews(); val s = get(); val k = known; val l = list; fun put(x: Scope) { set(x); fill() }
            val made = d.topics.map { it.ses }.distinctBy { it.n }; val cells = (made.map { it.rank to Dots.Cell(it.n, Course.badge(it).let { b -> if (b == "?") "${it.n}" else b }, it.title, true) } + d.plan.sessions.filter { q -> made.none { it.n == q.n } }.map { it.n.toDouble() to Dots.Cell(it.n, "${it.n}", it.title, false) }).sortedBy { it.first }.map { it.second }
            box.addView(act.label(s.name(l), 15.5f, if (s.ses.isEmpty() && !s.all) 0xFFE0A030.toInt() else Ui.TEXT, true).apply { contentDescription = "Chosen"; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, d.lineH); box.addView(d.space(11))
            if (cells.size > 1) { box.addView(Dots(act, cells, { n -> if (!s.has(n)) 0 else if (s.full(n)) 2 else 1 }) { n, on -> put(s.pick(k, n, on)) }, d.lineH); box.addView(d.space(12)) }
            box.addView(Wrap(act, px(8)).apply { addView(d.chip("All", SKY, s.all) { put(Scope.ALL) }); addView(d.chip("None", 0, false) { put(Scope(false)) })
                // What the outline says about tests makes good halves: up to a midterm, and after it.
                val last = k.filter { it < Book.LOOSE }.maxOrNull() ?: 0; for (t in d.plan.tests.filter { it.from > 0 }.distinctBy { it.from to it.to }.take(4)) { addView(d.chip("${t.name}  ${t.from}–${t.to}", 0, false) { put(Scope(false, (t.from..t.to).toSet())) }); if (t.from == 1 && t.to < last) addView(d.chip("After it  " + if (t.to + 1 == last) "$last" else "${t.to + 1}–$last", 0, false) { put(Scope(false, (t.to + 1..last).toSet())) }) }
                if (l.size > 1) addView(d.chip(if (open) "Topics  ▴" else "Topics  ▾", 0xFF3D4F86.toInt()) { open = !open; fill() }) }, d.lineH)
            if (open) for (ses in made.filter { s.has(it.n) || s.ses.isEmpty() && !s.all }) { box.addView(d.space(14)); box.addView(act.label((if (ses.loose) "" else "${ses.n}  ") + ses.title, 13.5f, Ui.SOFT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, d.lineH); box.addView(d.space(7))
                box.addView(Wrap(act, px(7)).apply { for (t in l.filter { it.ses == ses.n }) { val on = s.has(t.ses, t.topic); val some = on && t.parts.any { !s.has(t.ses, t.topic, it) }; val key = Scope.key(t.ses, t.topic)
                    addView(d.chip(t.topic, if (some) 0xFF34538F.toInt() else SKY, on, 14f) { put(s.flip(k, l, t.ses, t.topic)) }); if (t.parts.isNotEmpty()) addView(d.chip(if (key in parts) "–" else "${t.parts.size}", 0xFF2A2A2E.toInt(), true, 14f) { if (!parts.add(key)) parts.remove(key); fill() }.apply { contentDescription = "Smaller topics of ${t.topic}" })
                    if (key in parts) for (x in t.parts) addView(d.chip(x, 0xFF4C6FC9.toInt(), on && s.has(t.ses, t.topic, x), 12.5f) { put(s.flip(k, l, t.ses, t.topic, x)) }) } }, d.lineH) } }
        fill(); return box }

    /** Chooses for everything in the study side, until it is changed. */
    fun open() { val v = d.column(); v.addView(act.label("What are you studying for?", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(16)); var now = d.scope; v.addView(block({ now }) { now = it }, d.lineH); v.addView(d.space(16))
        v.addView(d.button("Done") { if (ok(now)) { d.study(now); d.load { d.home() } } }.apply { contentDescription = "Scope done" }, LinearLayout.LayoutParams(-1, px(52))); d.show(v, 8, 640) }
}

/** Weak spots: what he gets wrong and why, what was never tested, and ways to repair it. Also where covering words starts. */
class Weak(private val d: StudyView) {
    private val act = d.act; private val store = d.store; private fun px(v: Number) = d.px(v)
    private var looking = false; private var trouble: String? = null
    fun open() { thread { val spots = store.spots(d.note); val miss = Quizzer.misses(store, d.note); val stale = Quizzer.weakStale(d.app, d.note, miss); act.runOnUiThread { if (d.gone) return@runOnUiThread; show(spots, miss.size); if (stale && !looking) look() } } }
    private fun look() { looking = true; trouble = null; thread(name = "weak") { val x = runCatching { Quizzer.diagnose(d.app, store, d.note) }; act.runOnUiThread { looking = false; x.onFailure { android.util.Log.i("AI", "weak: $it"); trouble = if (it is Trouble) it.message else "That didn't work" }; if (!d.gone && d.screen == 9) d.load { if (d.screen == 9) { thread { val s = store.spots(d.note); act.runOnUiThread { if (!d.gone && d.screen == 9) show(s, 1) } } } } } } }

    private fun show(spots: List<Store.Spot>, misses: Int) { val v = d.column(); val all = d.topics.filter { it.within(d.scope) != null }; val n = all.groupingBy { it.tone }.eachCount()
        fun tone(t: Quiz.Tone, name: String) = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; contentDescription = "$name ${n[t] ?: 0}"; addView(act.label("${n[t] ?: 0}", 25f, if (t == Quiz.Tone.NEW) 0xFFB5B5BB.toInt() else t.shade(), true), LinearLayout.LayoutParams(-2, -2)); addView(act.label(name, 12.5f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2)) }
        v.addView(d.box().apply { addView(LinearLayout(act).apply { for ((t, x) in listOf(Quiz.Tone.WEAK to "weak", Quiz.Tone.FAIR to "shaky", Quiz.Tone.GOOD to "strong", Quiz.Tone.NEW to "not tested")) addView(tone(t, x), LinearLayout.LayoutParams(0, -2, 1f)) }, d.lineH); addView(d.space(14))
            // One question on each topic, the untested ones first: the quickest way to find out.
            val many = all.size.coerceAtMost(12); addView(d.button("Find my weak spots  ·  $many", true, R.drawable.ic_target) { d.start("Check-up", Quizzer.Want(d.scope, count = many, wide = true), false, 0, 0.0) }.apply { contentDescription = "Find my weak spots" }, LinearLayout.LayoutParams(-1, px(50)))
            if (d.wrong.isNotEmpty()) { addView(d.space(10)); addView(d.button("Repeat my mistakes  ·  ${d.wrong.size}", false, R.drawable.ic_retry) { d.again(d.wrong.take(20)) }.apply { contentDescription = "Repeat my mistakes" }, LinearLayout.LayoutParams(-1, px(46))) } }, d.lineH)
        if (looking) { v.addView(d.space(16)); v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = "Looking for weak spots"; addView(android.widget.ProgressBar(act), LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(12) }); addView(act.label("Looking at your mistakes", 14.5f, Ui.SOFT)) }, d.lineH) } else trouble?.let { v.addView(d.space(12)); v.addView(act.label(it, 14f, Ui.SOFT).apply { gravity = Gravity.CENTER }, d.lineH) }
        for (s in spots.filter { !it.fixed && d.scope.has(it.ses, it.topic) }) { v.addView(d.space(12)); val t = d.topics.find { it.ses.n == s.ses && it.name == s.topic }
            v.addView(d.box().apply { contentDescription = "Weak spot: ${s.his}"; addView(act.label((if (s.ses < Book.LOOSE) "${s.ses}  " else "") + s.topic, 13.5f, 0xFF8DB1FF.toInt(), true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, d.lineH); addView(d.space(9))
                for ((sign, color, x) in listOf(Triple("✕", RED, s.his), Triple("✓", GREEN, s.right))) addView(LinearLayout(act).apply { addView(act.label(sign, 16f, color, true), LinearLayout.LayoutParams(px(28), -2)); addView(Said(act, x, 16f, if (sign == "✕") 0xFFE6C9C7.toInt() else Ui.TEXT), LinearLayout.LayoutParams(0, -2, 1f)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(7) })
                addView(d.space(5)); addView(Wrap(act, px(8)).apply { addView(d.chip("Repair it", SKY, true, 14.5f) { d.start(s.topic, Quizzer.Want(if (t != null) d.only(t) else Scope.only(s.ses), count = 4, focus = "${s.his}. Right is: ${s.right}"), false, 0, 0.0, s.id) })
                    addView(d.chip("Read", 0, false, 14.5f) { d.go("top:${s.ses}:${s.topic}") }); addView(d.chip("I know this", 0, false, 14.5f) { thread { store.fixSpot(s.id); act.runOnUiThread { if (!d.gone) open() } } }) }, d.lineH) }, d.lineH) }
        if (spots.none { !it.fixed } && misses == 0 && !looking) { v.addView(d.space(22)); v.addView(act.label("No mistakes yet. Start with the check-up", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }, d.lineH) }
        fun chips(name: String, l: List<Quizzer.Topic>) { if (l.isEmpty()) return; v.addView(d.space(20)); v.addView(act.label(name, 13.5f, Ui.SOFT, true), d.lineH); v.addView(d.space(9)); v.addView(Wrap(act, px(8)).apply { for (t in l.take(30)) addView(d.chip(t.name, t.tone.shade()) { d.start(t.name, Quizzer.Want(d.only(t), count = 5), false, 0, 0.0) }) }, d.lineH) }
        chips("Weak topics", all.filter { it.tone == Quiz.Tone.WEAK }.sortedBy { it.level }); chips("Not tested yet", all.filter { it.tone == Quiz.Tone.NEW })
        val fixed = spots.filter { it.fixed }.takeLast(6); if (fixed.isNotEmpty()) { v.addView(d.space(20)); v.addView(act.label("Repaired", 13.5f, Ui.SOFT, true), d.lineH); for (s in fixed.reversed()) { v.addView(d.space(8)); v.addView(act.label("✓  ${s.right}", 14f, 0xFF7FBF8F.toInt()).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, d.lineH) } }
        d.show(v, 9, 720) }

    /** Which session to cover. The weakest stands first. */
    fun recall() { val v = d.column(); v.addView(act.label("Hide and recall", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(14)); val by = d.topics.filter { it.within(d.scope) != null }.groupBy { it.ses.n }.values.sortedBy { l -> l.map { it.level ?: .55 }.average() }
        if (by.isEmpty()) { act.say("The AI notes come first"); return }
        for (l in by) { val s = l[0].ses; v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Cover ${s.title}"; background = Ui.ripple(Ui.round(CARD, 18 * dp), 18 * dp); setPadding(px(16), px(14), px(16), px(14)); setOnClickListener { d.go("hide:${s.n}") }
            addView(act.label(Course.badge(s), 13.5f, -1, true).apply { gravity = Gravity.CENTER; background = Ui.oval(if (s.loose) 0xFF6B57D6.toInt() else SKY) }, LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(13) }); addView(act.label(s.title, 16f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
            for (t in l.take(8)) addView(View(act).apply { background = Ui.oval(t.tone.shade()) }, LinearLayout.LayoutParams(px(9), px(9)).apply { marginStart = px(5) }) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) }) }
        d.show(v, 12, 640) }
}

/** Flashcards: what is due, new ones from the notes, and going through them. */
class Deck(private val d: StudyView) {
    private val act = d.act; private val store = d.store; private fun px(v: Number) = d.px(v)
    private var scope = Scope.ALL; private val queue = ArrayList<Store.Card>(); private var total = 0; private var turned = false; private var right = 0; private var seen = 0
    fun open(s: Scope) { scope = s; thread { val l = store.cards(d.note); act.runOnUiThread { if (!d.gone) start(l) } } }
    private fun mine(l: List<Store.Card>) = l.filter { c -> val t = d.topics.filter { it.ses.n == c.ses }; if (t.any { it.name == c.topic }) scope.has(c.ses, c.topic) else scope.has(c.ses) }
    private fun start(all: List<Store.Card>) { val now = System.currentTimeMillis(); var l = mine(all); val v = d.column(); v.addView(act.label("Flashcards", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(14)); val nums = LinearLayout(act); lateinit var go: View
        fun due() = l.filter { it.state.reps > 0 && it.state.due <= now }
        fun fresh() = l.filter { it.state.reps == 0 }
        fun fill() { l = mine(all); nums.removeAllViews(); for ((n, x, c) in listOf(Triple(due().size, "to repeat", AMBER), Triple(fresh().size, "new", SKY), Triple(l.count { it.state.reps > 0 && it.state.due > now }, "sitting", GREEN))) nums.addView(d.column().apply { gravity = Gravity.CENTER; contentDescription = "$n $x"; addView(act.label("$n", 27f, c, true), LinearLayout.LayoutParams(-2, -2)); addView(act.label(x, 13f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2)) }, LinearLayout.LayoutParams(0, -2, 1f)) }
        v.addView(d.picker.block({ scope }) { scope = it; fill() }, d.lineH); v.addView(d.space(12)); v.addView(d.box().apply { addView(nums, d.lineH) }, d.lineH); fill(); v.addView(d.space(16))
        go = d.button("Start", true, R.drawable.ic_cards) { if (!d.picker.ok(scope)) return@button; val q = due().sortedBy { it.state.due } + fresh().shuffled(); if (q.size >= 6) run(q.take(20)) else make(20) { m -> run((mine(m).let { x -> x.filter { it.state.reps > 0 && it.state.due <= now } + x.filter { it.state.reps == 0 }.shuffled() }).take(20)) } }.apply { contentDescription = "Start cards" }; v.addView(go, LinearLayout.LayoutParams(-1, px(52))); v.addView(d.space(10))
        v.addView(LinearLayout(act).apply { addView(d.button("Make more", false, R.drawable.ic_stars) { if (d.picker.ok(scope)) make(20) { m -> start(m) } }, LinearLayout.LayoutParams(0, px(46), 1f)); addView(d.button("My own card", false, R.drawable.ic_plus) { own { open(scope) } }, LinearLayout.LayoutParams(0, px(46), 1f).apply { marginStart = px(10) }) }, d.lineH); d.show(v, 10, 640) }
    private fun make(n: Int, then: (List<Store.Card>) -> Unit) = d.reading("Making cards from your notes", { _ -> Quizzer.cards(d.app, store, d.note, scope, n).toString() }) { thread { val m = store.cards(d.note); act.runOnUiThread { if (!d.gone) then(m) } } }

    /** A card in his own words; it belongs to the first topic that is chosen. */
    private fun own(had: Store.Card? = null, then: () -> Unit) { val v = d.column().apply { setPadding(px(22), px(20), px(22), px(14)) }; val f = listOf("Front" to (had?.front ?: ""), "Back" to (had?.back ?: "")).map { (h, t) -> android.widget.EditText(act).apply { hint = h; setText(t); setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 17f; contentDescription = h; background = Ui.round(0xFF1F1F22.toInt(), 14 * dp); setPadding(px(16), px(13), px(16), px(13)); minimumHeight = px(76); gravity = Gravity.TOP; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES } }
        for (x in f) v.addView(x, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10) }); lateinit var p: Panel; v.addView(d.button("Save") { val (a, b) = f.map { it.text.toString().trim() }; if (a.isEmpty() || b.isEmpty()) { act.say("Fill in both sides"); return@button }; val t = d.topics.firstOrNull { it.within(scope) != null }; val c = Store.Card(had?.id ?: UUID.randomUUID().toString(), had?.ses ?: t?.ses?.n ?: 0, had?.topic ?: t?.name ?: "", a, b, had?.link ?: "", had?.state ?: Fsrs.State())
            thread { store.putCard(d.note, c); act.runOnUiThread { p.close(); if (had != null) { val k = queue.indexOfFirst { it.id == c.id }; if (k >= 0) queue[k] = c }; then() } } }.apply { contentDescription = "Save card" }, LinearLayout.LayoutParams(-1, px(48))); p = Panel.middle(d, v, 420, high = true) }

    private fun run(l: List<Store.Card>) { queue.clear(); queue.addAll(l); total = l.size; right = 0; seen = 0; turned = false; if (l.isEmpty()) { act.say("No cards here yet"); return }; card() }
    fun stop() { queue.clear(); d.load { d.home() } }
    private fun card() { val c = queue.firstOrNull() ?: return done(); val v = d.column()
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.iconButton(R.drawable.ic_close, "Leave cards", Ui.SOFT, 40, 10) { stop() }); addView(FrameLayout(act).apply { background = Ui.round(0xFF333338.toInt(), 3 * dp); val part = (total - queue.size).coerceAtLeast(0) / total.toFloat(); addView(object : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SKY }; override fun onDraw(k: Canvas) { k.drawRoundRect(0f, 0f, width * part, height.toFloat(), height / 2f, height / 2f, p) } }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(0, px(6), 1f).apply { marginStart = px(8); marginEnd = px(14) }); addView(act.label("${queue.size}", 15f, Ui.TEXT, true).apply { contentDescription = "Cards left" })
            addView(act.iconButton(R.drawable.ic_more, "Card options", Ui.SOFT, 40, 10) { b -> Panel.menu(d, b, listOf(Choice("Change it", R.drawable.ic_rename) { own(c) { card() } }, Choice("Throw it out", R.drawable.ic_trash) { sure(d, "Throw this card out?", "Throw out") { thread { store.dropCard(c.id) }; queue.removeAt(0); total = max(1, total - 1); turned = false; card() } })) }) }, d.lineH); v.addView(d.space(12))
        val face = d.column().apply { gravity = Gravity.CENTER; minimumHeight = px(340); setPadding(px(30), px(26), px(30), px(26)); contentDescription = if (turned) "Card back" else "Card front"; background = Ui.ripple(Ui.round(if (turned) 0xFF26314A.toInt() else CARD, 26 * dp), 26 * dp); cameraDistance = 9000 * dp }
        face.addView(act.label(c.topic, 12.5f, 0xFF8DB1FF.toInt(), true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, d.lineH); face.addView(d.space(16)); fun text(t: String, size: Float, color: Int = Ui.TEXT) { val w = act.label(t, size, color).apply { gravity = Gravity.CENTER; contentDescription = t }; if (Maths.has(t)) { w.text = Maths.rich(t, size * act.resources.displayMetrics.density, color, px(480).toFloat()) }; face.addView(w, d.lineH) }
        text(c.front, if (turned) 16f else if (c.front.length > 120) 19f else 23f, if (turned) Ui.SOFT else Ui.TEXT); if (turned) { face.addView(d.space(16)); face.addView(View(act).apply { setBackgroundColor(0xFF44506E.toInt()) }, LinearLayout.LayoutParams(px(60), px(2)).apply { gravity = Gravity.CENTER_HORIZONTAL }); face.addView(d.space(16)); text(c.back, if (c.back.length > 120) 19f else 22f); d.source(c.link)?.let { (n, f) -> face.addView(d.space(18)); face.addView(d.chip(n, 0, false) { f() }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL }) } }
        face.setOnClickListener { face.animate().rotationY(90f).setDuration(130).withEndAction { turned = !turned; card() }.start() }; v.addView(face, d.lineH); v.addView(d.space(16)); val now = System.currentTimeMillis()
        if (turned) v.addView(LinearLayout(act).apply { for ((g, x) in listOf(1 to ("Again" to RED), 2 to ("Hard" to AMBER), 3 to ("Good" to GREEN), 4 to ("Easy" to SKY))) { val s = Fsrs.next(c.state, g, now); addView(d.column().apply { gravity = Gravity.CENTER; contentDescription = x.first; background = Ui.ripple(Ui.round(x.second, 18 * dp), 18 * dp); springy(.95f); addView(act.label(x.first, 15.5f, -1, true), LinearLayout.LayoutParams(-2, -2)); addView(act.label(Fsrs.wait(s.due - now), 12f, 0xDDFFFFFF.toInt()), LinearLayout.LayoutParams(-2, -2)); setOnClickListener { say(c, g, s) } }, LinearLayout.LayoutParams(0, px(62), 1f).apply { if (g > 1) marginStart = px(9) }) } }, d.lineH)
        else v.addView(d.button("Turn it over") { face.performClick() }, LinearLayout.LayoutParams(-1, px(62)))
        d.show(v, 11, 620); if (turned) { face.rotationY = -90f; face.animate().rotationY(0f).setDuration(170).setInterpolator(Ui.EASE).start() } }
    private fun say(c: Store.Card, g: Int, s: Fsrs.State) { val n = Store.Card(c.id, c.ses, c.topic, c.front, c.back, c.link, s); queue.removeAt(0); seen++; if (g > 1) right++; thread { store.putCard(d.note, n); store.putSign(d.note, Store.Sign(c.ses, c.topic, System.currentTimeMillis(), when (g) { 1 -> 0.0; 2 -> .6; else -> 1.0 }, .6, c.front + " → " + c.back)) }
        // What he forgot comes once more before the end.
        if (g == 1) queue.add(minOf(queue.size, 6), n); turned = false; card() }
    private fun done() { val p = if (seen == 0) 1f else right / seen.toFloat(); val v = d.column().apply { gravity = Gravity.CENTER_HORIZONTAL }; v.addView(d.space(50)); v.addView(Ring(act, p, if (p < .5f) RED else if (p < .8f) AMBER else GREEN, "$total"), LinearLayout.LayoutParams(px(170), px(170))); v.addView(d.space(16)); v.addView(act.label("cards done", 16f, Ui.TEXT, true), LinearLayout.LayoutParams(-2, -2)); v.addView(d.space(26))
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(d.button("More") { open(scope) }, LinearLayout.LayoutParams(-2, px(48)).apply { marginEnd = px(12) }); addView(d.button("Done", false) { stop() }.apply { contentDescription = "Cards done" }, LinearLayout.LayoutParams(-2, px(48))) }, d.lineH); d.show(v, 10, 620) }
}
