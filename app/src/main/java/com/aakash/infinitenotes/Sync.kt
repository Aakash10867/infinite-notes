package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.aakash.infinitenotes.core.*
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Keeps shared books the same everywhere. What changes here waits in a queue in the database and is sent as soon as
 * there is internet; what others did is fetched every few seconds while the book is open, and whenever the library is shown.
 */
object Sync {
    class Book(val id: String, val owner: String, val title: String, val kind: Int, val free: Boolean, val paper: Int, val tint: Int, val members: List<Person>)
    enum class State { FINE, SENDING, OFFLINE, OUT }

    private lateinit var app: Context
    private val store by lazy { Store.get(app) }
    private val work = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "sync") }
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { app.getSharedPreferences("people", Context.MODE_PRIVATE) }

    /** As the server last said. Kept, so that names and pictures are there without internet. */
    @Volatile var people: List<Person> = emptyList(); private set
    @Volatile var books: List<Book> = emptyList(); private set
    @Volatile var self: Person? = null; private set
    /** Something about people, books or the state of things has changed. On the main thread. */
    val ears = LinkedHashSet<() -> Unit>()
    private fun tell() = main.post { for (f in ears.toList()) f() }
    @Volatile var state = State.FINE; private set(v) { if (v != field) { field = v; tell() } }

    fun start(c: Context) { if (::app.isInitialized) return; app = c.applicationContext; Net.start(app)
        runCatching { prefs.getString("hello", null)?.let { read(JSONObject(it)) } }
        runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { slow = 0; come(); Live.wake(); open?.let { nudge(it) } } }) } }

    private fun read(j: JSONObject) { self = Person.of(j.getJSONObject("me")); people = list(j.getJSONArray("people")).map(Person::of)
        books = list(j.getJSONArray("books")).map { b -> Book(b.getString("id"), b.getString("owner"), b.getString("title"), b.getInt("kind"), b.getBoolean("free"), b.getInt("paper"), b.getInt("tint"), list(b.optJSONArray("members") ?: JSONArray()).map(Person::of)) } }
    private fun list(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
    fun person(id: String?) = self?.takeIf { it.id == id } ?: people.find { it.id == id } ?: books.firstNotNullOfOrNull { b -> b.members.find { it.id == id } }
    fun book(id: String?) = books.find { it.id == id }
    /** The others who have a note. */
    fun others(book: String?) = book(book)?.members?.filter { it.id != Net.me } ?: emptyList()

    // ---- the rounds

    /** The book on screen, and who wants to hear about changes to it. */
    @Volatile private var open: String? = null
    /** Hears of every change that came from elsewhere, whatever is on screen. On the main thread. */
    @Volatile var onNews: (Store.News) -> Unit = {}
    private var beat: ScheduledFuture<*>? = null
    @Volatile private var slow = 0
    /** Seconds between two looks at the server while a book is open. */
    private const val PACE = 2500L
    /** While the live line is up, everybody says when there is something to fetch. */
    private const val CALM = 9000L
    /** There is something new for the note on screen. */
    fun nudge(note: String) { synchronized(asked) { if (!asked.add("!$note")) return }; work.execute { synchronized(asked) { asked.remove("!$note") }; if (open == note) run { round(note) } } }

    fun watch(note: String) { if (open == note && beat != null) return; rest(); open = note; slow = 0
        fun again() { beat = work.schedule({ if (open == note) { run { round(note) }; if (open == note) again() } }, if (slow == 0) { if (Live.up) CALM else PACE } else minOf(30_000L, PACE shl slow), TimeUnit.MILLISECONDS) }
        work.execute { run { round(note) }; if (open == note) again() } }
    fun rest() { open = null; beat?.cancel(false); beat = null }

    private val asked = HashSet<String>()
    /** Something changed here: it goes out in a moment, together with what follows at once. */
    fun poke(note: String) { if (!::app.isInitialized || !Net.signed) return; synchronized(asked) { if (!asked.add(note)) return }
        work.schedule({ synchronized(asked) { asked.remove(note) }; if (slow == 0) run { round(note) } }, if (Live.up) 180 else 600, TimeUnit.MILLISECONDS) }

    /** Asks for people and books, and brings every shared book up to date. */
    fun come() { if (!::app.isInitialized || !Net.signed) return; synchronized(asked) { if (!asked.add("*")) return }
        work.execute { synchronized(asked) { asked.remove("*") }; run { hello(); for (s in store.shares()) if (!s.gone && s.note != open) round(s.note) } } }

    private fun run(f: () -> Unit) {
        try { if (!Net.signed) throw SignedOut(); f(); slow = 0; state = State.FINE }
        catch (e: SignedOut) { slow = 5; state = State.OUT }
        catch (e: IOException) { Log.i("SYNC", "later: ${e.javaClass.simpleName} ${e.message?.take(120)}"); slow = minOf(4, slow + 1); state = State.OFFLINE }
        catch (e: Exception) { Log.w("SYNC", "trouble", e); slow = minOf(4, slow + 1); state = State.OFFLINE } }

    @Volatile private var met = 0L
    private fun hello() {
        val j = Net.ask("hello"); met = System.currentTimeMillis(); val me = j.getJSONObject("me").getString("id"); if (me != Net.me) return
        prefs.edit().putString("hello", j.toString()).apply(); read(j); var new = false
        val had = store.shares()
        // Books others have shared with the person here. One that was thrown away on this device stays away.
        for (b in books) if (had.none { it.book == b.id }) { store.joinShare(Store.Share(UUID.randomUUID().toString(), b.id, me, b.owner, b.free, 0, 1), b.title, b.kind, b.paper, b.tint); new = true }
        for (s in had) if (s.who == me && !s.gone && books.none { it.id == s.book }) { ended(s.note); new = true }
        if (new) Log.i("SYNC", "books: ${books.size}"); tell() }

    private fun ended(note: String) { known.remove(note); store.endShare(note); Log.i("SYNC", "no longer shared: $note"); main.post { onEnd(note) }; tell() }
    /** A note has become an ordinary one. */
    var onEnd: (String) -> Unit = {}

    /** Sends what waits and fetches what is new, until both sides have everything. */
    private fun round(note: String) {
        var more = true
        while (more) {
            val s = store.shareOf(note) ?: return; val me = Net.me ?: throw SignedOut(); if (s.who != me) return
            for (f in store.files(note)) printed(f)
            val out = store.parcel(note); if (out.numbers.isNotEmpty() && out.full) state = State.SENDING
            for (p in out.pictures.distinct()) send(s.book, p)
            val r = Net.ask("sync", "p_book" to s.book, "p_since" to s.seq, "p_pages" to out.pages, "p_marks" to out.marks)
            if (r.optBoolean("gone")) { ended(note); return }
            val news = store.take(note, me, out, r.getLong("seq"), r.getJSONArray("pages"), r.getJSONArray("marks"))
            if (out.numbers.isNotEmpty() || news.any) Log.i("SYNC", "sent ${out.numbers.size}, got ${news.added.size} marks, ${news.gone.size} gone, pages ${news.pages?.size}")
            if (out.numbers.isNotEmpty() && note == open) Live.news()
            if (news.pages != null) { store.sift(note); tell() }
            // Somebody has come in, or left.
            if (r.optInt("people") != (book(s.book)?.members?.size ?: 0)) hello()
            if (news.any) { news.added.forEach { runCatching { Ink.shape(it) } }; main.post { onNews(news) } }
            if (news.added.any { it.pictured } || first.add(note)) fetch(s.book, note)
            more = out.full || r.optBoolean("more")
        }
        if (known.add(note)) store.caughtUp(note)
    }
    private val first = HashSet<String>()
    private val known = HashSet<String>()

    // ---- pictures, made smaller for the way

    private fun send(book: String, id: String) {
        val key = "$book/$id"; if (key in sent || prefs.getBoolean("sent $key", false)) return; val f = Photos.file(id); if (!f.exists()) return
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); val big = maxOf(o.outWidth, o.outHeight); if (big <= 0) return
        var n = 1; while (big / (n * 2) >= 1600) n *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = n }) ?: return
        val k = 1600f / maxOf(b.width, b.height); val small = if (k < 1) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        fun pack(q: Int) = ByteArrayOutputStream().also { small.compress(if (small.hasAlpha()) (if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP) else Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
        val a = pack(82).let { if (it.size > 2_400_000) pack(50) else it }
        Net.sendPicture(book, id, a); sent.add(key); prefs.edit().putBoolean("sent $key", true).apply() }
    private val sent = HashSet<String>()
    private fun fetch(book: String, note: String) { var got = false; for (p in store.lacking(note)) try { Net.fetchPicture(book, p, Photos.file(p)); got = true } catch (e: SignedOut) { throw e } catch (e: IOException) { first.remove(note); Log.i("SYNC", "picture later: ${e.message?.take(80)}") }; if (got) Photos.came() }

    // ---- recognising a book

    fun print(f: File): String { val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16); f.inputStream().use { i -> while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
    private fun printed(file: String): String? = store.printOf(file) ?: Pdfs.file(app, file).takeIf { it.exists() }?.let { f -> print(f).also { store.putPrint(file, it) } }

    /** What came of a file from another app: the note it opens, or why it opens none. Both null: it is an ordinary PDF. */
    class Arrival(val note: String?, val trouble: String? = null, val shut: Boolean = false)
    /** A PDF that no invitation came with, but that a shared note here is waiting for. Not for the main thread. */
    fun expected(f: File): Arrival { val l = store.awaited(); if (l.isEmpty()) return Arrival(null); val sha = print(f); val (file, note) = l.find { it.first == sha } ?: return Arrival(null); val part = File(Pdfs.file(app, file).path + ".part"); f.copyTo(part, true); if (!part.renameTo(Pdfs.file(app, file))) throw IOException("no room"); came(file, sha, f.name, listOf(note)); return Arrival(note) }
    private fun came(file: String, sha: String, name: String, notes: List<String>) { store.putPrint(file, sha); store.fileCame(file, name.removeSuffix(".pdf")); for (n in notes) store.sift(n); main.post { notes.forEach { onFile(it) } }; tell() }
    /** A PDF of this note has just arrived. */
    var onFile: (String) -> Unit = {}

    /** Goes through the door an invitation opens, and takes the files it brought. Whoever belongs to the note already only takes the files. */
    fun enter(f: File, i: Pack.Info, done: (Arrival) -> Unit) { var got: Arrival? = null
        task({ t -> done(got ?: Arrival(null, t)) }) {
            // Only files for a note that is here already: no door to go through.
            val wait = store.awaited(); val mine = wait.filter { (n, _) -> n == i.sha || i.parts.any { it.sha == n } }
            if (mine.isNotEmpty()) { Pack.unpack(f, i) { sha, _ -> if (mine.any { it.first == sha }) Pdfs.file(app, sha) else null }; for ((n, l) in mine.groupBy({ it.first }, { it.second })) came(n, n, i.title, l); got = Arrival(mine.first().second); return@task null }
            val r = Net.ask("join_note", "p_token" to i.invite)
            if (r.optBoolean("used")) { got = Arrival(null, "Somebody else has used this invitation", true); return@task null }; if (r.optBoolean("wrong")) { got = Arrival(null, "This invitation is no longer open", true); return@task null }
            val id = r.getString("book"); val came = ArrayList<Pair<String, String>>()
            Pack.unpack(f, i) { sha, style -> val name = store.named(sha, style); val to = Pdfs.file(app, name); if (to.exists()) null else to.also { came.add(name to sha) } }
            for ((n, sha) in came) { store.putPrint(n, sha); store.fileCame(n, i.title) }
            hello(); val s = store.shares().find { it.book == id } ?: return@task "That didn't work"
            // Thrown away here before, and now wanted again.
            val note = if (!s.gone) s.note else { store.forget(s.note); hello(); store.shares().first { it.book == id }.note }
            store.trash(note, false); round(note); store.sift(note); Log.i("SYNC", "came in, with ${came.size} files"); main.post { onFile(note) }; tell(); got = Arrival(note); null } }

    /**
     * The file that is sent: the whole PDF of the note with an invitation in it. A note with a PDF in it is that PDF, one that is
     * written by hand becomes one. [drawn] makes that on its own thread.
     */
    fun wrap(note: String, drawn: (String, (File?) -> Unit) -> Unit, done: (File?, String?) -> Unit) { var out: File? = null
        task({ done(out, it) }) {
            val s = begin(note); // Only the owner lets people in. What somebody else sends carries files for those who are in already.
            val invite = if (s.owner == Net.me) Net.call("invite_new", "p_book" to s.book) as String else "0".repeat(48); val front = store.front(note); val all = store.files(note).filter { Pdfs.file(app, it).exists() }; val own = all.firstOrNull { !Styles.own(it) }
            val base: File; if (own != null) base = Pdfs.file(app, own) else { val wait = java.util.concurrent.CountDownLatch(1); var made: File? = null; drawn(note) { made = it; wait.countDown() }; wait.await(120, TimeUnit.SECONDS); val m = made ?: return@task "This note couldn't be turned into a file"; base = File(app.cacheDir, "drawn-${System.nanoTime()}.pdf"); m.copyTo(base, true) }
            val to = File(Export.folder(app), front.title.replace(Regex("[^\\p{L}\\p{M}\\p{N} ._-]+"), " ").trim().take(80).ifEmpty { "Note" } + ".pdf")
            try { Pack.write(to, base, own?.let { printed(it) }, all.filter { it != own }.map { Pack.Source(printed(it)!!, Pdfs.file(app, it), Styles.own(it)) }, invite, front.title, self?.name ?: "", self?.picture ?: "") } finally { if (own == null) base.delete() }
            out = to; poke(note); null } }
    /** Makes a note of one's own a shared one, unless it is already. With a PDF in it everybody changes only his own marks, otherwise all is everybody's. */
    private fun begin(note: String): Store.Share { store.shareOf(note)?.let { return it }; val me = Net.me ?: throw SignedOut(); val front = store.front(note); val files = store.files(note); for (f in files) printed(f); val free = files.all { Styles.own(it) }
        val id = Net.call("note_new", "p_title" to front.title, "p_kind" to front.kind, "p_free" to free, "p_paper" to front.paper, "p_tint" to front.tint) as String
        return Store.Share(note, id, me, me, free, 0, 1).also { store.startShare(it); hello() } }

    // ---- what a person does. Each answers on the main thread, with null when it worked or else with what to say.

    private fun task(done: (String?) -> Unit, f: () -> String?) = work.execute { val r = try { f() } catch (e: SignedOut) { state = State.OUT; "Sign in again" } catch (e: IOException) { Log.w("SYNC", "task: ${e.message?.take(200)}"); "No internet, or the server isn't answering" } catch (e: Exception) { Log.w("SYNC", "task", e); "That didn't work" }; main.post { done(r) } }

    fun entered(done: (String?) -> Unit) = task(done) { hello(); state = State.FINE; come(); null }
    fun leaveAccount() { rest(); Net.signOut(); prefs.edit().clear().apply(); people = emptyList(); books = emptyList(); self = null; first.clear(); state = State.OUT; tell() }
    fun untie(who: String, done: (String?) -> Unit) = task(done) { Net.call("untie", "p_who" to who); hello(); null }

    /** Lets somebody in who is known already: the note appears in their library by itself. */
    fun invite(note: String, who: String, done: (String?) -> Unit) = task(done) { val s = begin(note); Net.call("invite", "p_book" to s.book, "p_who" to who); hello(); round(note); null }
    /** Whether somebody who was let in still has to be sent a PDF. */
    fun needsFile(note: String, done: (Boolean) -> Unit) = work.execute { val yes = runCatching { store.files(note).any { !Styles.own(it) } }.getOrDefault(false); main.post { done(yes) } }
    fun end(note: String, done: (String?) -> Unit) = task(done) { store.shareOf(note)?.let { s -> Net.call("leave", "p_book" to s.book); ended(note); hello() }; null }

    /** For tests: waits until everything asked for so far is done. */
    fun settle() { work.submit {}.get(60, TimeUnit.SECONDS) }
}
