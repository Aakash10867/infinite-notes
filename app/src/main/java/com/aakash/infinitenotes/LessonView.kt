package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aakash.infinitenotes.core.*
import com.aakash.infinitenotes.core.Lesson.Kind

/** A flow or graph on a dark ground. */
@SuppressLint("ViewConstructor")
class ArtView(c: Context, private val art: Art) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val t = Type.paint(1f, 0)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), art.h.toInt() + px(6))
    override fun onDraw(c: Canvas) { c.translate(((width - art.w) / 2).coerceIn(0f, 14 * dp), 3 * dp)
        for (l in art.lines) { val path = Path().apply { for (n in l.x.indices) if (n == 0) moveTo(l.x[n], l.y[n]) else lineTo(l.x[n], l.y[n]) }; val tone = Compose.NIGHT[l.tone]
            if (l.fill) { p.style = Paint.Style.FILL; p.color = tone; p.alpha = 44; c.drawPath(path, p) }; p.style = Paint.Style.STROKE; p.color = tone; p.strokeWidth = l.width; c.drawPath(path, p) }
        for (w in art.words) { t.textSize = w.size; t.color = Compose.NIGHT[w.tone]; c.drawText(w.text, w.x, w.y - t.ascent() * .97f, t) } }
}

/** Notes of a lecture as they are being made. Tap a line to hear it, tap an open place to take its photo. */
@SuppressLint("ViewConstructor")
class LessonView(c: Context, private val hear: (Long) -> Unit, private val shoot: (Lesson.Line) -> Unit, private val look: (String) -> Unit, private val make: () -> Unit, private val add: () -> Unit) : LinearLayout(c) {
    private val list = RecyclerView(c)
    private val word = c.label("", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.25f) }
    private val button = pill("Make notes", R.drawable.ic_stars) { make() }
    private val empty = LinearLayout(c).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(px(34), px(50), px(34), 0); addView(word); addView(button, LayoutParams(-2, px(46)).apply { topMargin = px(20) }) }
    private val put = pill("Add to note", R.drawable.ic_plus) { add() }
    private val show = pill("Show in note", R.drawable.ic_pages) { add() }
    private val foot = FrameLayout(c).apply { setPadding(px(14), px(8), px(14), px(14)); addView(put, FrameLayout.LayoutParams(-1, px(48))); addView(show, FrameLayout.LayoutParams(-1, px(48))) }
    private var lines: List<Lesson.Line> = emptyList()
    private var shots: Map<Int, String> = emptyMap()
    private var room = 300
    /** Told when a source such as "[p3]" is tapped; without it sources are only text. [called] says what to show for one. */
    var cite: ((String) -> Unit)? = null
    var called: (String) -> String = { it.trim('[', ']') }
    /** The same rows standing still, for a place that scrolls by itself. */
    fun still(l: List<Lesson.Line>, wide: Int) = LinearLayout(context).apply { orientation = VERTICAL; room = wide - px(64); l.forEachIndexed { n, x -> val v = LinearLayout(context).apply { orientation = HORIZONTAL; layoutParams = RecyclerView.LayoutParams(-1, -2) }; row(v, x, n); addView(v) } }
    private fun sourced(t: CharSequence): CharSequence { val go = cite ?: return t; if (!Answers.TAG.containsMatchIn(t)) return t; val b = SpannableStringBuilder(t)
        for (m in Answers.TAG.findAll(t).toList().reversed()) { val name = "\u00A0" + called(m.value).replace(' ', '\u00A0') + "\u00A0"; b.replace(m.range.first, m.range.last + 1, name); val z = m.range.first + name.length
            b.setSpan(object : android.text.style.ClickableSpan() { override fun onClick(v: View) = go(m.value); override fun updateDrawState(p: android.text.TextPaint) { p.color = 0xFFA9C4FF.toInt(); p.bgColor = 0x333E7BFA; p.textSize *= .82f } }, m.range.first, z, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        return b }
    private fun TextView.sources() { if (cite != null) movementMethod = android.text.method.LinkMovementMethod.getInstance() }

    private fun pill(t: String, icon: Int, f: () -> Unit) = LinearLayout(context).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(Ui.round(0xFF3E7BFA.toInt(), 24 * dp), 24 * dp); setPadding(px(22), 0, px(24), 0); springy(.96f)
        addView(ImageView(context).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }, LayoutParams(px(19), px(19)).apply { marginEnd = px(9) }); addView(context.label(t, 15.5f, bold = true)); setOnClickListener { f() } }

    init {
        orientation = VERTICAL; list.layoutManager = LinearLayoutManager(c); list.adapter = Rows(); list.clipToPadding = false; list.setPadding(0, px(4), 0, px(40)); list.contentDescription = "Lecture notes list"
        addView(empty, LayoutParams(-1, -2)); addView(list, LayoutParams(-1, 0, 1f)); addView(foot, LayoutParams(-1, -2))
    }

    /** [say] stands in place of notes that aren't there yet; [ask] offers to make them. [whole]: they can go into the note. */
    fun fill(l: List<Lesson.Line>, s: Map<Int, String>, say: String, ask: Boolean, whole: Boolean, wide: Int, there: Boolean = false) {
        put.visibility = if (there) GONE else VISIBLE; show.visibility = if (there) VISIBLE else GONE
        room = wide - px(64); val low = !list.canScrollVertically(1); val was = lines; val pics = shots != s; lines = l; shots = s
        empty.visibility = if (l.isEmpty()) VISIBLE else GONE; word.text = say; button.visibility = if (ask) VISIBLE else GONE; foot.visibility = if (whole && l.isNotEmpty()) VISIBLE else GONE
        // Only what is new comes in; the rest stands still.
        val a = list.adapter!!; var same = 0; if (!pics) while (same < was.size && same < l.size && was[same] == l[same]) same++
        if (was.size > same) a.notifyItemRangeRemoved(same, was.size - same); if (l.size > same) a.notifyItemRangeInserted(same, l.size - same)
        if (low && was.isNotEmpty() && l.size > same && !whole) list.smoothScrollToPosition(l.size - 1) else if (was.isEmpty() && !whole && l.isNotEmpty()) list.scrollToPosition(l.size - 1) else if (whole && same == 0) list.scrollToPosition(0)
    }

    private class Holder(v: View) : RecyclerView.ViewHolder(v)
    private inner class Rows : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = lines.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = Holder(LinearLayout(context).apply { orientation = HORIZONTAL; layoutParams = RecyclerView.LayoutParams(-1, -2) })
        override fun onBindViewHolder(h: Holder, n: Int) { val v = h.itemView as LinearLayout; v.removeAllViews(); v.background = null; v.contentDescription = null; row(v, lines[n], n); if (!lines[n].gap) v.setOnClickListener { hear(lines[n].at) } }
    }

    private fun say(t: String, size: Float, color: Int, bold: Boolean = false): TextView = context.label("", size, color, bold).apply { setLineSpacing(0f, 1.18f); text = sourced(Maths.rich(t, textSize, color, room.toFloat())); sources() }
    private fun row(v: LinearLayout, l: Lesson.Line, n: Int) {
        val soft = Ui.SOFT; val tones = Compose.NIGHT; v.setPadding(px(20), px(4), px(20), px(4)); v.gravity = Gravity.TOP; (v.layoutParams as RecyclerView.LayoutParams).setMargins(0, 0, 0, 0)
        fun mark(t: String, color: Int, inset: Int = 0) = v.addView(context.label(t, 15.5f, color, true).apply { setPadding(px(inset), 0, 0, 0); setLineSpacing(0f, 1.18f) }, LayoutParams(px(20 + inset), -2))
        fun card(back: Int) { v.background = Ui.round(back, 14 * dp); (v.layoutParams as RecyclerView.LayoutParams).setMargins(px(12), px(5), px(12), px(5)); v.setPadding(px(12), px(9), px(12), px(9)) }
        when (l.kind) {
            Kind.TOPIC -> { v.setPadding(px(20), px(if (n == 0) 6 else 20), px(20), px(5)); val t = SpannableStringBuilder(Maths.rich(l.text, 19 * dp, tones[1], room.toFloat())); val a = t.length; if (l.at > 0) { t.append("   " + Talk.clock(l.at)); for (s in listOf(RelativeSizeSpan(.62f), ForegroundColorSpan(soft), StyleSpan(Typeface.NORMAL))) t.setSpan(s, a, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                v.addView(context.label("", 19f, tones[1], true).apply { text = t }) }
            Kind.PART -> { v.setPadding(px(20), px(11), px(20), px(3)); v.addView(say(l.text, 16.5f, Ui.TEXT, true)) }
            Kind.POINT -> { mark("•", soft); v.addView(say(l.text, 15.5f, Ui.TEXT), LayoutParams(0, -2, 1f)) }
            Kind.TEXT -> v.addView(say(l.text, 15.5f, Ui.TEXT))
            Kind.DETAIL -> { mark("–", soft, 20); v.addView(say(l.text, 14.8f, 0xFFD0D0D4.toInt()), LayoutParams(0, -2, 1f)) }
            Kind.TERM -> { card(0xFF24262E.toInt()); val t = SpannableStringBuilder(Maths.rich(l.text, 15.5f * dp, Ui.TEXT, room.toFloat())); val c = l.text.indexOf(':'); if (c in 1..60) { t.setSpan(StyleSpan(Typeface.BOLD), 0, c, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); t.setSpan(ForegroundColorSpan(tones[2]), 0, c, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                v.addView(context.label("", 15.5f).apply { setLineSpacing(0f, 1.18f); text = sourced(t); sources() }) }
            Kind.MATHS -> { v.setPadding(px(36), px(8), px(20), px(8)); v.addView(say("\\[" + l.text + "\\]", 17f, Ui.TEXT)) }
            Kind.ASK -> { val (q, a) = Lesson.ask(l.text); mark("?", tones[2]); v.addView(LinearLayout(context).apply { orientation = VERTICAL; addView(say(q, 15.5f, tones[2])); if (a.isNotEmpty()) addView(say(a, 15.5f, Ui.TEXT)) }, LayoutParams(0, -2, 1f)) }
            Kind.EXAM -> { card(0xFF362324.toInt()); mark("!", tones[4]); v.addView(say(l.text, 15.5f, 0xFFFFC2BD.toInt()), LayoutParams(0, -2, 1f)) }
            Kind.TASK -> { card(0xFF20302A.toInt()); mark("☐", tones[3]); v.addView(say(l.text, 15.5f, 0xFFC4EBCB.toInt()), LayoutParams(0, -2, 1f)) }
            Kind.FLOW, Kind.GRAPH -> { card(0xFF1E1E21.toInt()); val p = Type.paint(14 * dp, 0); val m = { t: String, s: Float -> p.textSize = s; p.measureText(t) }; val f = if (l.kind == Kind.FLOW) Flow.of(l.text) else null; val g = if (l.kind == Kind.GRAPH) Plot.of(l.text) else null
                v.addView(LinearLayout(context).apply { orientation = VERTICAL; contentDescription = "Drawing"; val name = f?.title ?: g?.title ?: ""; if (name.isNotEmpty()) addView(context.label(name, 13.5f, soft, true), LayoutParams(-2, -2).apply { bottomMargin = px(8) })
                    val art = if (f != null) Art.flow(f, room + 10 * dp, 13.5f * dp, m) else Art.plot(g!!, room + 10 * dp, 13.5f * dp, m); addView(ArtView(context, art)) }, LayoutParams(-1, -2)) }
            Kind.PHOTO -> if (l.gap) { v.setPadding(px(14), px(11), px(14), px(11)); (v.layoutParams as RecyclerView.LayoutParams).setMargins(px(12), px(6), px(12), px(6)); v.gravity = Gravity.CENTER_VERTICAL; v.contentDescription = "Take the photo"; v.background = Dashes(dp)
                    v.addView(ImageView(context).apply { setImageResource(R.drawable.ic_camera); imageTintList = android.content.res.ColorStateList.valueOf(tones[1]) }, LayoutParams(px(22), px(22)).apply { marginEnd = px(12) }); v.addView(say(l.text, 14.5f, soft), LayoutParams(0, -2, 1f)); v.setOnClickListener { shoot(l) } }
                else { val file = shots[l.photo]; v.addView(LinearLayout(context).apply { orientation = VERTICAL
                    addView(ImageView(context).apply { contentDescription = "Photo ${l.photo}"; adjustViewBounds = true; maxHeight = px(300); scaleType = ImageView.ScaleType.CENTER_CROP; background = Ui.round(0xFF26262A.toInt(), 14 * dp); clipToOutline = true; minimumHeight = px(60)
                        if (file != null) { tag = file; kotlin.concurrent.thread { val b = Photos.get(file, 1200f); post { if (tag == file && b != null) setImageBitmap(b) } }; setOnClickListener { look(file) } } }, LayoutParams(-1, -2).apply { topMargin = px(4) })
                    if (l.text.isNotEmpty()) addView(say(l.text, 13.5f, soft), LayoutParams(-1, -2).apply { topMargin = px(5) }) }, LayoutParams(-1, -2)) }
        }
    }

    private class Dashes(private val dp: Float) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * dp; color = 0xFF5B78B8.toInt(); pathEffect = DashPathEffect(floatArrayOf(5 * dp, 4 * dp), 0f) }
        override fun draw(c: Canvas) { val b = bounds; c.drawRoundRect(b.left + dp, b.top + dp, b.right - dp, b.bottom - dp, 14 * dp, 14 * dp, p) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(f: android.graphics.ColorFilter?) { p.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}
