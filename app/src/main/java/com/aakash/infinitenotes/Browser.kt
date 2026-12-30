package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Browses template sites inside the app. A PDF or picture you download there becomes one of your page styles. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class Browser(private val act: Activity, start: String, private val added: (Styles.Own) -> Unit, private val closed: () -> Unit) : LinearLayout(act) {
    class Site(val name: String, val about: String, val url: String)
    companion object {
        val sites = listOf(
            Site("Printable Paper", "Over 3,000 papers in 48 groups", "https://www.printablepaper.net/"),
            Site("101 Planners", "Planners, calendars, trackers, graph papers", "https://www.101planners.com/graph-paper/"),
            Site("reMarkable Methods", "Planners and work pages", "https://methods.remarkable.com/"),
            Site("Templacity", "A free pack of note papers", "https://templacity.com/goodnotes/goodnotes-templates/"),
            Site("Incompetech", "Make your own grid or lines", "https://www.incompetech.com/beta/plainGraphPaper/"),
            Site("Math-Aids", "Graph papers for every kind of plot", "https://math-aids.com/Graph_Paper"))
        fun search(words: String) = "https://www.google.com/search?q=" + java.net.URLEncoder.encode("$words free printable template pdf", "UTF-8")
    }
    private val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.INVISIBLE }
    private val web = WebView(act)
    private var busy = false

    init {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isClickable = true; elevation = 40 * dp; contentDescription = "Template browser"
        val top = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xFF252527.toInt()); setPadding(px(6), 0, px(6), 0) }
        top.addView(act.iconButton(R.drawable.ic_close, "Close browser", Ui.TEXT, 44, 13) { close() })
        top.addView(act.iconButton(R.drawable.ic_back, "Previous page", Ui.TEXT, 44, 11) { if (web.canGoBack()) web.goBack() })
        top.addView(EditText(act).apply {
            hint = "Search for a page style"; setHintTextColor(Ui.SOFT); setTextColor(Ui.TEXT); textSize = 15.5f; isSingleLine = true; background = Ui.round(0xFF3A3A3D.toInt(), 20 * dp); setPadding(px(16), 0, px(16), 0); imeOptions = EditorInfo.IME_ACTION_SEARCH; contentDescription = "Search templates"
            setOnEditorActionListener { v, _, _ -> val t = v.text.toString().trim(); if (t.isNotEmpty()) web.loadUrl(if (t.startsWith("https://")) t else search(t)); clearFocus(); act.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); true }
        }, LayoutParams(0, px(40), 1f).apply { marginStart = px(4); marginEnd = px(8) })
        addView(top, LayoutParams(-1, px(56)))
        addView(act.label("Download a PDF, or press and hold a picture. It is added to your page styles.", 13f, 0xFF4A4A4E.toInt()).apply { setBackgroundColor(0xFFF1F2F5.toInt()); setPadding(px(16), px(7), px(16), px(7)) }, LayoutParams(-1, -2))
        addView(bar, LayoutParams(-1, px(3)))
        addView(web, LayoutParams(-1, 0, 1f))
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.scheme != "https" && u.scheme != "http") return true
                if (u.path?.endsWith(".pdf", true) == true) { take(u.toString(), URLUtil.guessFileName(u.toString(), null, "application/pdf")); return true }
                return false
            }
            override fun onPageStarted(v: WebView, u: String?, i: android.graphics.Bitmap?) { bar.visibility = View.VISIBLE }
            override fun onPageFinished(v: WebView, u: String?) { bar.visibility = View.INVISIBLE }
        }
        web.webChromeClient = object : android.webkit.WebChromeClient() { override fun onProgressChanged(v: WebView, n: Int) { bar.progress = n } }
        web.setDownloadListener { url, _, how, type, _ -> take(url, URLUtil.guessFileName(url, how, type)) }
        web.setOnLongClickListener { val h = web.hitTestResult; if (h.type == WebView.HitTestResult.IMAGE_TYPE || h.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) { h.extra?.let { take(it, URLUtil.guessFileName(it, null, null)) }; true } else false }
        web.loadUrl(start)
        translationY = 60 * dp; alpha = 0f; animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(Ui.EASE).start()
    }

    private fun say(t: String) = android.widget.Toast.makeText(act, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun take(url: String, name: String) {
        if (busy) return
        if (!url.startsWith("https://") && !url.startsWith("http://")) { say("This one can't be downloaded here"); return }
        busy = true; say("Adding…"); val agent = web.settings.userAgentString; val cookie = CookieManager.getInstance().getCookie(url); val from = web.url
        kotlin.concurrent.thread {
            val f = File(act.cacheDir, "style.tmp")
            val got = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", agent); if (cookie != null) c.setRequestProperty("Cookie", cookie); if (from != null) c.setRequestProperty("Referer", from)
                c.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var all = 0L; while (true) { val n = i.read(b); if (n < 0) break; all += n; if (all > 80L shl 20) error("too large"); o.write(b, 0, n) } } }
                Styles.add(act.applicationContext, f, name)
            }.getOrNull()
            f.delete()
            act.runOnUiThread { busy = false; if (got != null) { say("Added to your styles"); added(got) } else say("That file isn't a PDF or a picture") }
        }
    }
    /** Back goes through the pages visited first. */
    fun back() { if (web.canGoBack()) web.goBack() else close() }
    fun close() { if (!isEnabled) return; isEnabled = false; closed(); animate().translationY(60 * dp).alpha(0f).setDuration(180).withEndAction { (parent as? FrameLayout)?.removeView(this); web.destroy() }.start() }
}
