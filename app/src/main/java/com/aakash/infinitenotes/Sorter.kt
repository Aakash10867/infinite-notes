package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.PopupMenu
import com.aakash.infinitenotes.core.*

/** All pages at a glance. Tap to jump, hold and drag to reorder, dots for more, plus to add. */
@SuppressLint("ViewConstructor")
class Sorter(context: Context, private val page: PageView, private val close: (Int) -> Unit) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val cell = (170 * dp).toInt()
    private var shown: List<Page>? = null
    private val grid = GridView(context).apply {
        numColumns = GridView.AUTO_FIT; columnWidth = cell; stretchMode = GridView.STRETCH_SPACING_UNIFORM
        verticalSpacing = (10 * dp).toInt()
        setPadding((14 * dp).toInt(), (58 * dp).toInt(), (14 * dp).toInt(), (24 * dp).toInt()); clipToPadding = false
        selector = android.graphics.drawable.ColorDrawable(0)
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = page.stack!!.pages.size + 1
        override fun getItem(n: Int) = n
        override fun getItemId(n: Int) = n.toLong()
        override fun getView(n: Int, old: View?, parent: ViewGroup): View = (old as? Cell ?: Cell(context)).also { it.show(n) }
    }

    init {
        setBackgroundColor(0xFFEDEEF0.toInt())
        isClickable = true
        addView(grid, LayoutParams(-1, -1))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_back); contentDescription = "Close pages"
            val p = (12 * dp).toInt(); setPadding(p, p, p, p)
            setOnClickListener { close(-1) }
        }, LayoutParams((50 * dp).toInt(), (50 * dp).toInt(), Gravity.TOP or Gravity.START))
        grid.adapter = adapter
        shown = page.stack?.pages
        grid.setSelection(page.current)
    }

    fun refresh() { if (shown !== page.stack?.pages) { shown = page.stack?.pages; adapter.notifyDataSetChanged() } }
    fun redraw() { for (i in 0 until grid.childCount) grid.getChildAt(i).invalidate() }

    private inner class Cell(context: Context) : FrameLayout(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val r = RectF()
        private var n = 0
        private var ink: List<Item> = emptyList()
        private var target = false
        private val more = ImageView(context).apply {
            setImageResource(R.drawable.ic_more); contentDescription = "Page options"
            val p = (9 * dp).toInt(); setPadding(p, p, p, p)
            setOnClickListener { menu(it) }
        }

        init {
            setWillNotDraw(false)
            layoutParams = android.widget.AbsListView.LayoutParams(cell, (cell * 1.41f + 34 * dp).toInt())
            addView(more, LayoutParams((38 * dp).toInt(), (38 * dp).toInt(), Gravity.BOTTOM or Gravity.END))
            setOnClickListener { if (n == page.stack!!.pages.size) { page.addPage(n); close(-1) } else close(n) }
            setOnLongClickListener {
                if (n < page.stack!!.pages.size) startDragAndDrop(null, DragShadowBuilder(this), n, 0) else false
            }
            setOnDragListener { _, e ->
                when (e.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> { target = true; invalidate() }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { target = false; invalidate() }
                    DragEvent.ACTION_DROP -> { target = false; post { page.movePage(e.localState as Int, n.coerceAtMost(page.stack!!.pages.size - 1)) } }
                }
                true
            }
        }

        fun show(at: Int) {
            n = at
            val pages = page.stack!!.pages
            ink = if (n < pages.size) page.inkOn(pages[n].id) else emptyList()
            more.visibility = if (n < pages.size) View.VISIBLE else View.GONE
            contentDescription = if (n < pages.size) "Page ${n + 1}" else "Add page at the end"
            invalidate()
        }

        private fun menu(anchor: View) = PopupMenu(context, anchor).apply {
            menu.add("Add page below").setOnMenuItemClickListener { page.addPage(n + 1); true }
            menu.add("Duplicate").setOnMenuItemClickListener { page.copyPage(n); true }
            if (page.stack!!.pages.size > 1) menu.add("Delete").setOnMenuItemClickListener { page.removePage(n); true }
        }.show()

        override fun onDraw(c: Canvas) {
            val room = height - 34 * dp
            val p = page.stack!!.pages.getOrNull(n)
            if (p == null) {
                r.set(8 * dp, 8 * dp, width - 8 * dp, room)
                paint.style = Paint.Style.FILL; paint.color = Color.WHITE; c.drawRoundRect(r, 8 * dp, 8 * dp, paint)
                paint.color = BLUE; paint.strokeWidth = 3 * dp
                c.drawLine(r.centerX() - 14 * dp, r.centerY(), r.centerX() + 14 * dp, r.centerY(), paint)
                c.drawLine(r.centerX(), r.centerY() - 14 * dp, r.centerX(), r.centerY() + 14 * dp, paint)
                return
            }
            val s = minOf((width - 16 * dp) / PAGE_W, (room - 8 * dp) / p.h).toFloat()
            val w = (PAGE_W * s).toFloat(); val h = (p.h * s).toFloat()
            r.set((width - w) / 2, 8 * dp + (room - 8 * dp - h) / 2, 0f, 0f); r.right = r.left + w; r.bottom = r.top + h
            c.save(); c.clipRect(r)
            Papers.draw(c, p, r.left, r.top, s, paint)
            if (p.pdf != null) page.pdfs.page(p, 400)?.let { c.drawBitmap(it, null, r, paint) }
            Papers.inkOf(c, ink, r.left, r.top, s, paint)
            c.restore()
            val here = n == page.current
            paint.style = Paint.Style.STROKE; paint.strokeWidth = (if (here || target) 2.5f else 1f) * dp
            paint.color = if (target) 0xFFFF7A3D.toInt() else if (here) BLUE else 0xFFD0D4DA.toInt()
            c.drawRect(r, paint)
            paint.style = Paint.Style.FILL; paint.color = 0xFF6B6B6B.toInt(); paint.textSize = 13 * dp; paint.textAlign = Paint.Align.CENTER
            c.drawText("${n + 1}", width / 2f, height - 12 * dp, paint)
        }
    }
}
