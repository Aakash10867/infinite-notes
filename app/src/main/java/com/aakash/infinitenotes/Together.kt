package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.io.File

/** Somebody's picture from Google in a circle, or the first letter of the name. */
@SuppressLint("ViewConstructor")
class Face(c: Context, p: Person?, private val ring: Int = 0) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var bitmap: Bitmap? = null
    var person: Person? = null
        set(v) { if (v?.id == field?.id && v?.picture == field?.picture) return; field = v; bitmap = null; contentDescription = v?.name ?: ""; invalidate(); if (v != null && v.picture.startsWith("https://")) load(this, v) }
    /** A small dot at the edge: what state things are in. 0 for none. */
    var dot = 0; set(v) { if (v != field) { field = v; invalidate() } }
    init { person = p }

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f; val x = width / 2f; val y = height / 2f; val b = bitmap; val q = person ?: return; paint.style = Paint.Style.FILL; paint.shader = null
        if (b != null) { paint.color = Color.BLACK; paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { val s = 2 * r / minOf(b.width, b.height); setScale(s, s); postTranslate(x - b.width * s / 2, y - b.height * s / 2) }) }; c.drawCircle(x, y, r, paint); paint.shader = null }
        else { paint.color = COLOURS[(q.id.hashCode() and 0x7fffffff) % COLOURS.size]; c.drawCircle(x, y, r, paint); paint.color = Color.WHITE; paint.textSize = r * 1.05f; paint.textAlign = Paint.Align.CENTER; paint.typeface = Ui.medium; c.drawText(q.first.take(1).uppercase(), x, y - (paint.ascent() + paint.descent()) / 2, paint) }
        if (ring != 0) { paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dp; paint.color = ring; c.drawCircle(x, y, r - dp, paint); paint.style = Paint.Style.FILL }
        if (dot != 0) { val d = r * .3f; paint.color = Color.WHITE; c.drawCircle(x + r - d, y + r - d, d + 1.5f * dp, paint); paint.color = dot; c.drawCircle(x + r - d, y + r - d, d, paint) }
    }

    companion object {
        private val COLOURS = intArrayOf(0xFF5B8DEF.toInt(), 0xFFE0709A.toInt(), 0xFF3FA796.toInt(), 0xFFB07CE8.toInt(), 0xFFE08A3C.toInt())
        private val have = HashMap<String, Bitmap>()
        private fun load(v: Face, p: Person) { have[p.picture]?.let { v.bitmap = it; v.invalidate(); return }; val c = v.context.applicationContext
            kotlin.concurrent.thread { val f = File(File(c.cacheDir, "faces").apply { mkdirs() }, Integer.toHexString(p.picture.hashCode()))
                val b = runCatching { if (!f.exists()) { val part = File(f.path + ".part"); (java.net.URL(p.picture).openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }).getInputStream().use { a -> part.outputStream().use { a.copyTo(it) } }; part.renameTo(f) }; BitmapFactory.decodeFile(f.path) }.getOrNull() ?: return@thread
                v.post { have[p.picture] = b; if (v.person?.picture == p.picture) { v.bitmap = b; v.invalidate() } } } }
    }
}

/** The cards for reading together: signing in, connecting with a code, inviting to a book. */
class Together(private val act: Activity, private val host: FrameLayout) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    private fun say(t: String) = android.widget.Toast.makeText(act, t, android.widget.Toast.LENGTH_LONG).show()

    private fun column(vararg pad: Int = intArrayOf(24, 22, 24, 18)) = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(pad[0]), px(pad[1]), px(pad[2]), px(pad[3])) }
    private fun button(t: String, on: Boolean = true, f: () -> Unit) = act.label(t, 16f, if (on) 0xFF111113.toInt() else Ui.TEXT, true).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(Ui.round(if (on) 0xFFF5F5F7.toInt() else 0xFF3A3A3D.toInt(), 25 * dp), 25 * dp, !on); springy(.96f); setOnClickListener { f() } }
    /** An icon or a face, a name, and a few words. */
    private fun row(lead: View, name: String, under: String?, tail: View? = null, f: (() -> Unit)?) = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = name; setPadding(px(18), px(10), px(16), px(10)); minimumHeight = px(70)
        addView(lead, LinearLayout.LayoutParams(px(42), px(42)).apply { marginEnd = px(16) })
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label(name, 16.5f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); if (under != null) addView(act.label(under, 13f, Ui.SOFT)) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (tail != null) addView(tail); if (f != null) { background = Ui.ripple(null, 0f); setOnClickListener { f() } } }
    private fun round(icon: Int, back: Int = 0xFF3A3A3D.toInt()) = ImageView(act).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Ui.TEXT); background = Ui.oval(back); setPadding(px(10), px(10), px(10), px(10)) }
    private fun group(vararg rows: View) = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = Ui.round(0xFF38383B.toInt(), 22 * dp); clipToOutline = true; for (r in rows) addView(r) }

    /** Runs [then] once somebody is signed in; asks for that first if need be. */
    fun signed(then: () -> Unit) { Sync.start(act); if (Net.signed && Sync.state != Sync.State.OUT) { then(); return }
        lateinit var p: Panel; val box = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        box.addView(round(R.drawable.ic_people, 0xFF3E7BFA.toInt()).apply { setPadding(px(16), px(16), px(16), px(16)) }, LinearLayout.LayoutParams(px(64), px(64)).apply { bottomMargin = px(14) })
        box.addView(act.label("Read together", 20f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(20) })
        val slot = FrameLayout(act); box.addView(slot, LinearLayout.LayoutParams(-1, px(50)))
        fun wait(on: Boolean) { slot.removeAllViews(); if (on) slot.addView(ProgressBar(act), FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER)) else slot.addView(button("Sign in with Google") { wait(true)
            Net.signIn(act) { t -> if (t != null) { wait(false); if (t.isNotEmpty()) say(t) } else Sync.entered { u -> if (u != null) { wait(false); say(u) } else { p.close(); then() } } } }, FrameLayout.LayoutParams(-1, -1)) }
        wait(false); p = Panel.middle(host, box, 340) }

    /** One's own code in large numbers, and a place for the other's. Whoever types it connects both, for good. */
    fun connect(done: (Person) -> Unit = {}) { signed {
        lateinit var p: Panel; var over = false; val before = Sync.people.map { it.id }.toSet(); val box = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        fun met(q: Person) { if (over) return; over = true; act.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(host.windowToken, 0); p.close(); joined(q) { done(q) } }
        box.addView(act.label("Your code", 14f, Ui.SOFT)); val mine = act.label("· · ·", 40f, bold = true).apply { gravity = Gravity.CENTER; letterSpacing = .08f; contentDescription = "Your code" }; box.addView(mine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4); bottomMargin = px(18) })
        box.addView(View(act).apply { setBackgroundColor(0xFF48484B.toInt()) }, LinearLayout.LayoutParams(-1, px(1)).apply { bottomMargin = px(18) })
        box.addView(act.label("or type the other's", 14f, Ui.SOFT))
        val field = EditText(act).apply { inputType = InputType.TYPE_CLASS_NUMBER; filters = arrayOf(InputFilter.LengthFilter(6)); textSize = 30f; letterSpacing = .2f; gravity = Gravity.CENTER; setTextColor(Ui.TEXT); hint = "000000"; setHintTextColor(0xFF5A5A5E.toInt()); typeface = Ui.medium; contentDescription = "The other's code"; background = Ui.round(0xFF3A3A3D.toInt(), 18 * dp); setPadding(0, px(8), 0, px(8)) }
        box.addView(field, LinearLayout.LayoutParams(-1, px(62)).apply { topMargin = px(10) })
        val note = act.label("", 14f, 0xFFFF8A7E.toInt()).apply { gravity = Gravity.CENTER; contentDescription = "Code trouble" }; box.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        field.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { if (!s.isNullOrEmpty()) note.text = "" }
            override fun afterTextChanged(s: Editable) { if (s.length == 6) { field.isEnabled = false; Sync.use(s.toString()) { q, t -> if (q != null) met(q) else { field.isEnabled = true; field.setText(""); note.text = t; field.requestFocus() } } } } })
        p = Panel.middle(host, box, 340, high = true) { over = true }
        Sync.code { c, t -> if (over) return@code; if (c == null) { mine.text = "–"; note.text = t } else mine.text = c.chunked(3).joinToString(" ") }
        // The other may be typing this code right now.
        fun look() { if (over) return; Sync.people.find { it.id !in before }?.let { met(it); return }; Sync.look(); mine.postDelayed(::look, 2500) }
        mine.postDelayed(::look, 4000)
    } }
    private fun joined(q: Person, then: () -> Unit) { lateinit var p: Panel; val box = column().apply { gravity = Gravity.CENTER_HORIZONTAL }; val faces = FrameLayout(act); for ((n, x) in listOf(Sync.self, q).withIndex()) faces.addView(Face(act, x, Ui.MENU), FrameLayout.LayoutParams(px(76), px(76)).apply { leftMargin = px(n * 56) })
        box.addView(faces, LinearLayout.LayoutParams(px(132), px(76))); box.addView(act.label(q.name.ifEmpty { q.first }, 20f, bold = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) }); box.addView(act.label("Connected", 14.5f, 0xFF5CC46B.toInt()), LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(2); bottomMargin = px(16) })
        box.addView(button("OK") { p.close(); then() }, LinearLayout.LayoutParams(-1, px(48))); p = Panel.middle(host, box, 320); host.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }

    /** Who may join the book in this note. Like Samsung's "Invite people", with people instead of accounts to look up. */
    fun invite(note: String, file: String, title: String, lacks: (Boolean) -> Unit) { signed {
        Store.get(act).share(note) { s -> lateinit var p: Panel; val box = column(14, 20, 14, 14); val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }; val owner = s == null || s.owner == Net.me
            box.addView(act.label(if (owner) "Invite to read together" else "Reading together", 19f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(10); bottomMargin = px(14) }); box.addView(list)
            fun turn(): View = ProgressBar(act).apply { layoutParams = LinearLayout.LayoutParams(px(26), px(26)) }
            fun fill(busy: String? = null) { list.removeAllViews(); val rows = ArrayList<View>(); val shared = Sync.book(s?.book); val inside = Sync.others(s?.book); val all = (inside + if (owner) Sync.people else emptyList()).distinctBy { it.id }
                for (q in all) { val on = inside.any { it.id == q.id }
                    rows.add(row(Face(act, q), q.name.ifEmpty { q.first }, if (on) "Reads this book" else null, if (busy == q.id) turn() else if (on) ImageView(act).apply { setImageResource(R.drawable.ic_check); imageTintList = android.content.res.ColorStateList.valueOf(0xFF5CC46B.toInt()); layoutParams = LinearLayout.LayoutParams(px(22), px(22)) } else act.label("Invite", 15f, 0xFF8DB1FF.toInt(), true),
                        if (busy != null || on) null else ({ fill(q.id); Sync.invite(note, file, title, q.id) { t -> if (t != null) { fill(); say(t) } else { lacks(false); p.close(); send(file, title) } } }))) }
                if (shared != null && inside.isNotEmpty()) rows.add(row(round(R.drawable.ic_share), "Send the book", "WhatsApp or any other app", null) { p.close(); send(file, title) })
                if (owner) rows.add(row(round(R.drawable.ic_plus), "Connect with a code", if (all.isEmpty()) "Once for each person" else null, null) { p.close(); connect { invite(note, file, title, lacks) } })
                list.addView(group(*rows.toTypedArray()))
                if (s != null) list.addView(act.label(if (owner) "Stop sharing" else "Leave this book", 15f, 0xFFFF7D73.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = text; background = Ui.ripple(null, 20 * dp); setOnClickListener { p.close(); stop(note, owner) } }, LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(6) })
            }
            fill(); p = Panel.corner(host, box, 380) } } }
    private fun stop(note: String, owner: Boolean) = sure(if (owner) "Stop sharing this book?" else "Leave this book?", "Everything written stays on each device.", if (owner) "Stop" else "Leave") { Sync.end(note) { t -> if (t != null) say(t) } }
    fun sure(t: String, under: String, yes: String, f: () -> Unit) { lateinit var p: Panel; val box = column(); box.addView(act.label(t, 18f, bold = true)); box.addView(act.label(under, 14.5f, Ui.SOFT), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6); bottomMargin = px(16) })
        box.addView(LinearLayout(act).apply { addView(button("Cancel", false) { p.close() }, LinearLayout.LayoutParams(0, px(48), 1f).apply { marginEnd = px(10) }); addView(button(yes) { p.close(); f() }, LinearLayout.LayoutParams(0, px(48), 1f)) }); p = Panel.middle(host, box, 340) }

    /** The PDF itself, exactly as it came, through whatever app is chosen. */
    fun send(file: String, title: String) { val from = Pdfs.file(act, file); if (!from.exists()) { say("The PDF isn't on this device yet"); return }
        kotlin.concurrent.thread { val to = File(Export.folder(act), title.replace(Regex("[^\\p{L}\\p{M}\\p{N} ._-]+"), " ").trim().take(80).ifEmpty { "Book" } + ".pdf"); val ok = runCatching { if (to.length() != from.length() || Sync.print(to) != Sync.print(from)) from.copyTo(to, true) }.isSuccess
            act.runOnUiThread { if (ok) Export.share(act, listOf(to)) else say("No room to send the book") } } }

    /** The card of a book whose PDF isn't here. */
    fun lacking(n: NoteInfo, pick: () -> Unit) { val b = Sync.book(n.book); val q = Sync.person(b?.owner); lateinit var p: Panel; val box = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        box.addView(Face(act, q), LinearLayout.LayoutParams(px(64), px(64)).apply { bottomMargin = px(12) }); box.addView(act.label(n.title, 19f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2))
        box.addView(act.label(if (b?.owner == Net.me) "Send the PDF to this device, then open it with Infinite Notes" else "Ask ${q?.first ?: "the other"} to send the PDF, then open it with Infinite Notes", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); bottomMargin = px(18) })
        box.addView(button("I have the PDF") { p.close(); pick() }, LinearLayout.LayoutParams(-1, px(50))); p = Panel.middle(host, box, 340) }

    /** The page "People" in the settings. */
    fun people(into: LinearLayout, card: (String?, Array<View>) -> Unit, again: () -> Unit) { Sync.start(act); val me = Sync.self
        if (!Net.signed || me == null) { card(null, arrayOf(row(round(R.drawable.ic_people), "Sign in with Google", "To read books together", null) { signed { again() } })); return }
        card(null, arrayOf(row(Face(act, me), me.name.ifEmpty { "You" }, when (Sync.state) { Sync.State.OUT -> "Signed out"; Sync.State.OFFLINE -> "Waiting for internet"; else -> "Signed in" }, act.label(if (Sync.state == Sync.State.OUT) "Sign in" else "Sign out", 15f, 0xFF8DB1FF.toInt(), true).apply { contentDescription = text; setPadding(px(10), px(10), px(4), px(10)); setOnClickListener { if (Sync.state == Sync.State.OUT) signed { again() } else sure("Sign out?", "Shared books stay here, but are no longer kept up to date.", "Sign out") { Sync.leaveAccount(); again() } } }, null)))
        val rows = Sync.people.map { q -> row(Face(act, q), q.name.ifEmpty { q.first }, null, act.iconButton(R.drawable.ic_close, "Remove ${q.first}", Ui.SOFT, 40, 11) { sure("Remove ${q.first}?", "You leave each other's books. Everything written stays on each device.", "Remove") { Sync.untie(q.id) { t -> if (t != null) say(t); again() } } }, null) }
        card("People", (rows + row(round(R.drawable.ic_plus), "Connect with a code", null, null) { connect { again() } }).toTypedArray()) }
}
