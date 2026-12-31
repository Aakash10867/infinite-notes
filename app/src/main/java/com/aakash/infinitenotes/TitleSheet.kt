package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/** The title bar pulled open: a large title, the star and the folder. Slides down over a dimmed page; push it up to close. */
@SuppressLint("ViewConstructor")
class TitleSheet(private val act: Activity, private val host: FrameLayout, title: String, private var fav: Boolean, private var folder: FolderInfo?,
                 private val store: Store, private val note: String, private val cover: () -> Unit, private val closed: (String, Boolean, String?) -> Unit) : FrameLayout(act) {
    private val keys = act.getSystemService(InputMethodManager::class.java)
    private val card = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE); isClickable = true; isFocusableInTouchMode = true }
    private val tall = px(242)
    private var closing = false
    val field = EditText(act).apply {
        setText(title); hint = "Title"; setHintTextColor(0xFF8E8E92.toInt()); setTextColor(INK); textSize = 28f; background = null; isSingleLine = true; contentDescription = "Large title"
        setPadding(px(21), 0, px(21), 0); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = EditorInfo.IME_ACTION_DONE
        setOnEditorActionListener { _, _, _ -> close(); true }
    }
    private val star = act.iconButton(R.drawable.ic_star, "Favourite", INK, 44, 10) { fav = !fav; store.favourite(note, fav); shine() }
    private val name = act.label("", 16f, 0xFF4A4A4E.toInt())

    private fun shine() { star.setImageResource(if (fav) R.drawable.ic_star_on else R.drawable.ic_star); star.imageTintList = ColorStateList.valueOf(if (fav) 0xFFFFB800.toInt() else INK); star.contentDescription = if (fav) "Remove from favourites" else "Favourite" }
    private fun place() { name.text = folder?.name ?: "Folders" }

    init {
        contentDescription = "Title sheet"; elevation = 15 * dp
        setBackgroundColor(Color.BLACK); background.alpha = 0
        card.addView(act.iconButton(R.drawable.ic_up, "Close title", INK, 44, 10) { close() }, LinearLayout.LayoutParams(px(44), px(44)).apply { marginStart = px(6); topMargin = px(6) })
        card.addView(field, LinearLayout.LayoutParams(-1, px(56)).apply { topMargin = px(23) })
        val row = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(star, LinearLayout.LayoutParams(px(44), px(44)).apply { marginStart = px(10) })
        row.addView(View(act).apply { setBackgroundColor(0xFFDADADC.toInt()) }, LinearLayout.LayoutParams(px(1), px(16)).apply { marginStart = px(5); marginEnd = px(9) })
        row.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; contentDescription = "Folder"; setPadding(px(7), 0, px(12), 0); background = Ui.ripple(null, px(20).toFloat(), false)
            addView(ImageView(act).apply { setImageResource(R.drawable.ic_folder_line); imageTintList = ColorStateList.valueOf(0xFF9A9A9E.toInt()) }, LinearLayout.LayoutParams(px(23), px(23)).apply { marginEnd = px(6) }); addView(name)
            setOnClickListener { v ->
                // Let the keyboard leave first, so the list has the whole screen.
                val typing = field.hasFocus(); keys.hideSoftInputFromWindow(windowToken, 0); card.requestFocus()
                postDelayed({ if (!closing) pickFolder(host, v, store, folder?.id) { f -> folder = f; store.move(note, f?.id); place() } }, if (typing) 320 else 0)
            }
        }, LinearLayout.LayoutParams(-2, px(44)))
        row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)); row.addView(act.iconButton(R.drawable.ic_notebook, "Edit cover", INK, 44, 10) { close(); cover() }, LinearLayout.LayoutParams(px(44), px(44)).apply { marginEnd = px(10) })
        card.addView(row, LinearLayout.LayoutParams(-1, px(48)).apply { topMargin = px(37) })
        addView(card, LayoutParams(-1, tall)); shine(); place()
    }

    fun open() {
        host.addView(this, LayoutParams(-1, -1))
        card.translationY = (px(56) - tall).toFloat(); card.alpha = .6f; card.requestFocus()
        card.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(Ui.EASE).setUpdateListener { background.alpha = (102 * (1 + card.translationY / tall)).toInt() }.start()
        // A note without a name asks for one straight away.
        if (field.text.isEmpty()) { field.requestFocus(); field.postDelayed({ if (!closing) keys.showSoftInput(field, 0) }, 200) }
    }

    fun close() {
        if (closing) return
        closing = true
        keys.hideSoftInputFromWindow(field.windowToken, 0)
        card.animate().translationY((px(56) - tall).toFloat()).alpha(0f).setDuration(240).setInterpolator(Ui.EASE).setUpdateListener { background.alpha = (102 * (1 + card.translationY / tall).coerceIn(0f, 1f)).toInt() }
            .withEndAction { host.removeView(this) }.start()
        closed(field.text.toString().trim(), fav, folder?.id)
    }

    private var downY = 0f
    private var downX = 0f
    private var dragging = false
    private var speed: VelocityTracker? = null
    override fun dispatchTouchEvent(e: MotionEvent) = if (closing) false else super.dispatchTouchEvent(e)
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y; dragging = false; speed?.recycle(); speed = VelocityTracker.obtain(); speed!!.addMovement(e); return e.y > tall }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.abs(e.y - downY) > ViewConfiguration.get(act).scaledTouchSlop && kotlin.math.abs(e.y - downY) > kotlin.math.abs(e.x - downX)) { downY = e.y; dragging = true; return true }
        return false
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) { val d = e.y - downY; card.translationY = if (d < 0) d else 0f; background.alpha = (102 * (1 + card.translationY / tall)).toInt().coerceIn(0, 102) }
            MotionEvent.ACTION_UP -> {
                speed?.computeCurrentVelocity(1000)
                if (!dragging || card.translationY < -tall * .3f || (speed?.yVelocity ?: 0f) < -700 * dp) close()
                else card.animate().translationY(0f).setDuration(300).setInterpolator(Ui.BOUNCE).start()
            }
        }
        return true
    }
}

/** "Select destination folder": the folder tree with counts, and a way to make a new one. Null means no folder. */
fun pickFolder(host: FrameLayout, anchor: View, store: Store, now: String?, above: Boolean = false, without: Set<String> = emptySet(), done: (FolderInfo?) -> Unit) = store.counts { n ->
    val c = host.context
    fun px(v: Number) = host.px(v)
    lateinit var panel: Panel
    val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(22), px(20), px(22)) }
    box.addView(c.label("Select destination folder", 17f, bold = true).apply { setPadding(px(4), 0, 0, px(18)) })
    box.addView(View(c).apply { setBackgroundColor(0xFF8A8A8E.toInt()) }, LinearLayout.LayoutParams(-1, px(1)).apply { bottomMargin = px(2) })
    fun row(icon: Int, color: Int, name: String, count: String, depth: Int, bold: Boolean, f: () -> Unit) = box.addView(LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; contentDescription = "To $name"; setPadding(px(17 + 17 * depth), 0, px(12), 0); background = Ui.ripple(null, px(14).toFloat())
        addView(ImageView(c).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(color) }, LinearLayout.LayoutParams(px(23), px(23)).apply { marginEnd = px(16) })
        addView(c.label(name, 16f, bold = bold).apply { isSingleLine = true }, LinearLayout.LayoutParams(0, -2, 1f)); addView(c.label(count, 13f, Ui.SOFT))
        setOnClickListener { panel.close(); f() }
    }, LinearLayout.LayoutParams(-1, px(52)))
    row(R.drawable.ic_folder_solid, Color.WHITE, "Folders", "${n.folders.count { it.parent == null }}", 0, now == null) { done(null) }
    fun walk(parent: String?, depth: Int) { for (f in n.folders) if (f.parent == parent && f.id !in without) { row(R.drawable.ic_folder_line, f.color, f.name, "${f.count}", depth, f.id == now) { done(f) }; if (depth < 9) walk(f.id, depth + 1) } }
    walk(null, 1)
    row(R.drawable.ic_plus, 0xFF2FB457.toInt(), "Create folder", "", 0, false) {
        Panel.ask(host, "Create folder", "", Ui.FOLDERS[0]) { t, color -> done(FolderInfo(store.addFolder(t, null, color), t, 0, color, null)) }
    }
    panel = Panel.at(host, anchor, ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(box) }, 400, above = above, color = 0xFF3A3A3C.toInt(), dim = true)
}
