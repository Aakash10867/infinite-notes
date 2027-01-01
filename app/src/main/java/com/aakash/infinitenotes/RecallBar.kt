package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.concurrent.thread

/** The bar below AI notes whose words are covered: a tap on a cover shows it, then he says whether he knew it. */
@SuppressLint("ViewConstructor")
class RecallBar(private val act: MainActivity, private val store: Store, private val page: PageView, private val note: String, private val ses: Int, private val l: List<Quizzer.Veil>, private val closed: () -> Unit) : LinearLayout(act) {
    private val covers = l.map { PageView.Cover(it.item, it.from, it.to) }
    private var at = -1
    private val count = act.label("", 15f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; minWidth = px(58); contentDescription = "Recalled" }
    private fun round(icon: Int, name: String, color: Int, f: () -> Unit) = ImageView(act).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(-1); contentDescription = name; tooltipText = name; background = Ui.ripple(Ui.oval(color), 23 * dp); setPadding(px(12), px(12), px(12), px(12)); springy(); setOnClickListener { f() } }
    private val no = round(R.drawable.ic_close, "Didn't know it", 0xFFE5534B.toInt()) { judge(3) }
    private val yes = round(R.drawable.ic_check, "Knew it", 0xFF3FA65B.toInt()) { judge(2) }
    private val redo = act.iconButton(R.drawable.ic_retry, "Cover again", Ui.TEXT, 44, 11) { v -> val miss = covers.count { it.state == 3 }; if (miss == 0) cover { true } else Panel.menu(act.window.decorView.findViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0) as android.widget.FrameLayout, v, listOf(Choice("Only the $miss missed", R.drawable.ic_target) { cover { it.state == 3 } }, Choice("All", R.drawable.ic_hide) { cover { true } }), above = true) }
    init { contentDescription = "Recall bar"; gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xF52A2A2D.toInt(), 32 * dp); elevation = 8 * dp; isClickable = true; setPadding(px(8), px(8), px(8), px(8))
        addView(redo); addView(count); addView(no, LayoutParams(px(46), px(46)).apply { marginStart = px(6) }); addView(yes, LayoutParams(px(46), px(46)).apply { marginStart = px(12); marginEnd = px(8) }); addView(act.iconButton(R.drawable.ic_full, "Show everything", Ui.TEXT, 44, 11) { covers.forEach { if (it.state == 0) it.state = 1 }; fresh() }.apply { setImageResource(R.drawable.ic_read) }); addView(act.iconButton(R.drawable.ic_close, "End recall", Ui.SOFT, 44, 12) { end() })
        page.covers = covers; page.onCover = { c -> val n = covers.indexOf(c); if (n >= 0) { if (c.state == 0) c.state = 1; at = n; fresh() } }; fresh(); translationY = 90 * dp; animate().translationY(0f).setDuration(280).setInterpolator(Ui.EASE).start() }
    private fun cover(which: (PageView.Cover) -> Boolean) { for (c in covers) c.state = if (which(c)) 0 else 2; at = -1; fresh() }
    private fun judge(s: Int) { val c = covers.getOrNull(at) ?: return; val v = l[at]; c.state = s; at = -1; thread { store.putSign(note, Store.Sign(ses, v.topic, System.currentTimeMillis(), if (s == 2) 1.0 else 0.0, .4, v.words)) }; fresh() }
    private fun fresh() { val done = covers.count { it.state != 0 }; count.text = "$done/${covers.size}"; for (b in listOf(no, yes)) { b.isEnabled = at >= 0; b.animate().alpha(if (at >= 0) 1f else .3f).setDuration(120).start() }; page.recover() }
    fun end() { if (page.covers === covers) page.covers = emptyList(); page.onCover = {}; (parent as? android.view.ViewGroup)?.removeView(this); closed() }
}
