package com.aakash.infinitenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.aakash.infinitenotes.core.*
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * Makes the AI notes of a subject from everything in its note: reads the pages, puts them into sessions, writes each session and sets it on pages.
 * Slowly and in the background. Everything finished is saved at once, so it can stop and go on at any moment.
 */
object Course {
    enum class Step { READ, SORT, WRITE }
    /** What is going on for [note], and how far it is, 0 to 1. */
    class Now(val note: String, val step: Step, val done: Int, val total: Int, val title: String = "") { val part get() = when (step) { Step.READ -> .5f * done / max(1, total); Step.SORT -> .5f; Step.WRITE -> .52f + .48f * done / max(1, total) } }

    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "course") }
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var more = false
    /** Told on the main thread when something moved on. */
    val watch = LinkedHashSet<() -> Unit>()
    @Volatile var now: Now? = null; private set
    /** Why it is waiting just now. */
    @Volatile var trouble: String? = null; private set
    /** The screen that may be showing what is worked on. */
    @Volatile var desk: MainActivity? = null
    /** The least time between two requests, and how long a note is left alone after its last change. Tests are quicker. */
    var pace = 12_000L
    var quiet = 60_000L
    private class Halt : Exception()
    private fun tell() = main.post { watch.toList().forEach { it() } }

    // ---- starting and stopping

    /** Makes AI notes for [note] now, and from then on by themselves. */
    fun make(app: Context, note: String, done: (Store.Course) -> Unit = {}) { val store = Store.get(app); store.background { val c = store.wantNow(note, true, true, first(app, store, note)); main.post { if (halted) { halted = false; if (busy) CourseService.start(app.applicationContext) }; done(c); catchUp(app); tell() } } }
    /** Stops at once. An answer that is still on its way is thrown away when it comes. */
    fun stop(app: Context, note: String) { val store = Store.get(app); store.background { store.courseNow(note)?.let { store.wantNow(note, false, false, Page("")) }; main.post { if (now?.note == note) { halted = true; now = null }; tell() } } }
    @Volatile var halted = false; private set
    fun auto(app: Context, note: String, on: Boolean) { val store = Store.get(app); store.background { store.courseNow(note)?.let { store.wantNow(note, on, it.run && on, Page("")) }; main.post { tell(); if (on) catchUp(app) } } }
    /** A lecture of this note has its finished notes: they belong into the AI notes. */
    fun spoken(app: Context, note: String) { if (Prefs.get(app).lectureHere) return; val store = Store.get(app); store.background { val c = store.courseNow(note); if (store.kind(note) == PAGED && (c == null || c.auto)) { store.wantNow(note, true, true, first(app, store, note)); main.post { catchUp(app) } } } }

    /** A page like the note's own, or the kind chosen for lecture notes. */
    private fun first(app: Context, store: Store, note: String): Page { val set = Prefs.get(app); val like = store.ownPage(note)?.takeIf { it.mm in 180.0..230.0 || it.grow != 0 }; val h = if (like == null || like.grow != 0) A4_H else like.h; val id = UUID.randomUUID().toString()
        return if (set.lecturePaper >= 0) Page(id, h, set.lecturePaper, like?.tint ?: set.tint) else if (like == null) Page(id, A4_H, set.paper, set.tint) else Page(id, h, like.paper, like.tint, like.pdf, like.pdfPage, like.mm) }

    /** Goes on with whatever is left to do. */
    @Synchronized fun catchUp(app: Context) { if (busy) { more = true; return }; busy = true; val c = app.applicationContext
        work.execute { var again: Boolean
            do { var failed = false
                try { val store = Store.get(c); while (true) { val next = next(store) ?: break; trouble = null; main.post { CourseService.start(c) }; val fresh = run(c, store, next); store.ranCourse(next.note); now = null; tell(); if (fresh) CourseService.ready(c, next, store) } }
                catch (e: Halt) { }
                catch (e: Exception) { Log.e("AI", "course", e); trouble = (e as? Trouble)?.message ?: "Something went wrong. Trying again later"; failed = true }
                now = null; halted = false; again = synchronized(this) { (more && !failed).also { more = false; busy = it } }; if (failed) later(c)
                if (!again && !failed) { planned = 0; CourseJob.done(c) }
            } while (again)
            tell() } }

    private fun later(c: Context) { main.postDelayed({ catchUp(c) }, 20 * 60_000L); CourseJob.plan(c, 20 * 60_000L) }
    /** Whether it is at work, or waiting a moment to go on. */
    val going get() = busy
    val working get() = busy && now != null
    private var planned = 0L

    /** The next note with something to do. One that is being written on waits until it is left alone. */
    private fun next(store: Store): Store.Course? = store.courses().firstOrNull { c -> if (c.run) return@firstOrNull true
        val still = System.currentTimeMillis() - store.changed(c.note); if (still < quiet || still < quiet * 10 && desk?.writingIn(c.note) == true) return@firstOrNull false
        stale(store, c).also { if (it) store.wantNow(c.note, true, true, Page("")) } }

    private fun talkMade(l: Store.Taught) = Book.sum(listOf(Lesson.pack(l.lines))).hashCode().toLong()
    /** Whether anything in the note is not in its AI notes yet. */
    fun stale(store: Store, c: Store.Course): Boolean { if (c.plan == null && c.done > 0) return true; val have = store.leaves(c.note); return store.sheets(c.note).any { have[it.id]?.made != it.made } || store.talks(c.note).any { (s, l) -> have["sound:${s.id}"]?.made != talkMade(l) } }

    private fun check(store: Store, note: String) { if (store.courseNow(note)?.run != true) throw Halt() }
    private var asked = 0L
    /** One request, not too soon after the last. When the free models are busy it waits, longer each time, before it gives up for now. */
    private fun ask(app: Context, store: Store, note: String, prompt: String, pics: List<Bitmap> = emptyList(), hard: Boolean = false, care: Boolean = false): String { var turn = 0
        while (true) { val wait = asked + pace - System.currentTimeMillis(); if (wait > 0) Thread.sleep(wait); check(store, note); asked = System.currentTimeMillis()
            if (asked - planned > 5 * 60_000) { planned = asked; CourseJob.plan(app, 15 * 60_000L) }
            try { return Ai.talk(app, prompt, pics, hard = hard, brisk = hard, care = care, slow = true).text.also { trouble = null; check(store, note) } }
            catch (e: Trouble) { trouble = e.message; tell(); if (turn++ >= 3) throw e; Log.i("AI", "course waits: ${e.message}"); for (k in 0 until 9 * turn) { Thread.sleep(pace / 3 + 1000); check(store, note) } } } }

    private fun prompt(app: Context, name: String) = app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    // ---- the work

    private fun run(app: Context, store: Store, c: Store.Course): Boolean {
        val began = System.currentTimeMillis(); val note = c.note; read(app, store, note); proof(store, note); plan(app, store, c); sort(app, store, note); val fresh = write(app, store, c)
        Log.i("AI", "course done in ${(System.currentTimeMillis() - began) / 1000} s, new: $fresh"); return fresh }

    private fun picture(app: Context, store: Store, note: String, s: Store.Sheet, most: Int): Bitmap? = Export.reading(app, store.part(note, setOf(s.id)), s.id).firstOrNull()?.let { small(it, most) }
    private fun small(b: Bitmap, most: Int): Bitmap { val f = most / max(b.width, b.height).toFloat()
        return if (f >= 1) b else Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true).also { if (it !== b) b.recycle() } }

    private fun read(app: Context, store: Store, note: String) {
        val live = store.sheets(note); val have = store.leaves(note).toMutableMap(); val tries = HashMap<String, Int>(); var left = live.filter { have[it.id]?.made != it.made }; val total = left.size
        while (left.isNotEmpty()) { now = Now(note, Step.READ, total - left.size, total); tell()
            val part = left.take(6); val pics = part.map { s -> s to Export.reading(app, store.part(note, setOf(s.id)), null).take(5).map { small(it, 1400) } }; val seen = pics.filter { it.second.isNotEmpty() }
            val got = if (seen.isEmpty()) emptyMap() else Book.leaves(ask(app, store, note, prompt(app, "read.txt") + "\n\nTHE PAGES, in the order of the pictures: " + seen.joinToString { "${it.first.number}" + (it.first.file?.let { f -> " (from the file \"$f\")" } ?: "") + (if (it.second.size > 1) " (a long page, ${it.second.size} pictures)" else "") }, seen.flatMap { it.second }), seen.map { it.first.number })
            seen.forEach { p -> p.second.forEach { it.recycle() } }
            for ((s, l) in pics) { val t = got[s.number]?.let { if (l.size > 1) it.replace(Regex("(?m)^figure:.*\\n?"), "") else it }; if (t != null) store.putLeaf(note, s.id, s.made, t) else if (tries.merge(s.id, 1, Int::plus)!! >= 2) store.putLeaf(note, s.id, s.made, "kind: empty\ntext:") }
            val done = store.leaves(note); left = left.filter { done[it.id]?.made != it.made }; Log.i("AI", "course read ${got.size} of ${part.size}, ${left.size} left") }
        for ((s, l) in store.talks(note)) if (have["sound:${s.id}"]?.made != talkMade(l)) store.putLeaf(note, "sound:${s.id}", talkMade(l), "kind: talk\ntitle: ${s.title.ifEmpty { l.title }}\ntext:\n" + l.lines.filter { it.kind == Lesson.Kind.TOPIC }.joinToString("\n") { it.text })
    }

    private fun title(store: Store, note: String, n: Int, t: String, rank: Double = n.toDouble(), mark: Int = 0) { val had = store.sessionsNow(note).find { it.n == n }; if (had == null) store.putSes(note, Store.Ses(n, t.ifEmpty { UNNAMED }, "", "", 0, emptyList(), emptySet(), emptyMap(), emptySet(), rank, mark)) }
    private const val UNNAMED = "New session"
    /** What stands under a session's title: its number only when it has one. */
    fun under(n: Int, guest: Boolean) = if (n >= Book.LOOSE) (if (guest) "Guest lecture" else "No number yet") else if (guest) "Session $n, guest" else "Session $n"
    /** The same where there is little room. */
    fun badge(s: Store.Ses) = if (s.doubt) "?" else if (!s.loose) "${s.n}" else if (s.guest) "G" else "–"

    /** Numbers given before they needed proof are taken back if nothing proves them. Once per course. */
    private fun proof(store: Store, note: String) { if (store.courseNow(note)?.plan != null) return; val have = store.leaves(note); val live = store.sheets(note).associateBy { it.id }; if (have.values.any { it.text.startsWith("kind: outline") && it.page in live }) return
        for (s in store.sessionsNow(note).filter { it.n in 1 until Book.LOOSE && !it.fixed }) if (have.values.none { l -> l.ses == s.n && proves(l, live[l.page], s.n) }) store.renumber(note, s.n, Book.LOOSE + s.n, s.n.toDouble(), s.mark) }
    private fun proves(l: Store.Leaf, s: Store.Sheet?, n: Int) = Book.leaf(l.text).session == n || s?.file?.let(Book::numbered) == n

    /** What the outline plans; sessions that were waiting for a number may find it there. */
    private fun plan(app: Context, store: Store, c: Store.Course) { val note = c.note; val have = store.leaves(note); val l = store.sheets(note).filter { have[it.id]?.text?.startsWith("kind: outline") == true }; val sum = Book.sum(l.map { "${it.id} ${have[it.id]?.made}" }); val cur = store.courseNow(note)?.plan
        if (cur != null && cur.substringBefore('\n') == sum) return
        if (l.isEmpty()) { store.setPlan(note, sum); return }
        now = Now(note, Step.SORT, 0, 1); tell(); val order = prompt(app, "plan.txt") + "\n\nTHE OUTLINE\n" + l.joinToString("\n\n") { "PAGE ${it.number}\n" + Book.leaf(have.getValue(it.id).text).text }.take(60_000); var text = ask(app, store, note, order, care = true); if (Book.plan(text).sessions.isEmpty()) { Log.i("AI", "no plan in: ${text.take(600)}"); text = ask(app, store, note, order, hard = true) }
        val p = Book.plan(text); Log.i("AI", "course plan: ${p.sessions.size} sessions, ${p.tests.size} tests")
        val loose = store.sessionsNow(note).filter { it.loose && !it.fixed }; val taken = store.sessionsNow(note).map { it.n }.toSet()
        if (loose.isNotEmpty() && p.sessions.isNotEmpty()) { val said = Book.matched(ask(app, store, note, prompt(app, "match.txt") + "\n\nTHE PLAN\n" + p.sessions.joinToString("\n") { "${it.n} | ${it.title}${if (it.guest) " | guest" else ""}${if (it.n in taken) " | has notes already" else ""}" } + "\n\nSESSIONS WITHOUT A NUMBER\n" + loose.joinToString("\n") { s -> "${s.n} | ${s.title}${if (s.guest) " | guest" else ""} | " + Book.rows(s.text).filter { it.line.kind == Lesson.Kind.TOPIC }.joinToString(", ") { it.line.text }.take(300) }, care = true))
            for ((a, b) in said) { val s = loose.find { it.n == a } ?: continue; val q = p.of(b) ?: continue; if (b in taken) continue; store.renumber(note, a, b, b.toDouble(), (if (q.guest) 1 else s.mark and 1)) }; inOrder(store, c) }
        store.setPlan(note, sum + "\n" + text.trim()) }
    fun planOf(c: Store.Course) = Book.plan(c.plan?.substringAfter('\n', "") ?: "")

    /** Puts the pages into the order of the sessions. Pages he added himself stay behind what they stood behind. */
    private fun inOrder(store: Store, c: Store.Course) { val had = store.allPages(c.ai); val of = HashMap<String, Int>(); val l = store.sessionsNow(c.note); l.forEachIndexed { k, s -> s.pages.forEach { of[it] = k } }; var at = -1; val key = had.associateWith { p -> of[p]?.also { at = it } ?: at }
        val to = had.sortedBy { key.getValue(it) }; if (to != had) { calm(store, c); store.reorder(c.ai, to) }; shown(store, c) }

    private fun sort(app: Context, store: Store, note: String) {
        val sheets = store.sheets(note); val talks = store.talks(note); val have = store.leaves(note); val leaf = sheets.associate { it.id to Book.leaf(have[it.id]?.text ?: "") }
        for (s in sheets) if (leaf.getValue(s.id).kind == "empty" && have[s.id]?.ses == null) store.sortLeaf(s.id, 0)
        fun fresh(id: String) = have[id]?.ses == null
        if (sheets.none { fresh(it.id) && leaf.getValue(it.id).kind != "empty" } && talks.none { fresh("sound:${it.first.id}") }) return
        now = Now(note, Step.SORT, 0, 1); tell()
        val deck = sheets.map { it.pdf ?: "own" }; val names = HashMap<String, String>(); for (s in sheets) if (s.pdf != null) names.getOrPut(s.pdf) { s.file ?: "File ${names.size + 1}" }
        val outline = sheets.filter { leaf.getValue(it.id).kind == "outline" }.joinToString("\n") { "[page ${it.number}] " + leaf.getValue(it.id).text }.take(40_000)
        val sessions = store.sessionsNow(note).filter { it.n > 0 }
        val b = StringBuilder(prompt(app, "sort.txt")); if (outline.isNotEmpty()) b.append("\n\nTHE COURSE OUTLINE\n").append(outline)
if (sessions.isNotEmpty()) b.append("\n\nSESSIONS SO FAR\n").append(sessions.joinToString("\n") { "${if (it.guest) "GUEST" else "SESSION"} ${it.n} | ${it.title}" + if (it.loose) " | its number is not known" else "" })
        b.append("\n\nTHE PAGES\n"); for (s in sheets) { val l = leaf.getValue(s.id); b.append("${s.number} | ${if (s.pdf == null) "his own page" else "file \"${names[s.pdf]}\" page ${s.pdfPage + 1}"} | ${l.kind}${if (l.session > 0) " | says session ${l.session}" else ""} | ${l.title} | ${l.text.replace('\n', ' ').take(if (fresh(s.id)) 160 else 0)} | ${if (fresh(s.id)) "NEW" else if (have[s.id]!!.ses == 0) "OTHER" else "SESSION ${have[s.id]!!.ses}"}\n") }
        if (talks.isNotEmpty()) { b.append("\nHIS RECORDED LECTURES\n"); val day = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.ENGLISH); talks.forEachIndexed { n, (s, l) -> val id = "sound:${s.id}"; b.append("L${n + 1} | ${day.format(s.began)} | ${s.title.ifEmpty { l.title }} | ${l.lines.filter { it.kind == Lesson.Kind.TOPIC }.joinToString(", ") { it.text }.take(300)} | ${if (fresh(id)) "NEW" else "SESSION ${have[id]?.ses}"}\n") } }
        var said = Book.sorted(ask(app, store, note, b.toString(), care = true)); if (said.none { it.pages.isNotEmpty() || it.talks.isNotEmpty() }) said = Book.sorted(ask(app, store, note, b.toString(), hard = true))
        // Nothing sensible came back: every file is a session.
        if (said.isEmpty()) said = sheets.filter { fresh(it.id) && leaf.getValue(it.id).kind != "outline" }.groupBy { it.pdf ?: "own" }.map { (f, l) -> Book.Session(-1, names[f] ?: "Own notes", l.map { it.number }.toSet(), emptySet()) }
        // A number stands only with its proof: the plan, the pages themselves, a file's name, or a session that has it already.
        val planned = store.courseNow(note)?.let(::planOf) ?: Book.Plan(emptyList(), emptyList()); val keys = sessions.map { it.n }.toMutableSet(); val byNumber = sheets.associateBy { it.number }; var loose = max(Book.LOOSE, keys.maxOrNull() ?: 0)
        fun before(x: Book.Session): Double { val p = x.pages.minOrNull(); val t = x.talks.minOrNull(); val prior = if (p != null) sheets.filter { it.number < p }.mapNotNull { q -> have[q.id]?.ses?.takeIf { it > 0 } ?: said.find { y -> y !== x && q.number in y.pages && y.n in 1 until Book.LOOSE }?.n }.lastOrNull() else talks.take((t ?: 1) - 1).mapNotNull { have["sound:${it.first.id}"]?.ses?.takeIf { n -> n > 0 } }.lastOrNull()
            return (sessions.find { it.n == prior }?.rank ?: prior?.toDouble() ?: 0.0) + .5 }
        said = said.map { x -> if (x.n != -1) x else Book.meant(x.title, planned.sessions.filter { p -> p.n !in keys && said.none { it.n == p.n } })?.let { p -> Book.Session(p.n, x.title, x.pages, x.talks, x.guest, x.doubt) } ?: x }
        said = said.map { x -> if (x.n == 0 || x.n in keys || x.pages.isEmpty() && x.talks.isEmpty()) x else {
            val sure = x.n in 1 until Book.LOOSE && (planned.of(x.n) != null || x.pages.any { p -> byNumber[p]?.let { s -> have[s.id]?.let { proves(it, s, x.n) } } == true } || x.talks.any { k -> talks.getOrNull(k - 1)?.first?.title?.let(Book::numbered) == x.n })
            val n = if (sure) x.n else ++loose; val t = x.title.takeIf { it.isNotEmpty() && !Regex("(?i)(session|lecture)\\s*\\d*").matches(it) } ?: planned.of(n)?.title ?: x.talks.minOrNull()?.let { k -> talks.getOrNull(k - 1)?.let { (s, l) -> s.title.ifEmpty { l.title } } } ?: ""
            title(store, note, n, t, if (sure) n.toDouble() else before(x) + (n % Book.LOOSE) * 1e-4, (if (x.guest || planned.of(n)?.guest == true) 1 else 0) or (if (x.doubt && sure) 2 else 0)); keys.add(n); Book.Session(n, t, x.pages, x.talks, x.guest, x.doubt) } }
        val where = Book.settle(sheets.map { if (fresh(it.id)) null else have[it.id]!!.ses }, deck, said)
        sheets.forEachIndexed { n, s -> if (fresh(s.id)) store.sortLeaf(s.id, where[n].takeIf { it in keys } ?: 0) }
        talks.forEachIndexed { n, (s, l) -> val id = "sound:${s.id}"; if (fresh(id)) { val at = said.find { n + 1 in it.talks }?.n?.takeIf { it in keys } ?: (++loose).also { k -> val day = talks.take(n).mapNotNull { q -> store.leaves(note)["sound:${q.first.id}"]?.ses }.lastOrNull(); title(store, note, k, s.title.ifEmpty { l.title }, (store.sessionsNow(note).find { it.n == day }?.rank ?: 0.0) + .5 + (k % Book.LOOSE) * 1e-4); keys.add(k) }; store.sortLeaf(id, at) } }
        Log.i("AI", "course sorted: " + store.leaves(note).values.groupBy { it.ses }.toSortedMap(compareBy { it ?: -1 }).map { (k, v) -> "$k:${v.size}" })
    }

    /** Everything one session is made from. */
    private class Stuff(val sheets: List<Pair<Store.Sheet, Book.Leaf>>, val talks: List<Triple<Int, Sound, Store.Taught>>, val ids: Set<String>, val sum: String)

    private fun write(app: Context, store: Store, c: Store.Course): Boolean { val note = c.note; val sheets = store.sheets(note); val talks = store.talks(note); val have = store.leaves(note)
        fun stuff(n: Int): Stuff { val s = sheets.filter { have[it.id]?.ses == n }.map { it to Book.leaf(have.getValue(it.id).text) }.filter { n == 0 || it.second.kind != "empty" }; val t = talks.withIndex().filter { have["sound:${it.value.first.id}"]?.ses == n }.map { Triple(it.index + 1, it.value.first, it.value.second) }
            val ids = (s.map { it.first.id } + t.map { "sound:${it.second.id}" }).toSet(); return Stuff(s, t, ids, Book.sum(ids.map { "$it ${have[it]?.made}" })) }
        val all = store.sessionsNow(note).filter { it.n > 0 }.map { it to stuff(it.n) }; val todo = all.filter { (s, w) -> w.ids.isNotEmpty() && s.sum != w.sum }; var fresh = false
        about(app, store, c, sheets, have)
        todo.forEachIndexed { k, (s, w) -> check(store, note); now = Now(note, Step.WRITE, k, todo.size, s.title); tell()
            // Notes he has written on stay as they are; only what is new is added behind them.
            val cur = store.sessionsNow(note).first { it.n == s.n }; val kept = store.alive(c.ai, cur.pages); val touched = kept.isNotEmpty() && store.touched(c.ai, cur); val add = if (touched) w.ids - cur.leaves else w.ids
            if (add.isEmpty()) { store.putSes(note, cur.with(sum = w.sum, leaves = w.ids)); return@forEachIndexed }
            val mine = Stuff(w.sheets.filter { it.first.id in add }, w.talks.filter { "sound:${it.second.id}" in add }, add, w.sum)
            val (rows, shots) = session(app, store, c, s, mine, all.map { it.first }, if (touched) cur.text else "")
            if (rows.isEmpty()) throw Trouble("The notes couldn't be written. Trying again later")
            // A session made by hand is named after what it turned out to be about.
            val named = if (cur.title == UNNAMED) rows.firstOrNull { it.line.kind == Lesson.Kind.TOPIC }?.line?.text?.take(70)?.let { cur.with(title = it) } ?: cur else cur
            place(app, store, c, named, rows, shots, w, touched, sheets, talks.map { it.first }); fresh = true; front(app, store, c); tell() }
        front(app, store, c); return fresh }

    private fun session(app: Context, store: Store, c: Store.Course, s: Store.Ses, w: Stuff, all: List<Store.Ses>, had: String): Pair<List<Book.Row>, Map<Int, Photos.Pic>> {
        val note = c.note; val photos = LinkedHashMap<Int, Photos.Pic>()
        fun size(f: String): Photos.Pic? { val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }; android.graphics.BitmapFactory.decodeFile(Photos.file(f).path, o); return if (o.outWidth > 0) Photos.Pic(f, o.outWidth, o.outHeight) else null }
        // A lecture without slides or pages is written already.
        if (w.sheets.isEmpty() && w.talks.size == 1 && had.isEmpty()) { val (k, sound, t) = w.talks[0]; store.shots(sound.id).forEach { x -> size(x.file)?.let { photos[x.n] = it } }; return t.lines.filter { !it.gap }.map { Book.Row(it, listOf(Book.Src(talk = k, at = it.at))) } to photos }
        class Shown(val sheet: Store.Sheet?, val fig: Book.Fig?, val file: String?, val what: String)
        val figs = ArrayList<Shown>(); for ((sh, l) in w.sheets) for (f in l.figs) if (figs.size < 45) figs.add(Shown(sh, f, null, "p${sh.number}: ${f.what}"))
        val lectures = w.talks.map { (k, sound, t) -> val no = HashMap<Int, Int>(); for (x in store.shots(sound.id)) { figs.add(Shown(null, null, x.file, "L$k ${Talk.clock(x.at)}: photo from the class")); no[x.n] = figs.size }
            "LECTURE L$k \"${sound.title.ifEmpty { t.title }}\"\n" + t.lines.filter { !it.gap }.joinToString("\n") { Lesson.write(Lesson.Line(it.at, it.kind, it.text, no[it.photo] ?: 0)) } }
        val outline = store.leaves(note).values.filter { it.text.startsWith("kind: outline") }.joinToString("\n") { it.text }.let { o -> Regex("(?i)(?:^|\\n)\\W*(?:session\\s*)?${s.n}\\b[^\\n]*").findAll(o).take(4).joinToString("") { it.value }.take(900) }
        val pages = w.sheets.map { (sh, l) -> "PAGE p${sh.number} (${when { l.kind == "writing" -> "his handwriting"; l.kind == "photo" -> "photo"; sh.pdf != null -> "slide"; else -> l.kind }}) ${l.title}\n${l.text}" }
        val parts = ArrayList<List<String>>(); var at = ArrayList<String>(); for (p in lectures + pages) { if (at.isNotEmpty() && at.sumOf { it.length } + p.length > 60_000) { parts.add(at); at = ArrayList() }; at.add(p) }; if (at.isNotEmpty()) parts.add(at)
        val out = ArrayList<Book.Row>()
        for ((k, p) in parts.withIndex()) { val b = StringBuilder(prompt(app, "write.txt")).append("\n\nTHE SESSION: ${if (s.loose) "" else "${s.n}, "}\"${s.title}\"${if (s.guest) ", given by a guest" else ""}\n"); if (outline.isNotBlank()) b.append("From the course outline:").append(outline).append('\n')
            b.append("Other sessions: ").append(all.filter { it.n != s.n }.joinToString("; ") { if (it.loose) it.title else "${it.n} ${it.title}" }.take(3000)).append('\n'); if (parts.size > 1) b.append("This is part ${k + 1} of ${parts.size}. Topics already finished: ${out.filter { it.line.kind == Lesson.Kind.TOPIC }.joinToString("; ") { it.line.text }}\n")
            if (had.isNotEmpty()) b.append("\nNOTES HE HAS ALREADY. Write only what the material below adds to them, without repeating:\n").append(had.take(30_000)).append('\n')
            if (figs.isNotEmpty()) b.append("\nFIGURES YOU MAY USE\n").append(figs.mapIndexed { n, f -> "${n + 1} | ${f.what}" }.joinToString("\n")).append('\n'); b.append("\nTHE MATERIAL\n").append(p.joinToString("\n\n"))
            var rows = Book.rows(ask(app, store, note, b.toString(), hard = true)); if (rows.size < 4) rows = Book.rows(ask(app, store, note, b.toString(), care = true)); out += rows }
        // Cut out the pictures that were used.
        val used = HashSet<Int>(); val keep = out.filter { r -> r.line.kind != Lesson.Kind.PHOTO || r.line.photo in 1..figs.size && used.add(r.line.photo) }; val whole = HashMap<String, Triple<String, Int, Int>>()
        for ((id, list) in used.groupBy { figs[it - 1].sheet?.id }) { if (id == null) { for (n in list) size(figs[n - 1].file!!)?.let { photos[n] = it }; continue }
            val b = picture(app, store, note, figs[list[0] - 1].sheet!!, 2200) ?: continue; val file = whole.getOrPut(id) { Photos.keep(b, sharp = false).let { Triple(it.id, it.w, it.h) } }
            for (n in list) { val f = snap(b, figs[n - 1].fig!!); photos[n] = Photos.Pic(file.first, max(1, (f.r - f.l) * b.width / 1000), max(1, (f.b - f.t) * b.height / 1000), RectF(f.l / 1000f, f.t / 1000f, f.r / 1000f, f.b / 1000f)) }; b.recycle() }
        return keep.filter { it.line.kind != Lesson.Kind.PHOTO || it.line.photo in photos } to photos }

    private fun snap(b: Bitmap, f: Book.Fig): Book.Fig { val w = 500; val h = (w.toLong() * b.height / b.width).toInt().coerceIn(50, 1500); val s = Bitmap.createScaledBitmap(b, w, h, true); val p = IntArray(w * h); s.getPixels(p, 0, w, 0, 0, w, h); if (s !== b) s.recycle()
        // The ground is the commonest shade near the box, so dark slides work as well.
        val seen = HashMap<Int, Int>(); var y = f.t * (h - 1) / 1000; while (y <= f.b * (h - 1) / 1000) { var x = f.l * (w - 1) / 1000; while (x <= f.r * (w - 1) / 1000) { val c = p[y * w + x]; seen.merge(c shr 3 and 0x1F1F1F, 1, Int::plus); x += 3 }; y += 3 }
        val g = (seen.maxByOrNull { it.value }?.key ?: 0x1F1F1F) shl 3; fun off(c: Int) = max(abs(Color.red(c) - Color.red(g)), max(abs(Color.green(c) - Color.green(g)), abs(Color.blue(c) - Color.blue(g)))) - 7
        return Book.snap(f, w, h) { x, yy -> off(p[yy * w + x]) } }

    private fun about(app: Context, store: Store, c: Store.Course, sheets: List<Store.Sheet>, have: Map<String, Store.Leaf>) { val l = sheets.filter { Book.leaf(have[it.id]?.text ?: "").kind == "outline" }; val sum = Book.sum(l.map { "${it.id} ${have[it.id]?.made}" }); val cur = store.sessionsNow(c.note).find { it.n == 0 }
        if (cur != null && cur.sum == sum) return
        val text = if (l.isEmpty()) "" else Book.pack(Book.rows(ask(app, store, c.note, prompt(app, "about.txt") + "\n\nTHE OUTLINE\n" + l.joinToString("\n\n") { "PAGE p${it.number}\n" + Book.leaf(have.getValue(it.id).text).text }.take(60_000))).filter { it.line.kind in setOf(Lesson.Kind.PART, Lesson.Kind.TOPIC, Lesson.Kind.POINT, Lesson.Kind.DETAIL, Lesson.Kind.TASK, Lesson.Kind.TEXT) }.take(26))
        store.putSes(c.note, Store.Ses(0, "", text, sum, cur?.made ?: 0, cur?.pages ?: emptyList(), cur?.items ?: emptySet(), cur?.links ?: emptyMap(), l.map { it.id }.toSet())) }

    // ---- onto the pages

    private fun <T> onMain(f: () -> T): T { var r: Result<T>? = null; val gate = CountDownLatch(1); main.post { r = runCatching(f); gate.countDown() }; gate.await(60, TimeUnit.SECONDS); return (r ?: throw Trouble("The screen didn't answer")).getOrThrow() }
    /** Waits until nobody is in the middle of something on these AI notes. */
    private fun calm(store: Store, c: Store.Course) { while (true) { val d = desk ?: return; if (onMain { if (d.page.note != c.ai) true else if (d.page.calm) { d.page.save(); true } else false }) return; Thread.sleep(700); if (Thread.currentThread().name == "course") check(store, c.note) } }
    private fun sheet(app: Context, store: Store, c: Store.Course) = first(app, store, c.note)
    private const val K = 1.6
    private fun compose(first: Page, title: String, under: String, rows: List<Book.Row>, shots: Map<Int, Photos.Pic>, tags: List<List<Pair<String, String>>>) = onMain { Compose(first, 24f, K, K, { x, y -> Big.of(x) to Big.of(y) }, true, 1.0, tagged = true).build(title, under, rows.map { it.line }, shots, tags) }

    /** Writes lines onto the pages of a new note beside the course, small, so that much stands on a page. */
    fun sheet(app: Context, store: Store, note: String, name: String, under: String, lines: List<Lesson.Line>, tags: List<List<Pair<String, String>>>): String { var title = ""; var folder: String? = null; val gate = CountDownLatch(1); store.title(note) { t, _, f -> title = t; folder = f; gate.countDown() }; gate.await(10, TimeUnit.SECONDS)
        val first = Page(UUID.randomUUID().toString(), A4_H, Papers.BLANK, -1); val k = 1.6; val b = onMain { Compose(first, 17f, k, k, { x, y -> Big.of(x) to Big.of(y) }, true, 1.0, tagged = true).build("$title: ${name.lowercase()}", under, lines, emptyMap(), tags) }
        val id = store.create(PAGED, "$title, ${name.lowercase()}".trim(), folder, listOf(Page(UUID.randomUUID().toString(), A4_H, Papers.BLANK, -1))); store.flush(); store.arrange(id, store.allPages(id).toSet(), b.pages, b.items, null); return id }

    private fun place(app: Context, store: Store, c: Store.Course, s: Store.Ses, rows: List<Book.Row>, shots: Map<Int, Photos.Pic>, w: Stuff, add: Boolean, sheets: List<Store.Sheet>, sounds: List<Sound>) {
        val by = sheets.associateBy { it.number }
        val tags = rows.map { r -> r.from.take(2).mapNotNull { f -> if (f.own) "AI" to "" else if (f.page > 0) by[f.page]?.let { (if (it.pdf != null) "Slide ${it.pdfPage + 1}" else "My notes") to "p:${it.id}" } else sounds.getOrNull(f.talk - 1)?.let { "▶ ${Talk.clock(f.at)}" to "s:${it.id}:${f.at}" } } }
        val decks = w.sheets.count { it.first.pdf != null }; val own = w.sheets.size - decks
        val under = (if (add) "Added later" else under(s.n, s.guest)) + listOfNotNull(if (decks > 0) "$decks slide${if (decks == 1) "" else "s"}" else null, if (own > 0) "$own of your pages" else null, if (w.talks.isNotEmpty()) "lecture of " + java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).format(w.talks[0].second.began) else null).joinToString("") { "  ·  $it" }
        calm(store, c); val b = compose(sheet(app, store, c), s.title, under, rows, shots, tags)
        // The place: behind what is there of this session, or of the last one before it.
        val live = store.alive(c.ai, store.allPages(c.ai)); val other = store.sessionsNow(c.note); val mine = store.alive(c.ai, s.pages); val before = other.filter { it.n == 0 || it.rank < s.rank && it.n != s.n }.sortedByDescending { if (it.n == 0) -1.0 else it.rank }.firstNotNullOfOrNull { store.alive(c.ai, it.pages).lastOrNull() }
        val known = other.flatMap { it.pages }.toSet(); val blank = live.singleOrNull()?.takeIf { it !in known && !store.inked(c.ai, it) }
        // Pages he put between belong to what stands before them.
        var after = if (add) mine.last() else before; if (after != null && !add) { var n = live.indexOf(after); while (n + 1 < live.size && live[n + 1] !in known) n++; after = live[n] }
        val at = store.arrange(c.ai, if (add) emptySet() else mine.toSet() + listOfNotNull(blank), b.pages, b.items, after)
        store.putSes(c.note, s.with(text = (if (add) s.text + "\n" else "") + Book.pack(rows) + Book.where(rows) { f -> if (f.page > 0) by[f.page]?.id else sounds.getOrNull(f.talk - 1)?.id }, sum = w.sum, made = at, pages = (if (add) mine else emptyList()) + b.pages.map { it.id }, items = (if (add) s.items else emptySet()) + b.items.map { it.id }, links = (if (add) s.links else emptyMap()) + b.links, leaves = w.ids)); shown(store, c) }

    /** The first page: what the outline says about marks and dates, and where each session is. */
    private fun front(app: Context, store: Store, c: Store.Course) { val all = store.sessionsNow(c.note); val cur = all.find { it.n == 0 } ?: return; val list = all.filter { it.n > 0 && store.alive(c.ai, it.pages).isNotEmpty() }; if (list.isEmpty()) return
        val had = store.alive(c.ai, cur.pages); if (had.isNotEmpty() && store.touched(c.ai, cur)) return
        val about = Book.rows(cur.text).map { Book.Row(if (it.line.kind == Lesson.Kind.TOPIC) Lesson.Line(0, Lesson.Kind.PART, it.line.text) else it.line, emptyList()) }; val order = store.allPages(c.ai).filter { it !in had }
        fun make(shift: Int): Compose { val rows = about + Book.Row(Lesson.Line(0, Lesson.Kind.PART, "Sessions"), emptyList()) + list.map { Book.Row(Lesson.Line(0, Lesson.Kind.TEXT, (if (it.loose) (if (it.guest) "Guest:  " else "–  ") else "${it.n}.  ") + it.title), emptyList()) }
            val tags = about.map { emptyList<Pair<String, String>>() } + listOf(emptyList()) + list.map { s -> val p = s.pages.first { it in order }; listOf("Page ${order.indexOf(p) + 1 + shift}" to "a:$p") }; return compose(sheet(app, store, c), store.titleNow(c.note), "AI notes", rows, emptyMap(), tags) }
        var b = make(1); if (b.pages.size != 1) b = make(b.pages.size)
        val text = b.items.joinToString("|") { it.text ?: "" }; val old = if (had.isEmpty()) "" else store.part(c.ai, had.toSet()).items.joinToString("|") { it.text ?: "" }; if (text == old) return
        calm(store, c); val at = store.arrange(c.ai, had.toSet(), b.pages, b.items, null); store.putSes(c.note, Store.Ses(0, "", cur.text, cur.sum, at, b.pages.map { it.id }, b.items.map { it.id }.toSet(), b.links, cur.leaves)); shown(store, c) }

    private fun shown(store: Store, c: Store.Course) { val d = desk ?: return; main.post { if (d.page.note == c.ai) { d.page.reload(); d.sides.fresh() } } }

    /** Moves pages to another session; both are written again. */
    fun move(app: Context, note: String, pages: List<String>, to: Int) { val store = Store.get(app); store.background { val all = store.sessionsNow(note); val n = if (to >= 0) to else max(Book.LOOSE, all.maxOfOrNull { it.n } ?: 0) + 1; if (to < 0) title(store, note, n, "", (all.find { it.n == store.leaves(note)[pages.firstOrNull()]?.ses }?.rank ?: 0.0) + .5); if (to > 0) title(store, note, to, store.courseNow(note)?.let(::planOf)?.of(to)?.title ?: ""); for (p in pages) store.sortLeaf(p, n); again(app, store, note) } }
    /** What he says about a session is settled: no later sorting changes it. [n] null leaves the number, 0 takes it away. Tells whether the number was free. */
    fun settle(app: Context, note: String, from: Int, n: Int?, title: String? = null, guest: Boolean? = null, done: (Boolean) -> Unit = {}) { val store = Store.get(app)
        kotlin.concurrent.thread(name = "settle") { val ok = runCatching { val c = store.courseNow(note) ?: return@thread; val all = store.sessionsNow(note); val s = all.find { it.n == from } ?: return@thread
            val to = when (n) { null -> from; 0 -> if (s.loose) from else max(Book.LOOSE, all.maxOf { it.n }) + 1; else -> n }; val mark = (if (guest ?: s.guest) 1 else 0) or 4; if (title != null) store.retitle(note, from, title)
            val free = store.renumber(note, from, to, if (to >= Book.LOOSE) s.rank else to.toDouble(), mark); if (free) inOrder(store, c); front(app, store, c); tell(); free }.onFailure { Log.e("AI", "settle", it) }.getOrDefault(false); main.post { done(ok) } } }
    /** Writes one session again from the start. */
    fun again(app: Context, note: String, n: Int) { val store = Store.get(app); store.background { store.sessionsNow(note).find { it.n == n }?.let { s -> store.putSes(note, s.with(sum = "", leaves = emptySet())) }; again(app, store, note) } }
    private fun again(app: Context, store: Store, note: String) { val c = store.courseNow(note) ?: return; store.wantNow(note, c.auto, true, Page("")); main.post { catchUp(app); tell() } }

    /** Whether the tablet lets this go on while it sleeps. */
    fun awake(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
}

/** Keeps the app alive while AI notes are made, with one silent line among the notifications. */
class CourseService : android.app.Service() {
    private var lock: PowerManager.WakeLock? = null
    private val change: () -> Unit = { if (!Course.going || Course.halted) end() else getSystemService(NotificationManager::class.java).notify(ID, line()) }
    private fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, start: Int): Int {
        channels(this); val type = if (android.os.Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { startForeground(ID, line(), type) }.onFailure { Log.i("AI", "no service: ${it.message}"); stopSelf(); return START_NOT_STICKY }
        if (i?.action == "stop") { i.getStringExtra("note")?.let { Course.stop(this, it) }; end(); return START_NOT_STICKY }
        if (lock == null) { lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notes:course").apply { acquire(6 * 3600_000L) }; Course.watch.add(change) }
        if (!Course.going) end()
        return START_NOT_STICKY }
    /** Six hours a day are up: the rest is done later. */
    override fun onTimeout(start: Int, type: Int) { CourseJob.plan(this, 3600_000L); end() }
    override fun onDestroy() { Course.watch.remove(change); lock?.let { if (it.isHeld) it.release() }; super.onDestroy() }
    private fun line(): Notification { val n = Course.now; val b = Notification.Builder(this, "course").setSmallIcon(R.drawable.ic_stars).setOngoing(true).setContentTitle("Making AI notes").setOnlyAlertOnce(true)
        .setContentText(when { Course.trouble != null -> "Waiting for Google's free limit"; n == null -> ""; n.step == Course.Step.READ -> "Reading page ${n.done} of ${n.total}"; n.step == Course.Step.SORT -> "Finding the sessions"; else -> n.title })
        if (n != null) { b.setProgress(100, (n.part * 100).toInt(), false).setContentIntent(open(this, n.note, 3)).addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 31, Intent(this, CourseService::class.java).setAction("stop").putExtra("note", n.note), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()) }
        return b.build() }

    companion object {
        private const val ID = 8
        private fun channels(c: Context) = c.getSystemService(NotificationManager::class.java).run { createNotificationChannel(NotificationChannel("course", "AI notes at work", NotificationManager.IMPORTANCE_MIN)); createNotificationChannel(NotificationChannel("ready", "AI notes are ready", NotificationManager.IMPORTANCE_DEFAULT)) }
        private fun open(c: Context, note: String, code: Int) = PendingIntent.getActivity(c, code, Intent(c, MainActivity::class.java).putExtra("note", note).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, CourseService::class.java)) }.onFailure { Log.i("AI", "course without service: ${it.javaClass.simpleName}") } }
        /** One message when it is done, unless he is looking at them already. */
        fun ready(c: Context, n: Store.Course, store: Store) { val d = Course.desk; if (d != null && d.hasWindowFocus() && d.page.note == n.ai) return; channels(c); val count = store.sessionsNow(n.note).count { it.n > 0 && it.pages.isNotEmpty() }
            runCatching { c.getSystemService(NotificationManager::class.java).notify(n.note.hashCode(), Notification.Builder(c, "ready").setSmallIcon(R.drawable.ic_stars).setAutoCancel(true).setContentTitle("AI notes are ready").setContentText("${store.titleNow(n.note).ifEmpty { "Your note" }}  ·  $count ${if (count == 1) "session" else "sessions"}").setContentIntent(open(c, n.ai, n.note.hashCode())).build()) } }
    }
}

/** Picks the work up again after the tablet was restarted, the app was closed by the system, or the internet came back. */
class CourseJob : JobService() {
    private var end: (() -> Unit)? = null
    override fun onStartJob(p: JobParameters): Boolean { var began = false; val f: () -> Unit = { if (Course.now != null) began = true; if (!Course.going) { end?.let { Course.watch.remove(it) }; end = null; jobFinished(p, false) } }
        end = f; Course.watch.add(f); Course.catchUp(applicationContext); Handler(Looper.getMainLooper()).postDelayed({ if (end != null && !began) { end?.let { Course.watch.remove(it) }; end = null; jobFinished(p, false) } }, 30_000); return true }
    override fun onStopJob(p: JobParameters): Boolean { end?.let { Course.watch.remove(it) }; end = null; return true }
    companion object { fun done(c: Context) = c.getSystemService(JobScheduler::class.java).cancel(81)
        fun plan(c: Context, wait: Long) { runCatching { c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(81, ComponentName(c, CourseJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(wait).setPersisted(true).setBackoffCriteria(15 * 60_000L, JobInfo.BACKOFF_POLICY_LINEAR).build()) } } }
}
