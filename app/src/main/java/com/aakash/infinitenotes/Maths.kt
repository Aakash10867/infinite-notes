package com.aakash.infinitenotes

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LineHeightSpan
import android.text.style.ReplacementSpan
import android.util.LruCache
import org.scilab.forge.jlatexmath.TeXConstants
import org.scilab.forge.jlatexmath.TeXFormula
import ru.noties.jlatexmath.JLatexMathDrawable
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Formulas inside text: LaTeX between \( and \), or between \[ and \], is drawn as it would be printed. */
object Maths {
    private val PART = Regex("""\\\(([^\n]+?)\\\)|\\\[([^\n]+?)\\]""")
    fun has(t: String) = ("\\(" in t || "\\[" in t) && PART.containsMatchIn(t)

    /** Brings the other ways of marking formulas to ours. A lone dollar sign stays money. */
    fun tidy(t: String): String {
        fun flat(s: String) = s.trim().replace(Regex("\\s*\n\\s*"), " ")
        return t.replace(Regex("""\$\$(.+?)\$\$""", RegexOption.DOT_MATCHES_ALL)) { "\\[" + flat(it.groupValues[1]) + "\\]" }
            .replace(Regex("""\$([^$\n]+?)\$""")) { m -> val s = m.groupValues[1]; if (Regex("""[\\^_=]""").containsMatchIn(s) && s == s.trim()) "\\($s\\)" else m.value }
            .replace(Regex("""\\\[(.+?)\\]""", RegexOption.DOT_MATCHES_ALL)) { "\\[" + flat(it.groupValues[1]) + "\\]" }
            .replace(Regex("""\\\((.+?)\\\)""", RegexOption.DOT_MATCHES_ALL)) { "\\(" + flat(it.groupValues[1]) + "\\)" }
    }

    /** The drawing library is not made for several threads at once. */
    private val lock = Any()
    private class Drawn(val art: JLatexMathDrawable, val wide: Float, val high: Float, val deep: Float)
    private val made = object : LruCache<String, Any>(300) {}

    private fun draw(latex: String, size: Float, color: Int): Drawn? {
        val key = "$size $color $latex"; (made.get(key))?.let { return it as? Drawn }
        val d = synchronized(lock) { runCatching {
            val art = JLatexMathDrawable.builder(latex).textSize(size).color(color).padding(0).build()
            val icon = TeXFormula(latex).createTeXIcon(TeXConstants.STYLE_DISPLAY, size)
            Drawn(art, art.intrinsicWidth.toFloat(), art.intrinsicHeight.toFloat(), icon.iconDepth.toFloat())
        }.onFailure { android.util.Log.i("INK", "formula ${it.javaClass.simpleName}") }.getOrNull() }
        made.put(key, d ?: Unit); return d
    }

    /** A formula as a drawing of its own, or null when it can't be drawn. Draw it with [paint]. */
    fun art(latex: String, size: Float, color: Int): JLatexMathDrawable? = synchronized(lock) { runCatching { JLatexMathDrawable.builder(latex).textSize(size).color(color).padding(0).build() }.onFailure { android.util.Log.i("INK", "art ${it.javaClass.simpleName} ${it.message?.take(80)}") }.getOrNull() }
    fun paint(d: JLatexMathDrawable, c: Canvas) = synchronized(lock) { d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight); d.draw(c) }

    private class Formula(private val d: Drawn, most: Float) : ReplacementSpan() {
        private val f = min(1f, most / max(1f, d.wide)); private val up = (d.high - d.deep) * f; private val down = d.deep * f; private val air = d.high * .04f + 1
        override fun getSize(p: Paint, t: CharSequence?, a: Int, b: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null) { val n = p.fontMetricsInt; fm.ascent = min(n.ascent, -ceil(up + air).toInt()); fm.top = fm.ascent; fm.descent = max(n.descent, ceil(down + air).toInt()); fm.bottom = fm.descent }
            return ceil(d.wide * f).toInt()
        }
        override fun draw(c: Canvas, t: CharSequence?, a: Int, b: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            c.save(); c.translate(x, y - up); c.scale(f, f); synchronized(lock) { d.art.draw(c) }; c.restore()
        }
    }

    /** Keeps writing on the ruled lines: a line with a tall formula takes two or three of them. */
    private class Ruled(private val line: Float, private val rise: Float) : LineHeightSpan {
        override fun chooseHeight(t: CharSequence, a: Int, b: Int, from: Int, v: Int, fm: Paint.FontMetricsInt) {
            val row = (v / line).roundToInt(); val slack = line * .12f
            val above = ceil((-fm.ascent - rise - slack) / line).toInt().coerceAtLeast(0); val below = ceil((fm.descent - (line - rise) - slack) / line).toInt().coerceAtLeast(0)
            val base = ((row + above) * line + rise).roundToInt(); val foot = ((row + above + 1 + below) * line).roundToInt()
            fm.ascent = v - base; fm.top = fm.ascent; fm.descent = foot - base; fm.bottom = fm.descent
        }
    }

    /** [text] with its formulas drawn, none wider than [most]. With [line], everything stays on lines that far apart. */
    fun rich(text: String, size: Float, color: Int, most: Float, line: Float = 0f): CharSequence {
        if (!has(text)) return text
        val s = SpannableString(text)
        for (m in PART.findAll(text)) { val d = draw(m.groupValues[1].ifEmpty { m.groupValues[2] }.trim(), size, color) ?: continue; s.setSpan(Formula(d, most), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        if (line > 0) s.setSpan(Ruled(line, Type.rise(size)), 0, s.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return s
    }
}
