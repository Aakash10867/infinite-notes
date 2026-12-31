package com.aakash.infinitenotes

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.concurrent.thread

/** Shows text while it is being read, then lets it be copied, put on the page or shared. */
class ReadSheet(private val act: Activity, private val host: FrameLayout, private val settings: () -> Unit, private val add: (String) -> Unit) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    @Volatile private var open = true
    private val text = StringBuilder()
    private val words = act.label("", 16.5f).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.3f); contentDescription = "Text that was read" }
    private val count = act.label("", 14f, Ui.SOFT)
    private val wait = Shimmer(act)
    private val hint = act.label("", 13.5f, 0xFF8DB1FF.toInt()).apply { visibility = View.GONE; contentDescription = "About this text" }
    private val foot = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; alpha = .35f }
    private val panel: Panel

    init {
        val tall = minOf(560f, (host.height - host.paddingTop - host.paddingBottom) / dp - 60)
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; minimumHeight = px(tall) }
        val head = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(26), px(10), px(14), 0) }
        head.addView(act.label("Text", 21f, bold = true), LinearLayout.LayoutParams(0, -2, 1f)); head.addView(count); head.addView(act.iconButton(R.drawable.ic_close, "Close text", Ui.TEXT, 40, 11) { panel().close() })
        box.addView(head, LinearLayout.LayoutParams(-1, px(62)))
        val inner = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(26), px(4), px(26), px(18)); addView(words); addView(wait, LinearLayout.LayoutParams(-1, px(150))); addView(hint) }
        box.addView(ScrollView(act).apply { isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(20)); addView(inner) }, LinearLayout.LayoutParams(-1, 0, 1f))
        for ((n, icon) in listOf("Copy" to R.drawable.ic_pages, "Add to note" to R.drawable.ic_plus, "Share" to R.drawable.ic_share)) foot.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER; contentDescription = "$n text"; background = Ui.ripple(null, 22 * dp); isEnabled = false; springy(.95f)
            addView(android.widget.ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT) }, LinearLayout.LayoutParams(px(19), px(19)).apply { marginEnd = px(9) }); addView(act.label(n, 15.5f, bold = true))
            setOnClickListener { act(n) } }, LinearLayout.LayoutParams(0, px(48), 1f))
        box.addView(foot, LinearLayout.LayoutParams(-1, px(64)).apply { marginStart = px(12); marginEnd = px(12); bottomMargin = px(6) })
        panel = Panel.middle(host, FrameLayout(act).apply { addView(box, FrameLayout.LayoutParams(-1, px(tall))) }, 560) { open = false; wait.stop() }
    }
    private fun panel() = panel

    private fun act(n: String) {
        // Selected words go alone; otherwise everything.
        val part = if (words.selectionEnd > words.selectionStart && words.selectionStart >= 0) words.text.substring(words.selectionStart, words.selectionEnd) else text.toString()
        when (n) {
            "Copy" -> { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text", part)); panel.close() }
            "Share" -> act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, part), null))
            else -> { panel.close(); add(part) }
        }
    }

    /** Each step makes a few pictures and reads them; what is read shows at once. */
    fun start(steps: List<() -> List<Bitmap>>) = thread(name = "read text") {
        val smart = Keys.has(act, Service.GEMINI); var trouble: String? = null
        for ((n, step) in steps.withIndex()) {
            if (!open) return@thread
            if (steps.size > 1) act.runOnUiThread { count.text = "${n + 1} / ${steps.size}   " }
            val got = try { step().let { if (it.isEmpty()) emptyList() else Reader.read(act.applicationContext, it) } }
                catch (e: Trouble) { trouble = e.message; break } catch (e: Exception) { android.util.Log.e("AI", "reading", e); trouble = "This couldn't be read"; break }
            act.runOnUiThread { for (t in got) if (t.isNotBlank()) { if (text.isNotEmpty()) text.append("\n\n"); text.append(t) }; words.text = text }
        }
        act.runOnUiThread {
            if (!open) return@runOnUiThread
            count.text = ""; wait.stop(); wait.visibility = View.GONE
            val any = text.isNotEmpty(); if (any) { foot.alpha = 1f; for (i in 0 until foot.childCount) foot.getChildAt(i).isEnabled = true }
            val say = trouble ?: if (!any) "No text here" else null
            if (say != null || !smart) { hint.visibility = View.VISIBLE; hint.text = listOfNotNull(say, if (smart) null else "Add your Gemini key to read handwriting too").joinToString("\n"); hint.setPadding(0, px(if (any) 18 else 0), 0, 0)
                if (!smart || "key" in (trouble ?: "")) hint.setOnClickListener { panel.close(); settings() } else hint.setTextColor(Ui.SOFT) }
        }
    }

    /** Grey lines with light passing over them, where text is about to appear. */
    @SuppressLint("ViewConstructor")
    private class Shimmer(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val m = Matrix(); private var at = 0f
        private var light: LinearGradient? = null
        private val run = ValueAnimator.ofFloat(-1f, 2f).apply { duration = 1300; repeatCount = ValueAnimator.INFINITE; addUpdateListener { at = it.animatedValue as Float; invalidate() }; start() }
        fun stop() = run.cancel()
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }
        override fun onDraw(c: Canvas) {
            val g = light ?: LinearGradient(0f, 0f, width * .6f, 0f, intArrayOf(0xFF3A3A3E.toInt(), 0xFF5C6A8C.toInt(), 0xFF3A3A3E.toInt()), null, Shader.TileMode.CLAMP).also { light = it; p.shader = it }
            m.setTranslate(at * width, 0f); g.setLocalMatrix(m)
            for ((n, w) in floatArrayOf(.94f, .82f, .9f, .55f).withIndex()) { val y = (14 + n * 30) * dp; c.drawRoundRect(0f, y, width * w, y + 13 * dp, 7 * dp, 7 * dp, p) }
        }
    }
}
