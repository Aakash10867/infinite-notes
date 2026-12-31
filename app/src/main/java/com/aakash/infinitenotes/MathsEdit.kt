package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import com.aakash.infinitenotes.core.Tex
import ru.noties.jlatexmath.JLatexMathDrawable
import kotlin.math.max
import kotlin.math.min

/** A formula whose symbols can be tapped. To find out where each one stands, it is drawn once more with every symbol in a colour of its own. */
@SuppressLint("ViewConstructor")
class EquationView(c: Context, private val most: Int, private val tapped: (Int) -> Unit) : View(c) {
    var edit = Tex.Edit("", -1, true); private set
    private var doubts: Set<String> = emptySet(); private var active = false
    private var art: JLatexMathDrawable? = null; private var size = 0f
    /** Where every symbol stands, by its number. */
    var places: Map<Int, RectF> = emptyMap(); private set
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val pad = 10 * dp
    init { contentDescription = "Formula" }

    fun show(e: Tex.Edit, doubt: Set<String>, on: Boolean) {
        val same = e.tex == edit.tex && size > 0; edit = e; doubts = doubt; active = on
        if (!same) { size = 25 * dp; var a = picks(); if (a != null && a.intrinsicWidth > most - 2 * pad) { size = max(15 * dp, size * (most - 2 * pad) / a.intrinsicWidth); a = picks() }; places = a?.let(::map) ?: emptyMap() }
        val pieces = e.pieces
        art = Maths.art(Tex.paint(e.tex) { n -> if (on && n == e.on && !e.after) "255,255,255" else if (pieces[n].text in doubts) "255,180,84" else "245,245,247" }, size, 0xFFF5F5F7.toInt()) ?: Maths.art(e.tex, size, 0xFFF5F5F7.toInt())
        requestLayout(); invalidate()
    }
    private fun colour(n: Int) = Color.rgb(30 + n % 6 * 45, 30 + n / 6 % 6 * 45, 30 + n / 36 % 6 * 45)
    private fun picks() = Maths.art(Tex.paint(edit.tex) { n -> if (n >= 216) null else colour(n).let { "${Color.red(it)},${Color.green(it)},${Color.blue(it)}" } }, size, Color.BLACK)
    private fun map(d: JLatexMathDrawable): Map<Int, RectF> {
        val w = d.intrinsicWidth; val h = d.intrinsicHeight; if (w <= 0 || h <= 0 || w > 8000 || h > 4000) return emptyMap(); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Maths.paint(d, Canvas(b)); val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h); b.recycle()
        val by = HashMap<Int, Int>(); for (n in 0 until min(216, edit.pieces.size)) by[colour(n)] = n
        val out = HashMap<Int, RectF>(); for (y in 0 until h) for (x in 0 until w) { val q = px[y * w + x]; if (q ushr 24 < 250) continue; val n = by[q or (255 shl 24)] ?: continue; val r = out[n]; if (r == null) out[n] = RectF(x.toFloat(), y.toFloat(), x + 1f, y + 1f) else r.union(x + 1f, y + 1f).also { r.union(x.toFloat(), y.toFloat()) } }
        return out
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((art?.intrinsicWidth ?: 0) + 2 * pad).toInt().coerceAtLeast(px(60)), ((art?.intrinsicHeight ?: 0) + 2 * pad).toInt().coerceAtLeast(px(48)))
    private val dy get() = (height - (art?.intrinsicHeight ?: 0)) / 2f
    override fun onDraw(c: Canvas) {
        c.save(); c.translate(pad, dy); val r = places[edit.on]
        if (active && r != null) { p.color = Neat.BLUE; if (edit.after) { val x = r.right + 2.5f * dp; c.drawRoundRect(x, r.top - 5 * dp, x + 2.2f * dp, max(r.bottom, r.top + 12 * dp) + 5 * dp, dp, dp, p) } else { p.alpha = 170; c.drawRoundRect(r.left - 4 * dp, r.top - 4 * dp, r.right + 4 * dp, r.bottom + 4 * dp, 5 * dp, 5 * dp, p); p.alpha = 255 } }
        else if (active && edit.pieces.isEmpty()) { p.color = Neat.BLUE; c.drawRoundRect(0f, 0f, 2.2f * dp, 22 * dp, dp, dp, p) }
        art?.let { Maths.paint(it, c) }
        val all = edit.pieces; p.color = 0xFFFFB454.toInt(); for ((n, q) in places) if (all.getOrNull(n)?.text in doubts && !(active && n == edit.on)) c.drawRoundRect(q.left - dp, q.bottom + 2.5f * dp, q.right + dp, q.bottom + 4.3f * dp, dp, dp, p)
        c.restore()
    }
    /** The symbol nearest to a place on this view. */
    fun at(x: Float, y: Float): Int { val a = x - pad; val b = y - dy
        return places.entries.map { (n, r) -> val gx = max(0f, max(r.left - a, a - r.right)); val gy = max(0f, max(r.top - b, b - r.bottom)); Triple(n, gx * gx + gy * gy, r.width() * r.height()) }.filter { it.second < 900 * dp * dp }.minWithOrNull(compareBy({ if (it.second < 9 * dp * dp) 0f else it.second }, { it.third }))?.first ?: -1 }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) { performClick(); val n = at(e.x, e.y); if (n >= 0) tapped(n) }; return true }
}

/** Everything maths needs that no ordinary keyboard has. [key] is told what to put in, [make] changes what is selected. */
@SuppressLint("ViewConstructor")
class MathsKeys(c: Context, private val wide: Int, private val key: (String) -> Unit, private val make: (String) -> Unit) : LinearLayout(c) {
    private val tabs = LinearLayout(c); private val grid = GridLayout(c); private var tab = 0
    init { orientation = VERTICAL; contentDescription = "Maths keyboard"; addView(tabs, LayoutParams(-1, px(38))); addView(grid, LayoutParams(-1, -2)); fill() }
    private fun fill() {
        tabs.removeAllViews(); for ((n, t) in listOf("∑ ∫", "1 2 3", "α β", "a b c", "A B C").withIndex()) tabs.addView(context.label(t, 15f, if (n == tab) Color.WHITE else Ui.SOFT, n == tab).apply { gravity = Gravity.CENTER; contentDescription = "Keys ${n + 1}"; background = Ui.ripple(if (n == tab) Ui.round(0xFF3A4A70.toInt(), 12 * dp) else null, 12 * dp); setOnClickListener { tab = n; fill() } }, LayoutParams(0, -1, 1f).apply { setMargins(px(2), px(2), px(2), px(4)) })
        val keys = SETS[tab]; val cols = 8; grid.removeAllViews(); grid.columnCount = cols; val w = (wide - px(4)) / cols
        for (k in keys) { val (face, does) = k; grid.addView(context.label(face, if (face.length > 3) 13f else 18f).apply { gravity = Gravity.CENTER; contentDescription = "Key $face"; background = Ui.ripple(Ui.round(if (does[0] == '@') 0xFF33415F.toInt() else 0xFF333337.toInt(), 9 * dp), 9 * dp); setOnClickListener { if (does[0] == '@') make(does.drop(1)) else key(does) } }, GridLayout.LayoutParams().apply { width = w - px(4); height = px(39); setMargins(px(2), px(2), px(2), px(2)) }) }
    }
    companion object {
        private fun set(t: String) = t.trim().split(Regex("\\s+")).map { it.split('~') }.map { it[0] to it.getOrElse(1) { _ -> it[0] } }
        private val SETS = listOf(
            set("a/b~@over x²~@power x₂~@index √~@root ∑~\\sum ∫~\\int ∏~\\prod lim~\\lim ∮~\\oint ∬~\\iint ∂~\\partial ∇~\\nabla d~d ∞~\\infty =~= ≠~\\ne ±~\\pm ×~\\times ·~\\cdot ÷~\\div ≤~\\le ≥~\\ge ≈~\\approx ≡~\\equiv →~\\to ⇒~\\Rightarrow ∈~\\in ∝~\\propto x̂~@hat x̄~@bar x⃗~@vec ẋ~@dot ( ) [ ] |~| !~! ∀~\\forall ∃~\\exists"),
            set("7 8 9 +~+ -~- (~( )~) a/b~@over 4 5 6 ×~\\times ÷~\\div [~[ ]~] x²~@power 1 2 3 =~= .~. ,~, √~@root x₂~@index 0 %~\\% sin~\\sin cos~\\cos tan~\\tan log~\\log ln~\\ln exp~\\exp <~< >~> /~/ !~! °~^{\\circ} ′~' |~| ·~\\cdot"),
            set("α~\\alpha β~\\beta γ~\\gamma δ~\\delta ε~\\epsilon ζ~\\zeta η~\\eta θ~\\theta κ~\\kappa λ~\\lambda μ~\\mu ν~\\nu ξ~\\xi π~\\pi ρ~\\rho σ~\\sigma τ~\\tau φ~\\phi ϕ~\\varphi χ~\\chi ψ~\\psi ω~\\omega ħ~\\hbar ℓ~\\ell Γ~\\Gamma Δ~\\Delta Θ~\\Theta Λ~\\Lambda Σ~\\Sigma Φ~\\Phi Ψ~\\Psi Ω~\\Omega"),
            set("a b c d e f g h i j k l m n o p q r s t u v w x y z ħ~\\hbar ∂~\\partial x²~@power x₂~@index (~( )~)"),
            set("A B C D E F G H I J K L M N O P Q R S T U V W X Y Z ℝ~\\mathbb{R} ℕ~\\mathbb{N} ℤ~\\mathbb{Z} ℂ~\\mathbb{C} x²~@power x₂~@index"))
    }
}

/** A small sheet to write one symbol or piece on. A moment after the pen rests it is read. */
@SuppressLint("ViewConstructor")
class Scrawl(c: Context, private val written: (Bitmap) -> Unit) : View(c) {
    private val ink = Path(); private val area = RectF(); private var any = false
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
    private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6E6E74.toInt(); textSize = 15 * dp; textAlign = Paint.Align.CENTER }
    private val rest = Runnable { if (any) written(shot()) }
    init { background = Ui.round(0xFF26262A.toInt(), 14 * dp); contentDescription = "Write the symbol here" }
    fun wipe() { removeCallbacks(rest); ink.reset(); area.setEmpty(); any = false; invalidate() }
    private fun shot(): Bitmap { val r = RectF(area).apply { inset(-18 * dp, -18 * dp) }; val b = Bitmap.createBitmap(r.width().toInt().coerceAtLeast(1), r.height().toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val g = Canvas(b); g.drawColor(Color.WHITE); g.translate(-r.left, -r.top); g.drawPath(ink, Paint(pen).apply { color = Color.BLACK }); return b }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { parent.requestDisallowInterceptTouchEvent(true); removeCallbacks(rest); ink.moveTo(e.x, e.y); ink.lineTo(e.x + .1f, e.y); if (!any) area.set(e.x, e.y, e.x, e.y) else area.union(e.x, e.y); any = true }
        MotionEvent.ACTION_MOVE -> { for (h in 0 until e.historySize) { ink.lineTo(e.getHistoricalX(h), e.getHistoricalY(h)); area.union(e.getHistoricalX(h), e.getHistoricalY(h)) }; ink.lineTo(e.x, e.y); area.union(e.x, e.y) }
        MotionEvent.ACTION_UP -> postDelayed(rest, 900) }; invalidate(); return true }
    override fun onDraw(c: Canvas) { if (!any) c.drawText("Write it here", width / 2f, height / 2f + 5 * dp, word); c.drawPath(ink, pen) }
}
