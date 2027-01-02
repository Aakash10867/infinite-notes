package com.aakash.infinitenotes

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/** Colours, motion and the building blocks that every menu and panel shares. */
object Ui {
    const val RAIL = 0xFF3A3A3C.toInt()
    const val RAIL_ON = 0xFF505053.toInt()
    const val MENU = 0xFF252527.toInt()
    const val PANEL = 0xFF2D2D2F.toInt()
    const val STRIP = 0xFF252525.toInt()
    const val TEXT = 0xFFFAFAFA.toInt()
    const val SOFT = 0xFFA0A0A4.toInt()
    val FOLDERS = intArrayOf(0xFFFFC20E.toInt(), 0xFFFF4336.toInt(), 0xFFFF8A34.toInt(), 0xFF5CC46B.toInt(), 0xFF2DBFB0.toInt(),
        0xFF3E8BFF.toInt(), 0xFF7C6BFF.toInt(), 0xFFC163E8.toInt(), 0xFFFF6FA8.toInt(), 0xFF9AA0A8.toInt())

    /** Quick to start, long soft landing. */
    val EASE = PathInterpolator(0.22f, 0.25f, 0f, 1f)
    val BOUNCE = OvershootInterpolator(0.9f)
    val medium: Typeface = Typeface.create("sans-serif", Typeface.BOLD)

    fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = r }
    fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    fun ripple(back: GradientDrawable?, r: Float, dark: Boolean = true) =
        RippleDrawable(ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x22000000), back, round(-1, r))
}

/**
 * Google's springs for things that move (Material's motion tokens): how strongly they are damped and how stiff they are.
 * Set as the curve of an animation, together with [time], the time it takes to come to rest.
 */
class Spring(private val damping: Float, stiffness: Float) : android.animation.TimeInterpolator {
    private val w = kotlin.math.sqrt(stiffness); val time = (6.2f / (damping * w) * 1000).toLong()
    override fun getInterpolation(f: Float): Float { if (f >= 1f) return 1f; val t = f * time / 1000; val d = w * kotlin.math.sqrt(1 - damping * damping); return 1 - kotlin.math.exp(-damping * w * t) * (kotlin.math.cos(d * t) + damping * w / d * kotlin.math.sin(d * t)) }
    companion object {
        /** Small things, parts of the screen, the whole screen; and something that should be noticed. */
        val FAST = Spring(.9f, 1400f); val MOVE = Spring(.9f, 700f); val LARGE = Spring(.9f, 300f); val LIVELY = Spring(.8f, 380f)
    }
}
/** Comes in by growing to its size. */
fun View.pop(wait: Long = 0) { alpha = 0f; scaleX = .3f; scaleY = .3f; animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(wait).setDuration(Spring.LIVELY.time).setInterpolator(Spring.LIVELY).withEndAction { animate().startDelay = 0 }.start() }
/** Comes in from a little below. */
fun View.rise(wait: Long = 0) { alpha = 0f; translationY = 22 * dp; animate().alpha(1f).translationY(0f).setStartDelay(wait).setDuration(Spring.MOVE.time + 60).setInterpolator(Spring.MOVE).withEndAction { animate().startDelay = 0 }.start() }

val View.dp get() = resources.displayMetrics.density
fun View.px(v: Number) = (v.toFloat() * dp).toInt()

/** Shrinks slightly under the finger and springs back, like the big apps' buttons. */
@SuppressLint("ClickableViewAccessibility")
fun View.springy(depth: Float = 0.9f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(depth).scaleY(depth).setDuration(90).setInterpolator(Ui.EASE).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(OvershootInterpolator(2.2f)).start()
        }
        false
    }
}

fun Context.label(text: String, size: Float, color: Int = Ui.TEXT, bold: Boolean = false) = TextView(this).apply {
    this.text = text; textSize = size; setTextColor(color); if (bold) typeface = Ui.medium
}

fun Context.iconButton(res: Int, name: String, color: Int?, size: Int = 44, pad: Int = 11, click: (View) -> Unit): ImageView = ImageView(this).apply {
    setImageResource(res); if (color != null) imageTintList = ColorStateList.valueOf(color)
    contentDescription = name; tooltipText = name
    setPadding(px(pad), px(pad), px(pad), px(pad))
    background = Ui.ripple(null, px(size) / 2f, color == null || Color.luminance(color) > .5f)
    layoutParams = LinearLayout.LayoutParams(px(size), px(size))
    springy(); setOnClickListener(click)
}

class Choice(val text: String, val icon: Int = 0, val checked: Boolean = false, val tint: Boolean = true, val act: () -> Unit)

/** A blue-and-grey switch that slides. */
class Toggle(c: Context, on: Boolean, private val changed: (Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = if (on) 1f else 0f
    var on = on
        private set
    init { setOnClickListener { flip() } }
    fun flip() {
        on = !on; changed(on)
        ValueAnimator.ofFloat(at, if (on) 1f else 0f).apply { duration = 220; interpolator = Ui.EASE
            addUpdateListener { at = it.animatedValue as Float; invalidate() } }.start()
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(px(33), px(21))
    override fun onDraw(c: Canvas) {
        p.color = android.animation.ArgbEvaluator().evaluate(at, 0xFF656569.toInt(), 0xFF3E7BFA.toInt()) as Int
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, p)
        p.color = Color.WHITE
        c.drawCircle(height / 2f + (width - height) * at, height / 2f, height / 2f - 2.5f * dp, p)
    }
}

/**
 * A floating card. It grows out of the button that opened it, follows your finger when you pull it
 * down from anywhere, springs back if you change your mind, and closes on a flick or an outside tap.
 */
@SuppressLint("ViewConstructor")
class Panel private constructor(private val host: FrameLayout, content: View, private val scrim: Int, private val closed: () -> Unit) :
    FrameLayout(host.context) {

    private val card = FrameLayout(context).apply {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 26 * dp)
        }
        clipToOutline = true; elevation = 12 * dp; isClickable = true
        addView(content)
    }
    private var homeX = 0f
    private var homeY = 0f
    private var closing = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var inside = false
    private var dragging = false
    private var speed: VelocityTracker? = null

    init { setBackgroundColor(if (scrim == 0) 0 else Color.BLACK); background.alpha = 0; elevation = 20 * dp }

    /** Below this height a touch outside closes the panel and still reaches the page, so no stroke is lost. */
    private var through = Float.MAX_VALUE

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (closing) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN && e.y > through &&
            (e.x < card.x || e.x > card.x + card.width || e.y < card.y || e.y > card.y + card.height)) { close(); return false }
        return super.dispatchTouchEvent(e)
    }

    private fun open(width: Int, color: Int, place: (Int, Int, Int, Int) -> FloatArray) {
        card.setBackgroundColor(color)
        host.addView(this, LayoutParams(-1, -1))
        val roomW = host.width - host.paddingLeft - host.paddingRight
        val roomH = host.height - host.paddingTop - host.paddingBottom
        card.measure(MeasureSpec.makeMeasureSpec(width.coerceAtMost(roomW - px(16)), if (width > 0) MeasureSpec.EXACTLY else MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(roomH - px(16), MeasureSpec.AT_MOST))
        val w = card.measuredWidth; val h = card.measuredHeight; goal = h
        addView(card, LayoutParams(w, h))
        // Contents may change while open: the card eases to the new height.
        val inner = card.getChildAt(0)
        val limit = roomH - homeY0(place, w, h, roomW, roomH)
        inner.viewTreeObserver.addOnGlobalLayoutListener {
            if (closing || (inner as? ScrollView)?.getChildAt(0) == null) return@addOnGlobalLayoutListener
            val want = (inner as ScrollView).getChildAt(0).measuredHeight.coerceAtMost(limit.toInt())
            if (want > 0 && want != goal) { val from = card.height.takeIf { it > 0 } ?: h; goal = want
                ValueAnimator.ofInt(from, want).apply { duration = 240; interpolator = Ui.EASE; addUpdateListener { card.layoutParams = card.layoutParams.apply { height = it.animatedValue as Int } } }.start() }
        }
        val at = place(w, h, roomW, roomH)
        homeX = at[0].coerceIn(8 * dp, max(8 * dp, roomW - w - 8 * dp)); homeY = at[1].coerceIn(8 * dp, max(8 * dp, roomH - h - 8 * dp))
        card.translationX = homeX; card.translationY = homeY
        card.pivotX = (at[2] - homeX).coerceIn(0f, w.toFloat()); card.pivotY = (at[3] - homeY).coerceIn(0f, h.toFloat())
        card.scaleX = .55f; card.scaleY = .55f; card.alpha = 0f
        card.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Ui.EASE).start()
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 150; addUpdateListener { card.alpha = it.animatedValue as Float
            if (!closing) background.alpha = ((it.animatedValue as Float) * Color.alpha(scrim)).toInt() } }.start()
    }

    private var goal = 0
    private fun homeY0(place: (Int, Int, Int, Int) -> FloatArray, w: Int, h: Int, rw: Int, rh: Int) = place(w, h, rw, rh)[1].coerceIn(8 * dp, max(8 * dp, rh - h - 8 * dp)) + 8 * dp

    fun close(down: Boolean = false) {
        if (closing) return
        closing = true
        card.animate().cancel()
        val a = card.animate().alpha(0f).setDuration(if (down) 200 else 160).setInterpolator(Ui.EASE)
        if (down) a.translationY(card.translationY + height * .25f) else a.scaleX(.8f).scaleY(.8f)
        a.withEndAction { host.removeView(this) }.start()
        val from = background.alpha
        ValueAnimator.ofInt(from, 0).apply { duration = 160; addUpdateListener { background.alpha = it.animatedValue as Int } }.start()
        closed()
    }

    private fun scrolled(v: View, x: Int, y: Int): Boolean {
        val r = Rect(); v.getGlobalVisibleRect(r)
        if (!r.contains(x, y)) return false
        if (v.canScrollVertically(-1)) return true
        if (v is ViewGroup) for (i in 0 until v.childCount) if (scrolled(v.getChildAt(i), x, y)) return true
        return false
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; dragging = false
                inside = e.x >= card.x && e.x <= card.x + card.width && e.y >= card.y && e.y <= card.y + card.height
                speed?.recycle(); speed = VelocityTracker.obtain().also { it.addMovement(e) }
                return !inside
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val dy = e.y - downY
                if (inside && dy > slop && dy > abs(e.x - downX) && !scrolled(card, e.rawX.toInt(), e.rawY.toInt())) {
                    dragging = true; downY = e.y; card.animate().cancel(); card.scaleX = 1f; card.scaleY = 1f; card.alpha = 1f
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (closing) return true
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                val dy = e.y - downY
                card.translationY = homeY + if (dy > 0) dy else dy / 6
                background.alpha = (Color.alpha(scrim) * (1 - (dy / height).coerceIn(0f, 1f))).toInt()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!inside) { if (e.actionMasked == MotionEvent.ACTION_UP) close(); return true }
                if (!dragging) return true
                speed?.computeCurrentVelocity(1000)
                val v = speed?.yVelocity ?: 0f
                if (e.actionMasked == MotionEvent.ACTION_UP && (v > 900 * dp || (e.y - downY > card.height * .3f && v > -200 * dp))) close(down = true)
                else {
                    card.animate().translationY(homeY).setDuration(340).setInterpolator(Ui.BOUNCE).start()
                    background.alpha = Color.alpha(scrim)
                }
                dragging = false
            }
        }
        return true
    }

    companion object {
        /** The open panel on top, if any. One that is already on its way out does not count, nor does it hide one below it. */
        fun top(host: FrameLayout): Panel? = (host.childCount - 1 downTo 0).firstNotNullOfOrNull { n -> (host.getChildAt(n) as? Panel)?.takeIf { !it.closing } }

        /** Opens next to [anchor]: over it for menus, or just below it for tool panels. */
        fun at(host: FrameLayout, anchor: View, content: View, width: Int = 0, over: Boolean = false, above: Boolean = false,
               color: Int = Ui.PANEL, dim: Boolean = false, clear: android.graphics.RectF? = null, closed: () -> Unit = {}): Panel {
            val a = IntArray(2); val h = IntArray(2)
            val dp = host.dp
            anchor.getLocationInWindow(a); host.getLocationInWindow(h)
            val x = (a[0] - h[0] - host.paddingLeft).toFloat(); val y = (a[1] - h[1] - host.paddingTop).toFloat()
            return Panel(host, content, if (dim) 0x99000000.toInt() else 0, closed).apply {
                if (!over && !above && !dim) through = y + anchor.height
                open(host.px(width), color) { w, hh, roomW, roomH ->
                    // Beside or below something that must stay in view, given in window pixels.
                    if (clear != null) {
                        val l = clear.left - h[0] - host.paddingLeft; val r = clear.right - h[0] - host.paddingLeft; val t = clear.top - h[1] - host.paddingTop; val b = clear.bottom - h[1] - host.paddingTop
                        val gap = 16 * dp; val beside = t.coerceIn(y, maxOf(y, roomH - hh - gap))
                        if (r + gap + w < roomW) return@open floatArrayOf(r + gap, beside, r, beside)
                        if (l - gap - w > 0) return@open floatArrayOf(l - gap - w, beside, l, beside)
                        if (b + gap + hh < roomH) return@open floatArrayOf((l + r - w) / 2, b + gap, (l + r) / 2, b)
                    }
                    val right = x + anchor.width / 2 > roomW / 2f
                    val left = if (right) x + anchor.width - w else x
                    val top = if (above) y - hh - 10 * dp else if (over) y else y + anchor.height + 10 * dp
                    floatArrayOf(left, top, x + anchor.width / 2, y + anchor.height / 2)
                }
            }
        }

        /** Opens in the middle over a dimmed screen. */
        fun middle(host: FrameLayout, content: View, width: Int, high: Boolean = false, closed: () -> Unit = {}) = Panel(host, content, 0x99000000.toInt(), closed).apply {
            open(host.px(width), Ui.MENU) { w, h, rw, rh -> floatArrayOf((rw - w) / 2f, (rh - h) * (if (high) .22f else .5f), rw / 2f, rh * .5f) }
        }

        /** Opens in the bottom right corner over a dimmed screen. */
        fun corner(host: FrameLayout, content: View, width: Int, closed: () -> Unit = {}) = Panel(host, content, 0x99000000.toInt(), closed).apply {
            open(host.px(width), Ui.MENU) { w, h, rw, rh -> floatArrayOf(rw - w - 20 * host.dp, rh - h - 14 * host.dp, rw.toFloat(), rh.toFloat()) }
        }

        /** A list of choices. The panel closes before the choice runs. */
        fun menu(host: FrameLayout, anchor: View, rows: List<Choice>, above: Boolean = false, closed: () -> Unit = {}): Panel {
            val c = host.context
            fun px(v: Number) = host.px(v)
            val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(8), px(10), px(8), px(10)); minimumWidth = px(170) }
            lateinit var panel: Panel
            for (r in rows) box.addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), 0, px(18), 0); contentDescription = r.text
                background = Ui.ripple(null, px(14).toFloat())
                if (r.icon != 0) addView(ImageView(c).apply { setImageResource(r.icon); if (r.tint) imageTintList = ColorStateList.valueOf(Ui.TEXT) },
                    LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(14) })
                addView(c.label(r.text, 16f, if (r.checked) 0xFF6C9BFF.toInt() else Ui.TEXT), LinearLayout.LayoutParams(-2, -2))
                if (r.checked) addView(ImageView(c).apply { setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(0xFF6C9BFF.toInt()) },
                    LinearLayout.LayoutParams(px(18), px(18)).apply { marginStart = px(14) })
                setOnClickListener { panel.close(); r.act() }
            }, LinearLayout.LayoutParams(-1, px(45)))
            panel = at(host, anchor, ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(box) }, over = !above, above = above, color = Ui.MENU, closed = closed)
            return panel
        }

        /** Asks for a name, with folder colours when [color] is given. */
        fun ask(host: FrameLayout, title: String, now: String, color: Int? = null, done: (String, Int) -> Unit) {
            val c = host.context
            fun px(v: Number) = host.px(v)
            var pick = color ?: 0
            val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(22), px(24), px(12)) }
            box.addView(c.label(title, 19f, bold = true))
            val field = EditText(c).apply {
                setText(now); setTextColor(Ui.TEXT); textSize = 17f; isSingleLine = true; contentDescription = "Name"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = EditorInfo.IME_ACTION_DONE
                setSelectAllOnFocus(true); backgroundTintList = ColorStateList.valueOf(0xFF6C9BFF.toInt())
            }
            box.addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
            if (color != null) {
                val dots = LinearLayout(c).apply { gravity = Gravity.CENTER }
                fun fill() { dots.removeAllViews(); for (f in Ui.FOLDERS) dots.addView(ColorDot(c, f, 10f, f == pick).apply { setOnClickListener { pick = f; fill() } }, LinearLayout.LayoutParams(0, px(38), 1f)) }
                fill(); box.addView(dots, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })
            }
            val row = LinearLayout(c)
            lateinit var panel: Panel
            val keys = c.getSystemService(InputMethodManager::class.java)
            fun go(ok: Boolean) {
                keys.hideSoftInputFromWindow(field.windowToken, 0); panel.close()
                val t = field.text.toString().trim(); if (ok && t.isNotEmpty()) done(t, pick)
            }
            for ((n, ok) in listOf("Cancel" to false, "Done" to true)) row.addView(c.label(n, 16f, bold = true).apply {
                gravity = Gravity.CENTER; background = Ui.ripple(null, px(20).toFloat()); setOnClickListener { go(ok) }
            }, LinearLayout.LayoutParams(0, px(48), 1f))
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
            field.setOnEditorActionListener { _, _, _ -> go(true); true }
            panel = middle(host, box, 340, high = true)
            field.requestFocus(); field.postDelayed({ keys.showSoftInput(field, 0) }, 120)
        }
    }
}

class ColorDot(c: Context, val color: Int, val radius: Float, val on: Boolean, val ring: Int = Color.WHITE) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true; springy(.82f) }
    override fun onDraw(c: Canvas) {
        val x = width / 2f; val y = height / 2f
        if (on) { p.style = Paint.Style.FILL; p.color = Ui.RAIL_ON; c.drawCircle(x, y, minOf(16.5f, radius + 6) * dp, p) }
        p.style = Paint.Style.FILL; p.color = color; c.drawCircle(x, y, radius * dp, p)
        if (Color.luminance(color) < .02f) { p.style = Paint.Style.STROKE; p.strokeWidth = dp; p.color = 0xFF6A6A6E.toInt(); c.drawCircle(x, y, radius * dp, p) }
        if (on && ring != 0) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dp; p.color = ring; c.drawCircle(x, y, (radius + 3) * dp, p) }
    }
}

/** Asks before something is deleted. Nothing happens until the red word is tapped. */
fun sure(host: FrameLayout, text: String, yes: String = "Delete", f: () -> Unit) { val c = host.context; val dp = c.resources.displayMetrics.density; fun px(v: Int) = (v * dp).toInt()
    val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(24), px(24), px(10)) }; box.addView(c.label(text, 17f)); val row = LinearLayout(c); lateinit var p: Panel
    for ((n, tone, act) in listOf(Triple("Cancel", Ui.TEXT, {}), Triple(yes, 0xFFFF6B61.toInt(), f))) row.addView(c.label(n, 16f, tone, true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 20 * dp); contentDescription = if (n == yes) "Yes, ${yes.lowercase()}" else n; setOnClickListener { p.close(); act() } }, LinearLayout.LayoutParams(0, px(48), 1f))
    box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) }); p = Panel.middle(host, box, 340) }
