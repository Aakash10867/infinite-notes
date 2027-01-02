package com.aakash.infinitenotes

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.aakash.infinitenotes.core.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.max

/**
 * The same notes on every device of one person, through the private folder this app has in their own Google Drive.
 *
 * The database itself writes down what has changed (see [Ledger.make]). That goes up in small packages which are never changed again,
 * and every device reads the packages of the others. Each value carries a stamp: a number that only ever grows, and the device. The
 * higher stamp wins, in whatever order packages arrive, and no clock of any device has a say. PDFs and pictures go up once,
 * named by what is in them, and are fetched by the other devices when they are needed.
 */
class Drift internal constructor(private val app: Context, private val store: Store, private val cloud: Cloud) {
    enum class State { OFF, FINE, BUSY, OFFLINE, OUT, FULL }

    private val prefs = app.getSharedPreferences("drift", Context.MODE_PRIVATE)
    private val work = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "drift") }
    private val files = Executors.newSingleThreadExecutor { r -> Thread(r, "drift files") }
    private val main = Handler(Looper.getMainLooper())
    private val outbox = File(app.noBackupFilesDir, "outbox").apply { mkdirs() }

    val on get() = prefs.getBoolean("on", false)
    /** Books and pictures wait for Wi-Fi. Writing is small and doesn't. */
    var wifiOnly get() = prefs.getBoolean("wifi", true); set(v) { prefs.edit().putBoolean("wifi", v).apply(); if (!v) send() }
    val last get() = prefs.getLong("last", 0)
    @Volatile var state = if (on) State.FINE else State.OFF; private set(v) { if (v != field) { field = v; tell() } }
    /** How much of the books and pictures is up, 0 to 1, or below zero when nothing is going up. */
    @Volatile var part = -1f; private set(v) { if (v != field) { field = v; tell() } }
    @Volatile var waiting = 0; private set
    val ears = LinkedHashSet<() -> Unit>()
    private fun tell() { main.post { for (f in ears.toList()) f() } }
    /** The note on screen: it is not taken away or renamed under somebody's hand. */
    @Volatile var front: String? = null

    /** Turned on for the account [who]. Everything that is here goes up, and everything that is there comes down. */
    fun start(who: String) { store.ledger { db ->
            if (prefs.getString("who", who) != who) { for (t in listOf("known", "got", "blob")) db.execSQL("DELETE FROM $t"); outbox.listFiles()?.forEach { it.delete() }; db.execSQL("UPDATE drive SET live=0") }
            // While it was off changes were still written down, so a second start has nothing to repeat.
            Ledger.begin(db) }
        prefs.edit().putBoolean("on", true).putString("who", who).putLong("thumbs", if (last == 0L) 0 else prefs.getLong("thumbs", 0)).apply(); state = State.FINE; DriftJob.often(app); come() }
    fun stop() { prefs.edit().putBoolean("on", false).apply(); state = State.OFF; part = -1f; DriftJob.never(app) }

    // ---- the rounds

    private val asked = AtomicBoolean(false)
    /** Brings both sides up to date, as soon as it can. */
    fun come() { if (!on || !asked.compareAndSet(false, true)) return; work.execute { asked.set(false); round() } }
    val idle get() = !asked.get() && !rounding && !sending
    @Volatile private var rounding = false
    /** For tests: waits until everything asked for so far is done. */
    internal fun settle() { work.submit {}.get(120, TimeUnit.SECONDS); files.submit {}.get(120, TimeUnit.SECONDS) }

    private fun round() { if (!on) return; rounding = true
        guard { pull(); while (pack()) push(); push(); tidy(); prefs.edit().putLong("last", System.currentTimeMillis()).apply(); if (state != State.FULL) state = State.FINE; tell() }
        rounding = false; send() }

    private fun guard(f: () -> Unit) = try { f(); true }
        catch (e: Cloud.Locked) { Log.i("DRIFT", "needs permission"); state = State.OUT; false }
        catch (e: Cloud.Full) { state = State.FULL; false }
        catch (e: Busy) { Log.i("DRIFT", "later, the note is open"); false }
        catch (e: IOException) { Log.i("DRIFT", "later: ${e.javaClass.simpleName} ${e.message?.take(160)}"); if (state != State.OUT) state = State.OFFLINE; false }
        catch (e: Exception) { Log.w("DRIFT", "trouble", e); state = State.OFFLINE; false }

    /** Reads the packages of the other devices that are new here. */
    private fun pull() {
        val all = cloud.list(PACK); val had = store.ledger { db -> db.rawQuery("SELECT name FROM got", null).use { c -> HashSet<String>().apply { while (c.moveToNext()) add(c.getString(0)) } } }
        val new = all.filter { it.name.startsWith("c-") && it.name !in had }.sortedBy { it.name }; all.maxOfOrNull { Ledger.number(it.name) }?.let { n -> store.ledger { db -> db.execSQL("UPDATE drive SET n=MAX(n,?)", arrayOf<Any>(n)) } }
        // The folder was emptied from outside: all goes up again.
        if (all.isEmpty() && had.isNotEmpty()) { if (++hollow >= 3) { hollow = 0; Log.w("DRIFT", "the folder is empty: starting anew"); store.ledger { db -> for (t in listOf("known", "got", "blob")) db.execSQL("DELETE FROM $t"); db.execSQL("UPDATE drive SET live=0"); Ledger.begin(db) }; prefs.edit().putLong("thumbs", 0).apply() } } else hollow = 0
        if (new.isEmpty()) return; state = State.BUSY; var came = 0; val touched = HashSet<String>()
        for (f in new) { val tmp = File(app.cacheDir, "pack-${System.nanoTime()}")
            try { cloud.fetch(f.id, tmp) {}; val r = store.whole { db -> Ledger(app, store, db, front).take(f.name, tmp) }; for (x in r.purged) store.purge(x); touched.addAll(r.covers); came++
                for (n in r.news) { n.added.forEach { runCatching { Ink.shape(it) } }; main.post { news(n) } }; if (r.shared) Sync.come() }
            // It was joined with others a moment ago; the next look finds those.
            catch (e: Cloud.Gone) { } finally { tmp.delete() } }
        Log.i("DRIFT", "read $came packages"); tell(); if (touched.isNotEmpty() && free()) files.execute { guard { var got = false; for (p in touched) got = picture(p) || got; if (got) { Photos.came(); tell() } } } }
    private var hollow = 0
    /** A note that is open hears what has changed in it. */
    var news: (Store.News) -> Unit = {}

    /** Writes the next package. True when there is more than fits into one. */
    private fun pack(): Boolean { val at = prefs.getLong("thumbs", 0); val now = System.currentTimeMillis()
        val r = store.whole { db -> Ledger(app, store, db, null).pack(outbox, at) }; if (!r) prefs.edit().putLong("thumbs", now - 2000).apply(); return r }
    private fun push() { for (f in outbox.listFiles()?.filter { it.name.startsWith("c-") }?.sortedBy { it.name } ?: emptyList()) { state = State.BUSY; val id = cloud.put(f.name, PACK, f) { true } ?: return
        store.ledger { db -> db.execSQL("INSERT OR REPLACE INTO got VALUES(?,?,?)", arrayOf<Any>(f.name, id, f.length())) }; Log.i("DRIFT", "sent ${f.length()} bytes"); f.delete() } }

    /** Many small packages of this device become one, so that a new device needn't fetch thousands. */
    private fun tidy() {
        val mine = store.ledger { db -> val dev = Ledger.device(db); db.rawQuery("SELECT name,id,size FROM got WHERE id!='' AND size<1000000 ORDER BY name", null).use { c -> ArrayList<Triple<String, String, Long>>().apply { while (c.moveToNext()) add(Triple(c.getString(0), c.getString(1), c.getLong(2))) } }.filter { Ledger.device(it.first) == dev } }
        if (mine.size < MANY) return; var sum = 0L; val some = mine.takeWhile { sum += it.third; sum < 3_000_000 }; if (some.size < MANY / 2) return
        val parts = some.map { (_, id, _) -> File(app.cacheDir, "part-${System.nanoTime()}").also { cloud.fetch(id, it) {} } }
        try { val out = File(outbox, Ledger.stampOf(some.last().first).let { "c-$it-${Ledger.odd()}" }); Ledger.join(parts, some.map { Ledger.stampOf(it.first) }, out)
            val id = cloud.put(out.name, PACK, out) { true } ?: return; store.ledger { db -> db.execSQL("INSERT OR REPLACE INTO got VALUES(?,?,?)", arrayOf<Any>(out.name, id, out.length())) }; out.delete()
            for ((n, x, _) in some) { runCatching { cloud.drop(x) }; store.ledger { db -> db.execSQL("UPDATE got SET id='' WHERE name=?", arrayOf(n)) } }; Log.i("DRIFT", "joined ${some.size} packages") }
        finally { parts.forEach { it.delete() } } }

    // ---- books and pictures

    private fun free(): Boolean { if (!wifiOnly) return true; val m = app.getSystemService(ConnectivityManager::class.java); return !m.isActiveNetworkMetered }
    private val queued = AtomicBoolean(false)
    @Volatile private var sending = false
    /** Android wants the job to end; what has gone up so far is kept. */
    @Volatile var pause = false
    /** Takes up what isn't there yet. */
    fun send() { if (!on || !queued.compareAndSet(false, true)) return; files.execute { queued.set(false); if (on) { sending = true; pause = false; guard { upload() }; part = -1f; sending = false; tell() } } }

    private fun upload() {
        val need = store.ledger { db -> Ledger(app, store, db, null).blobs() }.mapNotNull { (name, file) -> if (file.exists()) Triple(name ?: ("f-" + (store.printOf(file.nameWithoutExtension) ?: Sync.print(file).also { store.putPrint(file.nameWithoutExtension, it) })), file, file.length()) else null }.distinctBy { it.first }
        val up = store.ledger { db -> db.rawQuery("SELECT name,drive FROM blob", null).use { c -> HashMap<String, String>().apply { while (c.moveToNext()) put(c.getString(0), c.getString(1)) } } }
        // What nothing here uses any more goes from Drive as well, if it was this device that took it there.
        if (free()) for ((name, id) in up) if (id.isNotEmpty() && need.none { it.first == name }) { runCatching { cloud.drop(id) }.onSuccess { store.ledger { db -> db.execSQL("DELETE FROM blob WHERE name=?", arrayOf(name)) } } }
        val todo = need.filter { it.first !in up }.sortedBy { it.third }; waiting = todo.size; if (todo.isEmpty()) { if (state == State.FULL) state = State.FINE; return }; if (!free()) { tell(); return }
        val there = cloud.list(FILE).associate { it.name to it.id }; val all = todo.sumOf { it.third }.coerceAtLeast(1); var done = 0L; part = 0f
        for ((name, file, size) in todo) { if (!on || pause || !free()) return
            // Another device has taken it there already.
            val id = if (name in there) "" else cloud.put(name, FILE, file) { n -> part = ((done + n) / all.toFloat()).coerceIn(0f, 1f); on && !pause } ?: return
            store.ledger { db -> db.execSQL("INSERT OR REPLACE INTO blob VALUES(?,?)", arrayOf(name, id)) }; done += size; part = (done / all.toFloat()).coerceIn(0f, 1f); waiting--; Log.i("DRIFT", "up: $name, $size bytes") } }

    /** The bytes this app has in the person's Drive. */
    fun used(done: (Long?) -> Unit) = files.execute { var n: Long? = null; guard { n = cloud.list(null).sumOf { it.size } }; main.post { done(n) } }

    /** Whether a note needs something that is not on this device. */
    fun lacks(note: String): Boolean = store.files(note).any { !Pdfs.file(app, it).exists() }
    enum class Got { ALL, MISSING, FAILED }
    private val fetches = Executors.newFixedThreadPool(2)
    /** Fetches the PDFs of a note, and after that its pictures. */
    fun bring(note: String, tell: (Float) -> Unit, done: (Got) -> Unit) { fetches.execute { var r = Got.FAILED
        guard { r = Got.ALL; val need = store.files(note).filter { !Pdfs.file(app, it).exists() }
            val found = need.map { f -> val sha = store.printOf(f); f to sha?.let { s -> cloud.find("f-$s") } }; val all = found.sumOf { it.second?.size ?: 0 }.coerceAtLeast(1); var had = 0L
            for ((f, c) in found) { val to = Pdfs.file(app, f); val sha = store.printOf(f); val same = sha?.let { Pdfs.file(app, store.named(it, Styles.own(f))) }
                if (same != null && same.exists()) { copy(same, to) } else if (c == null) { r = Got.MISSING; continue } else { var shown = 0L; fetch(c.id, to) { n -> if (n - shown > 60_000) { shown = n; val p = (had + n) / all.toFloat(); main.post { tell(p.coerceIn(0f, 1f)) } } }; had += c.size }
                store.fileCame(f, store.titleNow(note)) } }
        if (r == Got.ALL) Log.i("DRIFT", "brought the files of a note"); store.sift(note); main.post { done(r); this.tell() } } }
    /** Pictures that stand in a note and aren't here yet. */
    fun pictures(note: String) { if (!on) return; fetches.execute { guard { var got = false; for (p in store.ledger { db -> Ledger(app, store, db, null).pictures(note) }) got = picture(p) || got; if (got) Photos.came() } } }
    private fun picture(id: String): Boolean { if (!Photos.safe(id) || Photos.file(id).exists()) return false; val c = cloud.find("p-$id") ?: return false; fetch(c.id, Photos.file(id)) {}; return true }
    private fun fetch(id: String, to: File, f: (Long) -> Unit) { val part = File(to.path + ".part-${System.nanoTime()}"); try { cloud.fetch(id, part, f); if (!part.renameTo(to)) throw IOException("no room") } finally { part.delete() } }
    private fun copy(a: File, b: File) { val part = File(b.path + ".part-${System.nanoTime()}"); a.copyTo(part, true); if (!part.renameTo(b)) throw IOException("no room") }

    class Busy : Exception()

    companion object {
        const val PACK = "application/x-infinite-changes"; const val FILE = "application/x-infinite-file"
        /** So many small packages are joined. */
        internal var MANY = 50
        @Volatile private var one: Drift? = null
        fun get(c: Context) = one ?: synchronized(this) { one ?: Drift(c.applicationContext, Store.get(c), GoogleDrive(c.applicationContext)).also { d -> one = d; d.news = { n -> Sync.onNews(n) } } }
        /** Tests put a pretend Drive in its place. */
        internal fun put(d: Drift?) { one = d }
        fun on(c: Context) = get(c).on
        fun poke(c: Context) = get(c).let { if (it.on) it.come() }
    }
}

/** What has changed here, what is known of each value, and how both become packages and come out of them again. Lives inside one transaction. */
class Ledger(private val app: Context, private val store: Store, private val db: SQLiteDatabase, private val front: String?) {
    /** A table whose rows travel. Rows belong together by [keys]; each of [cols] goes by itself, so that two devices can change different ones. */
    private class Kind(val table: String, keys: String, cols: String) { val keys = keys.split(","); val cols = cols.split(","); val note = "note" in this.keys || "note" in this.cols }

    companion object {
        private const val GAP = '\u001f'
        private const val PAGE = "page"; private const val ITEM = "item"; private const val NOTE = "note"; private const val SHARE = "share"; private const val THUMB = "thumb"
        private val kinds = listOf(
            Kind("folder", "id", "parent,name,deleted,color"), Kind(NOTE, "id", "title,folder,kind,paper,tint,created,updated,deleted,fav,imported,cover,locked,host"), Kind("file", "id", "name"), Kind("print", "file", "sha"),
            Kind(SHARE, "book", "note,who,owner,free"), Kind(PAGE, "id", "note,pos,h,paper,tint,pdf,pdfpage,mm,grow,deleted"), Kind(ITEM, "id", "note,page,x,y,scale,z,kind,color,width,pts,text,deleted"),
            Kind("tag", "note,tag", "made"), Kind("maths", "page", "note,text"), Kind("course", "note", "ai,done,plan"), Kind("leaf", "page", "note,made,text,ses"), Kind("ses", "note,n", "title,text,sum,made,pages,items,links,leaves,rank,mark"),
            Kind("ask", "id", "note,ses,topic,text,made,off"), Kind("reply", "ask,at", "score,his"), Kind("card", "id", "note,ses,topic,front,back,link,made,off,s,d,reps,lapses,last,due"), Kind("sign", "note,ses,topic,at", "score,weight,about"),
            Kind("spot", "id", "note,ses,topic,his,good,made,state"), Kind("paper", "id", "note,made,state,text"), Kind("guide", "id", "note,name,made,text"), Kind("veil", "note,ses", "sum,text"))
        private val byName = kinds.associateBy { it.table }

        /** The tables of this ledger, and the triggers that write down every change, whoever makes it. They rest until the first start. */
        fun make(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE drift(t TEXT, k TEXT, PRIMARY KEY(t,k)) WITHOUT ROWID"); db.execSQL("CREATE TABLE known(t TEXT, k TEXT, v TEXT, PRIMARY KEY(t,k)) WITHOUT ROWID")
            // live: changes are written down. n: the highest number seen in any stamp. got: packages that were read or sent; id is set for those this device has sent.
            db.execSQL("CREATE TABLE drive(live INTEGER, n INTEGER, dev TEXT)"); db.execSQL("INSERT INTO drive VALUES(0,0,lower(hex(randomblob(4))))")
            db.execSQL("CREATE TABLE got(name TEXT PRIMARY KEY, id TEXT, size INTEGER)"); db.execSQL("CREATE TABLE blob(name TEXT PRIMARY KEY, drive TEXT)")
            for (k in kinds) { fun key(r: String) = k.keys.joinToString("||char(31)||") { "$r.$it" }; val t = k.table
                fun log(r: String) = "INSERT OR IGNORE INTO drift VALUES('$t',${key(r)});"
                db.execSQL("CREATE TRIGGER drift_${t}_new AFTER INSERT ON $t WHEN (SELECT live FROM drive)=1 BEGIN ${log("NEW")} END")
                val cols = if (t == SHARE) listOf("note") else k.cols.map { if (it == "pos") "ord" else it }
                db.execSQL("CREATE TRIGGER drift_${t}_set AFTER UPDATE OF ${(k.keys + cols).joinToString(",")} ON $t WHEN (SELECT live FROM drive)=1 BEGIN ${log("NEW")} ${log("OLD")} END")
                // Pages and ink only ever vanish together with their note.
                if (t != NOTE && t != PAGE && t != ITEM) db.execSQL("CREATE TRIGGER drift_${t}_gone AFTER DELETE ON $t WHEN (SELECT live FROM drive)=1 BEGIN ${log("OLD")} END") }
        }
        /** From now on changes are written down; the first time all that is there counts as new. */
        fun begin(db: SQLiteDatabase) { if (db.rawQuery("SELECT live FROM drive", null).use { it.moveToFirst(); it.getInt(0) } == 1) return; db.execSQL("UPDATE drive SET live=1"); db.execSQL("DELETE FROM drift")
            for (k in kinds) db.execSQL("INSERT OR IGNORE INTO drift SELECT '${k.table}', ${k.keys.joinToString("||char(31)||")} FROM ${k.table}" + if (k.table == PAGE || k.table == ITEM) " WHERE deleted=0" else "") }
        /** All of a note counts as new again: it was kept elsewhere until now. */
        fun again(db: SQLiteDatabase, note: String) { if (db.rawQuery("SELECT live FROM drive", null).use { it.moveToFirst(); it.getInt(0) } != 1) return
            db.execSQL("INSERT OR IGNORE INTO drift VALUES('$NOTE',?)", arrayOf(note)); for (t in listOf(PAGE, ITEM)) db.execSQL("INSERT OR IGNORE INTO drift SELECT '$t', id FROM $t WHERE note=?", arrayOf(note)) }

        // "c-" number device "-" odd
        fun device(db: SQLiteDatabase): String = db.rawQuery("SELECT dev FROM drive", null).use { it.moveToFirst(); it.getString(0) }
        fun stampOf(name: String) = name.split('-').getOrElse(1) { "" }
        fun number(name: String) = stampOf(name).take(9).toLongOrNull() ?: 0L
        fun device(name: String) = stampOf(name).drop(9)
        fun odd() = UUID.randomUUID().toString().take(6)

        private fun print(v: Any?): String { val s = when (v) { null, JSONObject.NULL -> "n"; is Number -> "d" + v.toDouble(); else -> "s$v" }; var h = -3750763034362895579L; for (c in s) { h = (h xor c.code.toLong()) * 1099511628211L }; return java.lang.Long.toHexString(h) }
        private fun lines(f: File, g: (JSONObject) -> Unit) = GZIPInputStream(f.inputStream().buffered()).bufferedReader().use { r -> while (true) { val l = r.readLine() ?: break; if (l.isNotEmpty()) g(JSONObject(l)) } }

        /** Makes one package of several, from old to new. Values that were overtaken by later ones are left out. */
        fun join(parts: List<File>, stamps: List<String>, out: File) { val all = LinkedHashMap<String, ArrayList<JSONObject>>(); var head: JSONObject? = null
            parts.forEachIndexed { n, f -> lines(f) { j -> if (j.has("ver")) { head = head ?: j; return@lines }; if (!j.has("s")) j.put("s", stamps[n]); val l = all.getOrPut(j.getString("t") + GAP + j.getString("k")) { ArrayList() }; val v = j.optJSONObject("v")
                if (j.getString("t") == SHARE) { if (l.isEmpty()) l.add(j); return@lines }
                if (v == null) l.clear() else { for (o in l) o.optJSONObject("v")?.let { w -> for (c in v.keys()) w.remove(c) }; l.removeAll { o -> o.optJSONObject("v")?.length() == 0 } }; l.add(j) } }
            GZIPOutputStream(out.outputStream().buffered()).bufferedWriter().use { w -> w.write((head ?: JSONObject().put("ver", 1)).toString()); w.write("\n"); for (l in all.values) for (j in l) { w.write(j.toString()); w.write("\n") } } }
    }

    private fun <T> Cursor.all(f: (Cursor) -> T): List<T> = use { val l = ArrayList<T>(); while (moveToNext()) l.add(f(this)); l }
    private fun one(sql: String, vararg a: String): String? = db.rawQuery(sql, a).use { if (it.moveToFirst()) it.getString(0) else null }
    private fun value(c: Cursor, n: Int): Any? = when (c.getType(n)) { Cursor.FIELD_TYPE_NULL -> null; Cursor.FIELD_TYPE_INTEGER -> c.getLong(n); Cursor.FIELD_TYPE_FLOAT -> c.getDouble(n); else -> c.getString(n) }
    private fun where(k: Kind) = k.keys.joinToString(" AND ") { "$it=?" }
    private fun row(k: Kind, key: String): Map<String, Any?>? { val cols = k.cols.joinToString(",") { if (it == "pos") "(SELECT pos FROM place WHERE place.page=page.id)" else it }
        return db.rawQuery("SELECT $cols FROM ${k.table} WHERE ${where(k)}", key.split(GAP).toTypedArray()).use { c -> if (!c.moveToFirst()) null else k.cols.indices.associate { k.cols[it] to value(c, it) } } }
    private fun known(t: String, k: String): String? = one("SELECT v FROM known WHERE t=? AND k=?", t, k)
    private fun know(t: String, k: String, v: String) = db.execSQL("INSERT OR REPLACE INTO known VALUES(?,?,?)", arrayOf(t, k, v))
    private fun dirty(t: String, k: String) = one("SELECT 1 FROM drift WHERE t=? AND k=?", t, k) != null

    /** How a note stands here: null unknown, or its "deleted". */
    private val states = HashMap<String, Int?>()
    private fun state(n: String) = states.getOrPut(n) { one("SELECT deleted FROM note WHERE id=?", n)?.toInt() }
    private val sharings = HashMap<String, Boolean>()
    /** Pages and ink of a shared note travel another way. */
    private fun shared(n: String) = sharings.getOrPut(n) { one("SELECT 1 FROM share WHERE note=? AND state<2", n) != null }
    /** A PDF that is only being read, or a shared note whose pages haven't come: they wait. */
    private fun held(n: String) = state(n) == Store.DRAFT || state(n) == Store.COMING

    // ---------------------------------------------------------------- out

    private var size = 0; private var count = 0
    private lateinit var out: java.io.Writer
    private fun write(j: JSONObject) { val s = j.toString(); out.write(s); out.write("\n"); size += s.length; count++ }
    private fun line(t: String, k: String) = JSONObject().put("t", t).put("k", k)

    /** Puts what has changed into a file, and notes it down as known. True when there is more. */
    fun pack(into: File, thumbs: Long): Boolean {
        db.execSQL("UPDATE drive SET n=n+1"); val n = one("SELECT n FROM drive")!!.toLong(); val stamp = "%09d".format(n) + device(db); val file = File(into, "part-$stamp"); var more = false
        try {
            out = GZIPOutputStream(file.outputStream().buffered()).bufferedWriter(); out.use { write(JSONObject().put("ver", 1)); count = 0
                for (k in kinds) { if (size > ROOM) { more = true; break }; when (k.table) { PAGE -> pages(k, stamp); ITEM -> if (ink(stamp)) { more = true; break }; else -> if (rows(k, stamp)) { more = true; break } } }
                if (!more) more = looks(stamp, thumbs) }
            if (count == 0) { file.delete(); db.execSQL("UPDATE drive SET n=n-1") } else check(file.renameTo(File(into, "c-$stamp-${odd()}")))
        } catch (e: Exception) { file.delete(); throw e }
        return more && count > 0 }

    private fun rows(k: Kind, stamp: String): Boolean {
        for (key in db.rawQuery("SELECT k FROM drift WHERE t=?", arrayOf(k.table)).all { it.getString(0) }) { if (size > ROOM) return true
            val r = row(k, key); val was = known(k.table, key)
            if (k.table == NOTE && r != null) { if (held(key)) continue; if (state(key) == 2) { if (was != null && !was.contains("\"dead\"")) { write(line(NOTE, key).put("v", JSONObject().put("deleted", 2))); know(NOTE, key, JSONObject(was).put("dead", stamp).toString()) }; done(NOTE, key); continue } }
            if (k.table == SHARE) { val note = r?.get("note") as String?; if (note != null && held(note)) continue; if (note != null && state(note) == 2) { done(SHARE, key); continue }
                // The first to say which note shows a shared book is right, so this is said only once.
                if (r != null && was == null) { write(line(SHARE, key).put("v", json(r))); know(SHARE, key, stamp) }; done(SHARE, key); continue }
            if (k.note && r != null) { val note = (r["note"] ?: key.split(GAP)[k.keys.indexOf("note").coerceAtLeast(0)]) as String; if (held(note)) continue }
            send(k, key, r, was, stamp); done(k.table, key) }
        return false }
    private fun done(t: String, k: String) = db.execSQL("DELETE FROM drift WHERE t=? AND k=?", arrayOf(t, k))
    private fun json(m: Map<String, Any?>) = JSONObject().apply { for ((a, b) in m) put(a, b ?: JSONObject.NULL) }
    /** Only values that differ from what everybody knows are sent. */
    private fun send(k: Kind, key: String, r: Map<String, Any?>?, was: String?, stamp: String) { val w = was?.let(::JSONObject) ?: JSONObject()
        if (r == null) { if (was != null && !w.has("g")) { write(line(k.table, key).put("g", 1)); know(k.table, key, JSONObject().put("g", stamp).toString()) }; return }
        if (w.has("g")) w.remove("g"); val v = JSONObject(); for ((c, x) in r) { val p = print(x); if (w.optString(c).substringAfter('|') != p) { v.put(c, x ?: JSONObject.NULL); w.put(c, "$stamp|$p") } }
        if (v.length() > 0) { write(line(k.table, key).put("v", v)); know(k.table, key, w.toString()) } }

    private fun pages(k: Kind, stamp: String) { val keys = db.rawQuery("SELECT k, (SELECT note FROM page WHERE id=k) FROM drift WHERE t='$PAGE'", null).all { it.getString(0) to it.getString(1) }
        for ((note, l) in keys.groupBy { it.second }) { if (note != null && held(note)) continue
            if (note != null && state(note) != null && state(note) != 2 && !shared(note)) {
                // Places in the order are numbers with room between them, so that a new page changes none of the others.
                val ids = db.rawQuery("SELECT id FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(note)).all { it.getString(0) }; val old = db.rawQuery("SELECT page,pos FROM place WHERE page IN (SELECT id FROM page WHERE note=?)", arrayOf(note)).all { it.getString(0) to it.getDouble(1) }.toMap()
                val new = Order.assign(ids, old); for ((id, pos) in new) if (old[id] != pos) db.execSQL("INSERT OR REPLACE INTO place VALUES(?,?)", arrayOf<Any>(id, pos))
                for (id in ids) send(k, id, row(k, id), known(PAGE, id), stamp)
                for ((id, _) in l) if (id !in new) { val was = known(PAGE, id) ?: continue; val w = JSONObject(was); val p = print(1L); if (w.optString("deleted").substringAfter('|') != p) { write(line(PAGE, id).put("v", JSONObject().put("note", note).put("deleted", 1))); know(PAGE, id, w.put("deleted", "$stamp|$p").toString()) } } }
            for ((id, _) in l) done(PAGE, id) } }

    /** Ink and other things on pages. They are made, and they are removed, but hardly ever changed: each travels as a whole. */
    private fun ink(stamp: String): Boolean {
        if (one("SELECT 1 FROM drift WHERE t='$ITEM' LIMIT 1") == null) return false
        db.execSQL("DELETE FROM drift WHERE t='$ITEM' AND k NOT IN (SELECT id FROM item WHERE note IN (SELECT id FROM note WHERE deleted!=2) AND note NOT IN (SELECT note FROM share WHERE state<2))")
        while (true) { val l = db.rawQuery("SELECT drift.k, item.note, item.page, item.deleted, item.updated FROM drift JOIN item ON item.id=drift.k JOIN note ON note.id=item.note WHERE drift.t='$ITEM' AND note.deleted NOT IN (${Store.DRAFT},${Store.COMING}) LIMIT 500", null).all { arrayOf(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
            if (l.isEmpty()) return false
            for (r in l) { if (size > ROOM) return true; val id = r[0]!!; val was = known(ITEM, id)
                if (r[3] != "0") { if (was != null && !was.endsWith("!")) { write(line(ITEM, id).put("n", r[1]).put("u", r[4]).put("g", 1)); know(ITEM, id, "$stamp!") } }
                else store.itemOf(db, id)?.let { i -> write(line(ITEM, id).put("n", r[1]).put("p", r[2] ?: "").put("u", r[4]).put("d", Base64.encodeToString(Wire.pack(i), Base64.NO_WRAP))); know(ITEM, id, stamp) }
                done(ITEM, id) } } }

    /** The small pictures of notes in the library, as far as they are newer than [since]. */
    private fun looks(stamp: String, since: Long): Boolean { val all = store.thumb("x").parentFile?.listFiles()?.filter { it.name.endsWith(".png") && it.lastModified() > max(since, 1_000_000_000_000L) } ?: return false
        for (f in all) { val note = f.name.removeSuffix(".png"); if (one("SELECT 1 FROM note WHERE id=? AND deleted<2 AND host IS NULL", note) == null) continue; if (size > ROOM) return true
            val b = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: continue; val s = Bitmap.createScaledBitmap(b, 360, 360 * b.height / b.width.coerceAtLeast(1), true)
            val d = Base64.encodeToString(ByteArrayOutputStream().also { @Suppress("DEPRECATION") s.compress(Bitmap.CompressFormat.WEBP, 72, it) }.toByteArray(), Base64.NO_WRAP); val p = print(d); if (known(THUMB, note)?.substringAfter('|') == p) continue
            write(line(THUMB, note).put("d", d)); know(THUMB, note, "$stamp|$p") }
        return false }

    /** What ought to be in Drive: each file, with its name there when that is known without reading it. */
    fun blobs(): List<Pair<String?, File>> { val out = ArrayList<Pair<String?, File>>()
        for (f in db.rawQuery("SELECT DISTINCT pdf FROM page WHERE deleted=0 AND pdf IS NOT NULL AND note IN (SELECT id FROM note WHERE deleted NOT IN (2,${Store.DRAFT},${Store.COMING}))", null).all { it.getString(0) }) out.add(one("SELECT sha FROM print WHERE file=?", f)?.let { "f-$it" } to Pdfs.file(app, f))
        for (p in pictures(null) + covers()) if (Photos.safe(p)) out.add("p-$p" to Photos.file(p)); return out }
    private fun covers() = db.rawQuery("SELECT cover FROM note WHERE cover IS NOT NULL AND deleted<2", null).all { Covers.of(it.getString(0))?.photo ?: "" }.filter { it.isNotEmpty() }.distinct()
    fun pictures(note: String?): List<String> = db.rawQuery("SELECT DISTINCT substr(text,1,instr(text||'|','|')-1) FROM item WHERE deleted=0 AND (kind&15)=$IMAGE AND " + if (note != null) "note=?" else "note NOT IN (SELECT note FROM share WHERE state<2) AND note IN (SELECT id FROM note WHERE deleted NOT IN (2,${Store.DRAFT}))", if (note != null) arrayOf(note) else null).all { it.getString(0) }

    // ---------------------------------------------------------------- in

    class Taken(val news: List<Store.News>, val purged: List<String>, val covers: List<String>, val shared: Boolean)
    private val purged = ArrayList<String>(); private val photos = ArrayList<String>(); private var joined = false
    private val added = HashMap<String, ArrayList<Item>>(); private val gone = HashMap<String, HashSet<String>>(); private val moved = HashSet<String>()

    /** Reads one package of another device. Nothing it changes here counts as a change of this device. */
    fun take(name: String, f: File): Taken {
        val stamp = stampOf(name); val live = one("SELECT live FROM drive"); db.execSQL("UPDATE drive SET live=0"); var known = true
        lines(f) { j -> if (j.has("ver")) { if (j.getInt("ver") > 1) known = false; return@lines }; if (!known) return@lines; one(j, j.optString("s", stamp)) }
        // Made by a newer version of the app: it is read once this device has that version too.
        if (!known) { db.execSQL("UPDATE drive SET live=?", arrayOf(live)); return Taken(emptyList(), emptyList(), emptyList(), false) }
        for (n in moved) db.rawQuery("SELECT page.id FROM page LEFT JOIN place ON place.page=page.id WHERE note=? AND deleted=0 ORDER BY pos, page.id", arrayOf(n)).all { it.getString(0) }.forEachIndexed { k, id -> db.execSQL("UPDATE page SET ord=? WHERE id=?", arrayOf<Any>(k, id)) }
        db.execSQL("INSERT OR REPLACE INTO got VALUES(?,'',0)", arrayOf(name)); db.execSQL("UPDATE drive SET live=?", arrayOf(live))
        return Taken((moved + added.keys + gone.keys).distinct().map { n -> Store.News(n, if (n in moved) store.pagesOf(db, n) else null, added[n] ?: emptyList(), gone[n] ?: emptySet()) }, purged, photos, joined) }

    private fun one(j: JSONObject, stamp: String) { val t = j.getString("t"); val k = j.getString("k")
        when (t) { ITEM -> item(j, k, stamp); SHARE -> share(j, k, stamp)
            THUMB -> if (one("SELECT 1 FROM note WHERE id=?", k) != null && (known(THUMB, k) ?: "") < stamp && runCatching { UUID.fromString(k) }.isSuccess) { val d = j.getString("d"); know(THUMB, k, "$stamp|${print(d)}"); val to = store.thumb(k); val tmp = File(to.path + ".tmp"); tmp.writeBytes(Base64.decode(d, Base64.DEFAULT)); tmp.renameTo(to)
                // An old date marks it as somebody else's picture, so that it isn't sent back. It still differs each time.
                to.setLastModified(stamp.take(9).toLong() * 1000) }
            else -> byName[t]?.let { kind -> generic(kind, j, k, stamp) } } }

    private fun generic(k: Kind, j: JSONObject, key: String, stamp: String) { val t = k.table; val v = j.optJSONObject("v")
        if (t == NOTE) { val s = state(key); if (s == 2) return
            // Thrown away for good on one device means so on all of them, whatever else has happened.
            if (v?.optInt("deleted") == 2) { if (key == front) throw Drift.Busy(); if (s == null) db.execSQL("INSERT INTO note(id,title,deleted) VALUES(?,'',2)", arrayOf(key)) else purged.add(key); states[key] = 2; know(NOTE, key, JSONObject().put("dead", stamp).toString()); return } }
        val r = row(k, key); val w = known(t, key)?.let(::JSONObject) ?: JSONObject()
        val note = if (!k.note) null else (v?.opt("note") ?: r?.get("note") ?: if ("note" in k.keys) key.split(GAP)[k.keys.indexOf("note")] else null) as? String
        if (note != null && (state(note) == 2 || t == PAGE && shared(note))) return
        val mine = dirty(t, key); val end = w.optString("g")
        if (v == null) { if (end >= stamp) return; if (mine && r != null) { know(t, key, JSONObject().put("g", stamp).toString()); return }; db.execSQL("DELETE FROM $t WHERE ${where(k)}", key.split(GAP).toTypedArray()); know(t, key, JSONObject().put("g", stamp).toString()); return }
        if (end.isNotEmpty() && end >= stamp) return; w.remove("g"); val set = LinkedHashMap<String, Any?>()
        for (c in k.cols) { if (!v.has(c)) continue; val was = w.optString(c); if (was.isNotEmpty() && was.substringBefore('|') >= stamp) continue; val x = v.get(c).takeIf { it != JSONObject.NULL }
            // Changed here as well and not sent yet: that comes later, and so it stays.
            val stays = mine && (r == null || print(r[c]) != was.substringAfter('|', "")); w.put(c, "$stamp|${print(x)}"); if (!stays) set[c] = x }
        know(t, key, w.toString()); // Deleted here in the meantime: that goes out next.
        if (mine && r == null) return; if (set.isEmpty() && r != null) return
        val pos = set.remove("pos"); val now = System.currentTimeMillis()
        if (r != null) { if (set.isNotEmpty()) db.execSQL("UPDATE $t SET ${set.keys.joinToString(",") { "$it=?" }} WHERE ${where(k)}", (set.values + key.split(GAP)).toTypedArray()) }
        else { val more = if (t == PAGE) mapOf<String, Any?>("ord" to 1_000_000, "h" to A4_H, "paper" to Papers.DOTS, "tint" to -1, "pdfpage" to 0, "deleted" to 0, "mm" to A4_MM, "grow" to 0, "updated" to now) else if (t == "folder") mapOf<String, Any?>("deleted" to 0, "updated" to now) else emptyMap(); val all = more + set
            db.execSQL("INSERT INTO $t(${(k.keys + all.keys).joinToString(",")}) VALUES(${(k.keys + all.keys).joinToString(",") { "?" }})", (key.split(GAP) + all.values).toTypedArray()) }
        if (t == PAGE) { if (pos != null) db.execSQL("INSERT OR REPLACE INTO place VALUES(?,?)", arrayOf(key, pos)); note?.let { moved.add(it) } }
        if (t == NOTE) { states.remove(key); (set["cover"] as? String)?.let { c -> Covers.of(c)?.photo?.takeIf { it.isNotEmpty() }?.let(photos::add) } } }

    private fun item(j: JSONObject, id: String, stamp: String) { val note = j.getString("n"); if (state(note) == 2 || shared(note)) return; val was = known(ITEM, id); if (was != null && was.removeSuffix("!") >= stamp) return
        val end = j.has("g"); know(ITEM, id, if (end) "$stamp!" else stamp); if (dirty(ITEM, id)) return; val here = one("SELECT deleted FROM item WHERE id=?", id); val at = j.optString("u").toLongOrNull() ?: System.currentTimeMillis()
        if (end) { if (here == "0") { db.execSQL("UPDATE item SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(at, id)); gone.getOrPut(note) { HashSet() }.add(id); added[note]?.removeAll { it.id == id } }; return }
        val i = Wire.open(id, j.getString("p").ifEmpty { null }, Base64.decode(j.getString("d"), Base64.DEFAULT)) ?: return
        if (here == "0") { gone.getOrPut(note) { HashSet() }.add(id); added[note]?.removeAll { it.id == id } }
        store.putItem(db, note, i, at); if (note == front) added.getOrPut(note) { ArrayList() }.add(i) }

    /** Another device says which note shows a shared book. If it is a different one here, both become one, under the name that was given first. */
    private fun share(j: JSONObject, book: String, stamp: String) { val v = j.optJSONObject("v") ?: return; val note = v.getString("note"); val mine = one("SELECT note FROM share WHERE book=?", book); val was = known(SHARE, book)
        if (state(note) == 2) return
        if (mine == null) { if (one("SELECT 1 FROM share WHERE note=?", note) == null) { db.execSQL("INSERT INTO share VALUES(?,?,?,?,?,0,1)", arrayOf<Any>(note, book, v.getString("who"), v.getString("owner"), v.getInt("free"))); sharings.remove(note); joined = true }; know(SHARE, book, stamp); done(SHARE, book); return }
        if (mine == note) { if (was == null || stamp < was) know(SHARE, book, stamp); done(SHARE, book); return }
        if (was != null && was < stamp) { bury(note); return }
        if (mine == front || note == front) throw Drift.Busy(); rename(mine, note); know(SHARE, book, stamp); done(SHARE, book); joined = true }
    /** A second note for the same shared book is no note of its own. */
    private fun bury(note: String) { if (state(note) == null) db.execSQL("INSERT INTO note(id,title,deleted) VALUES(?,'',2)", arrayOf(note)) else { db.execSQL("UPDATE note SET deleted=2, title='' WHERE id=?", arrayOf(note)); purged.add(note) }; states[note] = 2; know(NOTE, note, JSONObject().put("dead", "0").toString()) }
    private fun rename(a: String, b: String) {
        db.execSQL("DELETE FROM share WHERE note=?", arrayOf(b)); db.execSQL("UPDATE share SET note=?, seq=0, state=CASE state WHEN 2 THEN 2 ELSE 1 END WHERE note=?", arrayOf(b, a))
        for (t in listOf(PAGE, ITEM, "sound", "maths", "course", "leaf", "ses", "ask", "paper", "guide", "card", "sign", "spot", "veil", "tag", "queue", "fresh", "reach", "stop")) { db.execSQL("UPDATE OR REPLACE $t SET note=? WHERE note=?", arrayOf(b, a)) }
        db.execSQL("UPDATE note SET host=? WHERE host=?", arrayOf(b, a)); db.execSQL("UPDATE OR REPLACE seen SET src=replace(src,?,?) WHERE src LIKE 'ink:'||?||'%' OR src LIKE 'say:'||?||'%'", arrayOf(a, b, a, a))
        if (state(b) == null) { db.execSQL("UPDATE note SET id=? WHERE id=?", arrayOf(b, a)); db.execSQL("UPDATE known SET k=? WHERE t='$NOTE' AND k=?", arrayOf(b, a)) } else { db.execSQL("UPDATE note SET deleted=0 WHERE id=? AND deleted=${Store.COMING}", arrayOf(b)); db.execSQL("DELETE FROM note WHERE id=?", arrayOf(a)) }
        db.execSQL("INSERT INTO note(id,title,deleted) VALUES(?,'',2)", arrayOf(a)); if (!store.thumb(b).exists()) store.thumb(a).renameTo(store.thumb(b)); states.clear(); sharings.clear()
        db.execSQL("INSERT OR IGNORE INTO drift VALUES('$NOTE',?)", arrayOf(b)); for (k in kinds) if (k.note && k.table != PAGE && k.table != ITEM && k.table != SHARE) db.execSQL("INSERT OR IGNORE INTO drift SELECT '${k.table}', ${k.keys.joinToString("||char(31)||")} FROM ${k.table} WHERE note=?", arrayOf(b)) }

    private val ROOM = 2_500_000
}
