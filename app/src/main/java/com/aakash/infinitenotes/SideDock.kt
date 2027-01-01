package com.aakash.infinitenotes

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** A window at the right side that can be made small. */
interface Side { val sideName: String; val sideIcon: Int; val sideWide: Int
    /** Closed for good by the user or because the note changed. */
    fun sideGone()
    /** Opened, for the first time or again. */
    fun sideShown() {}
    /** True when Back was used up inside. */
    fun sideBack() = false }

/** Keeps the windows at the right side: one is open, the others wait as small buttons at the edge, just as they were left. */
class SideDock(private val act: MainActivity, private val area: FrameLayout, private val changed: () -> Unit) {
    var open: View? = null; private set
    private val small = LinkedHashMap<View, View>()
    private val rail = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; elevation = 9 * dp; clipChildren = false; clipToPadding = false }
    init { area.addView(rail, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL)) }
    private fun View.side() = this as Side
    fun tucked(v: View?) = v != null && v in small
    val waiting get() = small.keys.toList()

    fun show(v: View) {
        if (open === v) return; open?.let { tuck(it) }; open = v; val wide = v.side().sideWide; small.remove(v)?.let { rail.removeView(it) }
        if (v.parent == null) { area.addView(v, FrameLayout.LayoutParams(wide, -1, Gravity.END)); v.translationX = wide.toFloat() }
        v.visibility = View.VISIBLE; v.animate().cancel(); v.animate().translationX(0f).setDuration(320).setInterpolator(Ui.EASE).withEndAction(null).start(); rail.animate().translationX(-wide.toFloat()).setDuration(320).setInterpolator(Ui.EASE).start(); v.side().sideShown(); changed()
    }
    /** Makes a window small. What it is working on goes on. */
    fun tuck(v: View) {
        if (v in small) return; if (open === v) open = null; keys(v); val s = v.side()
        v.animate().cancel(); v.animate().translationX(s.sideWide.toFloat()).setDuration(240).setInterpolator(Ui.EASE).withEndAction { if (open !== v) v.visibility = View.GONE }.start()
        val b = FrameLayout(act).apply { contentDescription = "Open ${s.sideName}"; tooltipText = s.sideName; background = Ui.ripple(android.graphics.drawable.GradientDrawable().apply { setColor(0xF52A2A2D.toInt()); cornerRadii = floatArrayOf(18 * dp, 18 * dp, 0f, 0f, 0f, 0f, 18 * dp, 18 * dp) }, 18 * dp); elevation = 6 * dp
            addView(ImageView(act).apply { setImageResource(s.sideIcon); imageTintList = android.content.res.ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER)); addView(View(act).apply { tag = "dot"; background = Ui.oval(0xFF5CC46B.toInt()); visibility = View.GONE }, FrameLayout.LayoutParams(px(9), px(9), Gravity.TOP or Gravity.START).apply { setMargins(px(7), px(7), 0, 0) })
            setOnClickListener { show(v) }; setOnLongClickListener { Panel.menu(area, this, listOf(Choice("Open", s.sideIcon) { show(v) }, Choice("Close", R.drawable.ic_close) { drop(v) })); true }; translationX = 60 * dp; animate().translationX(0f).setStartDelay(90).setDuration(260).setInterpolator(Ui.EASE).start() }
        small[v] = b; rail.addView(b, LinearLayout.LayoutParams(area.px(48), area.px(54)).apply { topMargin = area.px(4); bottomMargin = area.px(4) }); rest(); changed()
        // More than a handful would be in the way.
        if (small.size > 5) drop(small.keys.first())
    }
    private fun rest() { if (open == null) rail.animate().translationX(0f).setDuration(260).setInterpolator(Ui.EASE).start() }
    fun drop(v: View, now: Boolean = false) {
        if (v.parent == null && v !== open && v !in small) return
        if (open === v) open = null; small.remove(v)?.let { rail.removeView(it) }; keys(v); v.side().sideGone(); rest(); v.animate().cancel()
        if (now || v.visibility != View.VISIBLE) (v.parent as? ViewGroup)?.removeView(v) else v.animate().translationX(v.width.toFloat()).setDuration(240).setInterpolator(Ui.EASE).withEndAction { if (open !== v) (v.parent as? ViewGroup)?.removeView(v) }.start()
        changed()
    }
    fun clear() { for (v in small.keys.toList() + listOfNotNull(open)) drop(v, now = true) }
    /** A green dot: something new is ready in a small window. */
    fun ready(v: View) { small[v]?.findViewWithTag<View>("dot")?.visibility = View.VISIBLE }
    fun back(): Boolean { val v = open ?: return false; if (!v.side().sideBack()) tuck(v); return true }
    private fun keys(v: View) { act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0) }
}

/** The line every side window ends its title with. */
fun LinearLayout.sideButtons(act: MainActivity, v: View, closeName: String, close: () -> Unit) {
    addView(act.iconButton(R.drawable.ic_minimise, "Minimise", Ui.TEXT, 40, 11) { act.dock.tuck(v) }); addView(act.iconButton(R.drawable.ic_close, closeName, Ui.TEXT, 40, 11) { close() }) }
