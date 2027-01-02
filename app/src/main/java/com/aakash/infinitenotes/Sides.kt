package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Talk

private const val AZURE = 0xFF3E7BFA.toInt()
private const val PALE = 0xFF8DB1FF.toInt()

/** The two sides of a subject, my notes and AI notes: the switch in the title bar, what is shown while they are made, and the list of sessions. */
@SuppressLint("ViewConstructor")
class Sides(private val act: MainActivity, private val store: Store, private val page: PageView, private val frame: FrameLayout) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    /** The note of the subject itself, whichever side is open. */
    var subject = ""; private set
    private var course: Store.Course? = null
    private var made: List<Store.Ses> = emptyList()
    private val onAi get() = course?.ai == page.note
    lateinit var area: FrameLayout
    lateinit var list: View
    private var card: LinearLayout? = null
    private val seen = act.getSharedPreferences("sides", Context.MODE_PRIVATE)

    private val mine = Tab(R.drawable.ic_pen, "My notes") { shut(); go(subject) }
    /** To the note itself, and then [then]. */
    fun mine(then: () -> Unit) { shut(); go(subject); later(subject, then) }
    private val ai = Tab(R.drawable.ic_stars, "AI notes") { val c = course; val was = desk != null; shut(); if (was && onAi) return@Tab; if (c == null) invite() else if (onAi) sessions(list) else go(c.ai) }
    private val cap = Tab(R.drawable.ic_study, "Study") { study() }
    var desk: StudyView? = null; private set
    /** Opens the questions and the map of the course over the note, or closes them. */
    fun study() { val c = course ?: return; if (desk != null) { shut(); return }; page.finishText(); page.unpick(); page.save()
        desk = StudyView(act, store, c) { link -> shut(); val note = c.ai; if (link.isEmpty()) return@StudyView; if (link.startsWith("note:")) { val id = link.drop(5); act.visit(id, 0) } else if (link.startsWith("hide:")) { val n = link.drop(5).toInt(); hide(n) } else if (link.startsWith("top:")) { val (_, n, t) = link.split(':', limit = 3); val s = made.find { it.n == n.toInt() }; go(c.ai); later(c.ai) { val i = page.scene.items.find { it.typed && it.text == t && it.page in (s?.pages ?: emptyList()) }; if (i != null) page.show(listOf(Store.Hit(null, i.id, android.graphics.RectF(0f, 0f, 1f, 1f)))) else jump(s?.pages ?: emptyList()) } } else if (link.startsWith("ses:")) { go(c.ai); later(c.ai) { jump(made.find { it.n == link.drop(4).toIntOrNull() }?.pages ?: emptyList()) } } else { go(note); later(note) { follow(link) } } }
        frame.addView(desk, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(56) }); desk!!.alpha = 0f; desk!!.translationY = 24 * dp; desk!!.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(Ui.EASE).start(); act.studying(true); draw() }
    /** Chooses the words to cover in a session, goes there and covers them. */
    private var covering = 0
    private fun hide(n: Int) { val c = course ?: return; val s = made.find { it.n == n } ?: return; val app = act.applicationContext; val mine = ++covering; go(c.ai); act.working("Choosing what to cover") { covering++ }; later(c.ai) { if (covering == mine) jump(s.pages) }
        kotlin.concurrent.thread(name = "cover") { val x = runCatching { Quizzer.veils(app, store, c, n) }; act.runOnUiThread { if (covering != mine) return@runOnUiThread; x.onSuccess { l -> if (course?.ai != c.ai || desk != null) act.idle() else { go(c.ai); later(c.ai) { act.idle(); if (covering == mine) act.recall(c.note, n, l) } } }.onFailure { act.idle(); android.util.Log.i("AI", "cover: $it"); act.say(if (it is Trouble) it.message!! else "That didn't work. Try again") } } } }
    fun shut() { val d = desk ?: return; desk = null; d.end(); act.backToNote(); d.animate().alpha(0f).setDuration(160).withEndAction { frame.removeView(d) }.start(); act.studying(false); draw() }
    private fun later(note: String, f: () -> Unit) { var n = 0; fun t() { if (page.note == note) { if (page.loaded && n > 3) f() else if (n++ < 60) page.postDelayed(::t, 90) } }; page.postDelayed(::t, 120) }

    val pill = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; addView(mine, LinearLayout.LayoutParams(px(40), px(32))); addView(ai, LinearLayout.LayoutParams(px(40), px(32))); addView(cap, LinearLayout.LayoutParams(px(40), px(32))) }
    private val watching: () -> Unit = { fresh() }
    init { Course.watch.add(watching) }
    fun end() { Course.watch.remove(watching) }

    /** One half of the switch. It can carry a turning ring while work goes on, and a dot when something new is there. */
    private inner class Tab(res: Int, name: String, click: () -> Unit) : ImageView(act) {
        var ring = -1f; var dot = false; var on = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { setImageResource(res); contentDescription = name; tooltipText = name; setPadding(px(9), px(6), px(9), px(6)); springy(); setOnClickListener { click() } }
        fun show(on: Boolean, ring: Float, dot: Boolean, alone: Boolean) { this.on = on; this.ring = ring; this.dot = dot; isSelected = on; elevation = if (on) 2 * dp else 0f
            background = if (on) Ui.ripple(Ui.round(-1, 11 * dp), 11 * dp, false) else Ui.ripple(null, 11 * dp, false); imageTintList = ColorStateList.valueOf(if (on) AZURE else if (alone) INK else 0xFF6E6E74.toInt()); invalidate() }
        override fun onDraw(c: Canvas) { super.onDraw(c); val x = width / 2f; val y = height / 2f
            if (ring >= 0) { val r = 13.5f * dp; p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp; p.strokeCap = Paint.Cap.ROUND; p.color = 0x333E7BFA; c.drawCircle(x, y, r, p); p.color = AZURE; c.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * ring.coerceAtLeast(.03f), false, p) }
            if (dot) { p.style = Paint.Style.FILL; p.color = 0xFF35B257.toInt(); c.drawCircle(width - 8 * dp, 7 * dp, 4 * dp, p) } }
    }

    /** Another note, or the other side, has been opened. */
    fun at(note: String) { shut(); if (course?.ai != note && course?.note != note) { covering++; act.idle() }; val c = course; if (c == null || c.ai != note && c.note != note) { subject = note; course = null; made = emptyList(); pill.visibility = View.GONE }; hide(); if (::list.isInitialized) { list.visibility = View.GONE; if (!act.reader) act.soundButton.visibility = View.VISIBLE }; fresh() }

    /** Nothing of this for a PDF that is only being read. */
    fun hush() { pill.visibility = View.GONE; list.visibility = View.GONE }
    /** Shows how things stand now. */
    fun fresh() { val note = page.note; if (note.isEmpty() || act.reader || act.answering != null) return
        store.host(note) { h -> if (page.note != note) return@host; subject = h ?: note
            store.course(subject) { c -> if (page.note != note) return@course; course = c; store.sessions(subject) { l -> if (page.note != note) return@sessions; made = l; draw() } } } }

    private fun draw() { if (act.reader) return; val c = course; val busy = Course.now?.takeIf { it.note == subject }; val sheets = page.stack != null || !page.loaded
        pill.visibility = if (c != null || sheets) View.VISIBLE else View.GONE; if (!page.loaded && c == null) { pill.postDelayed({ if (page.loaded) draw() }, 400); pill.visibility = View.GONE }
        mine.visibility = if (c == null) View.GONE else View.VISIBLE; pill.background = if (c == null) null else Ui.round(0xFFE8E8EB.toInt(), 13 * dp); pill.setPadding(if (c == null) 0 else px(2), 0, if (c == null) 0 else px(2), 0)
        if (c != null && onAi && c.done > 0) seen.edit().putLong(c.note, c.done).apply()
        val news = c != null && c.done > 0 && !onAi && made.any { it.n > 0 && it.made > seen.getLong(c.note, 0) }
        val s = desk != null; cap.visibility = if (c != null && made.any { it.n > 0 && it.text.isNotEmpty() }) View.VISIBLE else View.GONE; cap.show(s, -1f, false, false)
        mine.show(c != null && !onAi && !s, -1f, false, false); ai.show(onAi && !s, busy?.part ?: -1f, news, c == null)
        list.visibility = if (onAi && !s) View.VISIBLE else View.GONE; act.soundButton.visibility = if (onAi || s) View.GONE else View.VISIBLE
        if (onAi) { page.links = made.fold(HashMap<String, String>()) { m, s -> m.apply { putAll(s.links) } }; if (desk == null && made.none { it.n > 0 && it.pages.isNotEmpty() }) status(c!!, busy) else hide() } else hide()
        refill?.invoke() }

    private fun go(note: String) { if (note == page.note) return; if (Lock.passed == page.note) Lock.passed = note; act.visit(note, 0) }
    /** Words that are not in my notes may be in the AI notes. */
    fun search(text: String) { val note = page.note; store.course(note) { c -> if (c != null && page.note == note) store.hits(c.ai, text) { l -> if (l.isNotEmpty() && page.note == note) { go(c.ai); var n = 0; fun show() { if (page.note == c.ai) { if (page.loaded) page.show(l) else if (n++ < 60) page.postDelayed(::show, 80) } }; page.postDelayed(::show, 150) } } } }

    // ---- making them

    private fun words(t: String, size: Float, color: Int, bold: Boolean = false) = act.label(t, size, color, bold).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
    private fun button(t: String, strong: Boolean, f: () -> Unit) = act.label(t, 15.5f, if (strong) -1 else PALE, true).apply { gravity = Gravity.CENTER; contentDescription = t; setPadding(px(22), 0, px(22), 0); background = Ui.ripple(Ui.round(if (strong) AZURE else 0xFF3A3A3F.toInt(), 22 * dp), 22 * dp); springy(.95f); setOnClickListener { f() } }

    private fun invite() { lateinit var p: Panel
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(px(28), px(28), px(28), px(22)) }
        val row = LinearLayout(act).apply { gravity = Gravity.CENTER }
        fun icon(r: Int, c: Int, s: Int) = row.addView(ImageView(act).apply { setImageResource(r); imageTintList = ColorStateList.valueOf(c) }, LinearLayout.LayoutParams(px(s), px(s)).apply { marginStart = px(9); marginEnd = px(9) })
        for (r in intArrayOf(R.drawable.ic_pdf, R.drawable.ic_pen, R.drawable.ic_image, R.drawable.ic_mic)) icon(r, 0xFFB8B8BE.toInt(), 26); row.addView(words("→", 22f, 0xFF7E7E84.toInt())); icon(R.drawable.ic_stars, PALE, 34)
        box.addView(row); box.addView(words("Neat notes from everything here,\nsession by session", 17f, Ui.TEXT), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(20); bottomMargin = px(22) })
        box.addView(button("Make AI notes", true) { p.close(); start() }, LinearLayout.LayoutParams(-1, px(46))); p = Panel.middle(frame, box, 360) }

    private fun start() { page.finishText(); page.save(); act.sounds.lift(); page.save()
        if (Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) act.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 17)
        val mine = subject; Course.make(act.applicationContext, mine) { c -> if (subject == mine) { course = c; go(c.ai) } } }

    private fun hide() { card?.let { area.removeView(it) }; card = null }
    /** In the middle of the empty page: how far it is, and a way to stop. */
    private fun status(c: Store.Course, now: Course.Now?) { hide(); val box = LinearLayout(act).apply { contentDescription = "AI notes status"; orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true; background = Ui.round(0xFF2A2A2D.toInt(), 28 * dp); elevation = 10 * dp; setPadding(px(30), px(28), px(30), px(20)) }
        val waiting = Course.trouble != null && c.run; val n = now ?: Course.last?.takeIf { waiting && it.note == c.note }; val again = Course.again
        box.addView(Ring(act, n?.part ?: 0f, c.run && !waiting), LinearLayout.LayoutParams(px(108), px(108)))
        box.addView(words(when { !c.run && c.done > 0 -> "Nothing to note yet"; !c.run -> "Stopped"; n == null -> if (waiting) Course.trouble!! else "Starting…"; n.step == Course.Step.READ -> "${n.done} of ${n.total} pages"; n.step == Course.Step.SORT -> "Finding the sessions"; else -> n.title }, 17f, Ui.TEXT, true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
        box.addView(words(when { !c.run && c.done > 0 -> "Add slides or write something in My notes"; waiting -> (if (n == null) "" else Course.trouble!! + "\n") + "It goes on by itself" + if (again > System.currentTimeMillis()) " at " + java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(again)) else ""; c.run -> "You can close the app"; else -> "" }, 14f, Ui.SOFT), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4); bottomMargin = px(18) })
        if (waiting) { val app = act.applicationContext; box.addView(button("Try now", true) { Course.hurry(app) }, LinearLayout.LayoutParams(-1, px(44)).apply { bottomMargin = px(10) }); if (n?.step == Course.Step.READ) box.addView(button("Skip these pages", false) { Course.pass(app) }, LinearLayout.LayoutParams(-1, px(44)).apply { bottomMargin = px(10) }) }
        if (c.run && !waiting) sleepy()?.let { (t, f) -> box.addView(button(t, true) { f() }, LinearLayout.LayoutParams(-1, px(44)).apply { bottomMargin = px(10) }) }
        box.addView(if (c.run) button("Stop", false) { Course.stop(act.applicationContext, subject) } else button(if (c.done > 0) "Look again" else "Continue", true) { Course.make(act.applicationContext, subject) }, LinearLayout.LayoutParams(-1, px(44)))
        area.addView(box, FrameLayout.LayoutParams(px(330), -2, Gravity.CENTER)); card = box }

    /** What still keeps the tablet from working while it sleeps: first Android's own saving, then Samsung's list. */
    @SuppressLint("BatteryLife")
    private fun sleepy(): Pair<String, () -> Unit>? = when {
        !Course.awake(act) -> "Keep going while asleep" to { runCatching { act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${act.packageName}"))) }.onFailure { act.say("Look in Settings > Battery") }; Unit }
        Build.MANUFACTURER.equals("samsung", true) && !seen.getBoolean("never sleep", false) -> "Add to Never auto sleeping apps" to { seen.edit().putBoolean("never sleep", true).apply()
            runCatching { act.startActivity(Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY").setPackage("com.samsung.android.lool").putExtra("activity_type", 2)) }.onFailure { runCatching { act.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) } }; fresh() }
        else -> null }

    private class Ring(c: Context, private val part: Float, private val live: Boolean) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) { val w = 8 * dp; val r = width / 2f - w; p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.color = 0xFF3F3F44.toInt(); c.drawCircle(width / 2f, height / 2f, r, p)
            if (live || part > 0) { p.color = if (live) PALE else 0xFF77777C.toInt(); c.drawArc(w, w, width - w, height - w, -90f, 360 * part.coerceAtLeast(.02f), false, p) }
            p.style = Paint.Style.FILL; p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.textSize = 24 * dp; p.typeface = Ui.medium; c.drawText("${(part * 100).toInt()}%", width / 2f, height / 2f + 8.5f * dp, p) }
    }

    // ---- the list of sessions

    private var refill: (() -> Unit)? = null
    fun sessions(from: View) { if (course == null) return; lateinit var p: Panel; val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; contentDescription = "Sessions list"; setPadding(px(10), px(14), px(10), px(12)) }
        fun fill() { val c = course ?: return; val app = act.applicationContext; box.removeAllViews(); val n = Course.now?.takeIf { it.note == c.note }
            val head = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), 0, px(6), px(8)) }
            val say = if (c.run && Course.trouble != null) Course.trouble!! else if (n != null) when (n.step) { Course.Step.READ -> "Reading ${n.done} / ${n.total}"; Course.Step.SORT -> "Finding the sessions"; else -> "Writing ${n.done + 1} / ${n.total}" } else if (c.run) "Starting…" else if (c.auto) "Up to date by itself" else "Stopped"
            head.addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label("AI notes", 18f, bold = true)); addView(act.label(say, 13.5f, if (c.run) PALE else Ui.SOFT).apply { contentDescription = "AI notes state" }) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (c.run && Course.trouble != null) head.addView(button("Try now", true) { Course.hurry(app) }, LinearLayout.LayoutParams(-2, px(38)).apply { marginEnd = px(8) })
            head.addView(if (c.run || c.auto) button("Stop", false) { Course.stop(app, c.note) } else button("Start", true) { Course.make(app, c.note) }, LinearLayout.LayoutParams(-2, px(38))); box.addView(head)
            val plan = Course.planOf(c).sessions; val shown = made.filter { it.n > 0 }.map { it.rank to it as Any } + plan.filter { q -> made.none { it.n == q.n } }.map { it.n.toDouble() to it as Any }
            for ((_, x) in shown.sortedBy { it.first }) if (x is Book.Planned) box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "No notes for session ${x.n}"; setPadding(px(10), 0, px(14), 0)
                addView(act.label("${x.n}", 12.5f, 0xFF6E6E74.toInt(), true).apply { gravity = Gravity.CENTER; background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(px(1.2f), 0xFF4A4A4F.toInt(), 3 * dp, 3 * dp) } }, LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(12) })
                addView(act.label(x.title, 14.5f, 0xFF77777C.toInt()).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)) }, LinearLayout.LayoutParams(-1, px(42)))
            else (x as Store.Ses).let { s -> box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = if (s.loose) "Session ${s.title}" else "Session ${s.n}"; background = Ui.ripple(null, 14 * dp); setPadding(px(10), 0, 0, 0); val there = s.pages.isNotEmpty(); val busy = n?.step == Course.Step.WRITE && n.title == s.title
                addView(act.label(Course.badge(s), 13.5f, if (there) -1 else Ui.SOFT, true).apply { gravity = Gravity.CENTER; contentDescription = "Number of ${s.title}"; background = Ui.ripple(Ui.oval(if (busy) 0xFFB77A20.toInt() else if (s.doubt) 0xFFD9730D.toInt() else if (!there) 0xFF444448.toInt() else if (s.loose) 0xFF6B57D6.toInt() else AZURE), 15 * dp); setOnClickListener { number(it, s) } }, LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(12) })
                addView(act.label(s.title, 15.5f, if (there) Ui.TEXT else Ui.SOFT).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(act.iconButton(R.drawable.ic_more, if (s.loose) "Options for ${s.title}" else "Options for session ${s.n}", Ui.SOFT, 40, 10) { options(it, s) })
                setOnClickListener { if (there) { p.close(); jump(s.pages) } } }, LinearLayout.LayoutParams(-1, px(50))) }
            sleepy()?.let { (t, f) -> box.addView(button(t, false) { f() }, LinearLayout.LayoutParams(-1, px(42)).apply { topMargin = px(10) }) } }
        fill(); refill = ::fill; p = Panel.at(frame, from, ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(box) }, 360, color = Ui.MENU) { refill = null } }

    private fun jump(pages: List<String>) { val n = page.stack?.pages?.indexOfFirst { it.id in pages } ?: -1; if (n >= 0) page.goTo(n) }
    private fun options(v: View, s: Store.Ses) { val app = act.applicationContext
        Panel.menu(frame, v, listOf(Choice("Rename", R.drawable.ic_rename) { Panel.ask(frame, "Rename", s.title) { t, _ -> Course.settle(app, subject, s.n, null, title = t) } }, Choice(if (s.loose) "Give it a number" else "Change the number", R.drawable.ic_list) { number(v, s) },
            Choice("Guest lecture", R.drawable.ic_speech, checked = s.guest) { Course.settle(app, subject, s.n, null, guest = !s.guest) }, Choice("Hide and recall", R.drawable.ic_hide) { hide(s.n) }, Choice("Made from", R.drawable.ic_pages) { sources(v, s) }, Choice("Write again", R.drawable.ic_redo2) { Course.again(app, subject, s.n) })) }

    /** Which session it is: one of the plan's that has no notes yet, another number, or none. What is chosen here stays. */
    private fun number(v: View, s: Store.Ses) { val app = act.applicationContext; val c = course ?: return; fun set(n: Int) = Course.settle(app, subject, s.n, n) { ok -> if (!ok) act.say("Session $n has notes already") }
        Panel.menu(frame, v, listOfNotNull(if (s.doubt) Choice("Yes, session ${s.n}", R.drawable.ic_check) { set(s.n) } else null) + Course.planOf(c).sessions.filter { q -> made.none { it.n == q.n } }.map { q -> Choice("${q.n}.  ${q.title.take(38)}") { set(q.n) } } +
            listOfNotNull(Choice("Another number") { Panel.ask(frame, "Session number", if (s.loose) "" else "${s.n}") { t, _ -> t.trim().toIntOrNull()?.takeIf { it in 1..200 }?.let(::set) ?: act.say("A number from 1 to 200") } }, if (!s.loose) Choice("No number") { set(0) } else null)) }

    /** What a session was made from, file by file, and a way to put it elsewhere. */
    private fun sources(v: View, s: Store.Ses) { val note = subject
        kotlin.concurrent.thread { val leaves = store.leaves(note); val l = store.sheets(note).filter { leaves[it.id]?.ses == s.n }; val talks = store.talks(note).filter { leaves["sound:${it.first.id}"]?.ses == s.n }
            val rows = ArrayList<Triple<String, Int, List<String>>>(); for ((f, g) in l.groupBy { it.pdf }) rows.add(Triple(if (f == null) "My notes: page ${Book.ranges(g.map { it.number })}" else "${g[0].file ?: "Slides"}: ${Book.ranges(g.map { it.pdfPage + 1 })}", if (f == null) R.drawable.ic_pen else R.drawable.ic_pdf, g.map { it.id }))
            for ((x, t) in talks) rows.add(Triple(x.title.ifEmpty { t.title.ifEmpty { "Lecture" } }, R.drawable.ic_mic, listOf("sound:${x.id}")))
            act.runOnUiThread { if (subject == note) Panel.menu(frame, v, if (rows.isEmpty()) listOf(Choice("Nothing") {}) else rows.map { (t, i, ids) -> Choice(t.take(60), i) { to(v, s, ids) } }) } } }
    private fun to(v: View, s: Store.Ses, ids: List<String>) { val app = act.applicationContext
        Panel.menu(frame, v, made.filter { it.n > 0 && it.n != s.n }.map { o -> Choice("Move to " + (if (o.loose) "" else "${o.n}. ") + o.title.take(34)) { Course.move(app, subject, ids, o.n) } } + Choice("Move to a new session") { Course.move(app, subject, ids, -1) } + Choice("Leave out") { Course.move(app, subject, ids, 0) }) }

    // ---- following a label to where it comes from

    fun follow(link: String) { val id = link.substring(2)
        when (link[0]) { 'a' -> jump(listOf(id))
            'p' -> act.dock.open.let { if (it is Peek) it.show(id) else Peek(act, store, subject, id).also { p -> act.dock.show(p) } }
            's' -> { val at = id.substringAfterLast(':').toLongOrNull() ?: 0; val sound = id.substringBeforeLast(':'); go(subject); var n = 0; val host = subject; fun play() { if (page.note == host) { if (page.loaded && n > 4) act.sounds.reveal(sound, at) else if (n++ < 60) page.postDelayed(::play, 90) } }; page.postDelayed(::play, 200) } } }
}

/** A page of my notes in a window beside the AI notes. */
@SuppressLint("ViewConstructor")
class Peek(private val act: MainActivity, private val store: Store, private val note: String, first: String) : LinearLayout(act), Side {
    override val sideName = "Source"; override val sideIcon = R.drawable.ic_pdf; override val sideWide get() = minOf(px(520), (act.page.width * .55f).toInt())
    override fun sideGone() { closed = true }
    private var closed = false
    private var all: List<Store.Sheet> = emptyList()
    private var at = first
    private val name = act.label("", 16f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val pic = ImageView(act).apply { adjustViewBounds = true; contentDescription = "Source page"; setOnClickListener { (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { Viewer.show(act.window.decorView.findViewById(android.R.id.content), it) } } }
    init { orientation = VERTICAL; isClickable = true; setBackgroundColor(0xFF2A2A2D.toInt()); elevation = 10 * dp
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(18), px(6), px(6), px(6)); addView(name, LayoutParams(0, -2, 1f)); addView(act.iconButton(R.drawable.ic_open_out, "Open in my notes", Ui.TEXT, 40, 10) { all.find { it.id == at }?.let { s -> act.visit(note, s.number - 1) } }); sideButtons(act, this@Peek, "Close source") { act.dock.drop(this@Peek) } })
        addView(ScrollView(act).apply { isFillViewport = true; addView(FrameLayout(act).apply { addView(pic, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) }) }, LayoutParams(-1, 0, 1f))
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER; setPadding(0, px(4), 0, px(6)); addView(act.iconButton(R.drawable.ic_before, "Page before", Ui.TEXT, 46, 12) { step(-1) }); addView(act.iconButton(R.drawable.ic_after, "Page after", Ui.TEXT, 46, 12) { step(1) }, LayoutParams(px(46), px(46)).apply { marginStart = px(30) }) })
        kotlin.concurrent.thread { val l = store.sheets(note); post { all = l; show(at) } } }
    private fun step(by: Int) { all.getOrNull(all.indexOfFirst { it.id == at } + by)?.let { show(it.id) } }
    fun show(id: String) { at = id; val s = all.find { it.id == id }; if (s == null) { if (all.isNotEmpty()) name.text = "This page is gone"; return }
        name.text = if (s.pdf != null) "Slide ${s.pdfPage + 1}" + (s.file?.let { "  ·  $it" } ?: "") else "My notes  ·  page ${s.number}"; pic.alpha = .4f
        kotlin.concurrent.thread { val b = runCatching { Export.reading(act.applicationContext, store.part(note, setOf(id)), null).firstOrNull() }.getOrNull(); post { if (!closed && at == id) { pic.setImageBitmap(b); pic.animate().alpha(1f).setDuration(160).start() } } } }
}
