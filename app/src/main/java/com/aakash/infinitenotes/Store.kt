package com.aakash.infinitenotes

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import com.aakash.infinitenotes.core.*
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

const val INFINITE = 0
const val PAGED = 1

class NoteInfo(val id: String, val title: String, val folder: String?, val kind: Int, val updated: Long, val created: Long, val fav: Boolean, val cover: String? = null, val locked: Boolean = false,
    /** The shared book it shows, and whether its PDF is still missing here. */
    val book: String? = null, val lacks: Boolean = false,
    /** It is in Drive, and its book hasn't been fetched to this device yet. */
    val away: Boolean = false)
class FolderInfo(val id: String, val name: String, val count: Int, val color: Int, val parent: String?)
class Counts(val all: Int, val locked: Int, val imported: Int, val trash: Int, val folders: List<FolderInfo>)

/** What the library is showing. */
sealed class Where {
    object All : Where()
    object Locked : Where()
    object Imported : Where()
    object Trash : Where()
    object Folders : Where()
    class In(val folder: FolderInfo) : Where()
    class Search(val text: String) : Where()
}
enum class Sort(val label: String, val sql: String) {
    MODIFIED("Date modified", "updated DESC"), CREATED("Date created", "created DESC"), TITLE("Title", "title COLLATE NOCASE")
}
/** Everything about a note except its ink. */
class NoteHead(val kind: Int, val paper: Int, val tint: Int, val camera: Camera?, val pages: List<Page>, val view: Int = DOWN, /** 0 one's own, 1 shared and everybody changes only what he made, 2 shared and free. */ val shared: Int = 0)

/**
 * Saves each change the moment it happens, off the main thread and in order.
 * Nothing is really removed, only marked as deleted: undo stays cheap and sync can pass deletions on.
 */
class Store private constructor(private val context: Context) : SQLiteOpenHelper(context, "notes.db", null, VERSION) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    init { Photos.begin(context) }

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE note(id TEXT PRIMARY KEY, x TEXT, y TEXT, scale REAL)")
        db.execSQL("CREATE TABLE item(id TEXT PRIMARY KEY, note TEXT, x TEXT, y TEXT, scale REAL, z REAL," +
            " kind INTEGER, color INTEGER, width REAL, pts BLOB, deleted INTEGER, updated INTEGER)")
        db.execSQL("CREATE INDEX item_note ON item(note, deleted, z)")
        onUpgrade(db, 1, VERSION)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { var later: () -> Unit = {}
        val now = System.currentTimeMillis()
        if (old < 2) {
            for (c in listOf("title TEXT NOT NULL DEFAULT ''", "folder TEXT", "kind INTEGER NOT NULL DEFAULT 0",
                "paper INTEGER NOT NULL DEFAULT ${Papers.DOTS}", "tint INTEGER NOT NULL DEFAULT -1",
                "created INTEGER NOT NULL DEFAULT 0", "updated INTEGER NOT NULL DEFAULT 0", "deleted INTEGER NOT NULL DEFAULT 0"))
                db.execSQL("ALTER TABLE note ADD COLUMN $c")
            db.execSQL("ALTER TABLE item ADD COLUMN page TEXT")
            db.execSQL("CREATE TABLE page(id TEXT PRIMARY KEY, note TEXT, ord INTEGER, h REAL, paper INTEGER, tint INTEGER," +
                " pdf TEXT, pdfpage INTEGER, deleted INTEGER, updated INTEGER)")
            db.execSQL("CREATE TABLE folder(id TEXT PRIMARY KEY, parent TEXT, name TEXT, deleted INTEGER, updated INTEGER)")
            // Ink from the first version belonged to one unnamed page: make it a proper note.
            db.execSQL("INSERT OR IGNORE INTO note(id) SELECT DISTINCT note FROM item")
            db.execSQL("UPDATE note SET title='First mind map', created=$now, updated=$now")
        }
        if (old < 3) {
            db.execSQL("ALTER TABLE folder ADD COLUMN color INTEGER NOT NULL DEFAULT ${Ui.FOLDERS[0]}")
            db.execSQL("ALTER TABLE note ADD COLUMN fav INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE note ADD COLUMN imported INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE note SET imported=created WHERE id IN (SELECT note FROM page WHERE pdf IS NOT NULL)")
        }
        if (old < 4) db.execSQL("ALTER TABLE item ADD COLUMN text TEXT")
        if (old < 5) db.execSQL("ALTER TABLE note ADD COLUMN cover TEXT")
        if (old < 6) { db.execSQL("ALTER TABLE note ADD COLUMN view INTEGER NOT NULL DEFAULT 0"); db.execSQL("ALTER TABLE page ADD COLUMN mm REAL NOT NULL DEFAULT 210") }
        if (old < 7) db.execSQL("ALTER TABLE page ADD COLUMN grow INTEGER NOT NULL DEFAULT 0")
        // What is printed on PDF pages and pictures, and where each line of it is.
        if (old < 8) db.execSQL("CREATE TABLE seen(src TEXT PRIMARY KEY, text TEXT, spots TEXT)")
        // Handwriting is read too, again whenever its page changed: [made] is the newest change that has been read.
        if (old < 9) { db.execSQL("ALTER TABLE seen ADD COLUMN made INTEGER NOT NULL DEFAULT 0"); db.execSQL("UPDATE seen SET text=lower(text)"); db.execSQL("CREATE INDEX item_fresh ON item(note, page, updated)") }
        if (old < 10) {
            db.execSQL("ALTER TABLE item ADD COLUMN born INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE TABLE sound(id TEXT PRIMARY KEY, note TEXT, title TEXT, began INTEGER, length INTEGER, parts TEXT, live INTEGER, names TEXT, said INTEGER, deleted INTEGER, updated INTEGER)")
            db.execSQL("CREATE TABLE speech(sound TEXT, at INTEGER, till INTEGER, says TEXT, PRIMARY KEY(sound, at))")
        }
        if (old < 11) {
            db.execSQL("ALTER TABLE note ADD COLUMN locked INTEGER NOT NULL DEFAULT 0"); db.execSQL("ALTER TABLE sound ADD COLUMN notes INTEGER NOT NULL DEFAULT 0")
            // Notes of a lecture: those made in class (done=0) and the finished ones, and the photos taken for them.
            db.execSQL("CREATE TABLE lesson(sound TEXT, done INTEGER, till INTEGER, title TEXT, text TEXT, PRIMARY KEY(sound, done))")
            db.execSQL("CREATE TABLE shot(sound TEXT, n INTEGER, at INTEGER, file TEXT, used INTEGER, PRIMARY KEY(sound, n))")
        }
        if (old < 12) {
            // Finished notes go into the note by themselves, once. Those from before stay where they are.
            db.execSQL("ALTER TABLE sound ADD COLUMN placed INTEGER NOT NULL DEFAULT 0"); db.execSQL("UPDATE sound SET placed=1 WHERE id IN (SELECT sound FROM lesson WHERE done=1)")
            db.execSQL("CREATE TABLE placing(sound TEXT, pages TEXT, items TEXT, spot TEXT)")
        }
        // The problems found on a page, and what was worked out about them.
        if (old < 13) db.execSQL("CREATE TABLE maths(page TEXT PRIMARY KEY, note TEXT, text TEXT)")
        if (old < 14) {
            // AI notes are a note of their own that belongs to another one, its [host], and is never listed beside it.
            db.execSQL("ALTER TABLE note ADD COLUMN host TEXT"); db.execSQL("CREATE INDEX note_host ON note(host)")
            db.execSQL("CREATE TABLE course(note TEXT PRIMARY KEY, ai TEXT, auto INTEGER, run INTEGER, done INTEGER)")
            // What each page or lecture says and its session (null: not sorted yet, 0: none), and the sessions written from them.
            db.execSQL("CREATE TABLE leaf(page TEXT PRIMARY KEY, note TEXT, made INTEGER, text TEXT, ses INTEGER)"); db.execSQL("CREATE INDEX leaf_note ON leaf(note)")
            db.execSQL("CREATE TABLE ses(note TEXT, n INTEGER, title TEXT, text TEXT, sum TEXT, made INTEGER, pages TEXT, items TEXT, links TEXT, leaves TEXT, PRIMARY KEY(note,n))")
            db.execSQL("CREATE TABLE file(id TEXT PRIMARY KEY, name TEXT)")
        }
        if (old < 16) {
            // Quizzes and exams as they were left or handed in (state 0, 1), and checked assignments (2). Old papers and other files that guide the questions.
            db.execSQL("CREATE TABLE IF NOT EXISTS paper(id TEXT PRIMARY KEY, note TEXT, made INTEGER, state INTEGER, text TEXT)"); db.execSQL("CREATE TABLE IF NOT EXISTS guide(id TEXT PRIMARY KEY, note TEXT, name TEXT, made INTEGER, text TEXT)")
        }
        if (old < 15) {
            // Sessions stand in the order of [rank]. mark: 1 a guest's, 2 only a guess, 4 settled by hand. What the outline plans is null until it has been looked for.
            db.execSQL("ALTER TABLE ses ADD COLUMN rank REAL"); db.execSQL("UPDATE ses SET rank=n"); db.execSQL("ALTER TABLE ses ADD COLUMN mark INTEGER NOT NULL DEFAULT 0"); db.execSQL("ALTER TABLE course ADD COLUMN plan TEXT")
            // Questions about a course, and how each was answered, 0 to 1.
            db.execSQL("CREATE TABLE ask(id TEXT PRIMARY KEY, note TEXT, ses INTEGER, topic TEXT, text TEXT, made INTEGER, off INTEGER NOT NULL DEFAULT 0)"); db.execSQL("CREATE INDEX ask_note ON ask(note)")
            db.execSQL("CREATE TABLE reply(ask TEXT, at INTEGER, score REAL)"); db.execSQL("CREATE INDEX reply_ask ON reply(ask)")
        }
        if (old < 19) {
            db.execSQL("ALTER TABLE item ADD COLUMN hand TEXT")
            db.execSQL("CREATE TABLE queue(n INTEGER PRIMARY KEY AUTOINCREMENT, note TEXT, what INTEGER, id TEXT, UNIQUE(note, what, id))")
            db.execSQL("CREATE TABLE place(page TEXT PRIMARY KEY, pos REAL)"); db.execSQL("CREATE TABLE print(file TEXT PRIMARY KEY, sha TEXT)")
        }
        if (old < 20) {
            // Shared notes. share: how far the server's changes have been read, and whether its PDF is missing (state 0), all is here (1), or the note was thrown away on this device (2). free: everybody may change everything.
            // queue: what has changed here and is not on the server yet. place: numbers that put pages in order on every device. print: fingerprints of PDFs.
            db.execSQL("DROP TABLE IF EXISTS share"); db.execSQL("DELETE FROM queue")
            db.execSQL("CREATE TABLE share(note TEXT PRIMARY KEY, book TEXT UNIQUE, who TEXT, owner TEXT, free INTEGER, seq INTEGER, state INTEGER)")
        }
        if (old < 21) {
            // fresh: what others have made and nobody here has seen yet. reach: the furthest page of a shared note that was ever looked at.
            db.execSQL("CREATE TABLE fresh(item TEXT PRIMARY KEY, note TEXT)"); db.execSQL("CREATE TABLE reach(note TEXT PRIMARY KEY, page INTEGER)")
            if (old == 20) db.execSQL("INSERT INTO reach SELECT note, 0 FROM share")
        }
        // Where two people last read together. The higher number is the newer place.
        if (old < 22) db.execSQL("CREATE TABLE stop(note TEXT PRIMARY KEY, page TEXT, y REAL, rev INTEGER)")
        // Notes on all of one's own devices: what has changed, and what is known of it elsewhere. Made last, when every table is there.
        if (old < 23) later = { Ledger.make(db) }
        if (old < 18) db.execSQL("CREATE TABLE tag(note TEXT, tag TEXT COLLATE NOCASE, made INTEGER, PRIMARY KEY(note,tag))")
        if (old < 17) {
            // What he answered. Flashcards with their dates. Signs: what cards and covered words say about a topic. Weak spots that were found (state 1: repaired). Words to cover on AI notes.
            db.execSQL("ALTER TABLE reply ADD COLUMN his TEXT")
            db.execSQL("CREATE TABLE card(id TEXT PRIMARY KEY, note TEXT, ses INTEGER, topic TEXT, front TEXT, back TEXT, link TEXT, made INTEGER, off INTEGER NOT NULL DEFAULT 0, s REAL, d REAL, reps INTEGER, lapses INTEGER, last INTEGER, due INTEGER)"); db.execSQL("CREATE INDEX card_note ON card(note)")
            db.execSQL("CREATE TABLE sign(note TEXT, ses INTEGER, topic TEXT, at INTEGER, score REAL, weight REAL, about TEXT)"); db.execSQL("CREATE INDEX sign_note ON sign(note)")
            db.execSQL("CREATE TABLE spot(id TEXT PRIMARY KEY, note TEXT, ses INTEGER, topic TEXT, his TEXT, good TEXT, made INTEGER, state INTEGER)"); db.execSQL("CREATE TABLE veil(note TEXT, ses INTEGER, sum TEXT, text TEXT, PRIMARY KEY(note, ses))")
        }
        later()
    }

    private fun <T> ask(work: (SQLiteDatabase) -> T, done: (T) -> Unit) = io.execute { val r = work(writableDatabase); main.post { done(r) } }
    private fun <T> Cursor.all(f: (Cursor) -> T): List<T> = use { val l = ArrayList<T>(); while (moveToNext()) l.add(f(this)); l }
    private fun run(sql: String, vararg a: Any?) = io.execute { writableDatabase.execSQL(sql, a) }
    fun background(f: () -> Unit) = io.execute(f)
    fun maths(page: String, done: (String?) -> Unit) = ask({ db -> db.rawQuery("SELECT text FROM maths WHERE page=?", arrayOf(page)).use { if (it.moveToFirst()) it.getString(0) else null } }, done)
    fun putMaths(page: String, note: String, text: String) = run("INSERT OR REPLACE INTO maths VALUES(?,?,?)", page, note, text)

    // ---------------------------------------------------------------- library

    private val folderSql = "SELECT id,name,(SELECT COUNT(*) FROM note WHERE folder=folder.id AND deleted=0 AND host IS NULL),color,parent FROM folder WHERE deleted=0"
    private fun folder(c: Cursor) = FolderInfo(c.getString(0), c.getString(1), c.getInt(2), c.getInt(3), c.getString(4))

    fun library(where: Where, sort: Sort, favFirst: Boolean, done: (List<FolderInfo>, List<NoteInfo>) -> Unit) = ask({ db ->
        val parent = when (where) { is Where.Folders -> ""; is Where.In -> where.folder.id; else -> null }
        val folders = if (parent == null) emptyList() else
            db.rawQuery("$folderSql AND IFNULL(parent,'')=? ORDER BY name COLLATE NOCASE", arrayOf(parent)).all(::folder)
        var args = emptyArray<String>()
        val filter = when (where) {
            is Where.All -> "deleted=0"
            is Where.Locked -> "deleted=0 AND locked=1"
            is Where.Imported -> "deleted=0 AND imported>0"
            is Where.Trash -> "deleted=1"
            // Notes that are in no folder, or whose folder is gone, live beside the folders.
            is Where.Folders -> "deleted=0 AND IFNULL(folder,'') NOT IN (SELECT id FROM folder WHERE deleted=0)"
            is Where.In -> { args = arrayOf(where.folder.id); "deleted=0 AND folder=?" }
            is Where.Search -> {
                val words = Words.of(where.text).ifEmpty { listOf(where.text.lowercase()) }
                fun all(column: String) = words.joinToString(" AND ", "(", ")") { "instr($column,?)>0" }
                val ink = if (where.text.isBlank()) emptyList() else (inked(db, "ink:%") + inked(db, "say:%")).filter { Words.all(it.second, words) }.map { it.first.split(':')[1] }.distinct().take(400)
                // "#exam" looks only for the tag.
                if (where.text.startsWith("#")) { args = arrayOf(where.text.drop(1).trim() + "%"); "deleted=0 AND id IN (SELECT note FROM tag WHERE tag LIKE ?)" } else {
                args = Array(words.size * 5) { words[it % words.size] } + ink
                "deleted=0 AND (${all("lower(title)")} OR id IN (SELECT note FROM tag WHERE ${all("lower(tag)")}) OR locked=0 AND (id IN (SELECT note FROM item WHERE deleted=0 AND (kind&15) IN ($TEXT,$TABLE) AND ${all("lower(text)")})" +
                    " OR id IN (SELECT note FROM page WHERE deleted=0 AND pdf IS NOT NULL AND pdf||'#'||pdfpage IN (SELECT src FROM seen WHERE ${all("text")}))" +
                    " OR id IN (SELECT note FROM item WHERE deleted=0 AND (kind&15)=$IMAGE AND $shot IN (SELECT src FROM seen WHERE ${all("seen.text")}))" +
                    " OR id IN (${ink.joinToString(",") { "?" }})))" }
            }
        }
        val order = (if (favFirst) "fav DESC," else "") + if (where is Where.Imported) "imported DESC" else sort.sql
        // What is found in AI notes is shown as the note they belong to.
        val mine = if (where is Where.Search) "id IN (SELECT IFNULL(host,id) FROM note WHERE $filter) AND deleted=0" else "$filter AND host IS NULL"
        val far = if (!Drift.on(context)) emptySet() else { val here = Pdfs.file(context, "x").parentFile?.list()?.toHashSet() ?: emptySet<String>(); db.rawQuery("SELECT DISTINCT note,pdf FROM page WHERE deleted=0 AND pdf IS NOT NULL", null).all { it.getString(0) to it.getString(1) }.filter { "${it.second}.pdf" !in here }.mapTo(HashSet()) { it.first } }
        folders to db.rawQuery("SELECT id,title,folder,kind,updated,created,fav,cover,locked,(SELECT book FROM share WHERE note=note.id),(SELECT state FROM share WHERE note=note.id) FROM note WHERE $mine ORDER BY $order", args)
            .all { NoteInfo(it.getString(0), it.getString(1), it.getString(2), it.getInt(3), it.getLong(4), it.getLong(5), it.getInt(6) == 1, it.getString(7), it.getInt(8) == 1, it.getString(9), !it.isNull(10) && it.getInt(10) == 0, it.getString(0) in far) }
    }) { (f, n) -> done(f, n) }

    /** Tags of a note, and all there are, the most used first. */
    fun tags(note: String, done: (List<String>, List<String>) -> Unit) = ask({ db -> db.rawQuery("SELECT tag FROM tag WHERE note=? ORDER BY made", arrayOf(note)).all { it.getString(0) } to db.rawQuery("SELECT tag FROM tag WHERE note IN (SELECT id FROM note WHERE deleted=0) GROUP BY tag ORDER BY COUNT(*) DESC, MAX(made) DESC", null).all { it.getString(0) } }) { (a, b) -> done(a, b) }
    fun setTags(note: String, l: List<String>) = io.execute { val db = writableDatabase; db.beginTransaction(); try { db.execSQL("DELETE FROM tag WHERE note=?", arrayOf(note)); l.forEachIndexed { n, t -> db.execSQL("INSERT OR IGNORE INTO tag VALUES(?,?,?)", arrayOf<Any>(note, t, System.currentTimeMillis() + n)) }; db.setTransactionSuccessful() } finally { db.endTransaction() } }

    // ---------------------------------------------------------------- what scans and pictures say

    /** The file a picture item shows. */
    private val shot = "substr(text,1,instr(text||'|','|')-1)"

    /** The next PDF page ("file#number") or picture nobody has read yet, newest first. Runs on the thread that asks. */
    fun unread(note: String? = null): String? { val mine = if (note == null) "" else " AND note=?"; return writableDatabase.rawQuery("SELECT pdf||'#'||pdfpage AS src, updated AS at FROM page WHERE deleted=0$mine AND pdf IS NOT NULL AND pdf NOT LIKE '${Styles.MARK}%' AND pdf||'#'||pdfpage NOT IN (SELECT src FROM seen)" +
        " UNION ALL SELECT $shot, updated FROM item WHERE deleted=0$mine AND (kind&15)=$IMAGE AND $shot NOT IN (SELECT src FROM seen) ORDER BY at DESC, src LIMIT 1", if (note == null) null else arrayOf(note, note)).use { if (it.moveToFirst()) it.getString(0) else null } }

    /** What was read on a page before, line by line. */
    fun print(src: String): List<Line>? = writableDatabase.rawQuery("SELECT spots FROM seen WHERE src=?", arrayOf(src)).use { if (it.moveToFirst()) it.getString(0) else null }?.split('\n')?.mapNotNull { l -> val (at, t) = l.split('\t', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null; val r = at.split(',').mapNotNull { it.toFloatOrNull() }; if (r.size == 4) Line(t, android.graphics.RectF(r[0], r[1], r[2], r[3])) else null }
    fun read(src: String, lines: List<Line>, made: Long = 0) = writableDatabase.execSQL("INSERT OR REPLACE INTO seen(src,text,spots,made) VALUES(?,?,?,?)", arrayOf<Any>(src, lines.joinToString(" ") { it.text }.lowercase(),
        lines.joinToString("\n") { l -> (if (l.ink.isEmpty()) "${l.at.left},${l.at.top},${l.at.right},${l.at.bottom}" else "#" + l.ink.joinToString(",")) + "\t" + l.text.replace('\n', ' ') }, made))

    /** Handwriting on one page, or on a note without pages. */
    class Script(val src: String, val made: Long, val page: Page?, val items: List<Item>)

    /** The page written on most recently whose handwriting has changed since it was read. */
    fun unreadInk(): Script? {
        val db = writableDatabase
        val (note, page, made) = db.rawQuery("SELECT note, IFNULL(page,''), MAX(updated) AS m FROM item WHERE note IN (SELECT id FROM note WHERE deleted=0) GROUP BY note, page" +
            " HAVING m > IFNULL((SELECT made FROM seen WHERE src='ink:'||item.note||':'||IFNULL(item.page,'')),0) ORDER BY m DESC LIMIT 1", null).use { if (it.moveToFirst()) Triple(it.getString(0), it.getString(1), it.getLong(2)) else return null }
        val items = db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page FROM item WHERE note=? AND IFNULL(page,'')=? AND deleted=0 AND (kind&15)<$TEXT ORDER BY z", arrayOf(note, page)).all { c ->
            Item(c.getString(0), Big.parse(c.getString(1)), Big.parse(c.getString(2)), c.getDouble(3), c.getDouble(4), c.getInt(5), c.getInt(6), c.getFloat(7), unpack(c.getBlob(8)), c.getString(9)) }
        val on = db.rawQuery("SELECT h FROM page WHERE id=? AND deleted=0", arrayOf(page)).use { if (it.moveToFirst()) Page(page, it.getDouble(0)) else null }
        return Script("ink:$note:$page", made, on, if (page.isEmpty() || on != null) items.filter { !it.kind.high } else emptyList())
    }

    private fun inked(db: SQLiteDatabase, like: String) = db.rawQuery("SELECT src,text,spots FROM seen WHERE src LIKE ? AND text!=''", arrayOf(like)).all { Triple(it.getString(0), it.getString(1), it.getString(2)) }

    /** Where something stands in a note: on a page or in an item, as fractions of its size, or a group of strokes. */
    class Hit(val page: String?, val item: String?, val at: android.graphics.RectF, val ink: Set<String> = emptySet(), val sound: String? = null, val words: List<String> = emptyList())

    fun hits(note: String, text: String, done: (List<Hit>) -> Unit) = ask({ db ->
        val words = Words.of(text).ifEmpty { listOf(text.lowercase()) }; val out = ArrayList<Pair<Double, Hit>>()
        fun spots(s: String, ord: Int, page: String?, item: String?) {
            val all = s.split('\n').mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 } }
            for (n in Words.lines(all.map { it[1] }, words)) { val at = all[n][0]
                if (at.startsWith("#")) out.add(ord + n * 1e-6 to Hit(null, null, android.graphics.RectF(), at.drop(1).split(',').toSet()))
                else at.split(',').map { it.toFloat() }.let { r -> out.add(ord + r[1].toDouble().coerceIn(0.0, .99) to Hit(page, item, android.graphics.RectF(r[0], r[1], r[2], r[3]))) } }
        }
        val has = words.joinToString(" AND ") { "instr(seen.text,?)>0" }; val args = arrayOf(note) + words
        db.rawQuery("SELECT page.id,ord,spots FROM page JOIN seen ON src=pdf||'#'||pdfpage WHERE note=? AND deleted=0 AND $has", args).use { c -> while (c.moveToNext()) spots(c.getString(2), c.getInt(1), c.getString(0), null) }
        val ord = "IFNULL((SELECT ord FROM page WHERE page.id=item.page),0)"
        db.rawQuery("SELECT item.id,$ord,spots FROM item JOIN seen ON src=${shot.replace("text", "item.text")} WHERE note=? AND deleted=0 AND (kind&15)=$IMAGE AND $has", args).use { c -> while (c.moveToNext()) spots(c.getString(2), c.getInt(1), null, c.getString(0)) }
        db.rawQuery("SELECT id,$ord FROM item WHERE note=? AND deleted=0 AND (kind&15)=$TEXT AND ${has.replace("seen.text", "lower(item.text)")}", args).use { c -> while (c.moveToNext()) out.add(c.getInt(1) + .5 to Hit(null, c.getString(0), android.graphics.RectF(0f, 0f, 1f, 1f), words = listOf(text.trim()) + words.sortedByDescending { it.length })) }
        val pages = db.rawQuery("SELECT id,ord FROM page WHERE note=? AND deleted=0", arrayOf(note)).all { it.getString(0) to it.getInt(1) }.toMap()
        for ((src, all, where) in inked(db, "ink:$note:%")) if (Words.all(all, words)) { val page = src.substringAfterLast(':'); if (page.isEmpty()) spots(where, 0, null, null) else pages[page]?.let { spots(where, it, page, null) } }
        // What was said comes after what is written.
        for ((src, all, where) in inked(db, "say:$note:%")) if (Words.all(all, words)) { val l = where.split('\n').mapNotNull { x -> x.split('\t', limit = 2).takeIf { it.size == 2 } }
            for (n in Words.lines(l.map { it[1] }, words)) { val t = l[n][0].substringBefore(',').toFloat(); out.add(1e9 + t to Hit(null, null, android.graphics.RectF(t, 0f, 0f, 0f), sound = src.substringAfterLast(':'))) } }
        out.sortedBy { it.first }.map { it.second }
    }, done)

    // ---------------------------------------------------------------- recordings

    private val soundSql = "SELECT id,note,title,began,length,parts,live,names,said,notes FROM sound WHERE deleted=0"
    private fun sound(c: Cursor) = Sound(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), Sound.unpack(c.getString(5)), c.getInt(6) == 1, c.getString(7), c.getInt(8) == 1, c.getInt(9) == 1)
    fun addSound(s: Sound) = run("INSERT INTO sound(id,note,title,began,length,parts,live,names,said,deleted,updated,notes) VALUES(?,?,?,?,?,?,?,?,0,0,?,?)", s.id, s.note, s.title, s.began, s.length, Sound.pack(s.parts), if (s.live) 1 else 0, s.names, System.currentTimeMillis(), if (s.notes) 1 else 0)
    fun keepSound(id: String, length: Long, parts: List<Pair<Long, Long>>, live: Boolean) = run("UPDATE sound SET length=?, parts=?, live=?, updated=? WHERE id=?", length, Sound.pack(parts), if (live) 1 else 0, System.currentTimeMillis(), id)
    fun nameSound(id: String, title: String) = run("UPDATE sound SET title=? WHERE id=?", title, id)
    fun nameVoices(id: String, names: String) = run("UPDATE sound SET names=? WHERE id=?", names, id)
    fun dropSound(id: String, gone: Boolean) = run("UPDATE sound SET deleted=? WHERE id=?", if (gone) 1 else 0, id)
    fun sounds(note: String, done: (List<Sound>) -> Unit) = ask({ db -> db.rawQuery("$soundSql AND note=? ORDER BY began", arrayOf(note)).all(::sound) }, done)
    fun speech(id: String, done: (List<Talk.Piece>) -> Unit) = ask({ pieces(id) }, done)
    fun oneSound(id: String, done: (Sound?) -> Unit) = ask({ db -> db.rawQuery("$soundSql AND id=?", arrayOf(id)).all(::sound).firstOrNull() }, done)
    fun wantNotes(id: String) = run("UPDATE sound SET notes=1 WHERE id=?", id)
    /** Notes of a lecture as far as they are, how much of the recording they cover, and what it was about. */
    class Taught(val lines: List<Lesson.Line>, val till: Long, val title: String)
    class Shot(val n: Int, val at: Long, val file: String, val used: Boolean)
    /** The notes made in class, the finished ones, and the photos. */
    fun taught(id: String, done: (Taught?, Taught?, List<Shot>) -> Unit) = ask({ Triple(lesson(id, false), lesson(id, true), shots(id)) }) { (a, b, c) -> done(a, b, c) }
    /** Where the notes of a lecture were put: pages made for them, everything on those, and the place to go to. */
    class Placing(val pages: List<String>, val items: Set<String>, val spot: String)
    fun placings(id: String, done: (List<Placing>) -> Unit) = ask({ db -> placings(db, "sound=?", id).map { it.second } }, done)
    private fun placings(db: SQLiteDatabase, which: String, a: String) = db.rawQuery("SELECT sound,pages,items,spot FROM placing WHERE $which ORDER BY rowid", arrayOf(a)).all { c -> val l = { n: Int -> c.getString(n).split(',').filter { it.isNotEmpty() } }; c.getString(0) to Placing(l(1), l(2).toSet(), c.getString(3)) }
    /** The notes of this lecture are in the note now, in place of [old] ones. */
    fun placed(id: String, p: Placing?, old: List<Placing> = emptyList()) = io.execute { val db = writableDatabase; db.execSQL("UPDATE sound SET placed=1 WHERE id=?", arrayOf(id)); for (o in old) db.execSQL("DELETE FROM placing WHERE sound=? AND spot=?", arrayOf(id, o.spot))
        if (p != null) db.execSQL("INSERT INTO placing VALUES(?,?,?,?)", arrayOf(id, p.pages.joinToString(","), p.items.joinToString(","), p.spot)) }
    /** Lectures of a note whose finished notes are not in it yet. */
    fun unplaced(note: String, done: (List<Sound>) -> Unit) = ask({ db -> db.rawQuery("$soundSql AND note=? AND placed=0 AND live=0 AND id IN (SELECT sound FROM lesson WHERE done=1) ORDER BY began", arrayOf(note)).all(::sound) }, done)
    class Lecture(val sound: Sound, val done: Boolean, val placings: List<Placing>)
    /** All lectures of a note, the newest first. */
    fun lectures(note: String, done: (List<Lecture>) -> Unit) = ask({ db -> val have = db.rawQuery("SELECT sound FROM lesson WHERE done=1", null).all { it.getString(0) }.toSet(); val where = placings(db, "sound IN (SELECT id FROM sound WHERE note=?)", note).groupBy({ it.first }, { it.second })
        db.rawQuery("$soundSql AND note=? ORDER BY began DESC", arrayOf(note)).all(::sound).map { Lecture(it, it.id in have, where[it.id] ?: emptyList()) } }, done)
    /** A lecture goes on after a break: what was finished about it is made again later. */
    fun goOn(id: String) = run("UPDATE sound SET live=1, said=0, placed=0 WHERE id=?", id).also { run("DELETE FROM lesson WHERE sound=? AND done=1", id) }
    // These run on the thread that asks.
    /** Finished notes of the lectures before this one, the latest first. */
    fun earlier(s: Sound): List<Pair<Sound, Taught>> = writableDatabase.rawQuery("$soundSql AND note=? AND began<? AND id!=? AND id IN (SELECT sound FROM lesson WHERE done=1) ORDER BY began DESC LIMIT 15", arrayOf(s.note, "${s.began}", s.id)).all(::sound).mapNotNull { x -> lesson(x.id, true)?.takeIf { it.lines.isNotEmpty() }?.let { x to it } }
    /** A piece of what a note says: of a page, or of a lecture, which then has a [tag] of its own. */
    class Part(val page: String?, val text: String, val tag: String? = null)
    /** Everything written, typed, printed and taught in a note. Notes of lectures that stand on its pages are not given twice. */
    fun material(note: String): List<Part> { val db = writableDatabase; val out = ArrayList<Part>()
        fun lines(spots: String) = spots.split('\n').joinToString("\n") { it.substringAfter('\t', "").substringBefore(" ¦ ") }
        db.rawQuery("SELECT page.id,spots FROM page JOIN seen ON src=pdf||'#'||pdfpage WHERE note=? AND deleted=0 AND seen.text!='' ORDER BY ord", arrayOf(note)).use { c -> while (c.moveToNext()) out.add(Part(c.getString(0), lines(c.getString(1)))) }
        db.rawQuery("SELECT page,text FROM item WHERE note=? AND deleted=0 AND (kind&15)=$TEXT AND text!='' ORDER BY z", arrayOf(note)).use { c -> while (c.moveToNext()) out.add(Part(c.getString(0), c.getString(1))) }
        db.rawQuery("SELECT item.page,spots FROM item JOIN seen ON src=${shot.replace("text", "item.text")} WHERE note=? AND deleted=0 AND (kind&15)=$IMAGE AND seen.text!=''", arrayOf(note)).use { c -> while (c.moveToNext()) out.add(Part(c.getString(0), lines(c.getString(1)))) }
        for ((src, _, spots) in inked(db, "ink:$note:%")) out.add(Part(src.substringAfterLast(':').ifEmpty { null }, lines(spots)))
        val live = db.rawQuery("SELECT id FROM page WHERE note=? AND deleted=0", arrayOf(note)).all { it.getString(0) }.toSet(); val there = out.filterTo(ArrayList()) { it.page == null || it.page in live }
        db.rawQuery("$soundSql AND note=? ORDER BY began", arrayOf(note)).all(::sound).forEachIndexed { n, s -> val t = lesson(s.id, true) ?: return@forEachIndexed
            val placed = placings(db, "sound=?", s.id).any { p -> p.second.items.take(3).any { i -> db.rawQuery("SELECT 1 FROM item WHERE id=? AND deleted=0", arrayOf(i)).use { it.moveToFirst() } } }
            if (!placed) there.add(Part(null, "Lecture L${n + 1} \"${s.title.ifEmpty { t.title }}\"\n" + t.lines.filter { it.kind != Lesson.Kind.PHOTO }.joinToString("\n") { "[L${n + 1} ${Talk.clock(it.at)}] ${it.text}" }, "L${n + 1}")) }
        return there }
    class Known(val note: String, val title: String, val number: Int, val part: Part)
    /** The same for every note that isn't locked, page by page. */
    fun everything(): List<Known> = writableDatabase.rawQuery("SELECT id,title FROM note WHERE deleted=0 AND locked=0 ORDER BY updated DESC LIMIT 600", null).all { it.getString(0) to it.getString(1) }.flatMap { (id, title) ->
        val order = writableDatabase.rawQuery("SELECT id FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(id)).all { it.getString(0) }
        material(id).groupBy { it.tag ?: it.page }.map { (_, l) -> Known(id, title, l[0].page?.let { order.indexOf(it) + 1 } ?: 1, Part(l[0].page, l.joinToString("\n") { it.text }, l[0].tag)) } }
    fun soundNow(id: String) = writableDatabase.rawQuery("$soundSql AND id=?", arrayOf(id)).all(::sound).firstOrNull()
    /** Makes [b] the rest of [a]. The sound itself has been joined already; [from] is where [b] begins in it. */
    fun join(a: Sound, b: Sound, from: Long, length: Long) { val db = writableDatabase; db.beginTransaction()
        try {
            fun move(w: Talk.Word) = Talk.Word(w.text, w.at + from, w.end + from)
            for (p in pieces(b.id)) addPiece(a.id, Talk.Piece(p.from + from, p.to + from, p.says.map { Talk.Say(it.who, it.words.map(::move)) }))
            val had = shots(a.id).maxOfOrNull { it.n } ?: 0
            for (x in shots(b.id)) db.execSQL("INSERT INTO shot VALUES(?,?,?,?,?)", arrayOf<Any>(a.id, x.n + had, x.at + from, x.file, if (x.used) 1 else 0))
            val l = lesson(a.id, false); val m = lesson(b.id, false)
            if (l != null || m != null) saveLesson(a.id, false, Taught((l?.lines ?: emptyList()) + (m?.lines ?: emptyList()).map { Lesson.Line(it.at + from, it.kind, it.text, if (it.photo > 0) it.photo + had else 0) }, length, ""))
            db.execSQL("DELETE FROM lesson WHERE done=1 AND sound IN (?,?)", arrayOf(a.id, b.id)); db.execSQL("UPDATE placing SET sound=? WHERE sound=?", arrayOf(a.id, b.id)); db.execSQL("DELETE FROM seen WHERE src IN (?,?)", arrayOf("say:${b.note}:${b.id}", "say:${b.note}:notes:${b.id}"))
            db.execSQL("UPDATE sound SET length=?, parts=?, said=?, notes=?, placed=0 WHERE id=?", arrayOf<Any>(length, Sound.pack(a.parts + b.parts.map { it.first to it.second + from }), if (a.said && b.said) 1 else 0, if (a.notes || b.notes) 1 else 0, a.id)); db.execSQL("UPDATE sound SET deleted=1 WHERE id=?", arrayOf(b.id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() } }
    fun lesson(id: String, done: Boolean): Taught? = writableDatabase.rawQuery("SELECT text,till,title FROM lesson WHERE sound=? AND done=?", arrayOf(id, if (done) "1" else "0")).use { if (it.moveToFirst()) Taught(Lesson.unpack(it.getString(0)), it.getLong(1), it.getString(2)) else null }
    fun saveLesson(id: String, done: Boolean, t: Taught) = writableDatabase.execSQL("INSERT OR REPLACE INTO lesson(sound,done,till,title,text) VALUES(?,?,?,?,?)", arrayOf<Any>(id, if (done) 1 else 0, t.till, t.title, Lesson.pack(t.lines)))
    fun dropLesson(id: String) = writableDatabase.execSQL("DELETE FROM lesson WHERE sound=? AND done=1", arrayOf(id))
    fun shots(id: String) = writableDatabase.rawQuery("SELECT n,at,file,used FROM shot WHERE sound=? ORDER BY n", arrayOf(id)).all { Shot(it.getInt(0), it.getLong(1), it.getString(2), it.getInt(3) == 1) }
    fun addShot(id: String, at: Long, file: String): Int { val n = (shots(id).maxOfOrNull { it.n } ?: 0) + 1; writableDatabase.execSQL("INSERT INTO shot VALUES(?,?,?,?,0)", arrayOf<Any>(id, n, at, file)); return n }
    fun usedShot(id: String, n: Int) = writableDatabase.execSQL("UPDATE shot SET used=1 WHERE sound=? AND n=?", arrayOf<Any>(id, n))
    /** Recordings whose notes are wanted and not finished. */
    fun untaught() = writableDatabase.rawQuery("$soundSql AND notes=1 AND id NOT IN (SELECT sound FROM lesson WHERE done=1) AND note IN (SELECT id FROM note WHERE deleted=0) ORDER BY live DESC, began DESC", null).all(::sound)
    fun unsearchable() = writableDatabase.rawQuery("SELECT note,id FROM sound WHERE deleted=0 AND id IN (SELECT sound FROM lesson WHERE done=1) AND 'say:'||note||':notes:'||id NOT IN (SELECT src FROM seen)", null).all { it.getString(0) to it.getString(1) }
    /** What was written by hand in a note, as far as it has been read. */
    fun handwriting(note: String) = inked(writableDatabase, "ink:$note:%").joinToString("\n") { (_, _, l) -> l.split('\n').joinToString("\n") { it.substringAfter('\t', "") } }
    fun liveSounds() = writableDatabase.rawQuery("$soundSql AND live=1", null).all(::sound)
    fun unsaid() = writableDatabase.rawQuery("$soundSql AND said=0 AND note IN (SELECT id FROM note WHERE deleted=0) ORDER BY live DESC, began DESC", null).all(::sound)
    fun pieces(id: String): List<Talk.Piece> = writableDatabase.rawQuery("SELECT at,till,says FROM speech WHERE sound=? ORDER BY at", arrayOf(id)).all { Talk.Piece(it.getLong(0), it.getLong(1), Talk.unpack(it.getString(2))) }
    fun addPiece(id: String, p: Talk.Piece) = writableDatabase.execSQL("INSERT OR REPLACE INTO speech VALUES(?,?,?,?)", arrayOf<Any>(id, p.from, p.to, Talk.pack(p.says)))
    fun said(id: String) = writableDatabase.execSQL("UPDATE sound SET said=1 WHERE id=? AND live=0", arrayOf(id))

    fun counts(done: (Counts) -> Unit) = ask({ db ->
        fun n(w: String) = db.rawQuery("SELECT COUNT(*) FROM note WHERE host IS NULL AND $w", null).use { it.moveToFirst(); it.getInt(0) }
        Counts(n("deleted=0"), n("deleted=0 AND locked=1"), n("deleted=0 AND imported>0"), n("deleted=1"), db.rawQuery("$folderSql ORDER BY name COLLATE NOCASE", null).all(::folder))
    }, done)

    fun create(kind: Int, title: String, folder: String?, pages: List<Page>, imported: Boolean = false, view: Int = DOWN): String {
        val id = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        run("INSERT INTO note(id,title,folder,kind,created,updated,imported,view) VALUES(?,?,?,?,?,?,?,?)", id, title, folder, kind, now, now, if (imported) now else 0, view)
        savePages(id, pages)
        return id
    }

    /** A PDF that is only being read: a note nobody sees until it is added to the others. */
    fun draft(title: String, pages: List<Page>, view: Int): String { val id = create(PAGED, title, null, pages, view = view); run("UPDATE note SET deleted=$DRAFT WHERE id=?", id); return id }
    fun isDraft(id: String, done: (Boolean) -> Unit) = ask({ db -> db.rawQuery("SELECT 1 FROM note WHERE id=? AND deleted=$DRAFT", arrayOf(id)).use { it.moveToFirst() } }, done)
    /** Empty pages to answer a question on, never listed. */
    fun answerSheet(): String { val id = create(PAGED, "Answer", null, listOf(Page(UUID.randomUUID().toString(), paper = Papers.LINED))); run("UPDATE note SET deleted=$ANSWER WHERE id=?", id); return id }
    fun isSheet(id: String, done: (Boolean) -> Unit) = ask({ db -> db.rawQuery("SELECT 1 FROM note WHERE id=? AND deleted=$ANSWER", arrayOf(id)).use { it.moveToFirst() } }, done)
    fun dropSheet(id: String) { purge(id); run("DELETE FROM note WHERE id=? AND deleted=2", id) }
    class Paper(val id: String, val made: Long, val state: Int, val text: String)
    fun putPaper(note: String, p: Paper) = run("INSERT OR REPLACE INTO paper VALUES(?,?,?,?,?)", p.id, note, p.made, p.state, p.text)
    fun dropPaper(id: String) = run("DELETE FROM paper WHERE id=?", id)
    /** The newest first. */
    fun papers(note: String) = writableDatabase.rawQuery("SELECT id,made,state,text FROM paper WHERE note=? ORDER BY made DESC", arrayOf(note)).all { Paper(it.getString(0), it.getLong(1), it.getInt(2), it.getString(3)) }
    class Guide(val id: String, val name: String, val text: String)
    fun putGuide(note: String, g: Guide) = run("INSERT OR REPLACE INTO guide VALUES(?,?,?,?,?)", g.id, note, g.name, System.currentTimeMillis(), g.text)
    fun dropGuide(id: String) = run("DELETE FROM guide WHERE id=?", id)
    fun guides(note: String) = writableDatabase.rawQuery("SELECT id,name,text FROM guide WHERE note=? ORDER BY made", arrayOf(note)).all { Guide(it.getString(0), it.getString(1), it.getString(2)) }
    /** Makes it a note like any other. */
    fun adopt(id: String) = System.currentTimeMillis().let { now -> run("UPDATE note SET deleted=0, imported=?, created=?, updated=? WHERE id=?", now, now, now, id) }
    /** Throws away what was only read, except [but]. */
    fun dropDrafts(but: String? = null) = ask({ db -> db.rawQuery("SELECT id FROM note WHERE deleted=$DRAFT AND id!=?", arrayOf(but ?: "")).all { it.getString(0) } }) { l -> for (id in l) { purge(id); run("DELETE FROM note WHERE id=?", id) } }
    /** Notes with pages, the last used first: where a PDF can be added. */
    fun targets(done: (List<Pair<String, String>>) -> Unit) = ask({ db -> db.rawQuery("SELECT id,title FROM note WHERE deleted=0 AND host IS NULL AND locked=0 AND kind=$PAGED AND id NOT IN (SELECT note FROM share) ORDER BY updated DESC LIMIT 60", null).all { it.getString(0) to it.getString(1) } }, done)

    fun rename(id: String, title: String) { run("UPDATE note SET title=? WHERE id=?", title, id); run("UPDATE note SET title=? WHERE host=?", aiTitle(title), id) }
    private fun aiTitle(t: String) = "$t AI notes".trim()
    fun move(id: String, folder: String?) = run("UPDATE note SET folder=? WHERE id=?", folder, id)
    fun lock(id: String, on: Boolean) = run("UPDATE note SET locked=? WHERE id=? OR host=?", if (on) 1 else 0, id, id)
    fun locked(id: String, done: (Boolean) -> Unit) = ask({ db -> db.rawQuery("SELECT locked FROM note WHERE id=?", arrayOf(id)).use { it.moveToFirst() && it.getInt(0) == 1 } }, done)
    fun trash(id: String, gone: Boolean) = run("UPDATE note SET deleted=? WHERE id=? OR host=?", if (gone) 1 else 0, id, id)
    fun favourite(id: String, on: Boolean) = run("UPDATE note SET fav=? WHERE id=?", if (on) 1 else 0, id)
    fun addFolder(name: String, parent: String?, color: Int = Ui.FOLDERS[0]): String {
        val id = UUID.randomUUID().toString()
        run("INSERT INTO folder(id,parent,name,deleted,updated,color) VALUES(?,?,?,0,?,?)", id, parent, name, System.currentTimeMillis(), color)
        return id
    }
    fun editFolder(id: String, name: String, color: Int) = run("UPDATE folder SET name=?, color=? WHERE id=?", name, color, id)

    /** Title, favourite, folder. */
    fun title(id: String, done: (String, Boolean, String?) -> Unit) = ask({ db ->
        db.rawQuery("SELECT title,fav,folder FROM note WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) Triple(it.getString(0), it.getInt(1) == 1, it.getString(2)) else Triple("", false, null) }
    }) { (t, f, d) -> done(t, f, d) }

    fun setCover(id: String, cover: String?) = run("UPDATE note SET cover=? WHERE id=?", cover, id)
    fun cover(id: String, done: (String?) -> Unit) = ask({ db -> db.rawQuery("SELECT cover FROM note WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getString(0) else null } }, done)

    fun duplicate(id: String) = io.execute {
        val db = writableDatabase; val to = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO note(id,x,y,scale,title,folder,kind,paper,tint,cover,view,locked,created,updated) SELECT ?,x,y,scale,title||' (copy)',folder,kind,paper,tint,cover,view,locked,?,? FROM note WHERE id=?", arrayOf<Any>(to, now, now, id))
            val pages = db.rawQuery("SELECT id FROM page WHERE note=? AND deleted=0", arrayOf(id)).all { it.getString(0) as String? } + null
            for (p in pages) {
                val q = if (p == null) null else UUID.randomUUID().toString()
                if (p != null) db.execSQL("INSERT INTO page SELECT ?,?,ord,h,paper,tint,pdf,pdfpage,0,?,mm,grow FROM page WHERE id=?", arrayOf<Any?>(q, to, now, p))
                db.execSQL("INSERT INTO item(id,note,x,y,scale,z,kind,color,width,pts,deleted,updated,page,text) SELECT lower(hex(randomblob(16))),?,x,y,scale,z,kind,color,width,pts,0,?,?,text FROM item WHERE note=? AND deleted=0 AND IFNULL(page,'')=?",
                    arrayOf<Any?>(to, now, q, id, p ?: ""))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        runCatching { thumb(id).copyTo(thumb(to), true) }
    }

    /** Removes a note for good, with its ink and any PDF nothing else uses. */
    fun purge(id: String): Unit = io.execute {
        val db = writableDatabase
        for (a in db.rawQuery("SELECT id FROM note WHERE host=?", arrayOf(id)).all { it.getString(0) }) purge(a)
        for (t in listOf("course", "leaf", "ses")) db.execSQL("DELETE FROM $t WHERE note=?", arrayOf(id))
        db.execSQL("DELETE FROM reply WHERE ask IN (SELECT id FROM ask WHERE note=?)", arrayOf(id)); db.execSQL("DELETE FROM ask WHERE note=?", arrayOf(id))
        for (t in db.rawQuery("SELECT text FROM paper WHERE note=?", arrayOf(id)).all { it.getString(0) }) Regex("\"sheet\":\"([^\"]+)\"").findAll(t).forEach { dropSheet(it.groupValues[1]) }
        for (t in listOf("paper", "guide", "card", "sign", "spot", "veil")) db.execSQL("DELETE FROM $t WHERE note=?", arrayOf(id))
        val pdfs = db.rawQuery("SELECT DISTINCT pdf FROM page WHERE note=? AND pdf IS NOT NULL", arrayOf(id)).all { it.getString(0) }
        val shots = (db.rawQuery("SELECT DISTINCT text FROM item WHERE note=? AND (kind&15)=$IMAGE", arrayOf(id)).all { it.getString(0).substringBefore('|') } + db.rawQuery("SELECT file FROM shot WHERE sound IN (SELECT id FROM sound WHERE note=?)", arrayOf(id)).all { it.getString(0) }).toSet()
        context.getSharedPreferences("asked", Context.MODE_PRIVATE).edit().remove(id).apply()
        // A shared book that is thrown away here stays away, and stays with everybody else.
        db.execSQL("UPDATE share SET state=2 WHERE note=?", arrayOf(id)); db.execSQL("DELETE FROM place WHERE page IN (SELECT id FROM page WHERE note=?)", arrayOf(id)); db.execSQL("DELETE FROM queue WHERE note=?", arrayOf(id))
        for (t in listOf("item", "page", "maths")) db.execSQL("DELETE FROM $t WHERE note=?", arrayOf(id))
        db.execSQL("UPDATE note SET deleted=2, title='' WHERE id=?", arrayOf(id))
        thumb(id).delete(); db.execSQL("DELETE FROM seen WHERE src LIKE ?", arrayOf("ink:$id:%")); db.execSQL("DELETE FROM seen WHERE src LIKE ?", arrayOf("say:$id:%"))
        for (s in db.rawQuery("SELECT id FROM sound WHERE note=?", arrayOf(id)).all { it.getString(0) }) { Sound.file(context, s).delete(); for (t in listOf("speech", "lesson", "shot", "placing")) db.execSQL("DELETE FROM $t WHERE sound=?", arrayOf(s)); db.execSQL("DELETE FROM sound WHERE id=?", arrayOf(s)) }
        for (f in shots) if (db.rawQuery("SELECT 1 FROM item WHERE (kind&15)=$IMAGE AND instr(text,?)>0 UNION SELECT 1 FROM note WHERE instr(cover,?)>0 LIMIT 1", arrayOf(f, f)).use { !it.moveToFirst() }) { Photos.file(f).delete(); db.execSQL("DELETE FROM seen WHERE src=?", arrayOf(f)) }
        for (f in pdfs) if (!Styles.own(f) && db.rawQuery("SELECT 1 FROM page WHERE pdf=? LIMIT 1", arrayOf(f)).use { !it.moveToFirst() }) { Pdfs.file(context, f).delete(); db.execSQL("DELETE FROM seen WHERE src LIKE ?||'#%'", arrayOf(f)) }
    }

    /** Removes a folder and those inside it; their notes go to the recycle bin. */
    fun removeFolder(id: String) = io.execute {
        val db = writableDatabase; val inside = "WITH RECURSIVE t(id) AS (SELECT ? UNION SELECT folder.id FROM folder JOIN t ON folder.parent=t.id WHERE deleted=0) SELECT id FROM t"
        db.beginTransaction()
        try { for (f in db.rawQuery(inside, arrayOf(id)).all { it.getString(0) }) { db.execSQL("UPDATE note SET deleted=1 WHERE deleted=0 AND (folder=? OR host IN (SELECT id FROM note WHERE folder=?))", arrayOf(f, f)); db.execSQL("UPDATE folder SET deleted=1 WHERE id=?", arrayOf(f)) }; db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
    fun moveFolder(id: String, parent: String?) = run("UPDATE folder SET parent=? WHERE id=?", parent, id)

    fun thumb(id: String) = File(File(context.filesDir, "thumb").apply { mkdirs() }, "$id.png")

    // ---------------------------------------------------------------- AI notes of a subject

    class Course(val note: String, val ai: String, val auto: Boolean, val run: Boolean, val done: Long, val plan: String? = null)
    /** One page of a note with something on it. [made] is when that last changed. */
    class Sheet(val id: String, val number: Int, val pdf: String?, val pdfPage: Int, val file: String?, val made: Long, val ink: Boolean)
    class Leaf(val page: String, val made: Long, val text: String, val ses: Int?)
    /** A session as it stands in the AI notes: what was written, from what, and where it is. */
    class Ses(val n: Int, val title: String, val text: String, val sum: String, val made: Long, val pages: List<String>, val items: Set<String>, val links: Map<String, String>, val leaves: Set<String>, val rank: Double = n.toDouble(), val mark: Int = 0) {
        val guest get() = mark and 1 != 0; val doubt get() = mark and 2 != 0; val fixed get() = mark and 4 != 0; val loose get() = n >= Book.LOOSE; val chapter get() = mark and 8 != 0
        fun with(title: String = this.title, text: String = this.text, sum: String = this.sum, made: Long = this.made, pages: List<String> = this.pages, items: Set<String> = this.items, links: Map<String, String> = this.links, leaves: Set<String> = this.leaves, rank: Double = this.rank, mark: Int = this.mark) = Ses(n, title, text, sum, made, pages, items, links, leaves, rank, mark) }

    private fun course(c: Cursor) = Course(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getInt(3) == 1, c.getLong(4), c.getString(5))
    private val courseSql = "SELECT course.note,ai,auto,run,done,plan FROM course JOIN note ON note.id=course.note WHERE note.deleted=0"
    fun course(note: String, done: (Course?) -> Unit) = ask({ courseNow(note) }, done)
    /** The note that AI notes belong to, when [id] is such notes. */
    fun host(id: String, done: (String?) -> Unit) = ask({ db -> db.rawQuery("SELECT host FROM note WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getString(0) else null } }, done)
    fun sessions(note: String, done: (List<Ses>) -> Unit) = ask({ sessionsNow(note) }, done)
    fun fileName(id: String, name: String) = run("INSERT OR REPLACE INTO file VALUES(?,?)", id, name)
    /** Turns AI notes on or off. They are made an empty note of their own the first time. */
    fun wantCourse(note: String, auto: Boolean, run: Boolean, first: Page, done: (Course) -> Unit = {}) = ask({ db -> wantNow(note, auto, run, first) }, done)
    // These run on the thread that asks.
    fun courseNow(note: String) = writableDatabase.rawQuery("$courseSql AND course.note=?", arrayOf(note)).all(::course).firstOrNull()
    fun courses() = writableDatabase.rawQuery("$courseSql AND (auto=1 OR run=1) ORDER BY run DESC, note.updated DESC", null).all(::course)
    @Synchronized fun wantNow(note: String, auto: Boolean, run: Boolean, first: Page): Course { val db = writableDatabase; val now = System.currentTimeMillis()
        if (courseNow(note) == null) { val ai = UUID.randomUUID().toString(); db.beginTransaction()
            try { db.execSQL("INSERT INTO note(id,title,folder,kind,created,updated,imported,view,host,locked) SELECT ?,?,NULL,$PAGED,?,?,0,0,id,locked FROM note WHERE id=?", arrayOf<Any>(ai, aiTitle(db.rawQuery("SELECT title FROM note WHERE id=?", arrayOf(note)).use { if (it.moveToFirst()) it.getString(0) else "" }), now, now, note))
                putPage(db, ai, 0, first, now); db.execSQL("INSERT OR REPLACE INTO course VALUES(?,?,0,0,0,NULL)", arrayOf(note, ai)); db.setTransactionSuccessful() } finally { db.endTransaction() } }
        db.execSQL("UPDATE course SET auto=?, run=? WHERE note=?", arrayOf<Any>(if (auto) 1 else 0, if (run) 1 else 0, note)); return courseNow(note)!! }
    fun ranCourse(note: String) = writableDatabase.execSQL("UPDATE course SET run=0, done=? WHERE note=?", arrayOf<Any>(System.currentTimeMillis(), note))
    /** The first page of its own kind in a note, to make others like it. */
    fun ownPage(note: String): Page? = pagesNow(note).lastOrNull { it.pdf == null || Styles.own(it.pdf) }
    private fun pagesNow(note: String) = writableDatabase.rawQuery("SELECT id,h,paper,tint,pdf,pdfpage,mm,grow FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(note))
        .all { Page(it.getString(0), it.getDouble(1), it.getInt(2), it.getInt(3), it.getString(4), it.getInt(5), it.getDouble(6), it.getInt(7)) }
    private fun putPage(db: SQLiteDatabase, note: String, n: Int, p: Page, now: Long) = db.execSQL("INSERT OR REPLACE INTO page VALUES(?,?,?,?,?,?,?,?,0,?,?,?)", arrayOf<Any?>(p.id, note, n, p.h, p.paper, p.tint, p.pdf, p.pdfPage, now, p.mm, p.grow))

    fun sheets(note: String): List<Sheet> { var n = 0
        return writableDatabase.rawQuery("SELECT page.id, pdf, pdfpage, (SELECT name FROM file WHERE file.id=pdf), IFNULL(MAX(item.updated),0), SUM(CASE WHEN item.deleted=0 THEN 1 ELSE 0 END) FROM page LEFT JOIN item ON item.page=page.id AND item.note=page.note WHERE page.note=? AND page.deleted=0 GROUP BY page.id ORDER BY ord", arrayOf(note))
            .all { n++; Sheet(it.getString(0), n, it.getString(1)?.takeIf { f -> !Styles.own(f) }, it.getInt(2), it.getString(3), it.getLong(4), it.getInt(5) > 0) }.filter { it.pdf != null || it.ink } }
    fun leaves(note: String): Map<String, Leaf> = writableDatabase.rawQuery("SELECT page,made,text,ses FROM leaf WHERE note=?", arrayOf(note)).all { Leaf(it.getString(0), it.getLong(1), it.getString(2), if (it.isNull(3)) null else it.getInt(3)) }.associateBy { it.page }
    /** Keeps the session a page was in when it is read again. */
    fun putLeaf(note: String, page: String, made: Long, text: String) = writableDatabase.execSQL("INSERT OR REPLACE INTO leaf SELECT ?,?,?,?,(SELECT ses FROM leaf WHERE page=?)", arrayOf<Any>(page, note, made, text, page))
    fun sortLeaf(page: String, ses: Int) = writableDatabase.execSQL("UPDATE leaf SET ses=? WHERE page=?", arrayOf<Any>(ses, page))
    fun sessionsNow(note: String): List<Ses> = writableDatabase.rawQuery("SELECT n,title,text,sum,made,pages,items,links,leaves,rank,mark FROM ses WHERE note=? ORDER BY n>0, rank, n", arrayOf(note)).all { c ->
        fun l(k: Int) = (c.getString(k) ?: "").split(',').filter { it.isNotEmpty() }
        Ses(c.getInt(0), c.getString(1), c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4), l(5), l(6).toSet(), (c.getString(7) ?: "").split('\n').mapNotNull { x -> x.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap(), l(8).toSet(), if (c.isNull(9)) c.getInt(0).toDouble() else c.getDouble(9), c.getInt(10)) }
    fun putSes(note: String, s: Ses) = writableDatabase.execSQL("INSERT OR REPLACE INTO ses VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any>(note, s.n, s.title, s.text, s.sum, s.made, s.pages.joinToString(","), s.items.joinToString(","), s.links.entries.joinToString("\n") { "${it.key}=${it.value}" }, s.leaves.joinToString(","), s.rank, s.mark))
    fun setPlan(note: String, t: String) = writableDatabase.execSQL("UPDATE course SET plan=? WHERE note=?", arrayOf(t, note))
    /** Gives a session another number (or none, from [Book.LOOSE] on), with its pages and the line under its title. Nothing happens when that number is taken. */
    fun renumber(note: String, from: Int, to: Int, rank: Double, mark: Int): Boolean { val db = writableDatabase; val all = sessionsNow(note); val s = all.find { it.n == from } ?: return false; if (from != to && all.any { it.n == to }) return false; db.beginTransaction()
        try { db.execSQL("UPDATE ses SET n=?, rank=?, mark=? WHERE note=? AND n=?", arrayOf<Any>(to, rank, mark, note, from)); db.execSQL("UPDATE leaf SET ses=? WHERE note=? AND ses=?", arrayOf<Any>(to, note, from)); for (t in listOf("ask", "card", "sign", "spot")) db.execSQL("UPDATE $t SET ses=? WHERE note=? AND ses=?", arrayOf<Any>(to, note, from)); db.execSQL("DELETE FROM veil WHERE note=? AND ses IN (?,?)", arrayOf<Any>(note, from, to)); relabel(db, s, com.aakash.infinitenotes.Course.under(from, s.mark), com.aakash.infinitenotes.Course.under(to, mark)); db.setTransactionSuccessful() } finally { db.endTransaction() }
        return true }
    /** Changes the first words of a line on a session's pages, without that counting as writing by hand. */
    private fun relabel(db: SQLiteDatabase, s: Ses, was: String, now: String) { if (was != now) for (i in s.items.chunked(400)) db.execSQL("UPDATE item SET text=?||substr(text,?) WHERE id IN (${i.joinToString(",") { "?" }}) AND (kind&15)=$TEXT AND substr(text,1,?)=? AND (length(text)=? OR substr(text,?,3)='  ·')", (listOf<Any>(now, was.length + 1) + i + listOf<Any>(was.length, was, was.length, was.length + 1)).toTypedArray()) }
    fun retitle(note: String, n: Int, title: String) { val s = sessionsNow(note).find { it.n == n } ?: return; val db = writableDatabase; for (i in s.items.chunked(400)) db.execSQL("UPDATE item SET text=? WHERE id IN (${i.joinToString(",") { "?" }}) AND (kind&15)=$TEXT AND text=?", (listOf<Any>(title) + i + listOf<Any>(s.title)).toTypedArray()); putSes(note, s.with(title = title)) }
    /** The pages of AI notes in another order. */
    fun reorder(ai: String, order: List<String>) { val db = writableDatabase; db.beginTransaction(); try { order.forEachIndexed { n, p -> db.execSQL("UPDATE page SET ord=? WHERE id=?", arrayOf<Any>(n, p)) }; db.setTransactionSuccessful() } finally { db.endTransaction() } }

    // Questions. These run on the thread that asks.
    class Asked(val ask: Quiz.Ask, val scores: List<Double>, val last: Long, val times: List<Long> = emptyList(), val his: String = "")
    class Card(val id: String, val ses: Int, val topic: String, val front: String, val back: String, val link: String, val state: Fsrs.State)
    fun putCard(note: String, c: Card) = writableDatabase.execSQL("INSERT OR REPLACE INTO card VALUES(?,?,?,?,?,?,?,?,0,?,?,?,?,?,?)", arrayOf<Any>(c.id, note, c.ses, c.topic, c.front, c.back, c.link, System.currentTimeMillis(), c.state.s, c.state.d, c.state.reps, c.state.lapses, c.state.last, c.state.due))
    fun dropCard(id: String) = writableDatabase.execSQL("UPDATE card SET off=1 WHERE id=?", arrayOf(id))
    fun cards(note: String) = writableDatabase.rawQuery("SELECT id,ses,topic,front,back,link,s,d,reps,lapses,last,due FROM card WHERE note=? AND off=0 ORDER BY made", arrayOf(note)).all { Card(it.getString(0), it.getInt(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), Fsrs.State(it.getDouble(6), it.getDouble(7), it.getInt(8), it.getInt(9), it.getLong(10), it.getLong(11))) }
    class Sign(val ses: Int, val topic: String, val at: Long, val score: Double, val weight: Double, val about: String)
    fun putSign(note: String, s: Sign) = writableDatabase.execSQL("INSERT INTO sign VALUES(?,?,?,?,?,?,?)", arrayOf<Any>(note, s.ses, s.topic, s.at, s.score, s.weight, s.about))
    fun signs(note: String) = writableDatabase.rawQuery("SELECT ses,topic,at,score,weight,about FROM sign WHERE note=? ORDER BY at", arrayOf(note)).all { Sign(it.getInt(0), it.getString(1), it.getLong(2), it.getDouble(3), it.getDouble(4), it.getString(5) ?: "") }
    class Spot(val id: String, val ses: Int, val topic: String, val his: String, val right: String, val made: Long, val fixed: Boolean)
    fun spots(note: String) = writableDatabase.rawQuery("SELECT id,ses,topic,his,good,made,state FROM spot WHERE note=? ORDER BY rowid", arrayOf(note)).all { Spot(it.getString(0), it.getInt(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5), it.getInt(6) == 1) }
    /** New findings take the place of those that are still open. */
    fun putSpots(note: String, l: List<Spot>) { val db = writableDatabase; db.beginTransaction(); try { db.execSQL("DELETE FROM spot WHERE note=? AND state=0", arrayOf(note)); for (s in l) db.execSQL("INSERT INTO spot VALUES(?,?,?,?,?,?,?,0)", arrayOf<Any>(s.id, note, s.ses, s.topic, s.his, s.right, s.made)); db.setTransactionSuccessful() } finally { db.endTransaction() } }
    fun fixSpot(id: String) = writableDatabase.execSQL("UPDATE spot SET state=1, made=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
    fun dropSpot(id: String) = writableDatabase.execSQL("DELETE FROM spot WHERE id=?", arrayOf(id))
    fun veil(note: String, ses: Int, sum: String) = writableDatabase.rawQuery("SELECT text FROM veil WHERE note=? AND ses=? AND sum=?", arrayOf(note, "$ses", sum)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun putVeil(note: String, ses: Int, sum: String, text: String) = writableDatabase.execSQL("INSERT OR REPLACE INTO veil VALUES(?,?,?,?)", arrayOf<Any>(note, ses, sum, text))
    fun putAsk(note: String, a: Quiz.Ask) = writableDatabase.execSQL("INSERT OR REPLACE INTO ask VALUES(?,?,?,?,?,?,0)", arrayOf<Any>(a.id, note, a.ses, a.topic, a.pack(), System.currentTimeMillis()))
    fun putReply(ask: String, score: Double, his: String = "") = writableDatabase.execSQL("INSERT INTO reply VALUES(?,?,?,?)", arrayOf<Any>(ask, System.currentTimeMillis(), score, his))
    fun dropAsk(ask: String) = writableDatabase.execSQL("UPDATE ask SET off=1 WHERE id=?", arrayOf(ask))
    /** All questions made for a course that were not thrown out, the oldest first, with their results. */
    fun asked(note: String): List<Asked> { val db = writableDatabase; val r = db.rawQuery("SELECT ask,at,score,his FROM reply WHERE ask IN (SELECT id FROM ask WHERE note=?) ORDER BY at", arrayOf(note)).all { Triple(it.getString(0), it.getLong(1) to (it.getString(3) ?: ""), it.getDouble(2)) }.groupBy { it.first }
        return db.rawQuery("SELECT id,text,ses FROM ask WHERE note=? AND off=0 ORDER BY made", arrayOf(note)).all { c -> Quiz.one(c.getString(0), c.getString(1))?.let { a -> val n = c.getInt(2); val q = if (a.ses == n) a else a.at(n, a.topic, a.links); Asked(q, r[a.id]?.map { it.third } ?: emptyList(), r[a.id]?.last()?.second?.first ?: 0, r[a.id]?.map { it.second.first } ?: emptyList(), r[a.id]?.last()?.second?.second ?: "") } }.filterNotNull() }

    /** Whether anybody has written on, changed or removed something on these pages since they were made. */
    fun touched(ai: String, s: Ses): Boolean { if (s.pages.isEmpty()) return false; val marks = s.pages.joinToString(",") { "?" }
        val on = writableDatabase.rawQuery("SELECT id,updated,deleted FROM item WHERE note=? AND page IN ($marks)", arrayOf(ai) + s.pages).all { Triple(it.getString(0), it.getLong(1), it.getInt(2) == 1) }
        return on.any { (id, at, gone) -> if (id in s.items) gone || at > s.made + 1000 else !gone } }
    fun alive(ai: String, pages: List<String>): List<String> { val l = pagesNow(ai).map { it.id }.toSet(); return pages.filter { it in l } }
    /** Puts new pages into AI notes, in place of [drop] and right after [after] (at the front when null). Says when that was. */
    fun arrange(ai: String, drop: Set<String>, pages: List<Page>, items: List<Item>, after: String?): Long {
        val db = writableDatabase; val now = System.currentTimeMillis(); val had = pagesNow(ai); val left = had.filter { it.id !in drop }.toMutableList(); left.addAll(if (after == null) 0 else left.indexOfFirst { it.id == after } + 1, pages)
        db.beginTransaction()
        try {
            for (p in drop) { db.execSQL("UPDATE page SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, p)); db.execSQL("UPDATE item SET deleted=1, updated=? WHERE note=? AND page=?", arrayOf<Any>(now, ai, p)) }
            left.forEachIndexed { n, p -> putPage(db, ai, n, p, now) }
            for (i in items) put(db, ai, i, now)
            db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, ai)); db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return now }
    fun allPages(note: String) = pagesNow(note).map { it.id }
    fun inked(note: String, page: String) = writableDatabase.rawQuery("SELECT 1 FROM item WHERE note=? AND page=? AND deleted=0 LIMIT 1", arrayOf(note, page)).use { it.moveToFirst() }
    fun kind(note: String) = writableDatabase.rawQuery("SELECT kind FROM note WHERE id=?", arrayOf(note)).use { if (it.moveToFirst()) it.getInt(0) else -1 }
    fun titleNow(note: String) = writableDatabase.rawQuery("SELECT title FROM note WHERE id=?", arrayOf(note)).use { if (it.moveToFirst()) it.getString(0) else "" }
    /** A note with only what stands on some of its pages. */
    fun part(note: String, pages: Set<String>): Export.Note { val items = pages.flatMap { p -> writableDatabase.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page,text,born FROM item WHERE note=? AND page=? AND deleted=0 ORDER BY z", arrayOf(note, p)).all(::item) }
        return Export.Note("", PAGED, -1, pagesNow(note).filter { it.id in pages }, items) }
    private fun item(c: Cursor) = Item(c.getString(0), Big.parse(c.getString(1)), Big.parse(c.getString(2)), c.getDouble(3), c.getDouble(4), c.getInt(5), c.getInt(6), c.getFloat(7), unpack(c.getBlob(8)), c.getString(9), c.getString(10), c.getLong(11)).apply { if (c.columnCount > 12) by = c.getString(12) }
    private fun put(db: SQLiteDatabase, note: String, i: Item, now: Long) = db.insertWithOnConflict("item", null, ContentValues().apply {
        put("id", i.id); put("note", note); put("x", i.x.toString()); put("y", i.y.toString())
        put("scale", i.scale); put("z", i.z); put("kind", i.kind); put("color", i.color); put("page", i.page); put("text", i.text)
        put("width", i.width); put("pts", pack(i.pts)); put("deleted", 0); put("updated", now); put("born", i.born); put("hand", i.by)
    }, SQLiteDatabase.CONFLICT_REPLACE)
    /** When something on a note last changed, by whatever hand. */
    fun changed(note: String) = writableDatabase.rawQuery("SELECT updated FROM note WHERE id=?", arrayOf(note)).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    /** Finished lectures of a note, oldest first. */
    fun talks(note: String): List<Pair<Sound, Taught>> = writableDatabase.rawQuery("$soundSql AND note=? AND live=0 AND id IN (SELECT sound FROM lesson WHERE done=1) ORDER BY began", arrayOf(note)).all(::sound).mapNotNull { x -> lesson(x.id, true)?.takeIf { l -> l.lines.any { !it.gap } }?.let { x to it } }

    // ---------------------------------------------------------------- one note

    fun apply(note: String, removed: List<Item>, added: List<Item>) = io.execute {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (i in removed) if (!i.held) db.execSQL("UPDATE item SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, i.id))
            for (i in added) put(db, note, i, now)
            if (sharing(db, note)) { for (i in removed) if (!i.held) queue(db, note, MARKS, i.id); for (i in added) if (!i.held) queue(db, note, MARKS, i.id) }
            db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, note))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun savePages(note: String, pages: List<Page>) = io.execute {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val was = if (sharing(db, note)) pagesNow(note) else null
            db.execSQL("UPDATE page SET deleted=1, updated=? WHERE note=?", arrayOf<Any>(now, note))
            pages.forEachIndexed { n, p -> putPage(db, note, n, p, now) }
            if (was != null) number(db, note, was, pages)
            db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, note))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun saveView(note: String, view: Int) = run("UPDATE note SET view=? WHERE id=?", view, note)
    fun savePaper(note: String, paper: Int, tint: Int) = run("UPDATE note SET paper=?, tint=? WHERE id=?", paper, tint, note)

    fun saveCamera(note: String, c: Camera) = run("UPDATE note SET x=?, y=?, scale=? WHERE id=?", c.x.toString(), c.y.toString(), c.scale, note)

    /** Waits for queued saves; called when the app goes to the background. */
    fun flush() { runCatching { io.submit {}.get(2, TimeUnit.SECONDS) } }

    /** Reads a note in batches so the first ink shows at once. Callbacks run on the save thread. */
    fun load(note: String, head: (NoteHead) -> Unit, batch: (List<Item>) -> Unit, done: () -> Unit) = io.execute {
        val db = writableDatabase; var strict = false
        val pages = db.rawQuery("SELECT id,h,paper,tint,pdf,pdfpage,mm,grow FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(note))
            .all { Page(it.getString(0), it.getDouble(1), it.getInt(2), it.getInt(3), it.getString(4), it.getInt(5), it.getDouble(6), it.getInt(7)) }
        db.rawQuery("SELECT kind,paper,tint,x,y,scale,view,(SELECT 1+free FROM share WHERE note=note.id AND state<2) FROM note WHERE id=?", arrayOf(note)).use {
            if (it.moveToFirst()) head(NoteHead(it.getInt(0), it.getInt(1), it.getInt(2),
                if (it.isNull(3)) null else Camera(Big.parse(it.getString(3)), Big.parse(it.getString(4)), it.getDouble(5)), pages, it.getInt(6), it.getInt(7).also { n -> strict = n == 1 }))
        }
        db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page,text,born,hand FROM item WHERE note=? AND deleted=0 ORDER BY z",
            arrayOf(note)).use { c ->
            var list = ArrayList<Item>()
            while (c.moveToNext()) {
                list.add(item(c).apply { held = strict && by != null })
                if (list.size == 200) { batch(list); list = ArrayList() }
            }
            if (list.isNotEmpty()) batch(list)
        }
        done()
    }

    // ---------------------------------------------------------------- shared books

    /** A note written with others. [who] is the account on this device that belongs to it; [free] means that everybody may change everything; [lacks] that its PDF is not here. */
    class Share(val note: String, val book: String, val who: String, val owner: String, val free: Boolean, val seq: Long, val state: Int) { val lacks get() = state == 0; val gone get() = state == 2 }
    private fun share(c: Cursor) = Share(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getLong(5), c.getInt(6))
    private val shareSql = "SELECT note,book,who,owner,free,seq,state FROM share"
    private fun sharing(db: SQLiteDatabase, note: String) = db.rawQuery("SELECT 1 FROM share WHERE note=? AND state<2", arrayOf(note)).use { it.moveToFirst() }
    private fun queue(db: SQLiteDatabase, note: String, what: Int, id: String) { db.execSQL("INSERT OR REPLACE INTO queue(note,what,id) VALUES(?,?,?)", arrayOf<Any>(note, what, id)); Sync.poke(note) }

    /** Gives pages their numbers, and notes down those that are new, changed, moved or gone. */
    private fun number(db: SQLiteDatabase, note: String, was: List<Page>, now: List<Page>) {
        val old = db.rawQuery("SELECT page,pos FROM place WHERE page IN (SELECT id FROM page WHERE note=?)", arrayOf(note)).all { it.getString(0) to it.getDouble(1) }.toMap()
        val new = Order.assign(now.map { it.id }, old); val before = was.associateBy { it.id }
        fun same(a: Page, b: Page) = a.h == b.h && a.paper == b.paper && a.tint == b.tint && a.pdf == b.pdf && a.pdfPage == b.pdfPage && a.mm == b.mm && a.grow == b.grow
        for (p in now) { val pos = new.getValue(p.id); val b = before[p.id]; if (b != null && same(p, b) && old[p.id] == pos) continue
            db.execSQL("INSERT OR REPLACE INTO place VALUES(?,?)", arrayOf<Any>(p.id, pos)); queue(db, note, PAGES, p.id) }
        for (id in before.keys) if (id !in new) queue(db, note, PAGES, id)
    }

    /** Runs on the save thread, in line with everything that is being written, and waits for the answer. Never from the main thread. */
    private fun <T> line(f: (SQLiteDatabase) -> T): T = try { io.submit(java.util.concurrent.Callable { f(writableDatabase) }).get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
    internal fun <T> ledger(f: (SQLiteDatabase) -> T): T = line(f)
    internal fun itemOf(db: SQLiteDatabase, id: String) = db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page,text,born FROM item WHERE id=?", arrayOf(id)).all(::item).firstOrNull()
    internal fun putItem(db: SQLiteDatabase, note: String, i: Item, at: Long) { put(db, note, i, at) }
    internal fun pagesOf(db: SQLiteDatabase, note: String) = db.rawQuery("SELECT id,h,paper,tint,pdf,pdfpage,mm,grow FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(note)).all { Page(it.getString(0), it.getDouble(1), it.getInt(2), it.getInt(3), it.getString(4), it.getInt(5), it.getDouble(6), it.getInt(7)) }
    internal fun <T> whole(f: (SQLiteDatabase) -> T): T = line { db -> db.beginTransaction(); try { val r = f(db); db.setTransactionSuccessful(); r } finally { db.endTransaction() } }

    fun shares() = line { db -> db.rawQuery(shareSql, null).all(::share) }
    fun shareOf(note: String) = line { db -> db.rawQuery("$shareSql WHERE note=? AND state<2", arrayOf(note)).all(::share).firstOrNull() }
    fun share(note: String, done: (Share?) -> Unit) = ask({ db -> db.rawQuery("$shareSql WHERE note=? AND state<2", arrayOf(note)).all(::share).firstOrNull() }, done)
    /** The files a note shows, page styles of one's own included, in the order of its pages. */
    fun files(note: String) = line { db -> db.rawQuery("SELECT pdf FROM page WHERE note=? AND deleted=0 AND pdf IS NOT NULL GROUP BY pdf ORDER BY MIN(ord)", arrayOf(note)).all { it.getString(0) } }
    private val PRINT = Regex("[0-9a-f]{64}")
    /** Files that came from others are named by their print. */
    private fun sha(db: SQLiteDatabase, file: String) = file.removePrefix(Styles.MARK).takeIf { PRINT.matches(it) } ?: db.rawQuery("SELECT sha FROM print WHERE file=?", arrayOf(file)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun printOf(file: String) = line { db -> sha(db, file) }
    fun putPrint(file: String, sha: String) = line { db -> db.execSQL("INSERT OR REPLACE INTO print VALUES(?,?)", arrayOf(file, sha)) }
    /** What a file with this print is called here, whether it has arrived or not. */
    private fun named(db: SQLiteDatabase, sha: String, style: Boolean) = db.rawQuery("SELECT file FROM print WHERE sha=?", arrayOf(sha)).all { it.getString(0) }.firstOrNull { Styles.own(it) == style && Pdfs.file(context, it).exists() } ?: ((if (style) Styles.MARK else "") + sha)
    fun named(sha: String, style: Boolean) = line { db -> named(db, sha, style) }
    /** PDFs that shared notes wait for, by their print. */
    fun awaited() = line { db -> db.rawQuery("SELECT DISTINCT pdf,note FROM page WHERE deleted=0 AND pdf IS NOT NULL AND note IN (SELECT note FROM share WHERE state<2)", null).all { it.getString(0) to it.getString(1) } }.filter { (f, _) -> !Styles.own(f) && !Pdfs.file(context, f).exists() }
    /** A file has arrived: what shows it can be read and searched now. */
    fun fileCame(file: String, name: String) = line { db -> db.execSQL("DELETE FROM seen WHERE src LIKE ?||'#%'", arrayOf(file)); db.execSQL("INSERT OR IGNORE INTO file VALUES(?,?)", arrayOf(file, name)) }
    /** Notes whose PDFs are all missing wait for them; the others can be opened. */
    fun sift(note: String) = whole { db -> val l = db.rawQuery("SELECT DISTINCT pdf FROM page WHERE note=? AND deleted=0 AND pdf IS NOT NULL AND pdf NOT LIKE '${Styles.MARK}%'", arrayOf(note)).all { it.getString(0) }
        db.execSQL("UPDATE share SET state=? WHERE note=? AND state<2", arrayOf<Any>(if (l.isNotEmpty() && l.none { Pdfs.file(context, it).exists() }) 0 else 1, note)) }

    /** A note of one's own becomes a shared one: all of it waits to be sent. */
    fun startShare(s: Share) = whole { db ->
        db.execSQL("INSERT OR REPLACE INTO share VALUES(?,?,?,?,?,0,1)", arrayOf<Any>(s.note, s.book, s.who, s.owner, if (s.free) 1 else 0))
        number(db, s.note, emptyList(), pagesNow(s.note))
        for (id in db.rawQuery("SELECT id FROM item WHERE note=? AND deleted=0 ORDER BY z", arrayOf(s.note)).all { it.getString(0) }) queue(db, s.note, MARKS, id) }
    /** A note somebody shares with the person here. It is shown once its first pages have arrived. */
    fun joinShare(s: Share, title: String, kind: Int, paper: Int, tint: Int) = whole { db -> val now = System.currentTimeMillis()
        if (db.rawQuery("SELECT 1 FROM share WHERE book=?", arrayOf(s.book)).use { it.moveToFirst() }) return@whole
        db.execSQL("INSERT INTO note(id,title,folder,kind,created,updated,imported,view,paper,tint,deleted) VALUES(?,?,NULL,?,?,?,0,$DOWN,?,?,$COMING)", arrayOf<Any>(s.note, title, kind, now, now, paper, tint))
        db.execSQL("INSERT INTO share VALUES(?,?,?,?,?,0,1)", arrayOf<Any>(s.note, s.book, s.who, s.owner, if (s.free) 1 else 0)) }
    /** The kind of a note, its title, and its paper if it is a canvas. */
    class Front(val title: String, val kind: Int, val paper: Int, val tint: Int)
    fun front(note: String) = line { db -> db.rawQuery("SELECT title,kind,paper,tint FROM note WHERE id=?", arrayOf(note)).use { it.moveToFirst(); Front(it.getString(0), it.getInt(1), it.getInt(2), it.getInt(3)) } }
    /** The note is no longer shared: what is here stays as a note like any other, and all of it can be changed. */
    fun endShare(note: String) { val empty = whole { db -> val none = db.rawQuery("SELECT 1 FROM note JOIN share ON share.note=note.id WHERE note.id=? AND (state=0 OR deleted=$COMING)", arrayOf(note)).use { it.moveToFirst() }
        db.execSQL("DELETE FROM share WHERE note=?", arrayOf(note)); db.execSQL("DELETE FROM queue WHERE note=?", arrayOf(note)); db.execSQL("UPDATE item SET hand=NULL WHERE note=?", arrayOf(note)); for (t in listOf("fresh", "reach", "stop")) db.execSQL("DELETE FROM $t WHERE note=?", arrayOf(note)); if (!none) Ledger.again(db, note); none }

        if (empty) { purge(note); run("DELETE FROM note WHERE id=?", note) } }

    /** The place on a page, counted from its top, where people last were together. */
    class Stop(val page: String, val y: Double, val rev: Int) { fun after(o: Stop?) = o == null || rev > o.rev || rev == o.rev && "$page $y" > "${o.page} ${o.y}" }
    fun stop(note: String, done: (Stop?) -> Unit) = ask({ db -> db.rawQuery("SELECT page,y,rev FROM stop WHERE note=?", arrayOf(note)).use { if (it.moveToFirst()) Stop(it.getString(0), it.getDouble(1), it.getInt(2)) else null } }, done)
    fun putStop(note: String, s: Stop) = run("INSERT OR REPLACE INTO stop VALUES(?,?,?,?)", note, s.page, s.y, s.rev)
    /** What others have made here and nobody has looked at yet; [reach] is the furthest page that was looked at. */
    class Unseen(val ids: Set<String>, val reach: Int)
    fun unseen(note: String, done: (Unseen) -> Unit) = ask({ db -> Unseen(db.rawQuery("SELECT item FROM fresh JOIN item ON item.id=fresh.item WHERE fresh.note=? AND item.deleted=0", arrayOf(note)).all { it.getString(0) }.toSet(), db.rawQuery("SELECT page FROM reach WHERE note=?", arrayOf(note)).use { if (it.moveToFirst()) it.getInt(0) else 0 }) }, done)
    fun seen(ids: Collection<String>) = io.execute { val db = writableDatabase; for (l in ids.chunked(300)) db.execSQL("DELETE FROM fresh WHERE item IN (${l.joinToString(",") { "?" }})", l.toTypedArray()) }
    fun reached(note: String, page: Int) = run("UPDATE reach SET page=MAX(page,?) WHERE note=?", page, note)
    /** All that was there before one came in counts as seen; from now on things are new. */
    fun caughtUp(note: String) = line { db -> db.execSQL("INSERT OR IGNORE INTO reach VALUES(?,(SELECT COALESCE(MAX(ord),0) FROM page WHERE note=? AND deleted=0 AND id IN (SELECT page FROM item WHERE note=? AND deleted=0 AND hand IS NULL)))", arrayOf(note, note, note)) }

    /** A shared note that was thrown away here may come back. */
    fun forget(note: String) = whole { db -> db.execSQL("DELETE FROM share WHERE note=? AND state=2", arrayOf(note)) }

    /** A part of what waits to be sent. [full] says that there is more. */
    class Parcel(val numbers: List<Long>, val pages: org.json.JSONArray, val marks: org.json.JSONArray, val pictures: List<String>, val full: Boolean)
    fun waitingNow(note: String) = writableDatabase.rawQuery("SELECT COUNT(*) FROM queue WHERE note=?", arrayOf(note)).use { it.moveToFirst(); it.getInt(0) }
    fun sharesNow() = writableDatabase.rawQuery(shareSql, null).all(::share)
    fun parcel(note: String): Parcel = line { db -> val free = db.rawQuery("SELECT free FROM share WHERE note=?", arrayOf(note)).use { it.moveToFirst() && it.getInt(0) == 1 }
        val numbers = ArrayList<Long>(); val pages = org.json.JSONArray(); val marks = org.json.JSONArray(); val pictures = ArrayList<String>(); var size = 0; var full = false
        for ((n, what, id) in db.rawQuery("SELECT n,what,id FROM queue WHERE note=? ORDER BY n LIMIT 301", arrayOf(note)).all { Triple(it.getLong(0), it.getInt(1), it.getString(2)) }) {
            if (numbers.size == 300 || size > 600_000) { full = true; break }
            if (what == PAGES) db.rawQuery("SELECT h,paper,tint,pdf,pdfpage,mm,grow,deleted,(SELECT pos FROM place WHERE page=page.id) FROM page WHERE id=?", arrayOf(id)).use { c -> if (!c.moveToFirst()) return@use
                val j = org.json.JSONObject().put("i", id); if (c.getInt(7) != 0) j.put("g", true) else { val d = org.json.JSONObject().put("h", c.getDouble(0)).put("paper", c.getInt(1)).put("tint", c.getInt(2)).put("mm", c.getDouble(5)).put("grow", c.getInt(6))
                    c.getString(3)?.let { f -> sha(db, f)?.let { p -> d.put("f", p).put(if (Styles.own(f)) "s" else "n", c.getInt(4)) } }; j.put("o", c.getDouble(8)).put("d", d) }; pages.put(j); size += 200 }
            else db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page,text,born,hand,deleted FROM item WHERE id=?", arrayOf(id)).use { c -> if (!c.moveToFirst() || !free && c.getString(12) != null) return@use
                val j = org.json.JSONObject().put("i", id); if (c.getInt(13) != 0) j.put("g", true) else { val i = item(c); val d = android.util.Base64.encodeToString(Wire.pack(i), android.util.Base64.NO_WRAP)
                    if (d.length > 1_900_000) { android.util.Log.w("SYNC", "too large to share: $id"); return@use }; if (i.pictured) pictures.add(Photo.of(i.text ?: "").id); j.put("p", i.page ?: "").put("d", d); size += d.length }; marks.put(j) }
            numbers.add(n)
        }
        Parcel(numbers, pages, marks, pictures, full) }

    /** What has come from elsewhere. [pages] is null when they are as before. */
    class News(val note: String, val pages: List<Page>?, val added: List<Item>, val gone: Set<String>) { val any get() = pages != null || added.isNotEmpty() || gone.isNotEmpty() }
    /** The server has [sent], and answered with changes up to [seq]. What was changed here in the meantime goes before them, as it will arrive there later. */
    fun take(note: String, me: String, sent: Parcel, seq: Long, pages: org.json.JSONArray, marks: org.json.JSONArray): News = whole { db ->
        val now = System.currentTimeMillis(); val s = db.rawQuery("$shareSql WHERE note=? AND state<2", arrayOf(note)).all(::share).firstOrNull() ?: return@whole News(note, null, emptyList(), emptySet())
        for (n in sent.numbers) db.execSQL("DELETE FROM queue WHERE n=?", arrayOf<Any>(n))
        fun mine(what: Int, id: String) = db.rawQuery("SELECT 1 FROM queue WHERE note=? AND what=? AND id=?", arrayOf(note, "$what", id)).use { it.moveToFirst() }
        var moved = false
        for (k in 0 until pages.length()) { val j = pages.getJSONObject(k); val id = j.getString("i"); if (mine(PAGES, id)) continue
            // A copy from an earlier sharing still has this name: that one gets another.
            if (db.rawQuery("SELECT 1 FROM page WHERE id=? AND note!=?", arrayOf(id, note)).use { it.moveToFirst() }) { val other = UUID.randomUUID().toString(); db.execSQL("UPDATE item SET page=? WHERE page=? AND note!=?", arrayOf(other, id, note)); db.execSQL("DELETE FROM place WHERE page=?", arrayOf(id))
                for (t in listOf("leaf", "maths")) db.execSQL("UPDATE $t SET page=? WHERE page=?", arrayOf(other, id)); db.execSQL("UPDATE page SET id=? WHERE id=?", arrayOf(other, id)) }
            if (j.optBoolean("g")) { db.execSQL("UPDATE page SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, id)); moved = true; continue }
            val d = j.getJSONObject("d"); val h = d.optDouble("h", A4_H); if (!(h in 20.0..1e9)) continue
            putPage(db, note, 1_000_000 + k, Page(id, h, d.optInt("paper"), d.optInt("tint", -1), d.optString("f").takeIf { PRINT.matches(it) }?.let { named(db, it, d.has("s")) }, d.optInt(if (d.has("s")) "s" else "n").coerceAtLeast(0), d.optDouble("mm", A4_MM).let { if (it in 10.0..5000.0) it else A4_MM }, d.optInt("grow")), now)
            db.execSQL("INSERT OR REPLACE INTO place VALUES(?,?)", arrayOf<Any>(id, j.getDouble("o"))); moved = true }
        if (moved) db.rawQuery("SELECT page.id FROM page LEFT JOIN place ON place.page=page.id WHERE note=? AND deleted=0 ORDER BY pos, page.id", arrayOf(note)).all { it.getString(0) }.forEachIndexed { n, id -> db.execSQL("UPDATE page SET ord=? WHERE id=?", arrayOf<Any>(n, id)) }
        val added = ArrayList<Item>(); val gone = HashSet<String>(); val counts = db.rawQuery("SELECT 1 FROM reach WHERE note=?", arrayOf(note)).use { it.moveToFirst() }
        for (k in 0 until marks.length()) { val j = marks.getJSONObject(k); val id = j.getString("i"); if (mine(MARKS, id)) continue
            val (here, there) = db.rawQuery("SELECT deleted,note FROM item WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) (it.getInt(0) == 0) to it.getString(1) else false to note }
            if (j.optBoolean("g")) { if (here && there == note) { db.execSQL("UPDATE item SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, id)); db.execSQL("DELETE FROM fresh WHERE item=?", arrayOf(id)); gone.add(id) }; continue }
            if (there != note) db.execSQL("UPDATE item SET id=? WHERE id=?", arrayOf(UUID.randomUUID().toString(), id))
            // Nothing is ever edited in place, so what is here already is the same.
            if (here && there == note) continue
            val i = Wire.open(id, j.getString("p").ifEmpty { null }, android.util.Base64.decode(j.getString("d"), android.util.Base64.DEFAULT)) ?: continue
            if (i.pictured && !Photos.safe(Photo.of(i.text ?: "").id)) continue
            i.by = j.getString("h").takeIf { it != me }; i.held = !s.free && i.by != null; put(db, note, i, now); if (counts && i.by != null) db.execSQL("INSERT OR IGNORE INTO fresh VALUES(?,?)", arrayOf(id, note)); added.add(i) }
        db.execSQL("UPDATE share SET seq=? WHERE note=?", arrayOf<Any>(seq, note))
        if (moved || added.isNotEmpty() || gone.isNotEmpty()) db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, note))
        db.execSQL("UPDATE note SET deleted=0 WHERE id=? AND deleted=$COMING", arrayOf(note))
        News(note, if (moved) pagesNow(note) else null, added, gone) }
    /** Pictures that stand on a shared book but are not on this device. */
    fun lacking(note: String) = line { db -> db.rawQuery("SELECT DISTINCT text FROM item WHERE note=? AND deleted=0 AND hand IS NOT NULL AND (kind&15)=$IMAGE", arrayOf(note)).all { it.getString(0).substringBefore('|') } }.filter { Photos.safe(it) && !Photos.file(it).exists() }

    private fun pack(p: Points): ByteArray {
        val b = ByteBuffer.allocate(p.size * 24)
        for (i in 0 until p.size) b.putFloat(p.x[i]).putFloat(p.y[i]).putInt(p.t[i])
            .putFloat(p.pressure[i]).putFloat(p.tilt[i]).putFloat(p.orient[i])
        return b.array()
    }

    private fun unpack(a: ByteArray): Points {
        val n = a.size / 24
        val b = ByteBuffer.wrap(a)
        val p = Points(FloatArray(n), FloatArray(n), IntArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
        for (i in 0 until n) {
            p.x[i] = b.getFloat(); p.y[i] = b.getFloat(); p.t[i] = b.getInt()
            p.pressure[i] = b.getFloat(); p.tilt[i] = b.getFloat(); p.orient[i] = b.getFloat()
        }
        return p
    }

    companion object {
        const val DRAFT = 3
        /** Sheets an answer is written on. */
        const val ANSWER = 4
        /** A shared note whose first pages are still on their way. */
        const val COMING = 5
        private const val VERSION = 23
        /** What the queue holds: pages or marks. */
        const val PAGES = 0; const val MARKS = 1
        @Volatile private var one: Store? = null
        /** A second device, for tests. */
        internal fun other(c: Context) = Store(c)
        fun get(c: Context) = one ?: synchronized(this) { one ?: run { check(keep(c.applicationContext)) { "No room for a copy of the notes" }; Store(c.applicationContext).also { one = it } } }

        /** Where the copies lie that are made before an update changes the database. Android never sends this folder anywhere. */
        fun copies(c: Context) = File(c.noBackupFilesDir, "before-update").apply { mkdirs() }

        /**
         * Before a new version changes the database, a full copy of it is put aside and read once to be sure it is good.
         * False when that wasn't possible; then nothing may be opened, and so nothing changed.
         */
        @Synchronized fun keep(c: Context): Boolean {
            if (one != null) return true
            val file = c.getDatabasePath("notes.db"); if (!file.exists() || file.length() == 0L) return true
            return runCatching {
                fun version(f: File, flag: Int, work: (SQLiteDatabase) -> Unit = {}) = SQLiteDatabase.openDatabase(f.path, null, flag) { }.use { d -> work(d); d.version }
                fun notes(d: SQLiteDatabase) = d.rawQuery("SELECT (SELECT COUNT(*) FROM note), (SELECT COUNT(*) FROM item)", null).use { it.moveToFirst(); it.getLong(0) to it.getLong(1) }
                var had = 0L to 0L
                val old = version(file, SQLiteDatabase.OPEN_READWRITE) { d -> if (d.version in 1 until VERSION) { d.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst(); check(it.getInt(0) == 0) { "busy" } }; had = notes(d) } }
                if (old == 0 || old >= VERSION) return true
                val to = File(copies(c), "notes-v$old.db"); val part = File(to.path + ".part")
                if (to.exists()) { var all = 0L to 0L; if (runCatching { version(to, SQLiteDatabase.OPEN_READWRITE) { all = notes(it) } }.getOrNull() == old && all == had) return true }
                file.copyTo(part, true); var got = 0L to 0L
                version(part, SQLiteDatabase.OPEN_READWRITE) { got = notes(it) }
                check(got == had && part.length() == file.length()) { "copy differs" }
                check(part.renameTo(to)); for (x in listOf("-wal", "-shm", "-journal")) File(part.path + x).delete()
                android.util.Log.i("INK", "kept a copy of version $old: ${had.first} notes, ${had.second} items, ${to.length()} bytes"); true
            }.onFailure { android.util.Log.e("INK", "no copy", it) }.getOrDefault(false)
        }
    }
}
