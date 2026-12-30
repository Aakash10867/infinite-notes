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

class NoteInfo(val id: String, val title: String, val folder: String?, val kind: Int, val updated: Long)
class FolderInfo(val id: String, val name: String, val count: Int)
/** Everything about a note except its ink. */
class NoteHead(val kind: Int, val paper: Int, val tint: Int, val camera: Camera?, val pages: List<Page>)

/**
 * Saves each change the moment it happens, off the main thread and in order.
 * Nothing is really removed, only marked as deleted: undo stays cheap and sync can pass deletions on.
 */
class Store private constructor(private val context: Context) : SQLiteOpenHelper(context, "notes.db", null, 2) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE note(id TEXT PRIMARY KEY, x TEXT, y TEXT, scale REAL)")
        db.execSQL("CREATE TABLE item(id TEXT PRIMARY KEY, note TEXT, x TEXT, y TEXT, scale REAL, z REAL," +
            " kind INTEGER, color INTEGER, width REAL, pts BLOB, deleted INTEGER, updated INTEGER)")
        db.execSQL("CREATE INDEX item_note ON item(note, deleted, z)")
        onUpgrade(db, 1, 2)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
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
    }

    private fun <T> ask(work: (SQLiteDatabase) -> T, done: (T) -> Unit) = io.execute { val r = work(writableDatabase); main.post { done(r) } }
    private fun <T> Cursor.all(f: (Cursor) -> T): List<T> = use { val l = ArrayList<T>(); while (moveToNext()) l.add(f(this)); l }
    private fun run(sql: String, vararg a: Any?) = io.execute { writableDatabase.execSQL(sql, a) }
    fun background(f: () -> Unit) = io.execute(f)

    // ---------------------------------------------------------------- library

    fun notes(folder: String?, trash: Boolean, done: (List<FolderInfo>, List<NoteInfo>) -> Unit) = ask({ db ->
        val folders = if (trash) emptyList() else db.rawQuery("SELECT id,name,(SELECT COUNT(*) FROM note WHERE folder=folder.id AND deleted=0)" +
            " FROM folder WHERE deleted=0 AND IFNULL(parent,'')=? ORDER BY name COLLATE NOCASE", arrayOf(folder ?: ""))
            .all { FolderInfo(it.getString(0), it.getString(1), it.getInt(2)) }
        val where = if (trash) "deleted=1" else "deleted=0 AND IFNULL(folder,'')=?"
        folders to db.rawQuery("SELECT id,title,folder,kind,updated FROM note WHERE $where ORDER BY updated DESC",
            if (trash) emptyArray() else arrayOf(folder ?: ""))
            .all { NoteInfo(it.getString(0), it.getString(1), it.getString(2), it.getInt(3), it.getLong(4)) }
    }) { (f, n) -> done(f, n) }

    fun allFolders(done: (List<Pair<String, String>>) -> Unit) = ask({ db ->
        val rows = db.rawQuery("SELECT id,IFNULL(parent,''),name FROM folder WHERE deleted=0 ORDER BY name COLLATE NOCASE", null)
            .all { Triple(it.getString(0), it.getString(1), it.getString(2)) }
        val out = ArrayList<Pair<String, String>>()
        fun walk(parent: String, path: String) { for (r in rows) if (r.second == parent) { out.add(r.first to path + r.third); walk(r.first, path + r.third + " / ") } }
        walk("", ""); out as List<Pair<String, String>>
    }, done)

    fun create(kind: Int, title: String, folder: String?, pages: List<Page>): String {
        val id = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        run("INSERT INTO note(id,title,folder,kind,created,updated) VALUES(?,?,?,?,?,?)", id, title, folder, kind, now, now)
        savePages(id, pages)
        return id
    }

    fun rename(id: String, title: String) = run("UPDATE note SET title=? WHERE id=?", title, id)
    fun move(id: String, folder: String?) = run("UPDATE note SET folder=? WHERE id=?", folder, id)
    fun trash(id: String, gone: Boolean) = run("UPDATE note SET deleted=? WHERE id=?", if (gone) 1 else 0, id)
    fun addFolder(name: String, parent: String?) =
        run("INSERT INTO folder VALUES(?,?,?,0,?)", UUID.randomUUID().toString(), parent, name, System.currentTimeMillis())
    fun renameFolder(id: String, name: String) = run("UPDATE folder SET name=? WHERE id=?", name, id)

    /** Removes only the folder; what was inside moves up one level. */
    fun removeFolder(id: String) = io.execute {
        val db = writableDatabase
        db.execSQL("UPDATE note SET folder=(SELECT parent FROM folder WHERE id=?) WHERE folder=?", arrayOf(id, id))
        db.execSQL("UPDATE folder SET parent=(SELECT parent FROM folder WHERE id=?) WHERE parent=?", arrayOf(id, id))
        db.execSQL("UPDATE folder SET deleted=1 WHERE id=?", arrayOf(id))
    }

    fun thumb(id: String) = File(File(context.filesDir, "thumb").apply { mkdirs() }, "$id.png")

    // ---------------------------------------------------------------- one note

    fun apply(note: String, removed: List<Item>, added: List<Item>) = io.execute {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (i in removed) db.execSQL("UPDATE item SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, i.id))
            for (i in added) db.insertWithOnConflict("item", null, ContentValues().apply {
                put("id", i.id); put("note", note); put("x", i.x.toString()); put("y", i.y.toString())
                put("scale", i.scale); put("z", i.z); put("kind", i.kind); put("color", i.color); put("page", i.page)
                put("width", i.width); put("pts", pack(i.pts)); put("deleted", 0); put("updated", now)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, note))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun savePages(note: String, pages: List<Page>) = io.execute {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.execSQL("UPDATE page SET deleted=1, updated=? WHERE note=?", arrayOf<Any>(now, note))
            pages.forEachIndexed { n, p -> db.execSQL("INSERT OR REPLACE INTO page VALUES(?,?,?,?,?,?,?,?,0,?)",
                arrayOf<Any?>(p.id, note, n, p.h, p.paper, p.tint, p.pdf, p.pdfPage, now)) }
            db.execSQL("UPDATE note SET updated=? WHERE id=?", arrayOf<Any>(now, note))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun savePaper(note: String, paper: Int, tint: Int) = run("UPDATE note SET paper=?, tint=? WHERE id=?", paper, tint, note)

    fun saveCamera(note: String, c: Camera) = run("UPDATE note SET x=?, y=?, scale=? WHERE id=?", c.x.toString(), c.y.toString(), c.scale, note)

    /** Waits for queued saves; called when the app goes to the background. */
    fun flush() { runCatching { io.submit {}.get(2, TimeUnit.SECONDS) } }

    /** Reads a note in batches so the first ink shows at once. Callbacks run on the save thread. */
    fun load(note: String, head: (NoteHead) -> Unit, batch: (List<Item>) -> Unit, done: () -> Unit) = io.execute {
        val db = writableDatabase
        val pages = db.rawQuery("SELECT id,h,paper,tint,pdf,pdfpage FROM page WHERE note=? AND deleted=0 ORDER BY ord", arrayOf(note))
            .all { Page(it.getString(0), it.getDouble(1), it.getInt(2), it.getInt(3), it.getString(4), it.getInt(5)) }
        db.rawQuery("SELECT kind,paper,tint,x,y,scale FROM note WHERE id=?", arrayOf(note)).use {
            if (it.moveToFirst()) head(NoteHead(it.getInt(0), it.getInt(1), it.getInt(2),
                if (it.isNull(3)) null else Camera(Big.parse(it.getString(3)), Big.parse(it.getString(4)), it.getDouble(5)), pages))
        }
        db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts,page FROM item WHERE note=? AND deleted=0 ORDER BY z",
            arrayOf(note)).use { c ->
            var list = ArrayList<Item>()
            while (c.moveToNext()) {
                list.add(Item(c.getString(0), Big.parse(c.getString(1)), Big.parse(c.getString(2)), c.getDouble(3),
                    c.getDouble(4), c.getInt(5), c.getInt(6), c.getFloat(7), unpack(c.getBlob(8)), c.getString(9)))
                if (list.size == 200) { batch(list); list = ArrayList() }
            }
            if (list.isNotEmpty()) batch(list)
        }
        done()
    }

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
        @Volatile private var one: Store? = null
        fun get(c: Context) = one ?: synchronized(this) { one ?: Store(c.applicationContext).also { one = it } }
    }
}
