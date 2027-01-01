package com.aakash.infinitenotes

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Talk

/** Makes notes of a lecture: every few minutes while it goes on, and once more from beginning to end when it is over. */
object Lecture {
    private val work = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "lecture") }
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var more = false
    /** Told on the main thread when notes changed, or there is trouble. */
    val watch = LinkedHashSet<() -> Unit>()
    @Volatile var trouble: String? = null; private set
    /** The recording that is being worked on now. */
    @Volatile var at: String? = null; private set
    /** How much is heard at a time during class. Tests use less. */
    var step = 3 * 60_000L
    /** Tests: a recording that counts as still going on. */
    @Volatile var going: String? = null
    /** The final notes of a long lecture are written this much at a time. */
    var part = 20 * 60_000L
    /** Parts of a long lecture that are ready, so that trouble with a later one doesn't undo them. */
    private val ready = HashMap<String, List<Lesson.Line>>()
    private val tries = HashMap<String, Int>()
    private fun tell() = main.post { watch.toList().forEach { it() } }

    @Synchronized fun catchUp(app: Context) { if (busy) { more = true; return }; busy = true
        work.execute { do { trouble = null; runCatching { all(app.applicationContext) }.onFailure { android.util.Log.e("AI", "lecture", it); trouble = (it as? Trouble)?.message ?: "The notes couldn't be made" }; at = null; tell() } while (synchronized(this) { (more && trouble == null).also { more = false; busy = it } })
            if (trouble != null) main.postDelayed({ catchUp(app) }, 90_000) } }

    private fun all(app: Context) {
        val store = Store.get(app)
        // Notes finished before they could be searched.
        for ((note, id) in store.unsearchable()) store.lesson(id, true)?.let { index(store, note, id, it.lines) }
        for (s in store.untaught()) {
            val p = store.pieces(s.id); val till = p.maxOfOrNull { it.to } ?: 0L
            if (s.said) finish(app, store, s, Talk.join(p)) else if ((s.id == Tape.id || s.id == going) && p.isNotEmpty()) goOn(app, store, s, Talk.join(p), till - Talk.OVERLAP / 2)
        }
    }

    private fun prompt(app: Context, name: String) = app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }
    private fun script(l: List<Talk.Say<Int>>) = l.joinToString("\n") { "${Talk.clock(it.at)} ${if (it.who == 0) "Professor" else "Student ${it.who}"}: ${it.text}" }
    private fun pictures(l: List<Store.Shot>) = l.mapNotNull { s -> Photos.get(s.file, 1200f)?.let { s to it } }
    private fun taken(l: List<Pair<Store.Shot, android.graphics.Bitmap>>) = if (l.isEmpty()) "" else "\n\nPHOTOS, in the order they are attached\n" + l.joinToString("\n") { "[photo ${it.first.n}] taken at ${Talk.clock(it.first.at)}" }

    /** What the lectures before this one were about, most about the latest. */
    private fun before(store: Store, s: Sound, most: Int): String { val l = store.earlier(s); if (l.isEmpty()) return ""; val b = StringBuilder()
        l.forEachIndexed { n, (x, t) -> b.append("Lecture \"${x.title.ifEmpty { t.title }}\"\n"); for (i in t.lines) if (i.kind == Lesson.Kind.TOPIC || n == 0 && i.kind == Lesson.Kind.PART) { if (i.text != "In short" && i.text != "Last time") b.append("  # ${i.text}\n") } else if (n < 3 && i.kind == Lesson.Kind.TERM) b.append("  ! ${i.text.take(110)}\n") else if (n == 0 && i.at == 0L && i.kind == Lesson.Kind.POINT) b.append("  - ${i.text}\n") }
        return "\n\nEARLIER LECTURES OF THIS COURSE, the latest first\n" + b.toString().take(most) }

    /** Adds what was said up to [to] to the notes of a class that is still going on. */
    private fun goOn(app: Context, store: Store, s: Sound, says: List<Talk.Say<Int>>, to: Long) {
        val had = store.lesson(s.id, false); val from = had?.till ?: 0L; if (to - from < 10_000) return
        val part = says.mapNotNull { x -> x.words.filter { it.at in from until to }.let { if (it.isEmpty()) null else Talk.Say(x.who, it) } }; val notes = had?.lines ?: emptyList(); val shots = pictures(store.shots(s.id).filter { !it.used }.take(4))
        var fresh = notes
        if (part.sumOf { it.words.size } > 12 || shots.isNotEmpty()) { at = s.id; tell()
            val said = Ai.ask(app, prompt(app, "live.txt") + before(store, s, 2500) + "\n\nNOTES SO FAR\n" + Lesson.numbered(notes) + taken(shots) + "\n\nTRANSCRIPT from ${Talk.clock(from)} to ${Talk.clock(to)}\n" + script(part), shots.map { it.second })
            fresh = Lesson.go(notes, said, from, to) ?: notes.also { android.util.Log.i("AI", "no notes in: ${said.take(200)}") } }
        keep(store, s.id) { now -> val filled = now.filter { it.photo > 0 }.map { it.at }; Store.Taught(Lesson.settle(fresh.filter { !(it.gap && it.at in filled) }, now, store.shots(s.id).map { it.n }.toSet()), to, "") }
        shots.forEach { store.usedShot(s.id, it.first.n) }; android.util.Log.i("AI", "notes to ${Talk.clock(to)}: ${fresh.size} lines"); tell()
    }
    @Synchronized private fun keep(store: Store, id: String, f: (List<Lesson.Line>) -> Store.Taught) = store.saveLesson(id, false, f(store.lesson(id, false)?.lines ?: emptyList()))

    /** A photo for the notes: it takes the place of [gap], or stands where it was taken. */
    fun photo(app: Context, id: String, at: Long, file: String, gap: Lesson.Line?) { val store = Store.get(app); val n = store.addShot(id, at, file); val till = store.lesson(id, false)?.till ?: 0L
        keep(store, id) { now -> Store.Taught(Lesson.photo(now, n, at, gap), till, "") }; tell(); catchUp(app) }

    /** The whole lecture once more, in good order and with nothing missing. */
    private fun finish(app: Context, store: Store, s: Sound, says: List<Talk.Say<Int>>) {
        val live = store.lesson(s.id, false)?.lines ?: emptyList(); val shots = store.shots(s.id)
        if (says.sumOf { it.words.size } < 25) { store.saveLesson(s.id, true, Store.Taught(live.filter { !it.gap }, s.length, "")); tell(); return }
        at = s.id; tell(); val hand = store.handwriting(s.note).take(3000); val parts = Lesson.parts(says, part) { it.at }; val out = ArrayList<Lesson.Line>(); val past = before(store, s, 6000)
        parts.forEachIndexed { k, part ->
            val from = if (k == 0) 0L else part.first().at; val to = if (k == parts.size - 1) s.length else parts[k + 1].first().at; val key = "${s.id} $from $to"
            out += ready[key] ?: run {
                val mine = pictures(shots.filter { it.at in from until to || k == parts.size - 1 && it.at >= to }.take(8)); val heads = out.filter { it.kind == Lesson.Kind.TOPIC }.joinToString("\n") { "# ${it.text}" }
                val said = Ai.ask(app, prompt(app, "final.txt") + past + "\n\nThis is part ${k + 1} of ${parts.size}." + (if (heads.isEmpty()) "" else "\n\nTOPICS ALREADY FINISHED\n$heads") + "\n\nLIVE NOTES\n" + Lesson.pack(live.filter { it.at in from..to && !it.gap }).ifEmpty { "(none)" } + (if (hand.isBlank()) "" else "\n\nWRITTEN BY HAND\n$hand") + taken(mine) + "\n\nTRANSCRIPT\n" + script(part), mine.map { it.second }, hard = true, brisk = true)
                val l = said.split('\n').mapNotNull(Lesson::read).filter { !it.gap }.map { Lesson.Line(it.at.coerceIn(from, to), it.kind, it.text, it.photo) }
                android.util.Log.i("AI", "finished part ${k + 1} of ${parts.size}: ${l.size} lines")
                if (l.size < 2 && (tries.merge(key, 1, Int::plus) ?: 1) < 3) throw Trouble("The notes couldn't be made. Trying again soon")
                l.ifEmpty { live.filter { it.at in from..to && !it.gap } }.also { ready[key] = it } }
        }
        // Photos taken in the meantime belong to it as well.
        val every = store.shots(s.id); val had = store.lesson(s.id, false)?.lines ?: live; val known = every.map { it.n }.toSet(); val all = Lesson.settle(out, every.map { x -> had.find { it.photo == x.n } ?: Lesson.Line(x.at, Lesson.Kind.PHOTO, "", x.n) }, known)
        val short = runCatching { Ai.ask(app, prompt(app, "short.txt") + "\n\nNOTES\n" + Lesson.pack(all) + store.earlier(s).firstOrNull()?.let { (x, t) -> "\n\nTHE LECTURE BEFORE THIS ONE: ${x.title}\n" + Lesson.pack(t.lines.filter { it.kind != Lesson.Kind.FLOW && it.kind != Lesson.Kind.GRAPH }).takeLast(5000) }.orEmpty()) }.getOrDefault(""); val top = short.split('\n').mapNotNull(Lesson::read).filter { it.kind == Lesson.Kind.POINT }.take(6).map { Lesson.Line(0, it.kind, it.text) }
        // The recording may have gone on in the meantime; then this is not the end.
        if (store.soundNow(s.id)?.let { it.said && it.length == s.length } != true) return
        val last = Regex("""(?m)^\s*LAST:?\s+(.+)$""").find(short)?.groupValues?.get(1)?.trim()?.takeIf { it.length > 8 }
        // A class in Hindi is written down in Hindi letters; its English notes make it findable by English words.
        index(store, s.note, s.id, all)
        val title = Lesson.title(short); if (s.title.isEmpty() && title.isNotEmpty()) store.nameSound(s.id, title)
        store.saveLesson(s.id, true, Store.Taught((if (last == null) emptyList() else listOf(Lesson.Line(0, Lesson.Kind.TOPIC, "Last time"), Lesson.Line(0, Lesson.Kind.POINT, last))) + (if (top.isEmpty()) emptyList() else listOf(Lesson.Line(0, Lesson.Kind.TOPIC, "In short")) + top) + all, s.length, title)); ready.keys.removeAll { it.startsWith(s.id) }
        android.util.Log.i("AI", "notes finished: $title, ${all.size} lines"); tell(); Course.spoken(app, s.note)
    }

    private fun index(store: Store, note: String, id: String, l: List<Lesson.Line>) = store.read("say:$note:notes:$id", l.filter { it.kind != Lesson.Kind.FLOW && it.kind != Lesson.Kind.GRAPH && it.text.isNotEmpty() }.map { Line(it.text, android.graphics.RectF(it.at.toFloat(), 0f, 0f, 0f)) })

    /** Makes two recordings one: [b] becomes the rest of [a]. */
    fun join(app: Context, a: String, b: String, done: () -> Unit) { val store = Store.get(app); store.background { val x = store.soundNow(a); val y = store.soundNow(b)
        if (x != null && y != null && !x.live && !y.live) runCatching { val f = Sound.file(app, a); Sound.mend(f); val from = Sound.length(f); java.io.FileOutputStream(f, true).use { o -> Sound.file(app, b).inputStream().use { it.copyTo(o) } }
            store.join(x, y, from, Sound.length(f)); store.soundNow(a)?.let { Speech.index(store, it, store.pieces(a)) } }.onFailure { android.util.Log.e("AI", "join", it) }
        main.post { done(); tell(); Speech.catchUp(app); catchUp(app) } } }

    /** Makes notes of a recording that has none, or makes them again. */
    fun make(app: Context, id: String) { val store = Store.get(app); store.wantNotes(id); store.background { store.dropLesson(id); catchUp(app) } }
}
