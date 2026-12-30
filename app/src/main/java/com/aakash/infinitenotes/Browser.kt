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
        /** Runs in every page: remembers the files it makes, and the last form sent, so they can be handed over when a download is asked for. */
        private const val KEEP = """(function(){if(window.__ink)return;window.__ink=1;var kept={},form=null,name='';
var make=URL.createObjectURL;URL.createObjectURL=function(b){var u=make.apply(URL,arguments);if(b instanceof Blob)kept[u]=b;return u};
function note(a){try{if(a&&a.download)name=a.download}catch(e){}}
var click=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){note(this);return click.apply(this,arguments)};
var send=EventTarget.prototype.dispatchEvent;HTMLAnchorElement.prototype.dispatchEvent=function(e){if(e&&e.type==='click')note(this);return send.apply(this,arguments)};
document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a'):null;note(a)},true);
function took(f,s){try{var d=new FormData(f);if(s&&s.name)d.append(s.name,s.value);form={url:new URL(f.getAttribute('action')||location.href,location.href).href,post:(f.method||'').toLowerCase()==='post',plain:f.enctype!=='multipart/form-data',data:d}}catch(e){}}
document.addEventListener('submit',function(e){took(e.target,e.submitter)},true);
var sub=HTMLFormElement.prototype.submit;HTMLFormElement.prototype.submit=function(){took(this);return sub.apply(this,arguments)};
function give(b,t){var at=0,step=393216;function next(){if(at>=b.size){Ink.done(t,name);return}var r=new FileReader();r.onload=function(){Ink.part(t,String(r.result).split(',')[1]||'');at+=step;next()};r.readAsDataURL(b.slice(at,at+step))}next()}
window.addEventListener('message',function(e){var d=e.data;if(!d||!d.inkWant)return;var u=d.inkWant;
if(kept[u]){give(kept[u],d.token);return}
if(u.indexOf('blob:')===0){fetch(u).then(function(r){return r.blob()}).then(function(b){give(b,d.token)}).catch(function(){});return}
if(form&&form.post&&form.url.split('#')[0]===u.split('#')[0])fetch(u,{method:'POST',credentials:'include',body:form.plain?new URLSearchParams(form.data):form.data}).then(function(r){return r.blob()}).then(function(b){give(b,d.token)}).catch(function(){})})})()"""
        fun search(words: String) = "https://www.google.com/search?q=" + java.net.URLEncoder.encode("$words free printable template pdf", "UTF-8")
    }
    private val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.INVISIBLE }
    val web = WebView(act)
    /** Files that a page makes by itself have no address to download from, so the page is asked to hand them over. */
    private var want = ""
    private var part: java.io.FileOutputStream? = null
    private var size = 0L
    private val giveUp = Runnable { if (want.isNotEmpty()) end(null, "") }

    private inner class Hand {
        @android.webkit.JavascriptInterface fun part(token: String, data: String) = synchronized(this@Browser) {
            if (token != want || want.isEmpty()) return@synchronized
            runCatching { val b = android.util.Base64.decode(data, android.util.Base64.DEFAULT); size += b.size; if (size < 80L shl 20) { if (part == null) part = java.io.FileOutputStream(temp()); part!!.write(b) } }
        }
        @android.webkit.JavascriptInterface fun done(token: String, name: String) = synchronized(this@Browser) {
            if (token != want || want.isEmpty()) return@synchronized
            part?.close(); part = null; val f = temp(); val got = if (f.exists()) Styles.add(act.applicationContext, f, name.ifEmpty { file }) else null; f.delete(); act.runOnUiThread { end(got, token) }
        }
    }
    private var file = ""
    private fun temp() = File(act.cacheDir, "made.tmp")
    private fun end(got: Styles.Own?, token: String) { if (token.isNotEmpty() && token != want) return; removeCallbacks(giveUp); want = ""; busy = false; if (got != null) { say("Added to your styles"); added(got) } else say("This one couldn't be added. Try the button at the top right") }

    /** Asks the page, and any page inside it, for the file it calls [url]. */
    private fun fromPage(url: String, name: String) {
        synchronized(this) { want = java.util.UUID.randomUUID().toString(); part = null; size = 0; file = name; temp().delete() }
        val u = org.json.JSONObject.quote(url)
        web.evaluateJavascript("(function(){function go(w){try{w.postMessage({inkWant:$u,token:'$want'},'*')}catch(e){}for(var i=0;i<w.frames.length;i++)go(w.frames[i])}go(window)})()", null)
        removeCallbacks(giveUp); postDelayed(giveUp, 25000)
    }
    private fun fromData(url: String, name: String) = kotlin.concurrent.thread {
        val f = temp(); val got = runCatching { val head = url.substringBefore(','); val body = url.substringAfter(',')
            f.writeBytes(if (";base64" in head) android.util.Base64.decode(android.net.Uri.decode(body), android.util.Base64.DEFAULT) else android.net.Uri.decode(body).toByteArray(Charsets.ISO_8859_1)); Styles.add(act.applicationContext, f, name) }.getOrNull(); f.delete()
        act.runOnUiThread { end(got, "") }
    }
    private var busy = false
    /** An address that looks like a PDF but turned out to be a page. */
    private var asPage = ""

    init {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isClickable = true; elevation = 40 * dp; contentDescription = "Template browser"
        val top = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(0xFF252527.toInt()); setPadding(px(6), 0, px(6), 0) }
        top.addView(act.iconButton(R.drawable.ic_close, "Close browser", Ui.TEXT, 44, 13) { close() })
        top.addView(act.iconButton(R.drawable.ic_back, "Previous page", Ui.TEXT, 44, 11) { if (web.canGoBack()) web.goBack() })
        top.addView(EditText(act).apply {
            hint = "Search for a page style"; setHintTextColor(Ui.SOFT); setTextColor(Ui.TEXT); textSize = 15.5f; isSingleLine = true; background = Ui.round(0xFF3A3A3D.toInt(), 20 * dp); setPadding(px(16), 0, px(16), 0); imeOptions = EditorInfo.IME_ACTION_SEARCH; contentDescription = "Search templates"
            setOnEditorActionListener { v, _, _ -> val t = v.text.toString().trim(); if (t.isNotEmpty()) web.loadUrl(if (t.startsWith("https://")) t else search(t)); clearFocus(); act.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); true }
        }, LayoutParams(0, px(40), 1f).apply { marginStart = px(4); marginEnd = px(8) })
        // For a site that will not work in here: download it there, then add it under Custom.
        top.addView(act.iconButton(R.drawable.ic_open_out, "Open in browser", Ui.TEXT, 44, 11) {
            runCatching { act.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(web.url ?: start))) }.onSuccess { android.widget.Toast.makeText(act, "Download it there, then add it here with Custom, +, PDF or image", android.widget.Toast.LENGTH_LONG).show() }.onFailure { say("No browser found") } })
        addView(top, LayoutParams(-1, px(56)))
        addView(act.label("Download a PDF, or press and hold a picture. It is added to your page styles.", 13f, 0xFF4A4A4E.toInt()).apply { setBackgroundColor(0xFFF1F2F5.toInt()); setPadding(px(16), px(7), px(16), px(7)) }, LayoutParams(-1, -2))
        addView(bar, LayoutParams(-1, px(3)))
        addView(web, LayoutParams(-1, 0, 1f))
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false }
        web.addJavascriptInterface(Hand(), "Ink")
        val early = androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        if (early) androidx.webkit.WebViewCompat.addDocumentStartJavaScript(web, KEEP, setOf("*"))
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.scheme == "blob" || u.scheme == "data") { take(u.toString(), "My style.pdf"); return true }
                if (u.scheme != "https" && u.scheme != "http") return true
                if (u.path?.endsWith(".pdf", true) == true && u.toString() != asPage) { take(u.toString(), URLUtil.guessFileName(u.toString(), null, "application/pdf")); return true }
                return false
            }
            override fun onPageStarted(v: WebView, u: String?, i: android.graphics.Bitmap?) { bar.visibility = View.VISIBLE; if (!early) v.evaluateJavascript(KEEP, null) }
            override fun onPageFinished(v: WebView, u: String?) { bar.visibility = View.INVISIBLE; if (!early) v.evaluateJavascript(KEEP, null) }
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
        val own = url.startsWith("blob:"); val inside = url.startsWith("data:")
        if (!own && !inside && !url.startsWith("https://") && !url.startsWith("http://")) { say("This one can't be downloaded here"); return }
        busy = true; say("Adding…")
        if (own) { fromPage(url, name); return }
        if (inside) { fromData(url, "My style.pdf"); return }
         val agent = web.settings.userAgentString; val cookie = CookieManager.getInstance().getCookie(url); val from = web.url
        kotlin.concurrent.thread {
            val f = File(act.cacheDir, "style.tmp")
            var html = false
            val got = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", agent); if (cookie != null) c.setRequestProperty("Cookie", cookie); if (from != null) c.setRequestProperty("Referer", from)
                c.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var all = 0L; while (true) { val n = i.read(b); if (n < 0) break; all += n; if (all > 80L shl 20) error("too large"); o.write(b, 0, n) } } }
                android.util.Log.i("INK", "download ${c.responseCode} ${c.contentType} ${f.length()}"); html = c.contentType?.startsWith("text/html") == true
                Styles.add(act.applicationContext, f, name)
            }.onFailure { android.util.Log.i("INK", "download failed: $it") }.getOrNull()
            f.delete()
            // Some sites only answer the form that was filled in, so the page has to ask again itself.
            act.runOnUiThread { if (got != null) { busy = false; say("Added to your styles"); added(got) } else if (html && url.substringBefore('?').endsWith(".pdf", true) && url != asPage) { busy = false; asPage = url; web.loadUrl(url) } else fromPage(url, name) }
        }
    }
    /** Back goes through the pages visited first. */
    fun back() { if (web.canGoBack()) web.goBack() else close() }
    fun close() { if (!isEnabled) return; isEnabled = false; want = ""; removeCallbacks(giveUp); closed(); animate().translationY(60 * dp).alpha(0f).setDuration(180).withEndAction { (parent as? FrameLayout)?.removeView(this); web.destroy() }.start() }
}
