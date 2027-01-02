package com.aakash.infinitenotes

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aakash.infinitenotes.core.*

/** All pages down the left side. Tap to jump, hold and drag to reorder, dots for more, last tile to add. */
@SuppressLint("ViewConstructor")
class PagesPanel(private val host: FrameLayout, private val page: PageView, private val out: (View, Int, Boolean) -> Unit) : LinearLayout(host.context) {
    private var pages = page.stack!!.pages.toMutableList()
    private var current = page.current
    private val count = context.label("", 17f, bold = true)
    private val list = RecyclerView(context)
    private val wide = 205

    private class Holder(v: View) : RecyclerView.ViewHolder(v)
    private val tiles = object : RecyclerView.Adapter<Holder>() {
        init { setHasStableIds(true) }
        override fun getItemCount() = pages.size + 1
        override fun getItemId(n: Int) = if (n < pages.size) pages[n].id.hashCode().toLong() else Long.MIN_VALUE
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = Holder(Sheet())
        override fun onBindViewHolder(h: Holder, n: Int) = (h.itemView as Sheet).show(n)
    }

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF171717.toInt()); isClickable = true; contentDescription = "Pages panel"
        addView(FrameLayout(context).apply {
            addView(count, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL).apply { marginStart = px(20) })
            addView(context.iconButton(R.drawable.ic_more, "Pages options", Ui.TEXT, 40, 11) { v -> val at = page.current; Panel.menu(host, v, listOfNotNull(Choice("Add page") { page.addPage(at + 1) }, if (page.canPasteSheet) Choice("Paste page") { page.pasteSheet(at + 1) } else null,
                Choice("First page") { page.goTo(0); follow() }, Choice("Last page") { page.goTo(pages.size - 1); follow() }, Choice("Close") { close() })) }, FrameLayout.LayoutParams(px(40), px(40), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = px(8) })
        }, LayoutParams(-1, px(60)))
        list.layoutManager = LinearLayoutManager(context); list.adapter = tiles
        list.clipToPadding = false; list.setPadding(0, 0, 0, px(30)); list.isVerticalScrollBarEnabled = false
        addView(list, LayoutParams(-1, 0, 1f))
        var start = -1
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun getMovementFlags(v: RecyclerView, h: RecyclerView.ViewHolder) = if (h.bindingAdapterPosition < pages.size) super.getMovementFlags(v, h) else 0
            override fun onMove(v: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
                val i = a.bindingAdapterPosition; val j = b.bindingAdapterPosition
                if (j !in pages.indices || i !in pages.indices) return false
                pages.add(j, pages.removeAt(i)); tiles.notifyItemMoved(i, j); return true
            }
            override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) {}
            override fun onSelectedChanged(h: RecyclerView.ViewHolder?, s: Int) {
                super.onSelectedChanged(h, s)
                if (h != null) { start = h.bindingAdapterPosition; h.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); h.itemView.animate().scaleX(1.07f).scaleY(1.07f).setDuration(160).start() }
            }
            override fun clearView(v: RecyclerView, h: RecyclerView.ViewHolder) {
                super.clearView(v, h)
                h.itemView.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
                val end = h.bindingAdapterPosition
                if (start >= 0 && end >= 0 && start != end) page.movePage(start, end)
                start = -1
                post { tiles.notifyItemRangeChanged(0, tiles.itemCount) }
            }
        }).attachToRecyclerView(list)
        refresh()
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(current, px(20))
    }

    fun open(parent: FrameLayout) {
        parent.addView(this, FrameLayout.LayoutParams(px(wide), -1))
        translationX = -px(wide).toFloat()
        animate().translationX(0f).setDuration(320).setInterpolator(Ui.EASE).start()
    }

    var closing = false
        private set
    fun close(after: () -> Unit = {}) {
        if (closing) return
        closing = true; closed()
        animate().translationX(-px(wide).toFloat()).setDuration(240).setInterpolator(Ui.EASE).withEndAction { (parent as? ViewGroup)?.removeView(this); after() }.start()
    }
    var closed: () -> Unit = {}

    fun refresh() {
        val now = page.stack?.pages ?: return
        val at = page.current
        if (pages.size != now.size || pages.indices.any { pages[it] !== now[it] }) {
            val old = pages.map { it.id }
            pages = now.toMutableList()
            val extra = now.map { it.id }.filter { it !in old }
            // One page added or removed slides in or out; anything bigger just redraws.
            if (extra.size == 1 && now.size == old.size + 1) tiles.notifyItemInserted(now.indexOfFirst { it.id == extra[0] })
            else if (extra.isEmpty() && now.size == old.size - 1) tiles.notifyItemRemoved(old.indexOfFirst { o -> now.none { it.id == o } })
            else tiles.notifyDataSetChanged()
            post { tiles.notifyItemRangeChanged(0, tiles.itemCount, "n") }
        } else if (at != current) { tiles.notifyItemChanged(current, "n"); tiles.notifyItemChanged(at, "n") }
        current = at
        count.text = android.text.SpannableString("${at + 1}/${now.size}").apply { setSpan(android.text.style.ForegroundColorSpan(0xFF8A8A8E.toInt()), "${at + 1}".length, length, 0) }
    }
    private fun follow() = postDelayed({ (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(page.current, px(20)) }, 350)

    /** Somebody has moved to another page. */
    fun people() { for (i in 0 until list.childCount) (list.getChildAt(i) as? Sheet)?.people() }

    fun redraw() { for (i in 0 until list.childCount) (list.getChildAt(i) as? Sheet)?.fresh() }

    private inner class Sheet : FrameLayout(this@PagesPanel.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val r = RectF()
        private var n = 0
        private var ink: List<Item> = emptyList()
        private val more = context.iconButton(R.drawable.ic_more, "Page options", Color.WHITE, 26, 5) { v ->
            Panel.menu(host, v, buildList {
                // Samsung's order.
                add(Choice("Add page") { page.addPage(n + 1) })
                add(Choice("Copy") { page.copySheet(n) })
                if (pages.size > 1) add(Choice("Cut") { page.copySheet(n); page.removePage(n) })
                if (page.canPasteSheet) add(Choice("Paste below") { page.pasteSheet(n + 1) })
                add(Choice("Duplicate") { page.copyPage(n) })
                if (pages.size > 1) add(Choice("Delete") { val id = pages.getOrNull(n)?.id; sure(host, "Delete page ${n + 1}?") { val k = pages.indexOfFirst { it.id == id }; if (k >= 0) page.removePage(k) } })
                add(Choice("Share") { out(v, n, false) }); add(Choice("Save as") { out(v, n, true) })
            })
        }.apply { background = Ui.ripple(Ui.oval(0x99606064.toInt()), 13 * dp) }

        /** Who is on this page right now. */
        private val face = Face(context, null).apply { visibility = GONE; elevation = 2 * dp }
        fun people() { val q = pages.getOrNull(n)?.let { p -> page.guests.firstOrNull { it.second == p.id }?.first }; if (q == null) { if (face.visibility == VISIBLE && face.alpha == 1f) face.animate().alpha(0f).scaleX(.4f).scaleY(.4f).setDuration(160).withEndAction { if (face.alpha == 0f) face.visibility = GONE }.start(); return }
            val new = face.visibility != VISIBLE || face.alpha < 1f || face.person?.id != q.id; face.person = q; if (new) { face.visibility = VISIBLE; face.pop() } }

        init { setWillNotDraw(false); springy(.96f); addView(face, LayoutParams(px(28), px(28))); addView(more, LayoutParams(px(26), px(26))) }

        fun fresh() { if (n < pages.size) ink = page.inkOn(pages[n].id); invalidate() }

        fun show(at: Int) {
            n = at
            val p = pages.getOrNull(n) ?: pages.last()
            val w = px(126); val h = (w * p.h / PAGE_W).toInt().coerceIn(px(60), px(260))
            layoutParams = RecyclerView.LayoutParams(-1, h + px(if (n < pages.size) 38 else 20))
            r.set((px(wide) - w) / 2f, 4 * dp, (px(wide) + w) / 2f, 4 * dp + h)
            (more.layoutParams as LayoutParams).apply { leftMargin = (r.right - px(31)).toInt(); topMargin = (r.bottom - px(31)).toInt() }
            more.visibility = if (n < pages.size) VISIBLE else GONE
            (face.layoutParams as LayoutParams).apply { leftMargin = (r.left - px(10)).toInt(); topMargin = (r.top - px(2)).toInt().coerceAtLeast(0) }; people()
            contentDescription = if (n < pages.size) "Page ${n + 1}" else "Add page at the end"
            setOnClickListener { if (n < pages.size) page.goTo(n) else { page.addPage(pages.size); list.smoothScrollToPosition(tiles.itemCount) } }
            fresh()
        }

        override fun onDraw(c: Canvas) {
            val p = pages.getOrNull(n) ?: pages.last()
            val s = (r.width() / PAGE_W).toFloat()
            c.save(); c.clipRect(r)
            Papers.draw(c, if (n < pages.size) p else Page("", p.h, p.paper, p.tint, mm = p.mm), r.left, r.top, s, paint)
            if (n < pages.size) {
                if (p.pdf != null) page.pdfs.page(p, 400)?.let { c.drawBitmap(it, null, r, paint) }
                Papers.inkOf(c, ink, r.left, r.top, s, paint)
            }
            c.restore()
            if (n == pages.size) {
                paint.style = Paint.Style.STROKE; paint.color = 0xFFB9BCC2.toInt(); paint.strokeWidth = 1.8f * dp
                c.drawLine(r.centerX() - 8 * dp, r.centerY(), r.centerX() + 8 * dp, r.centerY(), paint); c.drawLine(r.centerX(), r.centerY() - 8 * dp, r.centerX(), r.centerY() + 8 * dp, paint)
                return
            }
            if (n == page.current) { paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.4f * dp; paint.color = BLUE; c.drawRect(r, paint) }
            paint.style = Paint.Style.FILL; paint.color = Ui.TEXT; paint.textSize = 13 * dp; paint.textAlign = Paint.Align.CENTER
            c.drawText("${n + 1}", r.centerX(), r.bottom + 20 * dp, paint)
        }
    }
}
