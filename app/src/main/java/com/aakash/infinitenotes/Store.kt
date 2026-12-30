package com.aakash.infinitenotes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.aakash.infinitenotes.core.*
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Saves each change the moment it happens, off the main thread and in order.
 * Removed ink is only marked as deleted, so undo is cheap and later sync can pass deletions on.
 */
class Store(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 1) {
    private val io = Executors.newSingleThreadExecutor()

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE note(id TEXT PRIMARY KEY, x TEXT, y TEXT, scale REAL)")
        db.execSQL("CREATE TABLE item(id TEXT PRIMARY KEY, note TEXT, x TEXT, y TEXT, scale REAL, z REAL," +
            " kind INTEGER, color INTEGER, width REAL, pts BLOB, deleted INTEGER, updated INTEGER)")
        db.execSQL("CREATE INDEX item_note ON item(note, deleted, z)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    fun apply(note: String, removed: List<Item>, added: List<Item>) = io.execute {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (i in removed) db.execSQL("UPDATE item SET deleted=1, updated=? WHERE id=?", arrayOf<Any>(now, i.id))
            for (i in added) db.insertWithOnConflict("item", null, ContentValues().apply {
                put("id", i.id); put("note", note); put("x", i.x.toString()); put("y", i.y.toString())
                put("scale", i.scale); put("z", i.z); put("kind", i.kind); put("color", i.color)
                put("width", i.width); put("pts", pack(i.pts)); put("deleted", 0); put("updated", now)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun saveCamera(note: String, c: Camera) = io.execute {
        writableDatabase.execSQL("INSERT OR REPLACE INTO note VALUES(?,?,?,?)",
            arrayOf<Any>(note, c.x.toString(), c.y.toString(), c.scale))
    }

    /** Waits for queued saves; called when the app goes to the background. */
    fun flush() { runCatching { io.submit {}.get(2, TimeUnit.SECONDS) } }

    /** Reads a page in batches so the first ink shows at once. [batch] runs on the save thread. */
    fun load(note: String, camera: (Camera?) -> Unit, batch: (List<Item>) -> Unit, done: () -> Unit) = io.execute {
        val db = writableDatabase
        camera(db.rawQuery("SELECT x,y,scale FROM note WHERE id=?", arrayOf(note)).use {
            if (it.moveToFirst()) Camera(Big.parse(it.getString(0)), Big.parse(it.getString(1)), it.getDouble(2)) else null
        })
        db.rawQuery("SELECT id,x,y,scale,z,kind,color,width,pts FROM item WHERE note=? AND deleted=0 ORDER BY z",
            arrayOf(note)).use { c ->
            var list = ArrayList<Item>()
            while (c.moveToNext()) {
                list.add(Item(c.getString(0), Big.parse(c.getString(1)), Big.parse(c.getString(2)), c.getDouble(3),
                    c.getDouble(4), c.getInt(5), c.getInt(6), c.getFloat(7), unpack(c.getBlob(8))))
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
}
