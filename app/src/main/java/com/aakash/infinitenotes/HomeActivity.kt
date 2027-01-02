package com.aakash.infinitenotes

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aakash.infinitenotes.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/** The library: side rail, folders as coloured tiles, notes as pictures. */
class HomeActivity : Activity() {
    private val store by lazy { Store.get(this) }
    private val prefs by lazy { getSharedPreferences("library", MODE_PRIVATE) }
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()

    private var where: Where = Where.All
    private var counts = Counts(0, 0, 0, 0, emptyList())
    private var items: List<Any> = emptyList()
    private val chosen = LinkedHashSet<String>()
    private var selecting = false
    private val pictures = LruCache<String, Bitmap>(80)
    private val decoder = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var sort = Sort.MODIFIED
    private var favFirst = false
    /** How notes are shown: 0 large pictures, 1 small ones, 2 a list. */
    private var looks = 0
    private val small get() = looks == 1
    private val listed get() = looks == 2

    private lateinit var root: FrameLayout
    private lateinit var body: FrameLayout
    private lateinit var grid: RecyclerView
    private lateinit var layout: GridLayoutManager
    private lateinit var rail: Rail
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var bar: FrameLayout
    private lateinit var add: ImageView
    private lateinit var actions: LinearLayout
    private lateinit var empty: TextView
    private var scrolled = 0
    private val headH get() = px(if (resources.configuration.screenHeightDp < 520) 178 else 282)
    private val narrow get() = resources.configuration.screenWidthDp < 600

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Nothing is opened before there is a copy of the notes as they were.
        if (!Store.keep(this)) { android.app.AlertDialog.Builder(this).setCancelable(false).setTitle("Free some space first").setMessage("Before the update changes anything, your notes are copied. There wasn't enough room for the copy. Your notes are safe and unchanged.").setPositiveButton("Try again") { _, _ -> recreate() }.setNegativeButton("Close") { _, _ -> finish() }.show(); return }
        ready = true; Sync.start(this)
        sort = Sort.entries[prefs.getInt("sort", 0)]; favFirst = prefs.getBoolean("fav", false); looks = prefs.getInt("looks", if (prefs.getBoolean("small", false)) 1 else 0)
        home = if (prefs.getBoolean("homeFolders", false)) Where.Folders else Where.All; where = home
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); keepClearOfBars() }
        body = FrameLayout(this)
        root.addView(body, FrameLayout.LayoutParams(-1, -1))
        layout = GridLayoutManager(this, 1)
        grid = RecyclerView(this).apply {
            layoutManager = layout; adapter = cards; clipToPadding = false; isVerticalScrollBarEnabled = false
            itemAnimator?.apply { addDuration = 200; removeDuration = 140; moveDuration = 260; changeDuration = 120 }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(v: RecyclerView, dx: Int, dy: Int) {
                    // A note that comes in above the others is seen: who was at the top stays there.
                    if (dy == 0 && scrolled == 0 && v.canScrollVertically(-1)) v.post { v.scrollToPosition(0) }
                    scrolled = if (!v.canScrollVertically(-1)) 0 else max(0, scrolled + dy); moveHead() }
            })
        }
        body.addView(grid, FrameLayout.LayoutParams(-1, -1))
        title = label("", 30f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        subtitle = label("", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }
        body.addView(title, FrameLayout.LayoutParams(-1, -2)); body.addView(subtitle, FrameLayout.LayoutParams(-1, -2))
        bar = FrameLayout(this)
        body.addView(bar, FrameLayout.LayoutParams(-1, px(56)))
        empty = label("", 16f, Ui.SOFT).apply { gravity = Gravity.CENTER }
        body.addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        actions = LinearLayout(this).apply { background = Ui.round(0xFF38383A.toInt(), px(30).toFloat()); setPadding(px(14), 0, px(14), 0); translationY = px(120).toFloat(); isClickable = true }
        body.addView(actions, FrameLayout.LayoutParams(-2, px(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(14) })
        add = ImageView(this).apply {
            setImageResource(R.drawable.ic_compose); contentDescription = "New note"; setPadding(px(17), px(17), px(17), px(17))
            background = Ui.ripple(Ui.oval(Ui.RAIL), px(28).toFloat()); elevation = 6 * dp; springy(); setOnClickListener { showNew() }
        }
        body.addView(add, FrameLayout.LayoutParams(px(56), px(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(28), px(28)) })
        rail = Rail()
        root.addView(rail, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        onBack(::goBack)
        root.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) root.post { arrange(r - l) } }
        if (state == null) incoming(intent)
    }

    private var ready = false
    private val heard: () -> Unit = { if (!selecting) refresh() }
    override fun onStop() { super.onStop(); if (ready) DriftJob.soon(this) }
    override fun onPause() { super.onPause(); Sync.ears.remove(heard); if (ready) { Drift.get(this).ears.remove(drifted); Drift.poke(this) }; window.decorView.removeCallbacks(beat) }
    private var beats = 0; private var synced = 0L
    private val drifted: () -> Unit = { val d = Drift.get(this); showCloud(); if (d.last != synced) { synced = d.last; if (!selecting) refresh() } }
    private var cloud: CloudView? = null
    /** The cloud in the row of icons: only while books are on their way, or when something is in the way. */
    private fun showCloud() { val v = cloud ?: return; val d = Drift.get(this); val bad = d.state == Drift.State.OUT || d.state == Drift.State.FULL; val on = d.on && (d.part >= 0 || bad); v.part = if (d.part >= 0) d.part else null; v.tint(if (bad) 0xFFFF8A34.toInt() else Ui.TEXT); v.icon(if (d.state == Drift.State.OUT) R.drawable.ic_cloud_off else R.drawable.ic_cloud)
        if (on != (v.visibility == View.VISIBLE)) { if (on) { v.visibility = View.VISIBLE; v.pop() } else v.animate().alpha(0f).setDuration(220).withEndAction { v.visibility = View.GONE; v.alpha = 1f }.start() } }
    /** While the library is open, a note somebody shares appears by itself. */
    private val beat: Runnable = object : Runnable { override fun run() { Sync.come(); if (beats++ % 3 == 0) Drift.poke(this@HomeActivity); window.decorView.removeCallbacks(this); window.decorView.postDelayed(this, 10_000) } }
    override fun onResume() { super.onResume(); if (!ready) return; refresh(); Sync.ears.add(heard); Drift.get(this).ears.add(drifted); beat.run(); Reader.news = { if (where is Where.Search && !selecting) refresh() }; Reader.catchUp(applicationContext); Lecture.catchUp(applicationContext); Speech.catchUp(applicationContext) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (ready) incoming(i) }

    /** "Open with" or "Share to" from another app. */
    private fun incoming(i: Intent) {
        @Suppress("DEPRECATION")
        val uri = if (i.action == Intent.ACTION_SEND) i.getParcelableExtra(Intent.EXTRA_STREAM) else if (i.action == Intent.ACTION_VIEW) i.data else null
        if (uri != null) look(uri)
    }

    /** All notes or Folders, whichever was opened last. The app opens here, and Back leaves from here. */
    private var home: Where = Where.All

    @Deprecated("Deprecated in Java")
    @Suppress("MissingSuperCall")
    override fun onBackPressed() = goBack()

    /** One step at a time: close what is open, then undo the selection, then go home, then leave. */
    fun goBack() {
        val top = Panel.top(root)
        if (top == null && !selecting && rail.open && where !== home) rail.toggle()
        when {
            top != null -> if (!SettingsSheet.back(top)) top.close()
            selecting -> select(false)
            // An open rail closes by itself on the way home; on a home screen it is a step of its own.
            rail.open && where === home -> rail.toggle()
            // A folder inside a folder goes up one level.
            (where as? Where.In)?.folder?.parent != null -> { val up = (where as Where.In).folder.parent; go(counts.folders.find { it.id == up }?.let { Where.In(it) } ?: home) }
            where !== home -> go(home)
            else -> moveTaskToBack(true)
        }
    }

    // ---------------------------------------------------------------- layout

    /** Chooses how many cards fit. Tiles and cards share one grid, so a row is split into small spans. */
    private fun arrange(width: Int) {
        if (width == 0) return
        val left = if (narrow) 0 else px(84)
        // A fresh set of margins: changing the old ones in place is sometimes ignored by Android,
        // which left the cards sitting underneath the rail.
        body.layoutParams = FrameLayout.LayoutParams(-1, -1).apply { setMargins(left, 0, 0, 0) }
        val room = (width - left - px(36)) / dp
        val perRow = if (listed) 1 else max(2, Math.round(room / (if (small) 142f else 212f)))
        val tiles = max(3, (room / 92).toInt())
        layout.spanCount = perRow * tiles
        layout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(n: Int): Int {
                if (items.getOrNull(n) !is FolderInfo) return tiles
                // The last folder fills its row, so notes always start on a new one.
                return if (items.getOrNull(n + 1) is NoteInfo) perRow * (tiles - n % tiles) else perRow
            }
        }
        cardW = (px(room)) / perRow; tileW = px(room) / tiles
        grid.setPadding(px(18), headH, px(18), px(110))
        val short = headH < px(200)
        (title.layoutParams as FrameLayout.LayoutParams).topMargin = px(if (short) 24 else 92)
        (subtitle.layoutParams as FrameLayout.LayoutParams).topMargin = px(if (short) 66 else 138)
        body.requestLayout()
        cards.notifyDataSetChanged(); if (scrolled == 0) grid.scrollToPosition(0); moveHead()
        rail.settle()
    }
    private var cardW = 0
    private var tileW = 0

    /** The title drifts up and fades as you scroll; the buttons stop at the top. */
    private fun moveHead() {
        val rest = headH - px(60)
        bar.translationY = max(px(2), rest - scrolled).toFloat()
        val seen = (1 - scrolled / (rest * .55f)).coerceIn(0f, 1f)
        for (v in listOf(title, subtitle)) { v.translationY = -scrolled * .6f; v.alpha = seen; v.scaleX = .9f + .1f * seen; v.scaleY = v.scaleX }
        bar.background = if (scrolled > rest) android.graphics.drawable.ColorDrawable(0xF0000000.toInt()) else null
    }

    private fun samePlace(a: Where, b: Where) = if (a is Where.In && b is Where.In) a.folder.id == b.folder.id else a == b

    private fun go(to: Where) {
        val same = samePlace(where, to)
        if (to === Where.All || to === Where.Folders) { home = to; prefs.edit().putBoolean("homeFolders", to === Where.Folders).apply() }
        where = to; selecting = false; chosen.clear()
        if (!same) { scrolled = 0; grid.scrollToPosition(0); moveHead() }
        // A short cross-fade, moving slightly in the direction of travel.
        if (!same) { grid.animate().cancel(); grid.alpha = 0f; grid.translationY = px(18).toFloat(); fadeIn = true }
        refresh()
    }
    private var fadeIn = false

    private fun refresh() {
        val asked = where
        store.counts { c ->
            counts = c
            (where as? Where.In)?.let { w -> c.folders.find { it.id == w.folder.id }?.let { if (where === asked) where = Where.In(it) } }
            // With the last one unlocked there is nothing left to show here.
            if (c.locked == 0 && where is Where.Locked) { go(Where.All); return@counts }
            rail.fill(); header()
        }
        store.library(asked, sort, favFirst) { f, n ->
            if (asked !== where && !(asked is Where.In && (where as? Where.In)?.folder?.id == asked.folder.id)) return@library
            show(f + n)
            if (fadeIn) { fadeIn = false; grid.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Ui.EASE).start() }
            header()
        }
    }

    private fun show(new: List<Any>) {
        val old = items; val top = !grid.canScrollVertically(-1)
        fun id(a: Any) = if (a is FolderInfo) a.id else (a as NoteInfo).id
        items = new
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = new.size
            override fun areItemsTheSame(a: Int, b: Int) = id(old[a]) == id(new[b])
            override fun areContentsTheSame(a: Int, b: Int) = false
            override fun getChangePayload(a: Int, b: Int) = "same"
        }).dispatchUpdatesTo(cards)
        // At the top it stays at the top, so something new above the rest is not half hidden.
        if (top && new.size > old.size) { grid.scrollToPosition(0); scrolled = 0; moveHead() }
        empty.text = if (new.isNotEmpty()) "" else when (where) { is Where.Trash -> "Recycle bin is empty"; is Where.Folders -> "No folders"; is Where.Search -> ""; else -> "No notes" }
    }

    private fun header() {
        fun n(c: Int, w: String) = "$c $w" + if (c == 1) "" else "s"
        val w = where
        title.text = if (selecting) (if (chosen.isEmpty()) "Select items" else "${chosen.size} selected") else when (w) {
            is Where.All -> "All notes"; is Where.Locked -> "Locked notes"; is Where.Imported -> "Recently imported"; is Where.Trash -> "Recycle bin"
            is Where.Folders -> "Folders"; is Where.In -> w.folder.name; is Where.Search -> "Search"
        }
        val fs = items.count { it is FolderInfo }; val ns = items.size - fs
        subtitle.text = if (selecting) "" else if (fs > 0) n(fs, "folder") + (if (ns > 0) ", " + n(ns, "note") else "") else n(ns, "note")
        val kind = if (selecting) "select" + chosen.size + items.size else if (w is Where.Search) "search" else "plain" + ((w as? Where.In)?.folder?.let { it.id + it.name + it.color } ?: w)
        if (w !is Where.Search) showTags()
        if (bar.tag != kind) { bar.tag = kind; bar.removeAllViews(); if (selecting) selectBar() else if (w is Where.Search) searchBar() else plainBar(w) }
        val on = selecting && chosen.isNotEmpty()
        if (on) fillActions()
        actions.animate().translationY(if (on) 0f else px(120).toFloat()).setDuration(300).setInterpolator(Ui.EASE).start()
        val canAdd = !selecting && w !is Where.Trash && w !is Where.Locked
        add.animate().scaleX(if (canAdd) 1f else 0f).scaleY(if (canAdd) 1f else 0f).setDuration(220).setInterpolator(Ui.EASE).start()
        add.isEnabled = canAdd
    }

    // ---------------------------------------------------------------- the row under the title

    private fun plainBar(w: Where) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), 0, px(16), 0) }
        if (narrow) row.addView(iconButton(R.drawable.ic_menu, "Menu", Ui.TEXT) { rail.toggle() })
        val trail = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (w is Where.In) {
            trail.setPadding(px(8), 0, px(18), 0)
            trail.addView(iconButton(R.drawable.ic_home, "Folders", Ui.SOFT, 40, 10) { go(Where.Folders) })
            val chain = ArrayList<FolderInfo>(); var f: FolderInfo? = w.folder
            while (f != null && chain.size < 20) { chain.add(0, f); f = counts.folders.find { it.id == f!!.parent } }
            for (c in chain) {
                trail.addView(label("›", 20f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(4); marginEnd = px(8); bottomMargin = px(2) })
                trail.addView(ImageView(this).apply { setImageResource(R.drawable.ic_folder_solid); imageTintList = ColorStateList.valueOf(c.color) }, LinearLayout.LayoutParams(px(24), px(24)))
                trail.addView(label(c.name, 14f, bold = true).apply { setPadding(px(8), px(10), px(4), px(10)); setOnClickListener { if (c.id != w.folder.id) go(Where.In(c)) } })
            }
            row.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; background = Ui.round(Ui.MENU, px(24).toFloat()); clipToOutline = true; addView(trail, FrameLayout.LayoutParams(-2, -1))
            }, LinearLayout.LayoutParams(0, px(48), 1f).apply { marginEnd = px(12) })
        } else row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(CloudView(this, R.drawable.ic_cloud, Ui.TEXT, 0xFF3A3A3D.toInt()).apply { contentDescription = "Sync"; visibility = View.GONE; setPadding(px(11), px(11), px(11), px(11)); springy(); setOnClickListener { SettingsSheet(this@HomeActivity, root, SettingsSheet.SYNC) {} } }.also { cloud = it }, LinearLayout.LayoutParams(px(44), px(44)).apply { marginEnd = px(2) }); showCloud()
        if (w !is Where.Trash) {
            if (w !is Where.Locked) row.addView(iconButton(R.drawable.ic_pdf_add, "Import PDF", Ui.TEXT) { pickPdf() })
            row.addView(iconButton(R.drawable.ic_search, "Search", Ui.TEXT) { go(Where.Search("")) })
        }
        row.addView(iconButton(R.drawable.ic_more, "More options", Ui.TEXT, 40) { more(it) })
        bar.addView(row, FrameLayout.LayoutParams(-1, -1))
    }

    /** The PDF being chosen is one that a shared book is waiting for. */
    private var wanted = false

    private fun more(anchor: View) {
        val w = where
        val rows = ArrayList<Choice>()
        fun row(t: String, on: Boolean = false, act: () -> Unit) { rows.add(Choice(t, checked = on, act = act)) }
        if (items.any { it is NoteInfo }) row("Select") { select(true) }
        if (w is Where.Trash) { if (items.isNotEmpty()) row("Empty") { confirm("Delete everything in the recycle bin?$every") { items.forEach { store.purge((it as NoteInfo).id) }; refresh() } } }
        else {
            row("View") { Panel.menu(root, anchor, listOf("Large pictures", "Small pictures", "List").mapIndexed { s, n ->
                Choice(n, checked = looks == s) { looks = s; prefs.edit().putInt("looks", s).apply(); arrange(root.width - root.paddingLeft - root.paddingRight) } }) }
            row("Sort") { Panel.menu(root, anchor, Sort.entries.map { s -> Choice(s.label, checked = sort == s) { sort = s; prefs.edit().putInt("sort", s.ordinal).apply(); refresh() } }) }
            row("Create folder") { newFolder((w as? Where.In)?.folder?.id) }
            row("Manage folders") { rail.manage() }
            row("Settings") { SettingsSheet(this, root) {} }
            row("Pin favourites to top", favFirst) { favFirst = !favFirst; prefs.edit().putBoolean("fav", favFirst).apply(); refresh() }
        }
        if (rows.isNotEmpty()) Panel.menu(root, anchor, rows)
    }

    private fun searchBar() {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(Ui.MENU, px(24).toFloat()) }
        val keys = getSystemService(InputMethodManager::class.java)
        val field = EditText(this).apply {
            hint = "Search everything"; setHintTextColor(Ui.SOFT); setTextColor(Ui.TEXT); textSize = 16f; background = null; isSingleLine = true; contentDescription = "Search titles"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable) { where = Where.Search(e.toString().trim()); refresh(); showTags() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        row.addView(iconButton(R.drawable.ic_back, "Close search", Ui.TEXT) { keys.hideSoftInputFromWindow(field.windowToken, 0); goBack() })
        row.addView(field, LinearLayout.LayoutParams(0, -1, 1f))
        bar.addView(row, FrameLayout.LayoutParams(-1, px(48), Gravity.CENTER_VERTICAL).apply { marginStart = px(8); marginEnd = px(20) })
        field.requestFocus(); field.postDelayed({ keys.showSoftInput(field, 0) }, 120); finder = field; showTags()
    }
    private var finder: EditText? = null
    private var tagRow: View? = null
    /** All tags under the empty search field; a tap finds their notes. */
    private fun showTags() { tagRow?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; tagRow = null; if ((where as? Where.Search)?.text?.isEmpty() != true) return
        store.tags("") { _, all -> if (all.isEmpty() || tagRow != null || (where as? Where.Search)?.text?.isEmpty() != true) return@tags; val row = Wrap(this, px(9)); for (t in all.take(40)) row.addView(Inserts.chip(this, t, false) { finder?.setText("#$t"); finder?.setSelection(t.length + 1) }.apply { text = "#  $t" }); val host = empty.parent as android.view.ViewGroup; tagRow = row; host.addView(row, if (host is FrameLayout) FrameLayout.LayoutParams(-1, -2).apply { topMargin = bar.bottom + px(18); marginStart = px(28); marginEnd = px(28) } else android.view.ViewGroup.LayoutParams(-1, -2)) } }

    // ---------------------------------------------------------------- selecting

    private fun select(on: Boolean, first: String? = null) {
        selecting = on; chosen.clear(); if (first != null) chosen.add(first)
        header(); cards.notifyItemRangeChanged(0, items.size, "same")
    }

    private fun toggle(id: String) { if (!chosen.remove(id)) chosen.add(id); header(); cards.notifyItemRangeChanged(0, items.size, "same") }

    private fun selectBar() {
        val all = items.map { if (it is FolderInfo) it.id else (it as NoteInfo).id }
        val on = all.isNotEmpty() && chosen.containsAll(all)
        bar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = "Select all"
            addView(Check(on, false), LinearLayout.LayoutParams(px(24), px(24))); addView(label("All", 12f).apply { gravity = Gravity.CENTER })
            setOnClickListener { chosen.clear(); if (!on) chosen.addAll(all); header(); cards.notifyItemRangeChanged(0, items.size, "same") }
        }, FrameLayout.LayoutParams(px(60), -2, Gravity.CENTER_VERTICAL).apply { marginStart = px(10) })
        bar.addView(label("Cancel", 17f, bold = true).apply { setPadding(px(14), px(10), px(14), px(10)); background = Ui.ripple(null, px(20).toFloat()); setOnClickListener { select(false) } },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = px(14) })
    }

    private fun fillActions() {
        actions.removeAllViews()
        val folders = items.filterIsInstance<FolderInfo>().filter { it.id in chosen }; val wide = if (folders.isEmpty()) 72 else 84
        fun act(res: Int, name: String, f: (View) -> Unit) = actions.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; contentDescription = name; background = Ui.ripple(null, px(16).toFloat())
            addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(23), px(23)))
            addView(label(name, 12f).apply { gravity = Gravity.CENTER }); springy(); setOnClickListener(f)
        }, LinearLayout.LayoutParams(px(wide), -1))
        val ids = chosen.toList()
        val one = items.filterIsInstance<NoteInfo>().find { it.id == ids.singleOrNull() }
        fun done() { select(false); refresh() }
        if (where is Where.Trash) {
            act(R.drawable.ic_restore, "Restore") { ids.forEach { store.trash(it, false) }; done() }
            act(R.drawable.ic_trash, "Delete") { confirm((if (ids.size == 1) "Delete this note for good?" else "Delete ${ids.size} notes for good?") + every) { ids.forEach(store::purge); done() } }
            return
        }
        if (folders.isNotEmpty()) {
            // Folders, alone or together with notes: what Samsung Notes offers for them.
            val notes = ids - folders.map { it.id }.toSet()
            act(R.drawable.ic_move, "Move") { v -> pickFolder(root, v, store, (where as? Where.In)?.folder?.id, above = true, without = folders.map { it.id }.toSet()) { f -> folders.forEach { store.moveFolder(it.id, f?.id) }; notes.forEach { store.move(it, f?.id) }; done() } }
            if (notes.isEmpty()) act(R.drawable.ic_folder_colour, "Folder colour") { v -> recolour(v, folders, above = true) { done() } }
            if (ids.size == 1) act(R.drawable.ic_rename, "Rename") { rename(folders[0]) { done() } }
            act(R.drawable.ic_trash, "Delete") { deleteFolders(folders, notes) { done() } }
            return
        }
        act(R.drawable.ic_move, "Move") { v -> pickFolder(root, v, store, (where as? Where.In)?.folder?.id, above = true) { f -> ids.forEach { store.move(it, f?.id) }; done() } }
        val shut = items.filterIsInstance<NoteInfo>().filter { it.id in chosen && it.locked }
        /** Locked notes give nothing away before they are opened. */
        fun open(f: () -> Unit) = if (shut.isEmpty()) f() else Lock.ask(this, f)
        val all = shut.size == ids.size && ids.isNotEmpty()
        act(if (all) R.drawable.ic_unlock else R.drawable.ic_lock, if (all) "Unlock" else "Lock") { Lock.set(this, store, ids, !all) { done() } }
        act(R.drawable.ic_share, "Share") { v -> open { Panel.menu(root, v, listOf(
            Choice("PDF", R.drawable.ic_pdf) { Export.make(this, store, ids, { listOf(Export.pdf(this, it)) }) { Export.share(this, it) }; done() },
            Choice("Image", R.drawable.ic_image) { Export.make(this, store, ids, { Export.pictures(this, it) }) { Export.share(this, it) }; done() }), above = true) } }
        act(R.drawable.ic_trash, "Delete") { open { confirm(if (ids.size == 1) "Move this note to the recycle bin?" else "Move ${ids.size} notes to the recycle bin?", "Move") { ids.forEach { store.trash(it, true) }; done() } } }
        act(R.drawable.ic_more, "More") { v ->
            val notes = items.filterIsInstance<NoteInfo>().filter { it.id in chosen }
            val fav = notes.all { it.fav }
            val rows = ArrayList<Choice>()
            rows.add(Choice("Save as") { open { Panel.menu(root, v, listOfNotNull(
                if (one != null) Choice("PDF", R.drawable.ic_pdf) { Export.make(this, store, ids, { listOf(Export.pdf(this, it)) }) { Export.saveAs(this, it[0]) }; done() } else null,
                Choice("Image", R.drawable.ic_image) { Export.make(this, store, ids, { Export.pictures(this, it) }) { Export.gallery(this, it) }; done() }), above = true) } })
            rows.add(Choice(if (ids.size == 1) "Duplicate note" else "Duplicate notes") { ids.forEach(store::duplicate); done() })
            rows.add(Choice(if (fav) "Remove from favourites" else "Add to favourites") { ids.forEach { store.favourite(it, !fav) }; done() })
            if (one != null) rows.add(Choice("Rename") { Panel.ask(root, "Rename", one.title) { t, _ -> store.rename(one.id, t); done() } })
            if (one != null) rows.add(Choice("Details") { details(one) })
            Panel.menu(root, v, rows, above = true)
        }
    }

    private fun rename(f: FolderInfo, done: () -> Unit) = Panel.ask(root, "Rename folder", f.name) { t, _ -> store.editFolder(f.id, t, f.color); done() }

    private fun recolour(v: View, l: List<FolderInfo>, above: Boolean = false, done: () -> Unit) {
        lateinit var p: Panel; val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), px(14), px(14), px(14)) }; val now = l.map { it.color }.distinct().singleOrNull()
        for (part in Ui.FOLDERS.toList().chunked(5)) box.addView(LinearLayout(this).apply { for (c in part) addView(ColorDot(context, c, 13f, c == now).apply { contentDescription = "Folder colour ${Ui.FOLDERS.indexOf(c) + 1}"; setOnClickListener { p.close(); l.forEach { store.editFolder(it.id, it.name, c) }; done() } }, LinearLayout.LayoutParams(px(48), px(48))) })
        p = Panel.at(root, v, box, over = !above, above = above, color = Ui.MENU)
    }

    /** As in Samsung Notes, the notes inside go to the recycle bin, where they can be brought back. */
    private fun deleteFolders(l: List<FolderInfo>, notes: List<String>, done: () -> Unit) {
        fun full(f: FolderInfo): Int = f.count + counts.folders.filter { it.parent == f.id }.sumOf(::full)
        val n = l.sumOf(::full) + notes.size; val what = if (l.size == 1) "\"${l[0].name}\"" else "${l.size} folders"
        confirm("Delete $what?" + if (n > 0) "\n\n" + (if (n == 1) "1 note goes" else "$n notes go") + " to the recycle bin." else "") { l.forEach { store.removeFolder(it.id) }; notes.forEach { store.trash(it, true) }
            if (l.any { it.id == (where as? Where.In)?.folder?.id }) go(Where.Folders); done() }
    }

    private fun confirm(text: String, word: String = "Delete", yes: () -> Unit) = sure(root, text, word, yes)
    /** What is deleted for good is gone on the other devices too. */
    private val every get() = if (Drift.on(this)) "\n\nIt is deleted on all your devices." else ""

    private fun details(n: NoteInfo) {
        val f = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(22), px(24), px(24)) }
        box.addView(label(n.title.ifEmpty { "Untitled" }, 19f, bold = true))
        for ((k, v) in listOf("Folder" to (counts.folders.find { it.id == n.folder }?.name ?: "None"), "Type" to if (n.kind == INFINITE) "Infinite page" else "Pages",
            "Created" to f.format(Date(n.created)), "Modified" to f.format(Date(n.updated)))) {
            box.addView(label(k, 12f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(14) }); box.addView(label(v, 16f))
        }
        Panel.middle(root, box, 340)
    }

    // ---------------------------------------------------------------- new notes

    private fun turn(res: Int) { add.animate().rotation(if (res == R.drawable.ic_close) 90f else 0f).setDuration(220).setInterpolator(Ui.EASE).start()
        add.setImageResource(res); add.imageTintList = if (res == R.drawable.ic_close) ColorStateList.valueOf(Ui.TEXT) else null }

    private fun showNew() {
        val folder = (where as? Where.In)?.folder?.id
        turn(R.drawable.ic_close)
        Panel.menu(root, add, listOf(
            Choice("Note", R.drawable.ic_notes) { open(Prefs.get(this).let { store.create(PAGED, now(), folder, listOf(it.newPage()), view = it.view) }, add) },
            Choice("Infinite page", R.drawable.ic_infinite) { open(store.create(INFINITE, now(), folder, emptyList()), add) },
            Choice("Import PDF", R.drawable.ic_pdf_add) { pickPdf() }), above = true) { turn(R.drawable.ic_compose) }
    }

    private fun newFolder(parent: String?) = Panel.ask(root, "Create folder", "", Ui.FOLDERS[counts.folders.size % Ui.FOLDERS.size]) { n, c -> store.addFolder(n, parent, c); refresh() }

    private fun now() = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date())

    /** The note grows out of whatever was tapped. */
    private fun open(id: String, from: View) = startActivity(Intent(this, MainActivity::class.java).putExtra("note", id).putExtra("find", (where as? Where.Search)?.text).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height).toBundle())

    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private val bringing = HashMap<String, Float>()
    private fun each(f: (Card) -> Unit) { for (i in 0 until grid.childCount) (grid.getChildAt(i) as? Card)?.let(f) }
    /** Fetches the book of a note from Drive, and opens the note once it is here. */
    private fun bring(n: NoteInfo, from: View) { if (n.id in bringing) return; bringing[n.id] = -1f; from.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); each { if (it.id == n.id) it.far(-1f) }
        Drift.get(this).bring(n.id, { p -> if (n.id in bringing) { bringing[n.id] = p; each { if (it.id == n.id) it.far(p) } } }) { r -> bringing.remove(n.id); each { if (it.id == n.id) it.far(null) }; if (isDestroyed) return@bring; refresh(); if (!hasWindowFocus() && r == Drift.Got.ALL) return@bring
            when (r) { Drift.Got.ALL -> if (n.locked) Lock.ask(this) { Lock.passed = n.id; open(n.id, from) } else open(n.id, from)
                Drift.Got.MISSING -> if (n.lacks) Together(this, root).lacking(n) { wanted = true; pickPdf() } else say("Not in Drive yet. Open the app on your other device")
                Drift.Got.FAILED -> if (n.lacks) Together(this, root).lacking(n) { wanted = true; pickPdf() } else say("No internet") } } }

    private fun pickPdf() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE), 1)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == Permit.CODE) { Permit.answer(this, data); return }
        if (result == RESULT_OK) Export.placed(this, code, data)
        if (code == 1 && result == RESULT_OK) data?.data?.let { look(it, wanted) { import(it) } }; if (code == 1) wanted = false
    }

    /** A PDF from another app is only shown. It becomes a note when the person says so. */
    private fun look(uri: Uri, only: Boolean = false, otherwise: () -> Unit = { read(uri) }) {
        val turn = android.widget.ProgressBar(this).apply { pop(250) }; root.addView(turn, FrameLayout.LayoutParams(px(44), px(44), Gravity.CENTER))
        kotlin.concurrent.thread { val f = java.io.File(cacheDir, "came-${System.nanoTime()}.pdf")
            val got = runCatching { contentResolver.openInputStream(uri)!!.use { a -> f.outputStream().use { a.copyTo(it) } }; Pack.read(f) to if (Pack.read(f) == null) Sync.expected(f) else null }.onFailure { android.util.Log.w("SYNC", "file", it) }.getOrNull(); val i = got?.first; val note = got?.second?.note
            if (i == null) f.delete()
            runOnUiThread { root.removeView(turn); when {
                i != null -> Together(this, root).welcome(f, i, otherwise) { enter(it) }
                note != null -> enter(note); only -> Toast.makeText(this, "This isn't the file", Toast.LENGTH_LONG).show(); else -> otherwise() } } } }
    /** Into a shared note that has just arrived. It grows out of the middle, where its card was. */
    private fun enter(note: String) { val own = getSystemService(android.app.ActivityManager::class.java).appTasks.any { runCatching { it.taskInfo.taskId == taskId }.getOrDefault(false) }; refresh()
        startActivity(Intent(this, MainActivity::class.java).putExtra("note", note).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or if (own) 0 else Intent.FLAG_ACTIVITY_NEW_TASK), ActivityOptions.makeScaleUpAnimation(root, root.width / 4, root.height / 4, root.width / 2, root.height / 2).toBundle()); if (!own) finish() }
    private fun read(uri: Uri) { val id = UUID.randomUUID().toString(); val own = getSystemService(android.app.ActivityManager::class.java).appTasks.any { runCatching { it.taskInfo.taskId == taskId }.getOrDefault(false) }
        store.background {
            val note = runCatching { val file = Pdfs.file(this, id)
                try { contentResolver.openInputStream(uri)!!.use { a -> file.outputStream().use { a.copyTo(it) } }; val name = fileName(uri)?.removeSuffix(".pdf") ?: "PDF"; store.fileName(id, name); store.draft(name, Pdfs.sheets(this, id), Prefs.get(this).view) } catch (e: Throwable) { file.delete(); throw e } }.getOrNull()
            runOnUiThread { if (note == null) Toast.makeText(this, "This PDF can't be opened. It may be locked with a password.", Toast.LENGTH_LONG).show()
                else { store.dropDrafts(note); startActivity(Intent(this, MainActivity::class.java).putExtra("note", note).putExtra("reader", true).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or if (own) 0 else Intent.FLAG_ACTIVITY_NEW_TASK)); if (!own) finish() } } } }
    private fun fileName(uri: Uri) = runCatching { contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun import(uri: Uri) {
        val id = UUID.randomUUID().toString(); val folder = (where as? Where.In)?.folder?.id
        store.background {
            val note = runCatching {
                val file = Pdfs.file(this, id)
                try {
                    contentResolver.openInputStream(uri)!!.use { a -> file.outputStream().use { a.copyTo(it) } }
                    val name = runCatching {
                        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull()
                    if (name != null) store.fileName(id, name.removeSuffix(".pdf"))
                    store.create(PAGED, name?.removeSuffix(".pdf") ?: now(), folder, Pdfs.sheets(this, id), imported = true, view = Prefs.get(this).view)
                } catch (e: Throwable) { file.delete(); throw e }
            }.getOrNull()
            runOnUiThread {
                if (note != null) open(note, add)
                else Toast.makeText(this, "This PDF can't be opened. It may be locked with a password.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------------------------------------------------------------- cards

    private class Holder(v: View) : RecyclerView.ViewHolder(v)

    private val cards = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(n: Int) = if (items[n] is FolderInfo) 0 else 1
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = Holder(if (t == 0) Tile() else Card())
        override fun onBindViewHolder(h: Holder, n: Int) { val i = items[n]; if (i is FolderInfo) (h.itemView as Tile).show(i) else (h.itemView as Card).show(i as NoteInfo) }
    }

    /** A coloured folder with paper peeking out behind a frosted front. */
    private inner class Tile : View(this) {
        private lateinit var f: FolderInfo
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private val r = RectF()
        init { layoutParams = ViewGroup.LayoutParams(-1, px(94)); springy(.94f) }

        fun show(i: FolderInfo) {
            f = i; contentDescription = i.name; invalidate()
            setOnClickListener { if (selecting) toggle(i.id) else go(Where.In(i)) }
            setOnLongClickListener { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); if (!selecting) select(true, i.id) else toggle(i.id); true }
            val on = i.id in chosen; if (tick != selecting || on != ticked) { val pop = tick != selecting || on; tick = selecting; ticked = on; if (tick && pop) android.animation.ValueAnimator.ofFloat(.4f, 1f).apply { duration = 240; interpolator = Ui.BOUNCE; addUpdateListener { grow = it.animatedValue as Float; invalidate() } }.start() }
        }

        private var tick = false; private var ticked = false; private var grow = 1f
        // Painted once into a picture: the clipping and gradients are heavy work for a graphics chip.
        private var done: Bitmap? = null
        private var key = ""
        override fun onDraw(c: Canvas) {
            if (width == 0 || height == 0) return
            val want = "${f.name}/${f.count}/${f.color}/$width/$tick"
            if (want != key) { key = want; done = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paint(Canvas(it)) } }
            c.drawBitmap(done!!, 0f, 0f, null)
            if (tick) { val cell = if (tileW > 0) min(tileW, width) else width; val s = min(cell - 12 * dp, 80 * dp); drawTick(c, p, (cell - s) / 2 + 15 * dp, 21 * dp, 10 * dp * grow, ticked, dp) }
        }

        private fun paint(c: Canvas) {
            val cell = if (tileW > 0) min(tileW, width) else width; val s = min(cell - 12 * dp, 80 * dp); val x = (cell - s) / 2; val y = 6 * dp; val u = s / 80
            p.shader = null; p.style = Paint.Style.FILL
            path.reset(); r.set(x, y, x + s, y + s); path.addRoundRect(r, 9 * u, 9 * u, Path.Direction.CW)
            c.save(); c.clipPath(path)
            c.drawColor(f.color)
            p.color = 0xCCFFFFFF.toInt(); c.drawRoundRect(x + 40 * u, y + 14 * u, x + 64 * u, y + 70 * u, 2 * u, 2 * u, p)
            p.color = Color.WHITE; c.drawRoundRect(x + 16 * u, y + 9 * u, x + 60 * u, y + 70 * u, 2 * u, 2 * u, p)
            // Frosted front, with the paper showing through as a soft light band.
            val edge = mix(f.color, 0xFF3C3C40.toInt(), .62f); val mid = 0xFF6A6A6C.toInt()
            path.reset(); path.moveTo(x, y + 18 * u); path.lineTo(x + 34 * u, y + 18 * u)
            path.cubicTo(x + 42 * u, y + 18 * u, x + 42 * u, y + 27 * u, x + 51 * u, y + 27 * u)
            path.lineTo(x + s, y + 27 * u); path.lineTo(x + s, y + s); path.lineTo(x, y + s); path.close()
            p.shader = LinearGradient(x, 0f, x + s, 0f, intArrayOf(edge, edge, mid, mid, edge, edge), floatArrayOf(0f, .12f, .3f, .62f, .82f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, p); p.shader = null
            p.color = 0xFFC9C9CC.toInt(); p.textSize = 11 * u; p.typeface = Typeface.DEFAULT; if (!tick) c.drawText("${f.count}", x + 9 * u, y + 33 * u, p)
            p.color = Color.WHITE; p.textSize = 12.5f * u; p.typeface = Ui.medium
            c.drawText(TextUtils.ellipsize(f.name, android.text.TextPaint(p), s - 17 * u, TextUtils.TruncateAt.END).toString(), x + 9 * u, y + 70 * u, p)
            c.restore()
        }
    }

    private fun mix(a: Int, b: Int, t: Float) = android.animation.ArgbEvaluator().evaluate(t, a, b) as Int

    private fun folderMenu(v: View, f: FolderInfo) = Panel.menu(root, v, listOf(
        Choice("Move", R.drawable.ic_move) { pickFolder(root, v, store, f.parent, without = setOf(f.id)) { t -> store.moveFolder(f.id, t?.id); refresh() } },
        Choice("Folder colour", R.drawable.ic_folder_colour) { recolour(v, listOf(f)) { refresh() } },
        Choice("Rename", R.drawable.ic_rename) { rename(f) { refresh() } },
        Choice("Create subfolder", R.drawable.ic_folder_new) { newFolder(f.id) },
        Choice("Delete", R.drawable.ic_trash) { deleteFolders(listOf(f), emptyList()) { refresh() } }))

    /** Samsung's round tick: white with a dark tick, or a white ring over what is behind it. */
    private fun drawTick(c: Canvas, p: Paint, x: Float, y: Float, r: Float, on: Boolean, dp: Float) {
        p.shader = null; p.style = Paint.Style.FILL; p.color = if (on) 0xFFFAFAFA.toInt() else 0x80000000.toInt(); c.drawCircle(x, y, r, p)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = .7f * dp; p.color = 0xB0555558.toInt(); c.drawCircle(x, y, r, p)
        if (!on) { p.strokeWidth = 1.7f * dp; p.color = 0xFFFAFAFA.toInt(); c.drawCircle(x, y, r - 1.2f * dp, p) }
        else { val k = r / 10; p.strokeWidth = 1.7f * k; p.color = 0xFF2B2B2D.toInt(); c.drawLine(x - 4.6f * k, y - .4f * k, x - 1.3f * k, y + 2.9f * k, p); c.drawLine(x - 1.3f * k, y + 2.9f * k, x + 4.8f * k, y - 2.8f * k, p) }
        p.style = Paint.Style.FILL
    }

    private inner class Card : FrameLayout(this) {
        private val picture = ImageView(context).apply {
            clipToOutline = true; background = Ui.round(Color.WHITE, 12 * dp); scaleType = ImageView.ScaleType.MATRIX
        }
        private val name = context.label("", 14.5f, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER }
        private val date = context.label("", 12f, Ui.SOFT).apply { gravity = Gravity.CENTER }
        private val star = ImageView(context).apply { setImageResource(R.drawable.ic_star_on) }
        private val check = Check(false, true)
        /** Who else reads this book. */
        private val face = Face(context, null, Color.WHITE)
        private val get = context.label("Get the book", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = Ui.round(0xE03E7BFA.toInt(), 15 * dp); setPadding(px(12), 0, px(12), 0) }
        /** The book is in Drive; a tap brings it here. */
        private val far = CloudView(context, R.drawable.ic_cloud_down, 0xFF3C3C40.toInt(), 0x22000000, 2.4f).apply { background = Ui.oval(0xF2FFFFFF.toInt()); setPadding(px(8), px(8), px(8), px(8)); contentDescription = "In Drive"; elevation = 2 * dp; visibility = GONE }
        var id = ""; private set
        fun far(part: Float?) { far.part = part }
        private val seal = ImageView(context).apply { setImageResource(R.drawable.ic_lock_solid); imageTintList = ColorStateList.valueOf(0xFF9A9A9E.toInt()); contentDescription = "Locked"; visibility = GONE }

        init {
            layoutParams = ViewGroup.LayoutParams(-1, -2); setPadding(px(10), px(3), px(10), px(22)); springy(.96f)
            addView(picture); addView(seal); addView(name); addView(date)
            addView(star, LayoutParams(px(20), px(20), Gravity.END).apply { setMargins(0, px(8), px(8), 0) })
            addView(face, LayoutParams(px(30), px(30))); addView(get); addView(far)
            addView(check, LayoutParams(px(24), px(24)).apply { setMargins(px(3), px(3), 0, 0) })
        }

        fun show(n: NoteInfo) {
            val row = listed; val side = if (row) px(56) else cardW - px(20)
            setPadding(px(10), px(if (row) 6 else 3), px(10), px(if (row) 6 else 22))
            picture.layoutParams = if (row) LayoutParams(side, side) else LayoutParams(-1, side)
            val z = side * (if (row) 34 else 17) / 100; seal.layoutParams = if (row) LayoutParams(z, z).apply { leftMargin = (side - z) / 2; topMargin = (side - z) / 2 } else LayoutParams(z, z, Gravity.CENTER_HORIZONTAL).apply { topMargin = (side - z) / 2 }
            if (n.locked != (seal.visibility == VISIBLE)) picture.background = if (n.locked) android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF3B3B3D.toInt(), 0xFF323234.toInt(), 0xFF242426.toInt())).apply { cornerRadius = 12 * dp } else Ui.round(Color.WHITE, 12 * dp)
           ; seal.visibility = if (n.locked) VISIBLE else GONE
            name.gravity = if (row) Gravity.START else Gravity.CENTER; date.gravity = name.gravity; name.textSize = if (row) 16f else 14.5f
            name.layoutParams = LayoutParams(-1, -2).apply { topMargin = if (row) px(8) else side + px(11); if (row) { leftMargin = side + px(16); rightMargin = px(44) } }
            date.layoutParams = LayoutParams(-1, -2).apply { topMargin = if (row) px(31) else side + px(33); if (row) leftMargin = side + px(16) }
            contentDescription = n.title; name.text = n.title.ifEmpty { "Untitled" }
            val at = if (sort == Sort.CREATED) n.created else n.updated
            date.text = SimpleDateFormat(if (android.text.format.DateUtils.isToday(at)) "h:mm a" else "d MMM", Locale.getDefault()).format(Date(at)).lowercase().let { t -> if (t[0].isDigit() && ":" in t) t else SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(at)) }
            star.visibility = if (n.fav) VISIBLE else GONE
            val q = if (n.book == null) null else Sync.others(n.book).firstOrNull() ?: Sync.person(Sync.book(n.book)?.owner)
            face.person = q; face.visibility = if (q != null && !n.locked) VISIBLE else GONE; val f = px(if (row) 22 else 30); face.layoutParams = LayoutParams(f, f).apply { topMargin = side - f + px(if (row) 2 else -4); leftMargin = side - f + px(if (row) 2 else -4) }
            get.visibility = if (n.lacks) VISIBLE else GONE; get.layoutParams = if (row) LayoutParams(-2, px(30), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = px(44) } else LayoutParams(-2, px(30), Gravity.CENTER_HORIZONTAL).apply { topMargin = side / 2 - px(15) }
            id = n.id; if (n.away && !n.lacks) { val s = px(if (row) 28 else 40); far.visibility = VISIBLE; far.part = bringing[n.id]; far.layoutParams = LayoutParams(s, s).apply { topMargin = if (row) (side - s) / 2 else side - s - px(8); leftMargin = if (row) (side - s) / 2 else px(8) } } else if (far.visibility == VISIBLE) { far.part = null; far.animate().alpha(0f).scaleX(.4f).scaleY(.4f).setDuration(200).withEndAction { far.visibility = GONE; far.alpha = 1f; far.scaleX = 1f; far.scaleY = 1f }.start() }
            check.set(n.id in chosen)
            if (selecting != (check.visibility == VISIBLE)) {
                check.animate().cancel()
                if (selecting) { check.visibility = VISIBLE; check.scaleX = 0f; check.scaleY = 0f; check.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(Ui.BOUNCE).withEndAction(null).start() }
                else check.visibility = GONE
            }
            load(n, side)
            setOnClickListener { if (selecting) toggle(n.id) else if (where is Where.Trash) select(true, n.id) else if (n.away) bring(n, picture) else if (n.lacks) Together(this@HomeActivity, root).lacking(n) { wanted = true; pickPdf() } else if (n.locked) Lock.ask(this@HomeActivity) { Lock.passed = n.id; open(n.id, picture) } else open(n.id, picture) }
            setOnLongClickListener { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); if (!selecting) select(true, n.id) else toggle(n.id); true }
        }

        private fun load(n: NoteInfo, side: Int) {
            if (n.locked) { picture.tag = null; picture.setImageDrawable(null); return }
            val file = store.thumb(n.id); val key = n.id + if (n.cover != null) n.cover + n.title else file.lastModified()
            fun put(b: Bitmap) { picture.setImageBitmap(b); picture.imageMatrix = Matrix().apply { val s = side / b.width.toFloat(); setScale(s, s) } }
            val had = pictures.get(key)
            if (picture.tag != key) { picture.tag = key; picture.setImageDrawable(null) }
            if (had != null) { put(had); return }
            // Not on the save queue: opening a note must never wait for thumbnails.
            decoder.execute {
                val b = (if (n.cover != null) Covers.of(n.cover)?.let { Covers.picture(it, side, side, n.title) } else BitmapFactory.decodeFile(file.path)) ?: return@execute
                runOnUiThread { pictures.put(key, b); if (picture.tag == key) put(b) }
            }
        }
    }

    /** The round tick on a card, or the "All" circle. */
    private inner class Check(private var on: Boolean, private val onPaper: Boolean) : View(this) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { visibility = if (onPaper) GONE else VISIBLE }
        fun set(v: Boolean) { if (v != on) { on = v; invalidate(); scaleX = .7f; scaleY = .7f; animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(Ui.BOUNCE).start() } }
        override fun onDraw(c: Canvas) {
            val x = width / 2f
            if (on || onPaper) drawTick(c, p, x, x, 10 * dp, on, dp) else { p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = 0xFF8A8A8E.toInt(); c.drawCircle(x, x, 10 * dp, p) }
        }
    }

    // ---------------------------------------------------------------- side rail

    /** Icons that widen into names. Tap the menu icon, or drag the rail sideways. */
    private inner class Rail : FrameLayout(this) {
        private val sheet = FrameLayout(context).apply { background = Ui.round(Ui.RAIL, 24 * dp); clipToOutline = true; isClickable = true; elevation = 8 * dp }
        private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(6), 0, px(68)) }
        private var at = 0f                 // 0 closed, 1 open
        private var run: android.animation.ValueAnimator? = null
        private val fades = ArrayList<View>(); private val folds = ArrayList<View>(); private val stretch = ArrayList<View>()
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f; private var downY = 0f; private var from = 0f; private var dragging = false
        private var speed: android.view.VelocityTracker? = null
        val open get() = at > .5f

        init {
            sheet.addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(list, LayoutParams(px(300), -2)) }, LayoutParams(px(300), -1))
            sheet.addView(iconButton(R.drawable.ic_settings, "Settings", Ui.TEXT) { SettingsSheet(this@HomeActivity, root) {} }.apply { background = Ui.ripple(Ui.oval(Ui.RAIL), 22 * dp) }, LayoutParams(px(44), px(44), Gravity.BOTTOM or Gravity.START).apply { setMargins(px(14), 0, 0, px(12)) })
            addView(sheet, LayoutParams(px(72), -1).apply { setMargins(px(10), px(4), 0, px(10)) })
        }

        fun toggle() = slide(if (open) 0f else 1f)
        fun settle() = place(at)

        private fun slide(to: Float) {
            run?.cancel()
            run = android.animation.ValueAnimator.ofFloat(at, to).apply { duration = 340; interpolator = Ui.EASE; addUpdateListener { place(it.animatedValue as Float) }; start() }
        }

        private fun place(t: Float) {
            at = t
            sheet.layoutParams.width = px(72 + 228 * t); sheet.requestLayout()
            sheet.translationX = if (narrow) -(1 - t) * px(90) else 0f
            for (v in fades) v.alpha = ((t - .25f) / .75f).coerceIn(0f, 1f)
            for (v in stretch) v.invalidate()
            for (v in folds) v.visibility = if (t > .02f) VISIBLE else GONE
            sheet.elevation = (2 + 10 * t) * dp
        }

        fun fill() {
            list.removeAllViews(); fades.clear(); folds.clear(); stretch.clear()
            list.addView(FrameLayout(context).apply {
                addView(iconButton(R.drawable.ic_menu, "Menu", Ui.TEXT) { toggle() }, LayoutParams(px(44), px(44), Gravity.CENTER_VERTICAL).apply { marginStart = px(14) })
            }, LinearLayout.LayoutParams(-1, px(66)).apply { bottomMargin = px(8) })
            row(R.drawable.ic_notes, "All notes", counts.all, where is Where.All) { go(Where.All) }
            if (counts.locked > 0) row(if (where is Where.Locked) R.drawable.ic_lock_solid else R.drawable.ic_lock, "Locked notes", counts.locked, where is Where.Locked) { go(Where.Locked) }
            row(R.drawable.ic_imported, "Recently imported", counts.imported, where is Where.Imported) { go(Where.Imported) }
            row(R.drawable.ic_trash, "Recycle bin", counts.trash, where is Where.Trash) { go(Where.Trash) }
            list.addView(object : View(context) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6E6E72.toInt() }
                override fun onDraw(c: Canvas) { var x = 15 * dp; val end = sheet.width - 15 * dp; while (x < end) { c.drawCircle(x, height / 2f, .9f * dp, p); x += 4.6f * dp } }
            }.also { stretch.add(it) }, LinearLayout.LayoutParams(-1, px(14)))
            row(if (where is Where.Folders || where is Where.In) R.drawable.ic_folder_solid else R.drawable.ic_folder_line, "Folders", counts.folders.size, where is Where.Folders || where is Where.In) { go(Where.Folders) }
            fun tree(parent: String?, depth: Int) { for (f in counts.folders) if (f.parent == parent) {
                row(R.drawable.ic_folder_line, f.name, f.count, false, f.color, 34 + depth * 18, f) { go(Where.In(f)) }.also { folds.add(it) }; tree(f.id, depth + 1) } }
            tree(null, 0)
            list.addView(label("Manage folders", 15f, bold = true).apply {
                gravity = Gravity.CENTER; background = Ui.ripple(Ui.round(0xFF606063.toInt(), px(20).toFloat()), px(20).toFloat()); springy(.95f)
                setOnClickListener { manage() }; folds.add(this); fades.add(this)
            }, LinearLayout.LayoutParams(px(200), px(40)).apply { marginStart = px(50); topMargin = px(18) })
            place(at)
        }

        private fun row(res: Int, name: String, count: Int, on: Boolean, tint: Int = Ui.TEXT, inset: Int = 0, folder: FolderInfo? = null, act: () -> Unit): View {
            val r = FrameLayout(context).apply { contentDescription = "Go to $name" }
            r.addView(object : View(context) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.RAIL_ON }
                override fun onDraw(c: Canvas) { if (on) c.drawRoundRect(14 * dp, 6 * dp, sheet.width - 14 * dp, height - 6 * dp, 10 * dp, 10 * dp, p) }
            }.also { stretch.add(it) }, LayoutParams(-1, -1))
            r.addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(tint) }, LayoutParams(px(22), px(22), Gravity.CENTER_VERTICAL).apply { marginStart = px(25 + inset) })
            val t = label(name, 16.5f, bold = on).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            r.addView(t, LayoutParams(px(176 - inset), -2, Gravity.CENTER_VERTICAL).apply { marginStart = px(66 + inset) })
            val c = label("$count", 13f, Ui.SOFT); r.addView(c, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = px(27) })
            fades.add(t); fades.add(c)
            r.setOnClickListener { if (open) slide(0f); act() }
            if (folder != null) r.setOnLongClickListener { folderMenu(r, folder); true }
            list.addView(r, LinearLayout.LayoutParams(-1, px(52)))
            return r
        }

        fun manage() {
            val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(px(10), px(18), px(10), px(12)) }
            lateinit var panel: Panel
            box.addView(label("Folders", 19f, bold = true).apply { setPadding(px(14), 0, 0, px(8)) })
            fun tree(parent: String?, depth: Int) { for (f in counts.folders) if (f.parent == parent) {
                box.addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(px(14 + depth * 18), 0, 0, 0)
                    addView(ImageView(context).apply { setImageResource(R.drawable.ic_folder_line); imageTintList = ColorStateList.valueOf(f.color) }, LinearLayout.LayoutParams(px(22), px(22)))
                    addView(label(f.name, 16f).apply { setPadding(px(14), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(iconButton(R.drawable.ic_more, "Options for ${f.name}", Ui.SOFT) { panel.close(); folderMenu(it, f) })
                }, LinearLayout.LayoutParams(-1, px(50))); tree(f.id, depth + 1) } }
            tree(null, 0)
            box.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(14), 0, 0, 0); background = Ui.ripple(null, px(14).toFloat()); contentDescription = "Create folder"
                addView(ImageView(context).apply { setImageResource(R.drawable.ic_plus); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(22), px(22)))
                addView(label("Create folder", 16f).apply { setPadding(px(14), 0, 0, 0) })
                setOnClickListener { panel.close(); newFolder(null) }
            }, LinearLayout.LayoutParams(-1, px(50)))
            panel = Panel.middle(root, ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(box) }, 340)
        }

        // Dragging: anywhere on the rail, or outside it while it is open.
        private fun mine(e: MotionEvent) = e.x < sheet.x + sheet.width || open

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; from = at; dragging = false; speed?.recycle(); speed = android.view.VelocityTracker.obtain() }
                MotionEvent.ACTION_MOVE -> if (mine(e) && kotlin.math.abs(e.x - downX) > slop && kotlin.math.abs(e.x - downX) > kotlin.math.abs(e.y - downY)) { dragging = true; run?.cancel(); return true }
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN && !mine(e)) return false
            speed?.addMovement(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && kotlin.math.abs(e.x - downX) > slop) dragging = true
                    if (dragging) place((from + (e.x - downX) / px(228)).coerceIn(0f, 1f))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    speed?.computeCurrentVelocity(1000); val v = speed?.xVelocity ?: 0f
                    if (dragging) slide(if (v > 500 * dp) 1f else if (v < -500 * dp) 0f else if (at > .5f) 1f else 0f) else if (open) slide(0f)
                    dragging = false
                }
            }
            return true
        }
    }
}
