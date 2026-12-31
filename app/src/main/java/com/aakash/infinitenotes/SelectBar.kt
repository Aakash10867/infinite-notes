package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/** The dark bar of actions that floats above what you selected. */
@SuppressLint("ViewConstructor")
class SelectBar(c: Context) : LinearLayout(c) {
    init { gravity = Gravity.CENTER_VERTICAL; background = Ui.round(0xFF3A3A3C.toInt(), 10 * dp); elevation = 8 * dp; setPadding(px(6), 0, px(6), 0); isClickable = true; visibility = View.GONE; contentDescription = "Selection bar" }
    private var key = ""

    fun hide() { if (visibility == View.VISIBLE) { animate().cancel(); visibility = View.GONE } }

    /** Shows [actions] above [box], or under it when there is no room. */
    fun show(box: RectF, actions: List<Pair<String, (View) -> Unit>>) {
        val want = actions.joinToString { it.first }
        if (want != key || visibility != View.VISIBLE) {
            key = want; removeAllViews()
            for ((n, f) in actions) addView(if (n == "More") context.iconButton(R.drawable.ic_more, "More actions", Ui.TEXT, 36, 8, f) else if (n == "Assist") context.iconButton(R.drawable.ic_stars, "Assist selection", 0xFF8DB1FF.toInt(), 38, 9, f) else context.label(n, 14.5f, bold = true).apply {
                gravity = Gravity.CENTER; contentDescription = n; setPadding(px(10), 0, px(10), 0); background = Ui.ripple(null, px(9).toFloat()); setOnClickListener(f) }, LayoutParams(-2, px(42)))
        }
        val host = parent as FrameLayout
        measure(MeasureSpec.makeMeasureSpec(host.width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(host.height, MeasureSpec.AT_MOST))
        val w = measuredWidth; val h = px(42)
        val above = box.top - px(44) - h - px(8)
        val y = if (above > px(4)) above else if (box.bottom + px(16) + h < host.height) box.bottom + px(16) else (host.height - h - px(12)).toFloat()
        translationX = (box.centerX() - w / 2).coerceIn(px(8).toFloat(), maxOf(px(8), host.width - w - px(8)).toFloat()); translationY = y
        if (visibility != View.VISIBLE) { visibility = View.VISIBLE; alpha = 0f; scaleX = .92f; scaleY = .92f; animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(Ui.EASE).start() }
    }
}
