package com.aakash.infinitenotes

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import com.aakash.infinitenotes.core.Page
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** The library: folders first, then notes as pictures, newest first. */
class HomeActivity : Activity() {
    private val store by lazy { Store.get(this) }
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()

    private val path = ArrayList<FolderInfo>()
    private var trash = false
    private var folders: List<FolderInfo> = emptyList()
    private var notes: List<NoteInfo> = emptyList()
    private val pictures = LruCache<String, Bitmap>(80)

    private lateinit var title: TextView
    private lateinit var back: View
    private lateinit var tools: View
    private lateinit var add: View
    private lateinit var empty: View

    private val adapter = object : BaseAdapter() {
        override fun getCount() = folders.size + notes.size
        override fun getItem(n: Int): Any = if (n < folders.size) folders[n] else notes[n - folders.size]
        override fun getItemId(n: Int) = n.toLong()
        override fun getView(n: Int, old: View?, parent: ViewGroup) = (old as? Card ?: Card()).also { it.show(getItem(n)) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFFF6F6F8.toInt()); keepClearOfBars() }
        window.statusBarColor = 0xFFF6F6F8.toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), px(10), px(12), px(4)) }
        back = icon(R.drawable.ic_back, "Back") { up() }
        title = TextView(this).apply { textSize = 26f; setTextColor(INK); typeface = android.graphics.Typeface.create("sans-serif-medium", 0); setPadding(px(10), 0, 0, 0); maxLines = 1 }
        val right = LinearLayout(this)
        right.addView(icon(R.drawable.ic_folder_new, "New folder") { ask("New folder", "") { store.addFolder(it, path.lastOrNull()?.id); refresh() } })
        right.addView(icon(R.drawable.ic_trash, "Trash") { trash = true; refresh() })
        tools = right
        head.addView(back); head.addView(title, LinearLayout.LayoutParams(0, -2, 1f)); head.addView(right)
        column.addView(head)
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = px(168); stretchMode = GridView.STRETCH_SPACING_UNIFORM
            verticalSpacing = px(8); setPadding(px(14), px(8), px(14), px(100)); clipToPadding = false
            selector = ColorDrawable(0)
        }
        grid.adapter = adapter
        column.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(column)
        empty = ImageView(this).apply { setImageResource(R.drawable.ic_paper); alpha = .15f }
        root.addView(empty, FrameLayout.LayoutParams(px(110), px(110), Gravity.CENTER))
        add = ImageView(this).apply {
            setImageResource(R.drawable.ic_plus); imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "New note"; scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(px(17), px(17), px(17), px(17)); elevation = 6 * dp
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF7A3D.toInt()) }, null)
            setOnClickListener { showNew(it) }
        }
        root.addView(add, FrameLayout.LayoutParams(px(62), px(62), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(26), px(26)) })
        setContentView(root)
        if (state == null) incoming(intent)
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); incoming(i) }

    /** "Open with" or "Share to" from another app. */
    private fun incoming(i: Intent) {
        @Suppress("DEPRECATION")
        val uri = if (i.action == Intent.ACTION_SEND) i.getParcelableExtra(Intent.EXTRA_STREAM) else if (i.action == Intent.ACTION_VIEW) i.data else null
        if (uri != null) import(uri)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() { if (!up()) moveTaskToBack(true) }

    private fun up(): Boolean {
        if (trash) trash = false else if (path.isNotEmpty()) path.removeAt(path.size - 1) else return false
        refresh(); return true
    }

    private fun refresh() {
        val where = path.lastOrNull(); val bin = trash
        title.text = if (bin) "Trash" else where?.name ?: "Notes"
        back.visibility = if (bin || where != null) View.VISIBLE else View.GONE
        tools.visibility = if (bin) View.GONE else View.VISIBLE
        add.visibility = tools.visibility
        store.notes(where?.id, bin) { f, n ->
            if (path.lastOrNull() !== where || trash != bin) return@notes
            folders = f; notes = n
            empty.visibility = if (f.isEmpty() && n.isEmpty()) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
        }
    }

    private fun open(id: String) = startActivity(Intent(this, MainActivity::class.java).putExtra("note", id).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))

    private fun now() = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date())

    // ---------------------------------------------------------------- new notes

    private fun showNew(anchor: View) {
        val row = LinearLayout(this).apply { setPadding(px(12), px(12), px(12), px(12)) }
        val popup = PopupWindow(row, -2, -2, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 24 * dp }); elevation = 12 * dp
        }
        fun choice(res: Int, name: String, act: () -> Unit) = row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; contentDescription = name
            background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, GradientDrawable().apply { setColor(-1); cornerRadius = 18 * dp })
            addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(0xFFFF7A3D.toInt()) }, LinearLayout.LayoutParams(px(46), px(46)))
            addView(TextView(context).apply { text = name; textSize = 13f; setTextColor(INK); gravity = Gravity.CENTER; setPadding(0, px(6), 0, 0) })
            setOnClickListener { popup.dismiss(); act() }
        }, LinearLayout.LayoutParams(px(96), px(100)))
        choice(R.drawable.ic_paper, "Pages") { open(store.create(PAGED, now(), path.lastOrNull()?.id, listOf(Page(UUID.randomUUID().toString())))) }
        choice(R.drawable.ic_infinite, "Infinite") { open(store.create(INFINITE, now(), path.lastOrNull()?.id, emptyList())) }
        choice(R.drawable.ic_pdf, "PDF") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE), 1)
        }
        popup.showAsDropDown(anchor, -px(240), -px(200))
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == 1 && result == RESULT_OK) data?.data?.let(::import)
    }

    private fun import(uri: Uri) {
        val id = UUID.randomUUID().toString(); val folder = path.lastOrNull()?.id
        store.background {
            val note = runCatching {
                val file = Pdfs.file(this, id)
                try {
                    contentResolver.openInputStream(uri)!!.use { a -> file.outputStream().use { a.copyTo(it) } }
                    val name = runCatching {
                        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull()
                    store.create(PAGED, name?.removeSuffix(".pdf") ?: now(), folder, Pdfs.sheets(this, id))
                } catch (e: Throwable) { file.delete(); throw e }
            }.getOrNull()
            runOnUiThread {
                if (note != null) open(note)
                else Toast.makeText(this, "This PDF can't be opened. It may be locked with a password.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------------------------------------------------------------- cards

    private inner class Card : LinearLayout(this) {
        private val picture = ImageView(context)
        private val name = TextView(context).apply { textSize = 14f; setTextColor(INK); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER }
        private val date = TextView(context).apply { textSize = 12f; setTextColor(0xFF8A8A8A.toInt()); maxLines = 1; gravity = Gravity.CENTER }

        init {
            orientation = VERTICAL
            layoutParams = android.widget.AbsListView.LayoutParams(px(168), px(248))
            setPadding(px(8), px(8), px(8), px(4))
            picture.clipToOutline = true
            addView(picture, LayoutParams(-1, px(190)))
            addView(name, LayoutParams(-1, -2).apply { topMargin = px(5) }); addView(date, LayoutParams(-1, -2))
        }

        fun show(what: Any) {
            picture.setImageDrawable(null)
            contentDescription = null
            if (what is FolderInfo) {
                picture.background = null
                picture.setPadding(px(18), px(18), px(18), px(18)); picture.scaleType = ImageView.ScaleType.FIT_CENTER
                picture.setImageResource(R.drawable.ic_folder)
                name.text = what.name; date.text = "${what.count}"
                contentDescription = what.name
                setOnClickListener { path.add(what); refresh() }
                setOnLongClickListener {
                    PopupMenu(context, this).apply {
                        menu.add("Rename").setOnMenuItemClickListener { ask("Rename folder", what.name) { store.renameFolder(what.id, it); refresh() }; true }
                        menu.add("Remove folder, keep notes").setOnMenuItemClickListener { store.removeFolder(what.id); refresh(); true }
                    }.show(); true
                }
            } else if (what is NoteInfo) {
                picture.background = GradientDrawable().apply { setColor(-1); cornerRadius = 12 * dp; setStroke(px(1), 0xFFE2E3E7.toInt()) }
                picture.setPadding(px(1), px(1), px(1), px(1)); picture.scaleType = ImageView.ScaleType.MATRIX
                name.text = what.title.ifEmpty { "Untitled" }; contentDescription = what.title
                date.text = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(what.updated))
                load(what)
                setOnClickListener { if (trash) restore(what) else open(what.id) }
                setOnLongClickListener { if (trash) restore(what) else menu(what); true }
            }
        }

        private fun load(n: NoteInfo) {
            val file = store.thumb(n.id); val key = n.id + file.lastModified()
            picture.tag = key
            fun put(b: Bitmap) {
                picture.setImageBitmap(b)
                val s = (px(168) - px(16)) / b.width.toFloat()
                picture.imageMatrix = android.graphics.Matrix().apply { setScale(s, s) }
            }
            pictures.get(key)?.let { put(it); return }
            store.background {
                val b = BitmapFactory.decodeFile(file.path) ?: return@background
                runOnUiThread { pictures.put(key, b); if (picture.tag == key) put(b) }
            }
        }

        private fun restore(n: NoteInfo) {
            AlertDialog.Builder(context).setTitle(n.title).setPositiveButton("Restore") { _, _ -> store.trash(n.id, false); refresh() }
                .setNegativeButton("Cancel", null).show()
        }

        private fun menu(n: NoteInfo) = PopupMenu(context, this).apply {
            menu.add("Rename").setOnMenuItemClickListener { ask("Rename", n.title) { store.rename(n.id, it); refresh() }; true }
            menu.add("Move to folder").setOnMenuItemClickListener {
                store.allFolders { all ->
                    val names = listOf("Notes") + all.map { it.second }
                    AlertDialog.Builder(context).setTitle("Move to").setItems(names.toTypedArray()) { _, i ->
                        store.move(n.id, if (i == 0) null else all[i - 1].first); refresh()
                    }.show()
                }; true
            }
            menu.add("Move to trash").setOnMenuItemClickListener { store.trash(n.id, true); refresh(); true }
        }.show()
    }

    private fun ask(title: String, now: String, done: (String) -> Unit) {
        val field = EditText(this).apply { setText(now); setSelectAllOnFocus(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; isSingleLine = true }
        val box = FrameLayout(this).apply { setPadding(px(22), px(8), px(22), 0); addView(field) }
        val d = AlertDialog.Builder(this).setTitle(title).setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ -> field.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }.create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); field.requestFocus()
    }

    private fun icon(res: Int, name: String, click: (View) -> Unit) = ImageView(this).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(INK); contentDescription = name; tooltipText = name
        setPadding(px(10), px(10), px(10), px(10))
        background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, GradientDrawable().apply { setColor(-1); cornerRadius = 14 * dp })
        layoutParams = LinearLayout.LayoutParams(px(46), px(46))
        setOnClickListener(click)
    }
}
