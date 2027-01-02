package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Base64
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
import kotlin.math.abs

/**
 * Keeps shared books the same everywhere. What changes here waits in a queue in the database and is sent as soon as
 * there is internet; what others did is fetched every few seconds while the book is open, and whenever the library is shown.
 */
object Sync {
    class Book(val id: String, val owner: String, val title: String, val print: String, val pages: Int, val look: String, val members: List<Person>)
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
        runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { slow = 0; come() } }) } }

    private fun read(j: JSONObject) { self = Person.of(j.getJSONObject("me")); people = list(j.getJSONArray("people")).map(Person::of)
        books = list(j.getJSONArray("books")).map { b -> Book(b.getString("id"), b.getString("owner"), b.getString("title"), b.getString("print"), b.getInt("pages"), b.optString("look"), list(b.optJSONArray("members") ?: JSONArray()).map(Person::of)) } }
    private fun list(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
    fun person(id: String?) = self?.takeIf { it.id == id } ?: people.find { it.id == id } ?: books.firstNotNullOfOrNull { b -> b.members.find { it.id == id } }
    fun book(id: String?) = books.find { it.id == id }
    /** The others who read a book. */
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

    fun watch(note: String) { if (open == note && beat != null) return; rest(); open = note; slow = 0
        fun again() { beat = work.schedule({ if (open == note) { run { round(note) }; if (open == note) again() } }, if (slow == 0) PACE else minOf(30_000L, PACE shl slow), TimeUnit.MILLISECONDS) }
        work.execute { run { round(note) }; if (open == note) again() } }
    fun rest() { open = null; beat?.cancel(false); beat = null }

    private val asked = HashSet<String>()
    /** Something changed here: it goes out in a moment, together with what follows at once. */
    fun poke(note: String) { if (!::app.isInitialized || !Net.signed) return; synchronized(asked) { if (!asked.add(note)) return }
        work.schedule({ synchronized(asked) { asked.remove(note) }; if (slow == 0) run { round(note) } }, 600, TimeUnit.MILLISECONDS) }

    /** Asks for people and books, and brings every shared book up to date. */
    fun come() { if (!::app.isInitialized || !Net.signed) return; synchronized(asked) { if (!asked.add("*")) return }
        work.execute { synchronized(asked) { asked.remove("*") }; run { hello(); for (s in store.shares()) if (!s.gone && s.note != open) round(s.note); find() } } }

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
        for (b in books) if (had.none { it.book == b.id }) { store.joinShare(Store.Share(UUID.randomUUID().toString(), b.id, me, b.owner, b.print, b.pages, b.look, UUID.randomUUID().toString(), 0, 0), b.title); new = true }
        for (s in had) if (s.who == me && !s.gone && books.none { it.id == s.book }) { ended(s.note); new = true }
        if (new) Log.i("SYNC", "books: ${books.size}"); tell() }

    private fun ended(note: String) { store.endShare(note); Log.i("SYNC", "no longer shared: $note"); main.post { onEnd(note) }; tell() }
    /** A note has become an ordinary one. */
    var onEnd: (String) -> Unit = {}

    /** Sends what waits and fetches what is new, until both sides have everything. */
    private fun round(note: String) {
        var more = true
        while (more) {
            val s = store.shareOf(note) ?: return; val me = Net.me ?: throw SignedOut(); if (s.who != me) return
            val out = store.parcel(note); if (out.numbers.isNotEmpty() && out.full) state = State.SENDING
            for (p in out.pictures.distinct()) send(s.book, p)
            val r = Net.ask("sync", "p_book" to s.book, "p_since" to s.seq, "p_pages" to out.pages, "p_marks" to out.marks)
            if (r.optBoolean("gone")) { ended(note); return }
            val news = store.take(note, me, out, r.getLong("seq"), r.getJSONArray("pages"), r.getJSONArray("marks"))
            if (out.numbers.isNotEmpty() || news.any) Log.i("SYNC", "sent ${out.numbers.size}, got ${news.added.size} marks, ${news.gone.size} gone, pages ${news.pages?.size}")
            if (news.any) { news.added.forEach { runCatching { Ink.shape(it) } }; main.post { onNews(news) } }
            if (news.added.any { it.pictured } || first.add(note)) fetch(s.book, note)
            more = out.full || r.optBoolean("more")
        }
    }
    private val first = HashSet<String>()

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
    private fun printed(file: String) = store.printOf(file) ?: print(Pdfs.file(app, file)).also { store.putPrint(file, it) }

    private const val LW = 32; private const val LH = 44
    /** Number of pages, and five of them as tiny grey pictures. Apps on the way may change a file without changing how it looks. */
    private fun look(f: File): Pair<Int, ByteArray> = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { d ->
        val n = d.pageCount; val out = ByteArrayOutputStream()
        for (k in 0 until 5) d.openPage((n - 1) * k / 4).use { p -> val b = Bitmap.createBitmap(LW * 8, LH * 8, Bitmap.Config.ARGB_8888); Canvas(b).drawColor(-1); p.render(b, null, Matrix().apply { setScale(LW * 8f / p.width, LH * 8f / p.height) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            for (y in 0 until LH) for (x in 0 until LW) { var s = 0; for (v in 0 until 8) for (u in 0 until 8) s += px[(y * 8 + v) * b.width + x * 8 + u] shr 8 and 255; out.write(s / 64) } }
        n to out.toByteArray() }
    /** The same pages, by eye. Strict: pages of two books printed alike still differ by far more. */
    private fun alike(a: ByteArray, b: ByteArray): Boolean { if (a.size != b.size || a.isEmpty()) return false; val one = LW * LH; var diff = 0L; for (k in a.indices) diff += abs((a[k].toInt() and 255) - (b[k].toInt() and 255))
        // Nearly empty pages prove nothing.
        val ink = a.sumOf { (255 - (it.toInt() and 255)).toLong() }; return ink > one * 5L && diff * 25 < ink }

    /**
     * A PDF that came from another app: the note of the shared book it belongs to, or null. The file counts only if
     * somebody has shared that book with the person here; having the same PDF lets nobody in. May ask the server; not for the main thread.
     */
    fun claim(f: File): String? {
        val all = store.shares(); if (!Net.signed && all.isEmpty()) return null
        val sha = print(f); fun here() = store.shares().filter { it.print == sha && !it.gone && (it.state == 1 || it.who == Net.me) }.let { l -> l.lastOrNull { it.lacks } ?: l.lastOrNull() }
        var s = here(); if (s == null && Net.signed && System.currentTimeMillis() - met > 10_000) { runCatching { work.submit { run { hello() } }.get(7, TimeUnit.SECONDS) }; s = here() }
        if (s == null) { val open = store.shares().filter { it.lacks && it.who == Net.me && it.look.isNotEmpty() }; if (open.isNotEmpty()) runCatching { val (n, l) = look(f); s = open.find { it.pages == n && alike(Base64.decode(it.look, Base64.DEFAULT), l) }; if (s != null) Log.i("SYNC", "known by its look") } }
        val t = s ?: return null
        if (t.lacks) give(t, f, sha); return t.note }
    private fun give(s: Store.Share, f: File, sha: String) { val to = Pdfs.file(app, s.file); val part = File(to.path + ".part"); f.copyTo(part, true); if (!part.renameTo(to)) throw IOException("no room"); store.putPrint(s.file, sha); store.fileCame(s.note); Log.i("SYNC", "the book is here"); poke(s.note); tell() }
    /** A PDF that lies in another note on this device already needn't be sent. */
    private fun find() { val open = store.shares().filter { it.lacks && it.who == Net.me }; if (open.isEmpty()) return
        for (f in Pdfs.file(app, "x").parentFile!!.listFiles() ?: return) { if (f.extension != "pdf" || Styles.own(f.name)) continue; val sha = printed(f.nameWithoutExtension); open.filter { it.print == sha }.forEach { s -> if (store.shares().any { it.note == s.note && it.lacks }) give(s, f, sha) } } }

    // ---- what a person does. Each answers on the main thread, with null when it worked or else with what to say.

    private fun task(done: (String?) -> Unit, f: () -> String?) = work.execute { val r = try { f() } catch (e: SignedOut) { state = State.OUT; "Sign in again" } catch (e: IOException) { Log.w("SYNC", "task: ${e.message?.take(200)}"); "No internet, or the server isn't answering" } catch (e: Exception) { Log.w("SYNC", "task", e); "That didn't work" }; main.post { done(r) } }

    fun entered(done: (String?) -> Unit) = task(done) { hello(); state = State.FINE; come(); null }
    fun leaveAccount() { rest(); Net.signOut(); prefs.edit().clear().apply(); people = emptyList(); books = emptyList(); self = null; first.clear(); state = State.OUT; tell() }
    fun code(done: (String?, String?) -> Unit) { var c: String? = null; task({ done(c, it) }) { c = Net.ask("code_new").getString("code"); null } }
    /** Looks whether somebody has used the code. */
    fun look() = work.execute { runCatching { hello() } }
    fun use(code: String, done: (Person?, String?) -> Unit) { var p: Person? = null; task({ done(p, it) }) { val r = Net.ask("code_use", "p_code" to code)
        if (r.has("person")) { p = Person.of(r.getJSONObject("person")); hello(); null } else if (r.optBoolean("wait")) "Too many tries. Wait 15 minutes" else if (r.optBoolean("own")) "This is your own code" else "This code isn't right, or it is too old" } }
    fun untie(who: String, done: (String?) -> Unit) = task(done) { Net.call("untie", "p_who" to who); hello(); null }

    /** Makes the book in this note a shared one, if it isn't yet, and lets [who] in. */
    fun invite(note: String, file: String, title: String, who: String?, done: (String?) -> Unit) = task(done) {
        val me = Net.me ?: throw SignedOut(); var s = store.shareOf(note)
        if (s == null) { val f = Pdfs.file(app, file); val sha = printed(file); val (n, l) = look(f); val look = Base64.encodeToString(l, Base64.NO_WRAP)
            val id = Net.call("book_new", "p_title" to title.ifEmpty { "Book" }, "p_print" to sha, "p_pages" to n, "p_look" to look) as String
            s = Store.Share(note, id, me, me, sha, n, look, file, 0, 1); store.startShare(s) }
        if (who != null) Net.call("invite", "p_book" to s.book, "p_who" to who)
        hello(); poke(note); null }
    fun end(note: String, done: (String?) -> Unit) = task(done) { store.shareOf(note)?.let { s -> Net.call("leave", "p_book" to s.book); ended(note); hello() }; null }

    /** For tests: waits until everything asked for so far is done. */
    fun settle() { work.submit {}.get(60, TimeUnit.SECONDS) }
}
