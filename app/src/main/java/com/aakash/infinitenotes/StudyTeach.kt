package com.aakash.infinitenotes

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.aakash.infinitenotes.core.Adts
import com.aakash.infinitenotes.core.Bond
import com.aakash.infinitenotes.core.Branch
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Quiz
import com.aakash.infinitenotes.core.Scope
import com.aakash.infinitenotes.core.Show
import com.aakash.infinitenotes.core.Talk
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

/** The course as a tree: pinch and move it, tap to open a branch. Topics carry the colour of how well they sit. */
@SuppressLint("ViewConstructor")
class MapView(private val act: MainActivity, private val root: Branch, private val tone: (Branch) -> Quiz.Tone?, private val chosen: (Branch?) -> Unit) : View(act) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val words = HashMap<String, StaticLayout>(); private var was = HashMap<String, FloatArray>(); private var t = 1f; private var k = 1f; private var ox = 24 * dp; private var oy = 0f; private var set = false
    var pick: Branch? = null; private set
    var bonds: List<Pair<Branch, Branch>> = emptyList(); set(v) { field = v; invalidate() }
    private val colors = intArrayOf(SKY, 0xFF30466F.toInt(), CARD, 0xFF232326.toInt())
    init { contentDescription = "Mind map"; lay() }
    private fun size(b: Branch) = when (b.level) { 0 -> 18f; 1 -> 15.5f; 2 -> 14.5f; else -> 13f } * resources.displayMetrics.density
    private fun text(b: Branch) = words.getOrPut(b.id) { val q = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size(b); color = if (b.level > 2) 0xFFD5D5DA.toInt() else -1; if (b.level < 2) typeface = Ui.medium }; val most = (if (b.level > 2) 230 else 200) * dp; val w = min(most, Layout.getDesiredWidth(b.text, q) + 2).toInt().coerceAtLeast(1); StaticLayout.Builder.obtain(b.text, 0, b.text.length, q, w).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build() }
    private fun lay() { root.lay(0f, 0f, 46 * dp, 10 * dp) { b -> val l = text(b); l.width + 26 * dp + (if (b.kids.isEmpty()) 0f else 16 * dp) to l.height + 16 * dp } }
    private fun place(b: Branch): FloatArray { val o = was[b.id]; return if (o == null || t >= 1) floatArrayOf(b.x, b.y) else floatArrayOf(o[0] + (b.x - o[0]) * t, o[1] + (b.y - o[1]) * t) }
    /** Opens or closes a branch; the place that was touched stays where it is. */
    fun flip(b: Branch) { val old = HashMap<String, FloatArray>(); fun note(x: Branch, from: FloatArray?) { val q = if (x.id in was || t >= 1) place(x) else from ?: place(x); old[x.id] = q; x.shown.forEach { note(it, q) } }; note(root, null); val y0 = b.y; b.open = !b.open; if (b.level == 1 && b.open) root.kids.filter { it !== b && it.open && root.kids.count { k -> k.open } > 3 }.take(1).forEach { it.open = false }; lay(); oy += (y0 - b.y) * k; val by = y0 - b.y; old.values.forEach { it[1] -= by }
        fun fill(x: Branch) { for (c in x.shown) { if (c.id !in old) old[c.id] = old[x.id]?.copyOf() ?: floatArrayOf(c.x, c.y); fill(c) } }; fill(root); was = old
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 320; interpolator = Ui.EASE; addUpdateListener { t = it.animatedValue as Float; invalidate() } }.start()
        // What opened should be in sight.
        if (b.open) { val far = (b.shown.maxOfOrNull { it.x + it.w } ?: 0f) * k + ox; if (far > width) ValueAnimator.ofFloat(ox, max(ox - (far - width + 24 * dp), 24 * dp - b.x * k)).apply { duration = 320; interpolator = Ui.EASE; addUpdateListener { ox = it.animatedValue as Float; invalidate() } }.start() } }
    fun choose(b: Branch?) { pick = b; invalidate(); chosen(b) }
    /** Opens the way to a topic and goes there. */
    fun show(b: Branch) { root.open = true; fun path(x: Branch): Boolean = x === b || x.kids.any { path(it) }.also { if (it) x.open = true }
        path(root); lay(); t = 1f; choose(b); val x1 = width / 2f - (b.x + b.w / 2) * k; val y1 = height * .4f - b.y * k; val x0 = ox; val y0 = oy; ValueAnimator.ofFloat(0f, 1f).apply { duration = 380; interpolator = Ui.EASE; addUpdateListener { val u = it.animatedValue as Float; ox = x0 + (x1 - x0) * u; oy = y0 + (y1 - y0) * u; invalidate() } }.start() }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) { if (!set && w > 0) { set = true; val all = root.all(); val tall = all.maxOf { it.y + it.h / 2 } - all.minOf { it.y - it.h / 2 }; k = min(1f, (h - 40 * dp) / tall).coerceAtLeast(.5f); oy = h / 2f - (all.maxOf { it.y + it.h / 2 } + all.minOf { it.y - it.h / 2 }) / 2 * k } }
    private fun paint(c: Canvas) { fun lines(b: Branch) { val a = place(b); for (x in b.shown) { val q = place(x); p.style = Paint.Style.STROKE; p.strokeWidth = (if (b.level == 0) 2.6f else 1.8f) * dp; p.color = if (b.level == 0) 0xFF4C6FC9.toInt() else 0xFF5A5A62.toInt(); p.alpha = (255 * (if (x.id in was && t < 1) 1f else t)).toInt(); val s = a[0] + b.w; val m = (s + q[0]) / 2; c.drawPath(Path().apply { moveTo(s, a[1]); cubicTo(m, a[1], m, q[1], q[0], q[1]) }, p); p.alpha = 255; lines(x) } }; lines(root)
        // Connections between topics, to the nearest branch that is open.
        fun seen(b: Branch): Branch { fun find(x: Branch): Branch? = if (x === b) x else if (!x.kids.any { k -> k.every().any { it === b } }) null else if (!x.open) x else x.kids.firstNotNullOfOrNull { find(it) }
            return find(root) ?: root }
        for ((f, g) in bonds) { val a = seen(f); val b = seen(g); if (a === b) continue; val u = place(a); val v = place(b); p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp; p.color = AMBER; p.pathEffect = DashPathEffect(floatArrayOf(7 * dp, 5 * dp), 0f); val x0 = u[0] + a.w; val x1 = v[0] + b.w; val out = max(x0, x1) + 60 * dp; c.drawPath(Path().apply { moveTo(x0, u[1]); cubicTo(out, u[1], out, v[1], x1, v[1]) }, p); p.pathEffect = null; p.style = Paint.Style.FILL; c.drawCircle(x1, v[1], 4 * dp, p) }
        for (b in root.all()) { val q = place(b); val r = RectF(q[0], q[1] - b.h / 2, q[0] + b.w, q[1] + b.h / 2); val g = tone(b); p.style = Paint.Style.FILL; p.color = colors[b.level.coerceAtMost(3)]; c.drawRoundRect(r, 14 * dp, 14 * dp, p)
            if (g != null) { p.color = g.shade(); c.save(); c.clipRect(r.left, r.top, r.left + 6 * dp, r.bottom); c.drawRoundRect(r, 14 * dp, 14 * dp, p); c.restore() }
            if (b === pick) { p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * dp; p.color = 0xFF8DB1FF.toInt(); c.drawRoundRect(r, 14 * dp, 14 * dp, p); p.style = Paint.Style.FILL }
            val l = text(b); c.save(); c.translate(q[0] + 14 * dp, q[1] - l.height / 2f); l.draw(c); c.restore()
            if (b.kids.isNotEmpty() && b.level > 0) { p.color = 0xCCFFFFFF.toInt(); p.textAlign = Paint.Align.CENTER; p.textSize = 11.5f * dp; p.typeface = Ui.medium; c.drawText(if (b.open) "–" else "${b.kids.size}", r.right - 13 * dp, q[1] + 4 * dp, p) } } }
    override fun onDraw(c: Canvas) { c.save(); c.translate(ox, oy); c.scale(k, k); paint(c); c.restore() }
    /** All that is open, as a picture. */
    fun picture(): Bitmap { val all = root.all(); val m = 30 * dp; val l = all.minOf { it.x } - m; val u = all.minOf { it.y - it.h / 2 } - m; val w = all.maxOf { it.x + it.w } + m - l; val h = all.maxOf { it.y + it.h / 2 } + m - u; val s = min(2f, 6000 / max(w, h)); val b = Bitmap.createBitmap((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(GROUND); c.scale(s, s); c.translate(-l, -u); paint(c); return b }
    private val pinch = ScaleGestureDetector(act, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(s: ScaleGestureDetector): Boolean { val n = (k * s.scaleFactor).coerceIn(.25f, 2.6f); val f = n / k; ox = s.focusX - (s.focusX - ox) * f; oy = s.focusY - (s.focusY - oy) * f; k = n; invalidate(); return true } })
    private var lx = 0f; private var ly = 0f; private var far = 0f; private val slop = ViewConfiguration.get(act).scaledTouchSlop; private var many = false
    /** Where a branch lies on the view. */
    fun spot(b: Branch) = ox + (b.x + b.w / 2) * k to oy + b.y * k
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; far = 0f; many = false }; MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> many = true
        MotionEvent.ACTION_MOVE -> if (!many) { far += hypot(e.x - lx, e.y - ly); if (far > slop) { ox += e.x - lx; oy += e.y - ly; invalidate() }; lx = e.x; ly = e.y }
        MotionEvent.ACTION_UP -> if (!many && far <= slop) { val x = (e.x - ox) / k; val y = (e.y - oy) / k; val b = root.all().find { x in it.x..it.x + it.w && y in it.y - it.h / 2..it.y + it.h / 2 }; if (b != null) { if (b.kids.isNotEmpty() && b.level > 0) flip(b); choose(if (b.level == 0) null else b) } else choose(null) } }; return true }
}

/** Mind map, lessons to listen to, the formula sheet, and explaining a topic back. */
class Teach(private val d: StudyView) {
    private val act = d.act; private val store = d.store; private val app = d.app; private fun px(v: Number) = d.px(v); private val dp = act.resources.displayMetrics.density

    // ---- the map
    fun map() { val l = d.topics.filter { it.within(d.scope) != null }; if (l.isEmpty()) { act.say("The AI notes come first"); return }; val of = HashMap<String, Quizzer.Topic>()
        val kids = l.groupBy { it.ses }.map { (s, ts) -> Branch("s${s.n}", (if (s.loose) "" else "${s.n}  ") + s.title, 1, ts.map { t -> val id = "s${s.n}|${t.name}"; of[id] = t
            // Under a topic stand its smaller topics, or the terms it explains.
            val more = t.parts.ifEmpty { t.rows.filter { it.first.line.kind == Lesson.Kind.TERM }.map { it.first.line.text.substringBefore(':').trim() }.filter { it.length in 2..60 && "\\" !in it } }.distinct().take(7); Branch(id, t.name, 2, more.map { Branch("$id|$it", it, 3) }) }) }
        val root = Branch("root", act.subject(), 0, kids).apply { open = true; if (kids.size == 1) kids[0].open = true }; val box = FrameLayout(act); val card = d.column().apply { background = Ui.round(0xF52A2A2D.toInt(), 22 * dp); elevation = 8 * dp; isClickable = true; setPadding(px(18), px(14), px(18), px(14)); visibility = View.GONE; contentDescription = "About this topic" }; var bonds: List<Bond> = emptyList(); lateinit var v: MapView
        fun topic(b: Branch) = of[b.id] ?: of[b.id.split('|').take(2).joinToString("|")]
        fun branch(n: Int, t: String) = kids.find { it.id == "s$n" }?.kids?.find { it.text == t }
        v = MapView(act, root, { b -> if (b.level == 2) of[b.id]?.tone else null }) { b -> card.removeAllViews(); val t = b?.let { topic(it) }; if (b == null || t == null) { card.visibility = View.GONE; v.bonds = emptyList() } else { card.visibility = View.VISIBLE; val me = t.ses.n to t.name
            card.addView(act.label(t.name, 16.5f, Ui.TEXT, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, d.lineH); card.addView(d.space(10)); card.addView(Wrap(act, px(8)).apply { addView(d.chip("Read", SKY, true, 14f) { d.go("top:${t.ses.n}:${t.name}") }); addView(d.chip("Quiz", 0, false, 14f) { d.start(t.name, Quizzer.Want(d.only(t), count = 5), false, 0, 0.0) }); addView(d.chip("Explain it", 0, false, 14f) { d.explain(t) }) }, d.lineH)
            val mine = bonds.filter { it.a == me || it.b == me }; v.bonds = mine.mapNotNull { x -> val o = if (x.a == me) x.b else x.a; branch(me.first, me.second)?.let { f -> branch(o.first, o.second)?.let { f to it } } }
            for (x in mine.take(4)) { val o = if (x.a == me) x.b else x.a; val g = branch(o.first, o.second) ?: continue; card.addView(d.space(9)); card.addView(LinearLayout(act).apply { background = Ui.ripple(Ui.round(0xFF333338.toInt(), 14 * dp), 14 * dp); setPadding(px(12), px(9), px(12), px(9)); contentDescription = "Goes with ${o.second}"; addView(act.label("↔", 15f, AMBER, true), LinearLayout.LayoutParams(px(26), -2)); addView(d.column().apply { addView(act.label(o.second, 14f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, d.lineH); addView(act.label(x.why, 13f, Ui.SOFT), d.lineH) }, LinearLayout.LayoutParams(0, -2, 1f)); setOnClickListener { v.show(g) } }, d.lineH) } } }
        box.addView(v, FrameLayout.LayoutParams(-1, -1)); box.addView(card, FrameLayout.LayoutParams(px(340), -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(18), px(18)) })
        val wait = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xE62A2A2D.toInt(), 20 * dp); setPadding(px(14), px(9), px(16), px(9)); contentDescription = "Looking for connections"; addView(android.widget.ProgressBar(act), LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(10) }); addView(act.label("Looking for connections", 13.5f, Ui.SOFT)) }; box.addView(wait, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(14) })
        box.addView(act.iconButton(R.drawable.ic_share, "Share the map", Ui.TEXT, 46, 12) { val b = v.picture(); thread { val f = runCatching { Export.write(app, b, "${act.subject()} map") }.getOrNull(); act.runOnUiThread { f?.let { Export.share(act, listOf(it)) } } } }.apply { background = Ui.ripple(Ui.round(0xE62A2A2D.toInt(), 23 * dp), 23 * dp) }, FrameLayout.LayoutParams(px(46), px(46), Gravity.TOP or Gravity.END).apply { setMargins(0, px(12), px(16), 0) })
        d.full(box, 13); if (kids.size < 2 && l.size < 3) { wait.visibility = View.GONE; return }
        thread(name = "links") { val x = runCatching { Quizzer.links(app, store, d.note, l) }; act.runOnUiThread { wait.visibility = View.GONE; x.onSuccess { bonds = it; v.pick?.let { b -> v.choose(b) } }.onFailure { android.util.Log.i("AI", "links: $it") } } } }

    // ---- listening
    private class Past(val id: String, val made: Long, val title: String, val script: String, val natural: Boolean)
    private fun past() = store.papers(d.note).filter { it.state == 3 }.mapNotNull { p -> runCatching { JSONObject(p.text).let { Past(p.id, p.made, it.getString("title"), it.getString("script"), it.getBoolean("natural")) } }.getOrNull() }
    fun listen() { if (Listen.on && Listen.note == d.note) { player(); return }; thread { val p = past(); act.runOnUiThread { if (!d.gone) choose(p) } } }
    private fun choose(had: List<Past>) { var scope = d.scope; var two = true; var minutes = 5; var natural = true; val v = d.column(); v.addView(act.label("Listen", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(14)); v.addView(d.picker.block({ scope }) { scope = it }, d.lineH); v.addView(d.space(12)); val opts = d.column(); v.addView(opts, d.lineH)
        fun fill() { opts.removeAllViews(); opts.addView(d.options(R.drawable.ic_speech, listOf("Two people" to true, "One teacher" to false), two) { two = it; fill() }, d.lineH); opts.addView(d.space(10)); opts.addView(d.options(R.drawable.ic_timer, listOf("5 min" to 5, "10 min" to 10, "20 min" to 20), minutes) { minutes = it; fill() }, d.lineH); opts.addView(d.space(10)); opts.addView(d.options(R.drawable.ic_listen, listOf("Natural voices" to true, "Tablet voice" to false), natural) { natural = it; fill() }, d.lineH) }; fill(); v.addView(d.space(18))
        v.addView(d.button("Make it", true, R.drawable.ic_listen) { if (!d.picker.ok(scope)) return@button; d.reading("Writing the lesson", { _ -> Quizzer.show(app, store, d.note, scope, two, minutes) }) { t -> val l = Show.read(t); if (l.size < 3) { act.say("That didn't work. Try again"); d.load { d.home() }; return@reading }; val title = scope.name(d.topics.map { it.entry }); val id = UUID.randomUUID().toString()
            store.putPaper(d.note, Store.Paper(id, System.currentTimeMillis(), 3, JSONObject().put("title", title).put("script", t).put("natural", natural).toString())); thread { past().drop(4).forEach { store.dropPaper(it.id); Listen.dir(app, it.id).deleteRecursively() } }; Listen.start(app, d.note, id, title, l, natural); player() } }.apply { contentDescription = "Make the lesson" }, LinearLayout.LayoutParams(-1, px(52)))
        if (had.isNotEmpty()) { v.addView(d.space(20)); for (p in had) v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Play ${p.title}"; background = Ui.ripple(Ui.round(CARD, 18 * dp), 18 * dp); setPadding(px(16), px(13), px(16), px(13)); setOnClickListener { Listen.start(app, d.note, p.id, p.title, Show.read(p.script), p.natural); player() }; addView(ImageView(act).apply { setImageResource(R.drawable.ic_play); imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.oval(SKY); setPadding(px(9), px(9), px(9), px(9)) }, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(13) }); addView(act.label(p.title, 15.5f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)); addView(act.label(android.text.format.DateFormat.format("d MMM", p.made).toString(), 13f, Ui.SOFT)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(9) }) }
        d.show(v, 14, 640) }
    /** What is being said, with the words of it. */
    private fun player() { val v = d.column().apply { setPadding(px(22), px(14), px(22), px(16)) }; val rows = d.column(); val scroll = ScrollView(act).apply { addView(rows); isVerticalScrollBarEnabled = false }; var topic = ""
        v.addView(act.label(Listen.title, 20f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; contentDescription = "Lesson title" }, d.lineH); val say = act.label("", 13.5f, Ui.SOFT).apply { contentDescription = "Lesson state" }; v.addView(say, d.lineH); v.addView(d.space(8))
        val said = Listen.lines.mapIndexed { n, l -> if (l.topic != topic) { topic = l.topic; rows.addView(act.label(topic, 14f, 0xFF8DB1FF.toInt(), true).apply { setPadding(px(12), px(18), 0, px(6)) }, d.lineH) }; act.label(l.text, 17f, Ui.SOFT).apply { contentDescription = "Line $n"; setLineSpacing(0f, 1.25f); setPadding(px(if (l.who == 1) 30 else 12), px(8), px(12), px(8)); background = Ui.ripple(null, 12 * dp); setOnClickListener { Listen.jump(n) } }.also { rows.addView(it, d.lineH) } }
        v.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)); val bar = object : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG); override fun onDraw(c: Canvas) { p.color = 0xFF38383C.toInt(); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, p); p.color = SKY; c.drawRoundRect(0f, 0f, width * Listen.part, height.toFloat(), height / 2f, height / 2f, p) } }; v.addView(d.space(10)); v.addView(bar, LinearLayout.LayoutParams(-1, px(5))); v.addView(d.space(10))
        val main = ImageView(act).apply { imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.ripple(Ui.oval(SKY), 32 * dp); setPadding(px(18), px(18), px(18), px(18)); springy(); setOnClickListener { if (Listen.state == Listen.State.PLAYING || Listen.state == Listen.State.WAITING) Listen.pause() else Listen.go() } }; val pace = act.label("", 15f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = "Speed"; background = Ui.ripple(Ui.round(0xFF333338.toInt(), 20 * dp), 20 * dp); setOnClickListener { val s = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, .8f); Listen.pace(s[(s.indexOf(Listen.speed) + 1) % s.size]) } }
        v.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(pace, LinearLayout.LayoutParams(px(64), px(42)).apply { marginEnd = px(20) }); addView(act.iconButton(R.drawable.ic_before, "Line before", Ui.TEXT, 52, 14) { Listen.skip(-1) }); addView(main, LinearLayout.LayoutParams(px(64), px(64)).apply { setMargins(px(14), 0, px(14), 0) }); addView(act.iconButton(R.drawable.ic_after, "Line after", Ui.TEXT, 52, 14) { Listen.skip(1) }); addView(act.iconButton(R.drawable.ic_stop, "End listening", Ui.SOFT, 52, 15) { Listen.stop() }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = px(20) }) }, d.lineH)
        var last = -1; lateinit var fresh: () -> Unit; fresh = { if (d.gone || d.screen != 15) Listen.watch.remove(fresh) else if (!Listen.on) { Listen.watch.remove(fresh); d.load { d.home() } } else { val n = Listen.line; val going = Listen.state == Listen.State.PLAYING || Listen.state == Listen.State.WAITING; main.setImageResource(if (going) R.drawable.ic_pause else R.drawable.ic_play); main.contentDescription = if (going) "Pause lesson" else "Play lesson"; pace.text = "${if (Listen.speed % 1 == 0f) "${Listen.speed.toInt()}" else "${Listen.speed}"}×"; say.text = Listen.trouble ?: if (Listen.state == Listen.State.WAITING) "The voice is being made…" else if (Listen.natural) "Natural voices" else "Tablet voice"; bar.invalidate()
            if (n != last) { said.getOrNull(last)?.setTextColor(Ui.SOFT); last = n; said.getOrNull(n)?.let { it.setTextColor(-1); scroll.post { scroll.smoothScrollTo(0, max(0, it.top - scroll.height / 3)) } } } } }
        d.full(v, 15, 720); Listen.watch.add(fresh); fresh() }

    // ---- the sheet to look things up
    fun sheet() { var scope = d.scope; var what = 0; var pages = 2; val v = d.column(); v.addView(act.label("Formula sheet", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(14)); v.addView(d.picker.block({ scope }) { scope = it }, d.lineH); v.addView(d.space(12)); val opts = d.column(); v.addView(opts, d.lineH)
        fun fill() { opts.removeAllViews(); opts.addView(d.options(R.drawable.ic_list, listOf("Both" to 0, "Formulas" to 1, "Key terms" to 2), what) { what = it; fill() }, d.lineH); opts.addView(d.space(10)); opts.addView(d.options(R.drawable.ic_pages, listOf("1 page" to 1, "2 pages" to 2, "4 pages" to 4), pages) { pages = it; fill() }, d.lineH) }; fill(); v.addView(d.space(18))
        v.addView(d.button("Make the sheet") { if (d.picker.ok(scope)) d.reading("Writing the sheet", { _ -> Quizzer.sheet(app, store, d.note, scope, what, pages) }) { id -> act.say("Saved as a note of its own"); d.go("note:$id") } }, LinearLayout.LayoutParams(-1, px(52))); d.show(v, 16, 640) }

    // ---- explaining it back
    fun explain() { val by = d.topics.filter { it.within(d.scope) != null }.groupBy { it.ses }; if (by.isEmpty()) { act.say("The AI notes come first"); return }; val v = d.column(); v.addView(act.label("Explain it back", 23f, Ui.TEXT, true), d.lineH); v.addView(d.space(5)); v.addView(act.label("Pick a topic and explain it in your own words", 14.5f, Ui.SOFT), d.lineH); v.addView(d.space(16))
        for ((s, l) in by) { v.addView(d.box().apply { addView(act.label((if (s.loose) "" else "${s.n}  ") + s.title, 15f, Ui.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, d.lineH); addView(d.space(10)); addView(Wrap(act, px(8)).apply { for (t in l) addView(d.chip(t.name, t.tone.shade(), true, 14f) { d.explain(t) }) }, d.lineH) }, d.lineH); v.addView(d.space(10)) }; d.show(v, 17, 720) }
}

/** Speaking an answer: it is recorded, then written down. */
@SuppressLint("MissingPermission", "ViewConstructor")
class Speak(private val d: StudyView, private val done: (String) -> Unit) : LinearLayout(d.act) {
    private val act = d.act; private var stop = false; private var drop = false; @Volatile private var ms = 0L; private val levels = ArrayDeque<Float>(); private lateinit var panel: Panel
    private val time = act.label("0:00", 30f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = "Speaking time" }
    private val wave = object : View(act) { private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SKY; strokeCap = Paint.Cap.ROUND; strokeWidth = 4 * dp }; override fun onDraw(c: Canvas) { val l = synchronized(levels) { levels.toList() }; val step = 8 * dp; var x = width - 4 * dp; for (v in l.reversed()) { if (x < 0) break; val h = 3 * dp + v * height * .42f; c.drawLine(x, height / 2 - h, x, height / 2 + h, p); x -= step } } }
    init { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(px(26), px(24), px(26), px(22)); addView(time, LayoutParams(-1, -2)); addView(wave, LayoutParams(-1, px(80)).apply { topMargin = px(10); bottomMargin = px(14) })
        addView(ImageView(act).apply { setImageResource(R.drawable.ic_stop); contentDescription = "Done speaking"; imageTintList = android.content.res.ColorStateList.valueOf(-1); background = Ui.ripple(Ui.oval(RED), 34 * dp); setPadding(px(20), px(20), px(20), px(20)); springy(); setOnClickListener { stop = true } }, LayoutParams(px(68), px(68)))
        panel = Panel.middle(d, this, 360) { if (!stop) { drop = true; stop = true } }; tick(); thread(name = "speak") { record() } }
    private fun tick() { if (stop) return; time.text = Talk.clock(ms); wave.invalidate(); postDelayed(::tick, 70) }
    private fun record() { val f = java.io.File(act.cacheDir, "speak.aac"); val size = max(android.media.AudioRecord.getMinBufferSize(Adts.RATE, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT), Adts.RATE * 2); var mic: android.media.AudioRecord? = null; var w: AacWriter? = null
        val x = runCatching { mic = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, Adts.RATE, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, size); w = AacWriter(f); mic!!.startRecording(); val b = ShortArray(1024); while (!stop && ms < 6 * 60_000) { val n = mic!!.read(b, 0, b.size); if (n <= 0) { Thread.sleep(10); continue }; w!!.feed(b, n); ms = w!!.ms; var s = 0.0; for (i in 0 until n) s += b[i].toDouble() * b[i]; synchronized(levels) { levels.addLast((kotlin.math.sqrt(s / n) / 4000).toFloat().coerceIn(0f, 1f)); while (levels.size > 120) levels.removeFirst() } } }; stop = true
        runCatching { mic?.stop() }; mic?.release(); runCatching { w?.close() }; if (drop) return
        act.runOnUiThread { removeAllViews(); addView(android.widget.ProgressBar(act), LayoutParams(px(44), px(44))); addView(act.label("Writing down what you said", 15.5f, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(0, px(16), 0, 0) }, LayoutParams(-1, -2)) }
        val y = x.mapCatching { if (ms < 700) throw Trouble("Nothing was recorded"); Ai.hear(d.app, f.readBytes(), 0, ms).joinToString(" ") { it.text }.trim().ifEmpty { throw Trouble("Nothing was heard") } }; f.delete()
        act.runOnUiThread { panel.close(); if (!d.gone) y.onSuccess(done).onFailure { android.util.Log.i("AI", "speak: $it"); act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") } } }
}
