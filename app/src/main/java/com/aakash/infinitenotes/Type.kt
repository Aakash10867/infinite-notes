package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.aakash.infinitenotes.core.Item

/** Typed text: laid out the same way while you type, on the page and in thumbnails, so nothing jumps when you finish. */
object Type {
    fun paint(size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = Typeface.DEFAULT }

    private fun natural(p: TextPaint) = p.fontMetricsInt.let { it.descent - it.ascent }.toFloat()
    /** Extra room between lines so that they are [line] apart. */
    fun extra(p: TextPaint, line: Float) = line - natural(p)
    /** From the top of a box to its first line of writing. */
    fun rise(size: Float) = -paint(size, 0).fontMetricsInt.ascent.toFloat()

    fun lay(i: Item): StaticLayout = lay(i.text ?: "", i.width, i.color, i.pts.x[1], i.pts.y[2])
    fun lay(text: String, size: Float, color: Int, width: Float, line: Float): StaticLayout {
        val p = paint(size, color)
        val rich = Maths.rich(text, size, color, width, line).let { r -> val w = webs(text); if (w.isEmpty() || color == 0) r else android.text.SpannableString(r).apply { for ((at, _) in w) { setSpan(android.text.style.ForegroundColorSpan(0xFF2F6FE0.toInt()), at.first, at.last + 1, 0); setSpan(android.text.style.UnderlineSpan(), at.first, at.last + 1, 0) } } }
        return StaticLayout.Builder.obtain(rich, 0, rich.length, p, width.toInt().coerceAtLeast(1)).setIncludePad(false).setLineSpacing(if (!Maths.has(text)) extra(p, line) else 0f, 1f)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()
    }
    private val WEB = Regex("(?i)\\b(?:https?://|www\\.)[^\\s<>\"]+[^\\s<>\".,;:!?)\\]}]")
    /** Web addresses in a text: where they stand, and what they open. */
    fun webs(t: String): List<Pair<IntRange, String>> = if ("://" !in t && "www." !in t.lowercase()) emptyList() else WEB.findAll(t).map { it.range to (if (it.value.startsWith("http", true)) it.value else "https://" + it.value) }.toList()
    /** How tall the whole text is. */
    fun tall(text: String, size: Float, width: Float, line: Float) = lay(text, size, 0, width, line).let { if (Maths.has(text)) it.height.toFloat() else line * it.lineCount }
    fun draw(c: Canvas, i: Item, x: Float, y: Float, k: Float) {
        val l = i.mesh as? StaticLayout ?: lay(i).also { i.mesh = it }
        c.save(); c.translate(x, y); c.scale(k, k); l.draw(c); c.restore()
    }
}

/** The box you type in. It lies over the page at the text's own size and is scaled along with it. */
@SuppressLint("ViewConstructor")
class TypeBox(c: Context, val item: Item, private val changed: () -> Unit) : EditText(c) {
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3E7BFA.toInt() }
    init {
        contentDescription = "Text box"; background = null; setPadding(0, 0, 0, 0); includeFontPadding = false; gravity = Gravity.TOP
        setTextSize(TypedValue.COMPLEX_UNIT_PX, item.width); setTextColor(item.color); typeface = Typeface.DEFAULT
        setLineSpacing(Type.extra(Type.paint(item.width, 0), item.pts.y[2]), 1f)
        breakStrategy = Layout.BREAK_STRATEGY_SIMPLE; hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        textCursorDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(0xFF3E7BFA.toInt()); setSize(maxOf(2, (item.width * .08f).toInt()), 1) }
        pivotX = 0f; pivotY = 0f; minimumHeight = item.pts.y[2].toInt()
        setText(item.text ?: "")
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { post { changed() } }
        })
    }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val one = dp / scaleX; edge.strokeWidth = one; edge.pathEffect = DashPathEffect(floatArrayOf(4 * one, 3 * one), 0f); edge.alpha = 120
        c.drawRect(one / 2, one / 2, width - one / 2, height - one / 2, edge)
    }
}
