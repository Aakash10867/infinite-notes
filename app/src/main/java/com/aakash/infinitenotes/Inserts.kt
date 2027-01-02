package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.aakash.infinitenotes.core.*
import com.aakash.infinitenotes.core.Grid
import kotlin.math.abs
import kotlin.math.roundToInt

/** Panels for tape, sticky notes, tables and tags. */
class Inserts(private val act: MainActivity, private val frame: FrameLayout, private val area: FrameLayout, private val page: PageView, private val kit: Tools, private val apply: () -> Unit, private val pick: (View, Int, (Int) -> Unit) -> Unit) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    private fun column() = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private fun dashes() = object : View(act) { val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5E5E62.toInt(); strokeWidth = 1.6f * dp; strokeCap = Paint.Cap.ROUND; pathEffect = DashPathEffect(floatArrayOf(.1f, 4 * dp), 0f); style = Paint.Style.STROKE }; override fun onDraw(c: Canvas) = c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p) }
    private fun switchRow(text: String, on: Boolean, icon: Int = 0, f: (Boolean) -> Unit): View { val t = Toggle(act, on, f); return LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = text; setPadding(px(24), 0, px(24), 0); if (icon != 0) addView(image(icon), LinearLayout.LayoutParams(px(21), px(21)).apply { marginEnd = px(15) }); addView(act.label(text, 15.5f), LinearLayout.LayoutParams(0, -2, 1f)); addView(t); setOnClickListener { t.flip() } } }
    private fun image(res: Int) = ImageView(act).apply { setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }
    private fun wide(h: Int, top: Int = 0, side: Int = 0) = LinearLayout.LayoutParams(-1, if (h < 0) h else px(h)).apply { topMargin = px(top); marginStart = px(side); marginEnd = px(side) }
    /** A point over the page that menus can grow from. */
    private fun spot(r: RectF): View { area.findViewWithTag<View>("spot")?.let(area::removeView); return View(act).apply { tag = "spot" }.also { area.addView(it, FrameLayout.LayoutParams(r.width().toInt().coerceAtLeast(1), r.height().toInt().coerceAtLeast(1)).apply { leftMargin = r.left.toInt().coerceAtLeast(0); topMargin = r.top.toInt().coerceAtLeast(0) }); it.left = r.left.toInt(); it.top = r.top.toInt(); it.right = r.right.toInt(); it.bottom = r.bottom.toInt() } }
    private fun foot(box: LinearLayout, yes: String, done: (Boolean) -> Unit) = box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL
        for ((n, t) in listOf("Cancel", yes).withIndex()) { if (n == 1) addView(View(act).apply { setBackgroundColor(0xFF55555A.toInt()) }, LinearLayout.LayoutParams(px(1), px(16))); addView(act.label(t, 16f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(null, 20 * dp); setOnClickListener { done(n == 1) } }, LinearLayout.LayoutParams(0, px(46), 1f)) } }, wide(-2, 8))

    // ---- tape

    private inner class Sample : View(act) {
        init { background = Ui.round(0xFF434346.toInt(), 18 * dp) }
        override fun onDraw(c: Canvas) { val n = 24; val m = width / 2f; val y = height / 2f; val p = Points(FloatArray(n) { m + (it / (n - 1f) - .5f) * 116 * dp }, FloatArray(n) { y + kotlin.math.sin((it / (n - 1f) - .5f) * 5.2f) * 6 * dp }, IntArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
            Extras.tape(c, p, page.tapeWidth * dp * .5f, kit.tapeColor, kit.tapePattern, 0f, 0f, 1f, resources.displayMetrics.widthPixels.coerceAtMost(resources.displayMetrics.heightPixels) / 1000f) } }
    private inner class Swatch(val n: Int) : View(act) {
        private val clip = Path()
        init { contentDescription = "Pattern ${n + 1}"; springy() }
        override fun onDraw(c: Canvas) { val on = kit.tapePattern == n; val g = if (on) 3 * dp else 0f; clip.reset(); clip.addRoundRect(g, g, width - g, height - g, 4 * dp, 4 * dp, Path.Direction.CW); c.save(); c.clipPath(clip); val y = height / 2f; Extras.tape(c, Points(floatArrayOf(0f, width.toFloat()), floatArrayOf(y, y), IntArray(2), FloatArray(2), FloatArray(2), FloatArray(2)), height.toFloat(), 0, n, 0f, 0f, 1f, dp * .42f); c.restore()
            if (on) c.drawRoundRect(dp, dp, width - dp, height - dp, 5 * dp, 5 * dp, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * dp; color = Color.WHITE }) } }

    fun tape(anchor: View) { lateinit var panel: Panel; val box = column().apply { setPadding(0, px(15), 0, px(10)) }; val sample = Sample()
        val eye = act.iconButton(if (page.bareTape) R.drawable.ic_tape else R.drawable.ic_tape_off, "Show or hide all tape", Ui.TEXT, 36, 7) {}; eye.setOnClickListener { page.bareTape = !page.bareTape; eye.setImageResource(if (page.bareTape) R.drawable.ic_tape else R.drawable.ic_tape_off); act.say(if (page.bareTape) "Tape hidden." else "Tape shown.") }
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.label("Tape", 17f, bold = true), LinearLayout.LayoutParams(0, -2, 1f)); addView(eye); addView(act.iconButton(R.drawable.ic_close, "Close", Ui.TEXT, 26, 7) { panel.close() }.apply { background = Ui.ripple(Ui.oval(0xFF454548.toInt()), 13 * dp) }, LinearLayout.LayoutParams(px(26), px(26)).apply { marginStart = px(14) }) }, wide(36, 0, 24))
        box.addView(sample, wide(82, 16, 18)); fun changed() { apply(); kit.save(); sample.invalidate() }
        box.addView(Slider(act, kit.tapeSize) { kit.tapeSize = it; changed() }.apply { contentDescription = "Thickness" }, wide(46, 16)); box.addView(switchRow("Straighten lines", kit.tapeStraight) { kit.tapeStraight = it; changed() }, wide(50)); box.addView(switchRow("Adjust thickness to text", kit.tapeFit) { kit.tapeFit = it; changed() }, wide(50)); box.addView(dashes(), wide(8, 6, 21))
        val tabs = LinearLayout(act); box.addView(tabs, wide(41, 10, 18)); val body = FrameLayout(act); box.addView(body, wide(-2, 10)); var patterns = kit.tapePattern >= 0
        fun fill() { tabs.removeAllViews(); body.removeAllViews(); for ((p, t) in listOf(false to "Colour", true to "Pattern")) tabs.addView(act.label(t, 15.5f, if (p == patterns) Ui.TEXT else 0xFF9A9A9E.toInt(), p == patterns).apply { gravity = Gravity.CENTER; contentDescription = t; background = if (p == patterns) Ui.round(0xFF58585B.toInt(), 17 * dp) else Ui.ripple(null, 17 * dp); setOnClickListener { patterns = p; fill() } }, LinearLayout.LayoutParams(0, -1, 1f))
            if (!patterns) body.addView(ColourPager(act, kit.tapeColor, kit.recent.toList(), { kit.tapeColor = it; kit.tapePattern = -1; kit.used(it); changed() }, drop = { panel.close(); ColourPicker.pick(act, frame) { kit.tapeColor = it; kit.tapePattern = -1; kit.used(it); changed() } }) { panel.close(); pick(anchor, kit.tapeColor) { kit.tapeColor = it; kit.tapePattern = -1; changed() } }, FrameLayout.LayoutParams(-1, px(62)))
            else body.addView(column().apply { for (r in 0 until Extras.PATTERN_COUNT step 3) addView(LinearLayout(act).apply { for (n in r until r + 3) addView(Swatch(n).apply { setOnClickListener { kit.tapePattern = n; changed(); fill() } }, LinearLayout.LayoutParams(0, px(25), 1f).apply { marginStart = px(if (n == r) 0 else 24) }) }, wide(25, if (r == 0) 2 else 16, 24)) }) }
        fill(); box.addView(dashes(), wide(8, 12, 21))
        box.addView(act.label("Remove all tape", 17f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = "Remove all tape"; background = Ui.ripple(null, 20 * dp); setOnClickListener { panel.close(); if (page.anyTape) sure(frame, "Remove all tape?", "Remove") { page.removeTape(); act.snack("All tape removed", "Undo") { page.undo() } } } }, wide(56, 2, 10))
        panel = Panel.at(frame, anchor, ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(box) }, 300) }

    // ---- sticky notes

    fun sticky(r: RectF) { lateinit var panel: Panel; val box = column().apply { setPadding(px(22), px(18), px(22), px(8)) }; box.addView(act.label("Background colour", 16.5f, bold = true))
        box.addView(LinearLayout(act).apply { Memo.TINTS.forEachIndexed { n, c -> addView(FrameLayout(act).apply { contentDescription = listOf("Yellow", "Green", "Pink", "Blue")[n]; springy(); addView(View(act).apply { background = Ui.oval(c) }, FrameLayout.LayoutParams(px(26), px(26), Gravity.CENTER)); if (page.memos.tint == n) addView(image(R.drawable.ic_check).apply { imageTintList = android.content.res.ColorStateList.valueOf(0xFF4A4A4A.toInt()) }, FrameLayout.LayoutParams(px(16), px(16), Gravity.CENTER)); setOnClickListener { page.memos.tint(n); panel.close() } }, LinearLayout.LayoutParams(0, px(44), 1f)) } }, wide(44, 10))
        box.addView(dashes(), wide(8, 6)); box.addView(act.label("Delete", 16f).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Delete sticky note"; background = Ui.ripple(null, 14 * dp); setPadding(px(4), 0, 0, 0); setOnClickListener { panel.close(); page.memos.delete(); act.snack("Sticky note deleted", "Undo") { page.undo() } } }, wide(48, 2))
        panel = Panel.at(frame, spot(r), box, 238, over = true, color = Ui.MENU) }

    // ---- tables

    /** Three numbers under each other; the middle one counts. */
    @SuppressLint("ClickableViewAccessibility")
    private inner class Wheel(start: Int, private val most: Int, name: String) : View(act) {
        var value = start; private set
        private var at = start.toFloat(); private var last = 0f; private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.medium }; private val step get() = height / 3f
        init { contentDescription = "$name $start"; val n = name; setOnTouchListener { v, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { last = e.y; moved = false; parent.requestDisallowInterceptTouchEvent(true) }; MotionEvent.ACTION_MOVE -> { if (abs(e.y - last) > 3 * dp || moved) { moved = true; at = (at - (e.y - last) / step).coerceIn(1f, most.toFloat()); last = e.y; invalidate() } }
            MotionEvent.ACTION_UP -> { val to = if (moved) at.roundToInt() else (value + if (e.y < step) -1 else if (e.y > 2 * step) 1 else 0).coerceIn(1, most); value = to; contentDescription = "$n $to"; android.animation.ValueAnimator.ofFloat(at, to.toFloat()).apply { duration = 180; addUpdateListener { at = it.animatedValue as Float; invalidate() }; start() }; v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) } }; true } }
        private var moved = false
        override fun onDraw(c: Canvas) { for (n in 1..most) { val d = n - at; if (abs(d) > 1.6f) continue; val f = (1 - abs(d)).coerceIn(0f, 1f); p.textSize = (24 + 4 * f) * dp; p.color = Color.argb((70 + 185 * f).toInt(), 255, 255, 255); p.alpha = ((70 + 185 * f) * (1.6f - abs(d)).coerceIn(0f, 1f)).toInt(); c.drawText("$n", width / 2f, height / 2f + d * step + 9.5f * dp, p) } } }

    fun newTable() { lateinit var panel: Panel; val box = column().apply { setPadding(px(26), px(28), px(26), px(8)) }; box.addView(act.label("Table properties", 18f, bold = true)); val rows = Wheel(2, 30, "Rows"); val cols = Wheel(3, 10, "Columns")
        box.addView(LinearLayout(act).apply { for ((i, t) in listOf(R.drawable.ic_row_add to "Rows", R.drawable.ic_col_add to "Columns")) addView(LinearLayout(act).apply { gravity = Gravity.CENTER; addView(image(i), LinearLayout.LayoutParams(px(20), px(20)).apply { marginEnd = px(12) }); addView(act.label(t, 16f)) }, LinearLayout.LayoutParams(0, -2, 1f)) }, wide(-2, 36))
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(rows, LinearLayout.LayoutParams(0, -1, 1f)); addView(act.label("✕", 17f, 0xFFB0B0B4.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(px(30), -2)); addView(cols, LinearLayout.LayoutParams(0, -1, 1f)) }, wide(174, 22))
        foot(box, "Done") { ok -> panel.close(); if (ok) { if (page.tool != Tool.TEXT) { page.tool = Tool.TEXT; apply() }; page.tables.add(rows.value, cols.value) } }; panel = Panel.middle(frame, box, 425) }

    fun tableMenu(what: String, r: RectF) { val t = page.tables; val at = spot(r)
        if (what == "row") { Panel.menu(frame, at, listOfNotNull(Choice("Add row above", R.drawable.ic_row_add) { t.addRow(false) }, Choice("Add row below", R.drawable.ic_row_add) { t.addRow(true) }, if (t.grid!!.rows.size > 1) Choice("Delete row", R.drawable.ic_table_drop) { t.dropRow() } else null)); return }
        if (what == "column") { Panel.menu(frame, at, listOfNotNull(Choice("Add column left", R.drawable.ic_col_add) { t.addColumn(false) }, Choice("Add column right", R.drawable.ic_col_add) { t.addColumn(true) }, if (t.grid!!.cols.size > 1) Choice("Delete column", R.drawable.ic_table_drop) { t.dropColumn() } else null)); return }
        lateinit var panel: Panel; val box = column().apply { setPadding(px(8), px(10), px(8), px(10)) }
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER; for ((i, n, f) in listOf<Triple<Int, String, () -> Unit>>(Triple(R.drawable.ic_cut, "Cut table") { page.copyTable(true) }, Triple(R.drawable.ic_copy, "Copy table") { page.copyTable(false); act.say("Copied. Press and hold to paste") }, Triple(R.drawable.ic_fit_width, "Fit to page width") { t.fit() })) addView(act.iconButton(i, n, Ui.TEXT, 46, 12) { panel.close(); f() }) }, wide(46)); box.addView(dashes(), wide(8, 2, 8))
        for ((i, n, f) in listOf<Triple<Int, String, () -> Unit>>(Triple(R.drawable.ic_row_add, "Add row") { t.addRow(true) }, Triple(R.drawable.ic_col_add, "Add column") { t.addColumn(true) }, Triple(R.drawable.ic_table_drop, "Delete table") { t.delete(); act.snack("Table deleted", "Undo") { page.undo() } }, Triple(0, "", {}), Triple(R.drawable.ic_style, "Table style") { style(at) })) if (i == 0) box.addView(dashes(), wide(8, 2, 8)) else
            box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = n; setPadding(px(20), 0, px(18), 0); background = Ui.ripple(null, 14 * dp); addView(image(i), LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(12) }); addView(act.label(n, 16f)); setOnClickListener { panel.close(); f() } }, wide(46))
        panel = Panel.at(frame, at, box, 250, over = true, color = Ui.MENU) }

    fun style(anchor: View) { val t = page.tables; val i = t.on ?: return; val was = t.grid!!; var g = was; var size = i.width; var color = i.color; val unit = if (page.paged) i.scale.toFloat() else .75f * dp; var kept = false; lateinit var panel: Panel
        fun show() { t.show(g, size, color) }
        fun look(f: (Grid.Look) -> Grid.Look) { g = g.with(look = f(g.look)); show() }
        val box = column().apply { setPadding(0, px(22), 0, px(8)) }; box.addView(act.label("Table style", 17.5f, bold = true).apply { setPadding(px(24), 0, 0, px(8)) })
        box.addView(switchRow("Highlight header row", g.look.head, R.drawable.ic_head_row) { on -> look { it.copy(head = on) } }, wide(50)); box.addView(switchRow("Highlight first column", g.look.first, R.drawable.ic_head_col) { on -> look { it.copy(first = on) } }, wide(50)); box.addView(dashes(), wide(8, 4, 24))
        val edges = LinearLayout(act).apply { background = Ui.round(0xFF3A3A3C.toInt(), 14 * dp) }; val fills = LinearLayout(act); val marks = LinearLayout(act).apply { background = Ui.round(0xFF3A3A3C.toInt(), 14 * dp) }; val sizes = act.label("", 15.5f).apply { gravity = Gravity.CENTER; contentDescription = "Table text size"; background = Ui.ripple(Ui.round(0xFF3A3A3C.toInt(), 14 * dp), 14 * dp) }; val sides = act.iconButton(R.drawable.ic_align_left, "Table alignment", Ui.TEXT, 42, 11) {}.apply { background = Ui.ripple(Ui.round(0xFF3A3A3C.toInt(), 14 * dp), 14 * dp) }
        fun lit(v: View, on: Boolean) { v.background = if (on) Ui.ripple(Ui.round(0xFF626266.toInt(), 16 * dp), 16 * dp) else Ui.ripple(null, 16 * dp) }
        fun fill() { edges.removeAllViews(); listOf(R.drawable.ic_edge_round to "Round corners", R.drawable.ic_edge_square to "Square corners", R.drawable.ic_edge_lines to "Lines between rows", R.drawable.ic_edge_ends to "Lines above and below", R.drawable.ic_edge_dash to "Dashed").forEachIndexed { n, (r, d) -> edges.addView(FrameLayout(act).apply { addView(act.iconButton(r, d, Ui.TEXT, 34, 7) { look { it.copy(edge = n) }; fill() }.also { lit(it, g.look.edge == n); it.setPadding(px(7), px(7), px(7), px(7)) }, FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, -1, 1f)) }
            fills.removeAllViews(); val set = intArrayOf(0, 0xFFF9F8DA.toInt(), 0xFFF9EDDB.toInt(), 0xFFF8E5E0.toInt(), 0xFFEAE2F9.toInt(), 0xFFDBE9FA.toInt(), 0xFFE4F3DF.toInt()); set.forEach { c -> fills.addView(object : View(act) { val p = Paint(Paint.ANTI_ALIAS_FLAG); override fun onDraw(k: Canvas) { val m = width / 2f; val y = height / 2f; val r = 13 * dp; p.style = Paint.Style.FILL; p.color = if (c == 0) 0xFF1E1E20.toInt() else c; k.drawCircle(m, y, r, p); if (c == 0) { p.style = Paint.Style.STROKE; p.strokeWidth = dp; p.color = 0xFF6A6A6E.toInt(); k.drawCircle(m, y, r, p) }; if (g.look.fill == c) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp; p.strokeCap = Paint.Cap.ROUND; p.color = if (c == 0) 0xFFCFCFD3.toInt() else 0xFF444444.toInt(); k.drawLine(m - 5 * dp, y, m - 1 * dp, y + 4.5f * dp, p); k.drawLine(m - 1 * dp, y + 4.5f * dp, m + 6 * dp, y - 4 * dp, p) } } }.apply { contentDescription = if (c == 0) "No fill" else "Table colour"; springy(); setOnClickListener { look { it.copy(fill = c) }; fill() } }, LinearLayout.LayoutParams(0, -1, 1f)) }
            fills.addView(object : View(act) { val p = Paint(Paint.ANTI_ALIAS_FLAG); override fun onDraw(k: Canvas) { val m = width / 2f; val y = height / 2f; p.shader = SweepGradient(m, y, intArrayOf(0xFFFF6B6B.toInt(), 0xFFFFD86B.toInt(), 0xFF7BEA8B.toInt(), 0xFF5AB8FF.toInt(), 0xFFB77BFF.toInt(), 0xFFFF6B6B.toInt()), null); k.drawCircle(m, y, 13 * dp, p); p.shader = RadialGradient(m, y, 13 * dp, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP); k.drawCircle(m, y, 13 * dp, p) } }.apply { contentDescription = "More table colours"; springy(); setOnClickListener { val now = g; val s = size; val c = color; kept = true; panel.close(); t.show(null); t.change(now, s, c); pick(anchor, now.look.fill.let { if (it == 0) Color.WHITE else it }) { p -> t.grid?.let { t.change(it.with(look = it.look.copy(fill = p))) } } } }, LinearLayout.LayoutParams(0, -1, 1f))
            marks.removeAllViews(); for ((m, n, on) in listOf(Triple("B", "Bold", g.look.bold), Triple("I", "Italic", g.look.italic), Triple("U", "Underline", g.look.under), Triple("S", "Strikethrough", g.look.strike), Triple("A", "Text colour", false))) marks.addView(act.label(m, 17f, if (n == "Text colour" && Color.luminance(color) > .08f) color else Ui.TEXT, n == "Bold").apply { gravity = Gravity.CENTER; contentDescription = "Table $n"; if (n == "Italic") typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC); if (n == "Underline" || n == "Text colour") paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG; if (n == "Strikethrough") paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; lit(this, on)
                setOnClickListener { when (n) { "Bold" -> look { it.copy(bold = !it.bold) }; "Italic" -> look { it.copy(italic = !it.italic) }; "Underline" -> look { it.copy(under = !it.under) }; "Strikethrough" -> look { it.copy(strike = !it.strike) }; else -> { val now = g; val s = size; val c = color; kept = true; panel.close(); t.show(null); t.change(now, s, c); pick(anchor, c) { p -> t.grid?.let { t.change(it, null, p) } }; return@setOnClickListener } }; fill() } }, LinearLayout.LayoutParams(0, -1, 1f))
            sizes.text = "${points(size / unit)} ▾"; sides.setImageResource(intArrayOf(R.drawable.ic_align_left, R.drawable.ic_align_mid, R.drawable.ic_align_right)[g.look.align]) }
        sizes.setOnClickListener { v -> Panel.menu(frame, v, listOf(8, 10, 12, 15, 18, 20, 24, 30).map { n -> Choice("$n", checked = points(size / unit) == n) { size = n * 1.6f * unit; show(); fill() } }) }
        sides.setOnClickListener { v -> Panel.menu(frame, v, listOf(R.drawable.ic_align_left to "Left", R.drawable.ic_align_mid to "Centre", R.drawable.ic_align_right to "Right").mapIndexed { n, (r, d) -> Choice(d, r, g.look.align == n) { look { it.copy(align = n) }; fill() } }) }
        fill(); box.addView(edges, wide(42, 8, 24)); box.addView(fills, wide(44, 14, 20)); box.addView(dashes(), wide(8, 8, 22))
        box.addView(LinearLayout(act).apply { addView(sizes, LinearLayout.LayoutParams(px(46), px(42))); addView(marks, LinearLayout.LayoutParams(0, px(42), 1f).apply { marginStart = px(6); marginEnd = px(6) }); addView(sides, LinearLayout.LayoutParams(px(44), px(42))) }, wide(42, 8, 22))
        foot(box, "Done") { ok -> kept = true; t.show(null); if (ok && (g !== was || size != i.width)) t.change(g, size, color); panel.close() }
        val at = IntArray(2); page.getLocationInWindow(at); val keep = RectF(page.scene.ox(i).toFloat(), page.scene.oy(i).toFloat(), (page.scene.ox(i) + i.right * page.scene.k(i)).toFloat(), (page.scene.oy(i) + i.bottom * page.scene.k(i)).toFloat()).apply { offset(at[0].toFloat(), at[1].toFloat()) }
        panel = Panel.at(frame, anchor, box, 328, color = Ui.MENU, clear = keep) { if (!kept) { t.show(null); if (g !== was || size != i.width) t.change(g, size, color) } } }
    private fun points(u: Float) = (u / 1.6f).roundToInt()

    // ---- tags

    fun tags(store: Store, note: String) = store.tags(note) { own, all -> lateinit var panel: Panel; val on = LinkedHashSet(own); val list = ArrayList(own + all.filter { a -> own.none { it.equals(a, true) } }); val keys = act.getSystemService(InputMethodManager::class.java)
        val box = column().apply { setPadding(px(26), px(28), px(26), px(8)) }; box.addView(act.label("Tags", 18f, bold = true)); val chips = Wrap(act, px(9)); box.addView(chips, wide(-2, 14))
        fun fill() { chips.removeAllViews(); for (t in list) chips.addView(chip(act, t, t in on) { if (!on.remove(t)) on.add(t); fill() }) }
        val field = EditText(act).apply { hint = "Create new tag"; setHintTextColor(0xFF77777C.toInt()); setTextColor(Ui.TEXT); textSize = 17f; isSingleLine = true; background = null; contentDescription = "Create new tag"; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        fun take() { for (t in field.text.toString().split(Regex("[\\s#,]+")).map { it.trim().take(40) }.filter { it.isNotEmpty() }) { val had = list.firstOrNull { it.equals(t, true) }; if (had != null) on.add(had) else { list.add(0, t); on.add(t) } }; field.setText(""); fill() }
        field.setOnEditorActionListener { _, _, _ -> take(); true }; field.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit; override fun afterTextChanged(s: android.text.Editable) { if (s.isNotBlank() && (s.endsWith(" ") || s.endsWith(","))) take() } })
        box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; addView(act.label("#", 22f, bold = true)); addView(field, LinearLayout.LayoutParams(0, px(46), 1f).apply { marginStart = px(8) }) }, wide(46, 24)); box.addView(View(act).apply { setBackgroundColor(Color.WHITE) }, LinearLayout.LayoutParams(-1, px(1.6f)))
        fill(); foot(box, "Save") { ok -> if (ok) { take(); store.setTags(note, on.toList()) }; keys.hideSoftInputFromWindow(field.windowToken, 0); panel.close() }; panel = Panel.middle(frame, ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(box) }, 425, high = true) }
    companion object {
        /** A tag to tap: grey with a plus, or blue when it is set. */
        fun chip(c: Context, t: String, on: Boolean, f: () -> Unit) = c.label((if (on) "#  " else "+  ") + t, 15f, if (on) Color.WHITE else 0xFF2A2A2C.toInt()).apply { gravity = Gravity.CENTER; contentDescription = "Tag $t"; isSelected = on; setPadding(px(15), px(8), px(15), px(8)); background = Ui.ripple(Ui.round(if (on) 0xFF3A78FF.toInt() else 0xFFC9C9CC.toInt(), px(19).toFloat()), px(19).toFloat()); springy(); setOnClickListener { f() } }
    }
}
