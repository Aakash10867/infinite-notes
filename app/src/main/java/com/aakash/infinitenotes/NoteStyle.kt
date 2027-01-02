package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.aakash.infinitenotes.core.*

/** "Note style": the cover and the page, each with everything it can look like. Laid out like Samsung's. */
class NoteStyle(private val act: Activity, private val frame: FrameLayout, private val page: PageView, private val store: Store, private var title: String,
                private val ask: (Int) -> Unit, private val browse: (String) -> Unit, private val closed: () -> Unit) {
    companion object { const val FILE = 16; const val PHOTO = 15; private var last = 0
        private const val PAGE = 0; private const val COVER = 1; private const val PLUS = 2; private const val THEME = 3; private const val DESIGN = 4; private const val NONE = 5; private const val STICKER = 6
        private val pictures = android.util.LruCache<String, Bitmap>(40) }
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    private lateinit var panel: Panel
    private val body = FrameLayout(act)
    private val sheets = page.stack != null
    private val now = page.stack?.pages?.get(page.current)
    private val tint = now?.tint ?: page.tint
    private var style = PageView.Style(now?.paper ?: page.paper, now?.pdf?.takeIf { Styles.own(it) }, now?.pdfPage ?: 0, now?.h ?: A4_H)
    private var cover: Covers.Cover? = null
    private var pageChanged = false; private var coverChanged = false; private var all = false; private var onCover = false; private var tab = if (sheets) last else 0
    private lateinit var coverTile: Swatch; private lateinit var pageTile: Swatch
    private lateinit var coverName: android.widget.TextView; private lateinit var pageName: android.widget.TextView
    private val apply = act.label("Apply", 18f, 0xFF77777B.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = "Apply style" }
    private val which = act.label("", 14.5f, Ui.SOFT).apply { gravity = Gravity.CENTER; contentDescription = "Which pages" }
    private val groups = if (sheets) Templates.groups + listOf("Custom" to emptyList(), "Online" to emptyList()) else listOf("Basic" to listOf(Papers.DOTS, Papers.GRID, Papers.BLANK))
    private val tabs = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
    private val rail = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(px(24)); addView(tabs) }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = true; scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY }

    fun open(anchor: View, coverFirst: Boolean = false) {
        onCover = coverFirst
        val tall = frame.height / dp; val big = if (tall > 1000) 196 else 104
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(10), px(20), px(10), 0) }
        box.addView(FrameLayout(act).apply {
            addView(act.label("Note style", 19f, bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
            addView(act.iconButton(R.drawable.ic_close, "Close", Ui.TEXT, 26, 7) { panel.close() }.apply { background = Ui.ripple(Ui.oval(0xFF454548.toInt()), 13 * dp) }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER_VERTICAL or Gravity.END))
        }, LinearLayout.LayoutParams(-1, px(28)).apply { marginStart = px(14); marginEnd = px(14); bottomMargin = px(18) })
        val row = LinearLayout(act)
        fun large(t: Swatch, on: Boolean): LinearLayout = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = if (on) "Edit cover" else "Page"
            addView(t, LinearLayout.LayoutParams(-1, px(big))); val l = act.label(if (on) "Add cover" else "Page", 15.5f).apply { gravity = Gravity.CENTER }; if (on) coverName = l else pageName = l; addView(l, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(11) })
            springy(.97f); setOnClickListener { onCover = on; fill() } }
        coverTile = Swatch(COVER); pageTile = Swatch(PAGE)
        row.addView(large(coverTile, true), LinearLayout.LayoutParams(0, -2, 1f)); row.addView(large(pageTile, false), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(12) }); box.addView(row)
        body.background = Ui.round(0xFF303032.toInt(), 26 * dp); body.clipToOutline = true
        val room = (tall - 16 - (20 + 46 + big + 32 + 18 + 62) - 40).coerceIn(150f, 552f)
        box.addView(body, LinearLayout.LayoutParams(-1, px(room)).apply { topMargin = px(18) })
        val foot = FrameLayout(act); foot.addView(apply, FrameLayout.LayoutParams(px(150), px(46), Gravity.CENTER)); if (sheets) foot.addView(which, FrameLayout.LayoutParams(px(108), px(46), Gravity.CENTER_VERTICAL or Gravity.END))
        box.addView(foot, LinearLayout.LayoutParams(-1, px(62)))
        apply.background = Ui.ripple(null, px(23).toFloat()); apply.setOnClickListener { if (pageChanged || coverChanged) done() }
        which.background = Ui.ripple(null, px(23).toFloat()); which.setOnClickListener { all = !all; pageChanged = true; fresh() }
        panel = Panel.at(frame, anchor, box, 425, over = true, color = 0xFF252527.toInt(), dim = true) { closed() }
        fill()
        store.cover(page.note) { c -> if (!coverChanged) { cover = Covers.of(c); fresh(); if (onCover) fill() } }
    }
    fun close() = panel.close()

    private fun done() {
        if (coverChanged) store.setCover(page.note, cover?.text())
        if (pageChanged) { if (!all && now != null && now.pdf != null && !Styles.own(now.pdf)) android.widget.Toast.makeText(act, "This page comes from a PDF, so its style stays", android.widget.Toast.LENGTH_SHORT).show(); page.setStyle(style, all) }
        panel.close()
    }
    private fun fresh() {
        apply.setTextColor(if (pageChanged || coverChanged) Ui.TEXT else 0xFF77777B.toInt()); which.text = if (all) "All pages" else "This page"; which.visibility = if (onCover) View.GONE else View.VISIBLE
        coverTile.invalidate(); pageTile.invalidate(); coverTile.on = onCover; pageTile.on = !onCover
        coverName.text = if (cover == null) "Add cover" else "Cover"; coverName.typeface = if (onCover) Ui.medium else null; pageName.typeface = if (onCover) null else Ui.medium
    }

    private fun fill() {
        body.removeAllViews(); (scroll.parent as? FrameLayout)?.removeView(scroll); scroll.removeAllViews(); scroll.scrollTo(0, 0)
        if (onCover) { body.addView(scroll, FrameLayout.LayoutParams(-1, -1)); fillCover() }
        else { body.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(52) }); body.addView(rail, FrameLayout.LayoutParams(-1, px(42)).apply { setMargins(px(8), px(10), px(8), 0) }); fillTabs(); fillPages() }
        fresh()
    }

    private fun fillTabs() {
        tabs.removeAllViews()
        groups.forEachIndexed { n, (name, _) -> tabs.addView(act.label(name, 16f, if (n == tab) Ui.TEXT else 0xFFA2A2A6.toInt(), n == tab).apply {
            gravity = Gravity.CENTER; contentDescription = "Tab $name"; setPadding(px(16), 0, px(16), 0); background = if (n == tab) Ui.round(0xFF29292B.toInt(), 21 * dp) else null
            setOnClickListener { tab = n; if (sheets) last = n; fillTabs(); scroll.scrollTo(0, 0); fillPages(); scroll.alpha = .3f; scroll.animate().alpha(1f).setDuration(180).start() } }, LinearLayout.LayoutParams(-2, px(42))) }
        tabs.post { tabs.getChildAt(tab)?.let { rail.smoothScrollTo((it.left + it.width / 2 - rail.width / 2).coerceAtLeast(0), 0) } }
    }

    private fun tile(name: String, v: View, act1: () -> Unit) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = name; springy(.95f)
        addView(v, LinearLayout.LayoutParams(px(96), px(135.7f))); addView(act.label(name, 13.5f).apply { gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; maxLines = 2 }, LinearLayout.LayoutParams(-1, px(40)).apply { topMargin = px(9) }); setOnClickListener { act1() }
    }
    private fun marks() { fun go(v: View) { if (v is Swatch) v.invalidate(); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) go(v.getChildAt(i)) }; go(scroll); fresh() }
    private fun choose(s: PageView.Style) { if (same(s) && pageChanged) { done(); return }; style = s; pageChanged = true; marks() }
    private fun same(s: PageView.Style) = s.paper == style.paper && s.pdf == style.pdf && s.pdfPage == style.pdfPage

    private fun fillPages() {
        scroll.removeAllViews()
        val name = groups[tab].first
        if (name == "Online") { fillOnline(); return }
        val grid = GridLayout(act).apply { columnCount = 3; setPadding(px(4), px(12), px(4), px(8)) }
        fun put(v: View) = grid.addView(v, GridLayout.LayoutParams().apply { width = px(393 / 3f); height = -2; bottomMargin = px(10) })
        if (name == "Custom") {
            put(tile("Add", Swatch(PLUS)) { Panel.menu(frame, grid.getChildAt(0), listOf(Choice("PDF or image", R.drawable.ic_pdf_add) { ask(FILE) }, Choice("Use this page", R.drawable.ic_notes) { keepPage() }, Choice("Find online", R.drawable.ic_search) { tab = groups.size - 1; fillTabs(); fillPages() })) })
            for (o in Styles.list(act)) for (n in 0 until o.pages.coerceAtMost(40)) put(tile(if (o.pages > 1) "${o.name} ${n + 1}" else o.name, Swatch(PAGE, PageView.Style(0, o.id, n))) {
                kotlin.concurrent.thread { val h = runCatching { Pdfs.sheets(act, o.id)[n].h }.getOrDefault(A4_H); act.runOnUiThread { choose(PageView.Style(0, o.id, n, h)) } }
            }.apply { setOnLongClickListener { v -> Panel.menu(frame, v, listOf(Choice("Remove ${o.name}", R.drawable.ic_trash) { sure(frame, "Remove ${o.name}?", "Remove") { Styles.forget(act, o.id); fillPages() } })); true } })
        } else for (id in groups[tab].second) { val s = PageView.Style(id); put(tile(Papers.name(id), Swatch(PAGE, s)) { choose(s) }) }
        scroll.addView(grid)
    }

    private fun fillOnline() {
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), px(12), px(12), px(12)) }
        fun row(name: String, about: String, icon: Int, f: () -> Unit) = list.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; contentDescription = name; setPadding(px(16), 0, px(16), 0); background = Ui.ripple(Ui.round(0xFF3A3A3D.toInt(), 18 * dp), px(18).toFloat()); springy(.97f); setOnClickListener { f() }
            addView(ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(16) })
            addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label(name, 16f, bold = true)); addView(act.label(about, 13f, Ui.SOFT)) })
        }, LinearLayout.LayoutParams(-1, px(66)).apply { bottomMargin = px(9) })
        row("Search the web", "Any page style you can think of", R.drawable.ic_search) { browse(Browser.search("note page")) }
        for (s in Browser.sites) row(s.name, s.about, R.drawable.ic_paper) { browse(s.url) }
        scroll.addView(list)
    }

    private fun keepPage() {
        val st = page.stack ?: return; val at = page.current; page.save()
        Export.read(store, page.note) { n -> val p = n.pages.getOrNull(at)
            val own = if (p == null) null else runCatching { Styles.add(act, Export.pdf(act, Export.Note("style page", PAGED, -1, listOf(p), n.items.filter { it.page == p.id })), title.ifEmpty { "My page" }) }.getOrNull()
            act.runOnUiThread { if (own != null && st === page.stack) arrived() } }
    }
    /** A style of your own was added. */
    fun arrived() { onCover = false; tab = groups.indexOfFirst { it.first == "Custom" }.coerceAtLeast(0); last = tab; fill() }
    fun photo(id: String) { cover = (cover ?: Covers.Cover()).with(photo = id); coverChanged = true; onCover = true; fill() }

    // ---------------------------------------------------------------- cover

    private fun fillCover() {
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(16), px(16), px(16)) }
        fun head(t: String) = list.addView(act.label(t, 14f, Ui.SOFT), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(8); bottomMargin = px(12) })
        fun set(c: Covers.Cover?) { cover = c; coverChanged = true; marks() }
        fun one() = cover ?: Covers.Cover()
        fun grid(n: Int) = GridLayout(act).apply { columnCount = n; list.addView(this) }
        fun GridLayout.put(v: View, size: Float, wide: Float, name: String, f: () -> Unit) = addView(FrameLayout(act).apply { contentDescription = name; springy(.93f); setOnClickListener { f() }; addView(v, FrameLayout.LayoutParams(px(size), px(size), Gravity.CENTER)) }, GridLayout.LayoutParams().apply { width = px(wide); height = px(size + 14) })
        // One tap: colours, design and sticker that suit what the note is about.
        list.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = "Cover for me"; background = Ui.ripple(Ui.round(0xFF3A4A70.toInt(), 22 * dp), 22 * dp); val mark = ImageView(act).apply { setImageResource(R.drawable.ic_stars); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }; addView(mark, LinearLayout.LayoutParams(px(19), px(19)).apply { marginEnd = px(9) }); addView(act.label("Choose for me", 15f, bold = true))
            setOnClickListener { if (!isEnabled) return@setOnClickListener; isEnabled = false; alpha = .6f; val spin = android.animation.ObjectAnimator.ofFloat(mark, "rotation", 0f, 360f).apply { duration = 1400; repeatCount = -1; start() }
                kotlin.concurrent.thread { val got = runCatching { Assist(act.applicationContext, page.note).cover() }; act.runOnUiThread { spin.cancel(); mark.rotation = 0f; isEnabled = true; alpha = 1f; got.onSuccess { (v, _) -> set(v) }.onFailure { android.widget.Toast.makeText(act, (it as? Trouble)?.message ?: "This didn't work", android.widget.Toast.LENGTH_SHORT).show() } } } } }, LinearLayout.LayoutParams(-1, px(44)).apply { topMargin = px(6); bottomMargin = px(4) })
        head("Colours"); grid(5).apply { Covers.themes.indices.forEach { n -> put(Swatch(THEME, theme = n), 42f, 373 / 5f, "Theme ${n + 1}") { set(one().with(theme = n, photo = "")) } } }
        head("Covers"); grid(4).apply {
            put(Swatch(NONE), 74f, 373 / 4f, "No cover") { set(null) }
            put(FrameLayout(act).apply { background = Ui.round(0xFF454548.toInt(), 10 * dp); addView(ImageView(act).apply { setImageResource(R.drawable.ic_image); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER)) }, 74f, 373 / 4f, "Photo cover") { ask(PHOTO) }
            for (d in 0 until Covers.DESIGNS) put(Swatch(DESIGN, theme = d), 74f, 373 / 4f, "Cover ${d + 1}") { set(one().with(design = d, photo = "")) } }
        head("Stickers"); grid(6).apply { (listOf("") + Covers.stickers).forEachIndexed { n, t -> put(Swatch(STICKER, sticker = t), 46f, 373 / 6f, if (n == 0) "No sticker" else "Sticker $n") { set(one().with(sticker = t)) } } }
        scroll.addView(list)
    }

    @SuppressLint("ViewConstructor")
    private inner class Swatch(private val what: Int, private val mine: PageView.Style? = null, private val theme: Int = 0, private val sticker: String = "") : View(act) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val r = RectF()
        var on = false; set(v) { if (v != field) { field = v; invalidate() } }
        private fun clip(c: Canvas, round: Float, f: () -> Unit) { val o = android.graphics.Path(); o.addRoundRect(r, round, round, android.graphics.Path.Direction.CW); c.save(); c.clipPath(o); f(); c.restore() }
        private fun rim(c: Canvas, chosen: Boolean, round: Float) { p.style = Paint.Style.STROKE; p.color = if (chosen) Color.WHITE else 0xFF5A5A5E.toInt(); p.strokeWidth = (if (chosen) 3f else .8f) * dp; val q = RectF(r); if (chosen) q.inset(-3 * dp, -3 * dp); c.drawRoundRect(q, round + if (chosen) 3 * dp else 0f, round + if (chosen) 3 * dp else 0f, p); p.style = Paint.Style.FILL }
        private fun sheet(c: Canvas, s: PageView.Style) { val k = r.width() / PAGE_W.toFloat()
            if (s.pdf == null) { Papers.draw(c, Page("", (r.height() / k).toDouble(), s.paper, tint), r.left, r.top, k, p); p.style = Paint.Style.FILL; return }
            c.drawColor(Color.WHITE); val key = "${s.pdf}/${s.pdfPage}"; val b = pictures.get(key)
            if (b != null) c.drawBitmap(b, null, RectF(r.left, r.top, r.right, r.top + r.width() * b.height / b.width), p)
            else kotlin.concurrent.thread { runCatching { PdfRenderer(ParcelFileDescriptor.open(Pdfs.file(act, s.pdf), ParcelFileDescriptor.MODE_READ_ONLY)).use { d -> val h = d.openPage(s.pdfPage).use { PAGE_W * it.height / it.width }; Pdfs.draw(d, s.pdfPage, RectF(0f, 0f, PAGE_W.toFloat(), h.toFloat()), .35) } }.getOrNull()?.let { act.runOnUiThread { pictures.put(key, it); invalidate() } } } }
        // Painted once into a picture: many clips and gradients at a time are heavy work for a graphics chip.
        private var done: Bitmap? = null
        private var stale = true
        override fun invalidate() { stale = true; super.invalidate() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { stale = true }
        override fun onDraw(c: Canvas) {
            if (width == 0 || height == 0) return
            if (stale || done == null) { stale = false; done = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paint(Canvas(it)) } }
            c.drawBitmap(done!!, 0f, 0f, null)
        }
        private fun paint(c: Canvas) {
            val m = 3.5f * dp; r.set(m, m, width - m, height - m)
            when (what) {
                PAGE -> if (mine != null) { clip(c, 5 * dp) { sheet(c, mine) }; rim(c, same(mine) && (pageChanged || now?.pdf == null || Styles.own(now.pdf)), 5 * dp) } else { r.set(0f, 0f, width.toFloat(), height.toFloat()); back(c); val h = height - 20 * dp; val w = h / 1.414f; r.set((width - w) / 2, 10 * dp, (width + w) / 2, 10 * dp + h); clip(c, 7 * dp) { sheet(c, style) } }
                COVER -> { r.set(0f, 0f, width.toFloat(), height.toFloat()); back(c); val v = cover
                    if (v == null) { p.color = 0xFF454548.toInt(); c.drawCircle(width / 2f, height / 2f, 17 * dp, p); plus(c, 8 * dp) }
                    else { val h = height - 20 * dp; r.set((width - h) / 2, 10 * dp, (width + h) / 2, 10 * dp + h); clip(c, 9 * dp) { c.translate(r.left, r.top); Covers.draw(c, r.width(), r.height(), v, title); if (v.photo.isNotEmpty() && Photos.get(v.photo, r.width()) == null) postDelayed({ invalidate() }, 150) } } }
                PLUS -> { p.color = Color.BLACK; c.drawRoundRect(r, 5 * dp, 5 * dp, p); rim(c, false, 5 * dp); plus(c, 10 * dp) }
                THEME -> { val t = Covers.themes[theme]; for (i in 0..3) { p.color = t[i]; c.drawArc(r, i * 90f - 90, 90f, true, p) }; if (cover?.theme == theme && cover?.photo?.isEmpty() == true) rim(c, true, r.width() / 2) }
                DESIGN -> { clip(c, 9 * dp) { c.translate(r.left, r.top); Covers.draw(c, r.width(), r.height(), Covers.Cover(cover?.theme ?: 0, theme)) }; if (cover?.design == theme && cover?.photo?.isEmpty() == true) rim(c, true, 9 * dp) }
                NONE -> { p.color = 0xFF454548.toInt(); c.drawRoundRect(r, 9 * dp, 9 * dp, p); bar(c, 12 * dp); if (cover == null) rim(c, true, 9 * dp) }
                STICKER -> { val chosen = cover != null && cover?.sticker == sticker; if (sticker.isEmpty()) { p.color = 0xFF454548.toInt(); c.drawCircle(width / 2f, height / 2f, 18 * dp, p); bar(c, 8 * dp) } else { p.color = Color.WHITE; p.textSize = 28 * dp; p.textAlign = Paint.Align.CENTER; c.drawText(sticker, width / 2f, height / 2f + 10 * dp, p); p.textAlign = Paint.Align.LEFT }; if (chosen) rim(c, true, 12 * dp) }
            }
        }
        private fun back(c: Canvas) { p.style = Paint.Style.FILL; p.color = if (on) 0xFF48484B.toInt() else 0xFF303032.toInt(); c.drawRoundRect(r, 14 * dp, 14 * dp, p) }
        private fun plus(c: Canvas, a: Float) { p.color = 0xFFD8D8DA.toInt(); p.strokeWidth = 1.6f * dp; c.drawLine(width / 2f - a, height / 2f, width / 2f + a, height / 2f, p); c.drawLine(width / 2f, height / 2f - a, width / 2f, height / 2f + a, p) }
        private fun bar(c: Canvas, a: Float) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = 0xFFA6A6AA.toInt(); c.drawCircle(width / 2f, height / 2f, a, p); c.drawLine(width / 2f - a * .7f, height / 2f - a * .7f, width / 2f + a * .7f, height / 2f + a * .7f, p); p.style = Paint.Style.FILL }
    }
}
