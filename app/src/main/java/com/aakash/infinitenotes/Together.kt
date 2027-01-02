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
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.aakash.infinitenotes.core.Pack
import java.io.File

/** Somebody's picture from Google in a circle, or the first letter of the name. */
@SuppressLint("ViewConstructor")
class Face(c: Context, p: Person?, private val ring: Int = 0) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var bitmap: Bitmap? = null
    var person: Person? = null
        set(v) { if (v?.id == field?.id && v?.picture == field?.picture) return; field = v; bitmap = null; contentDescription = v?.name ?: ""; invalidate(); if (v != null && v.picture.startsWith("https://")) load(this, v) }
    /** A small dot at the edge: what state things are in. 0 for none. */
    var dot = 0; set(v) { if (v != field) { val new = field == 0; field = v; if (new && isLaidOut) android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = Spring.LIVELY.time; interpolator = Spring.LIVELY; addUpdateListener { dotted = it.animatedValue as Float; invalidate() } }.start() else dotted = 1f; invalidate() } }
    /** A ring that turns while something is on its way. */
    var busy = false; set(v) { if (v != field) { field = v; if (v) began = android.os.SystemClock.uptimeMillis(); invalidate() } }
    private var began = 0L; private val arc = RectF()
    /** In the corner: 1 a plus, 2 a tick. A new one grows into its place. */
    var badge = 0; set(v) { if (v != field) { field = v; if (!isLaidOut) { grown = 1f; invalidate(); return }; android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = Spring.LIVELY.time; interpolator = Spring.LIVELY; addUpdateListener { grown = it.animatedValue as Float; invalidate() } }.start() } }
    private var grown = 1f
    /** Pages are turned together: a ring around the picture, with a link in the corner. */
    var tied = false; set(v) { if (v != field) { field = v; android.animation.ValueAnimator.ofFloat(ties, if (v) 1f else 0f).apply { duration = Spring.LIVELY.time; interpolator = Spring.LIVELY; addUpdateListener { ties = it.animatedValue as Float; invalidate() } }.start() } }
    private var ties = 0f
    private var dotted = 1f
    init { person = p }

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f; val x = width / 2f; val y = height / 2f; val b = bitmap; val q = person ?: return; paint.style = Paint.Style.FILL; paint.shader = null
        if (b != null) { paint.color = Color.BLACK; paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { val s = 2 * r / minOf(b.width, b.height); setScale(s, s); postTranslate(x - b.width * s / 2, y - b.height * s / 2) }) }; c.drawCircle(x, y, r, paint); paint.shader = null }
        else { paint.color = COLOURS[(q.id.hashCode() and 0x7fffffff) % COLOURS.size]; c.drawCircle(x, y, r, paint); paint.color = Color.WHITE; paint.textSize = r * 1.05f; paint.textAlign = Paint.Align.CENTER; paint.typeface = Ui.medium; c.drawText(q.first.take(1).uppercase(), x, y - (paint.ascent() + paint.descent()) / 2, paint) }
        if (ring != 0) { paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dp; paint.color = ring; c.drawCircle(x, y, r - dp, paint); paint.style = Paint.Style.FILL }
        if (ties > .01f) { paint.style = Paint.Style.STROKE; paint.strokeWidth = r * .3f * ties; paint.color = Color.WHITE; c.drawCircle(x, y, r - r * .15f * ties, paint); paint.strokeWidth = r * .17f * ties; paint.color = 0xFF3E7BFA.toInt(); c.drawCircle(x, y, r - r * .085f * ties, paint); paint.style = Paint.Style.FILL }
        if (dot != 0) { val d = r * .3f * dotted; paint.color = Color.WHITE; c.drawCircle(x + r - d, y + r - d, d + 1.5f * dp * dotted, paint); paint.color = dot; c.drawCircle(x + r - d, y + r - d, d, paint) }
        if (busy) { val t = android.os.SystemClock.uptimeMillis() - began; val w = (r * .09f).coerceAtLeast(1.6f * dp); arc.set(x - r + w / 2, y - r + w / 2, x + r - w / 2, y + r - w / 2); paint.style = Paint.Style.STROKE; paint.strokeWidth = w; paint.strokeCap = Paint.Cap.ROUND
            paint.color = 0xB0FFFFFF.toInt(); c.drawArc(arc, 0f, 360f, false, paint); paint.color = 0xFF3E7BFA.toInt(); c.drawArc(arc, t * .36f % 360, 70 + 50 * kotlin.math.sin(t / 380f), false, paint); paint.style = Paint.Style.FILL; postInvalidateOnAnimation() }
        if (badge != 0) { val d = r * .34f * grown; val a = x + r * .72f; val b = y + r * .72f; paint.color = Ui.PANEL; c.drawCircle(a, b, d * 1.22f, paint); paint.color = if (badge == 2) 0xFF35B45A.toInt() else 0xFF3E7BFA.toInt(); c.drawCircle(a, b, d, paint); paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND; paint.strokeWidth = d * .2f; paint.color = Color.WHITE
            if (badge == 1) { c.drawLine(a - d * .45f, b, a + d * .45f, b, paint); c.drawLine(a, b - d * .45f, a, b + d * .45f, paint) } else { c.drawLine(a - d * .42f, b + d * .02f, a - d * .1f, b + d * .36f, paint); c.drawLine(a - d * .1f, b + d * .36f, a + d * .46f, b - d * .32f, paint) }; paint.style = Paint.Style.FILL }
    }

    companion object {
        /** The colour that stands for a person. */
        fun colour(id: String) = COLOURS[(id.hashCode() and 0x7fffffff) % COLOURS.size]
        private val COLOURS = intArrayOf(0xFF5B8DEF.toInt(), 0xFFE0709A.toInt(), 0xFF3FA796.toInt(), 0xFFB07CE8.toInt(), 0xFFE08A3C.toInt())
        private val have = HashMap<String, Bitmap>()
        private fun load(v: Face, p: Person) { have[p.picture]?.let { v.bitmap = it; v.invalidate(); return }; val c = v.context.applicationContext
            kotlin.concurrent.thread { val f = File(File(c.cacheDir, "faces").apply { mkdirs() }, Integer.toHexString(p.picture.hashCode()))
                val b = runCatching { if (!f.exists()) { val part = File(f.path + ".part"); (java.net.URL(p.picture).openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }).getInputStream().use { a -> part.outputStream().use { a.copyTo(it) } }; part.renameTo(f) }; BitmapFactory.decodeFile(f.path) }.getOrNull() ?: return@thread
                v.post { have[p.picture] = b; if (v.person?.picture == p.picture) { v.bitmap = b; v.invalidate() } } } }
    }
}

/** The cards for writing together: signing in, inviting, and coming in with an invitation. */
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
        box.addView(round(R.drawable.ic_people, 0xFF3E7BFA.toInt()).apply { setPadding(px(16), px(16), px(16), px(16)); pop(60) }, LinearLayout.LayoutParams(px(64), px(64)).apply { bottomMargin = px(14) })
        box.addView(act.label("Write together", 20f, bold = true).apply { rise(100) }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = px(20) })
        box.addView(google { p.close(); then() }.apply { rise(140) }, LinearLayout.LayoutParams(-1, px(50))); p = Panel.middle(host, box, 340) }
    /** The button that signs in, and turns while it does. */
    private fun google(then: () -> Unit): View { val slot = FrameLayout(act)
        fun wait(on: Boolean) { slot.removeAllViews(); if (on) slot.addView(ProgressBar(act).apply { pop() }, FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER)) else slot.addView(button("Continue with Google") { wait(true)
            Net.signIn(act) { t -> if (t != null) { wait(false); if (t.isNotEmpty()) say(t) } else Sync.entered { u -> if (u != null) { wait(false); say(u) } else then() } } }, FrameLayout.LayoutParams(-1, -1)) }
        wait(false); return slot }

    /** Samsung's "Invite people", in one step: the note goes out as a file, and that file is the invitation. Who has been here before is invited with a tap. */
    fun collaborate(note: String, changed: () -> Unit) { signed {
        Store.get(act).share(note) { s -> lateinit var p: Panel; var open = true; val owner = s == null || s.owner == Net.me; val inside = Sync.others(s?.book); val known = if (owner) Sync.people.filter { q -> inside.none { it.id == q.id } } else emptyList()
            val box = column(14, 20, 14, 14); box.addView(act.label("Collaborate", 19f, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(10); bottomMargin = px(14) })
            if (owner) { val lead = FrameLayout(act); val icon = round(R.drawable.ic_share, 0xFF3E7BFA.toInt()); lead.addView(icon); var busy = false
                fun rest() { busy = false; lead.removeAllViews(); lead.addView(icon.apply { pop() }) }
                box.addView(group(row(lead, "Invite", "WhatsApp or any other app") { if (!busy) { busy = true; lead.removeAllViews(); lead.addView(ProgressBar(act).apply { pop() }, FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER))
                    send(note) { ok -> changed(); if (ok) { if (open) p.close() } else rest() } } }).apply { rise(50) }) }
            val all = inside.map { it to true } + known.map { it to false }
            if (all.isNotEmpty()) { val line = LinearLayout(act).apply { setPadding(px(4), px(18), px(4), px(4)) }
                all.forEachIndexed { n, (q, on) -> val face = Face(act, q).apply { badge = if (on) 2 else 1 }
                    line.addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = q.name.ifEmpty { q.first }; addView(face, LinearLayout.LayoutParams(px(54), px(54))); addView(act.label(q.first, 13f, Ui.SOFT).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(7) }); pop(110L + n * 45)
                        if (!on) setOnClickListener { if (!face.busy) { face.busy = true; face.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                            Sync.invite(note, q.id) { t -> changed(); if (t != null) { face.busy = false; say(t) } else Sync.needsFile(note) { file -> if (file) send(note) { face.busy = false; face.badge = 2; if (open) p.close() } else { face.busy = false; face.badge = 2; setOnClickListener(null); face.postDelayed({ if (open) p.close() }, 1100) } } } } } }, LinearLayout.LayoutParams(px(74), -2)) }
                box.addView(android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(px(20)); addView(line) }, LinearLayout.LayoutParams(-1, -2)) }
            if (s != null) box.addView(act.label(if (owner) "Stop sharing" else "Leave", 15f, 0xFFFF7D73.toInt(), true).apply { gravity = Gravity.CENTER; contentDescription = text; background = Ui.ripple(null, 20 * dp); rise(140); setOnClickListener { p.close(); stop(note, owner) } }, LinearLayout.LayoutParams(-1, px(46)).apply { topMargin = px(8) })
            p = Panel.corner(host, box, 380) { open = false } } } }

    /** Makes the file and hands it to whatever app is chosen. */
    fun send(note: String, done: (Boolean) -> Unit = {}) = Sync.wrap(note, { id, made -> Export.quietly(act, Store.get(act), id, made) }) { f, t -> if (act.isDestroyed) return@wrap; if (f == null) say(t ?: "That didn't work") else Export.share(act, listOf(f)); done(f != null) }

    /** Somebody has sent this file. Whoever is signed in comes straight in; anybody else signs in first, once. */
    fun welcome(f: File, i: Pack.Info, pdf: () -> Unit, into: (String) -> Unit) { Sync.start(act); lateinit var p: Panel; var open = true; var at = false; var words: View? = null
        val box = column(26, 28, 26, 20).apply { gravity = Gravity.CENTER_HORIZONTAL }; val face = Face(act, Person(i.name.ifEmpty { "?" }, i.name, i.picture)); box.addView(face.apply { pop(70) }, LinearLayout.LayoutParams(px(84), px(84)).apply { bottomMargin = px(16) })
        box.addView(act.label(i.title.ifEmpty { "Note" }, 20f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; rise(110) }, LinearLayout.LayoutParams(-1, -2)); if (i.name.isNotEmpty()) box.addView(act.label("with ${i.name}", 15f, Ui.SOFT).apply { rise(140) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(4) })
        val slot = FrameLayout(act); box.addView(slot, LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(22) })
        fun come() { slot.removeAllViews(); words?.let { box.removeView(it) }; face.busy = true; at = true
            Sync.enter(f, i) { a -> face.busy = false; at = false; if (!open) { f.delete(); return@enter }; if (a.note != null) { face.badge = 2; face.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); face.postDelayed({ if (!act.isDestroyed) { into(a.note); p.close() } }, 420) }
                else if (!Net.signed) ask() else { box.addView(act.label(a.trouble ?: "", 14.5f, 0xFFFF9A8F.toInt()).apply { gravity = Gravity.CENTER; contentDescription = "Invitation trouble"; words = this; rise() }, box.indexOfChild(slot), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })
                    // Without internet the same file works a moment later; a door that is shut stays shut, but the PDF can be read.
                    slot.addView(if (a.shut) button("Open as PDF", false) { p.close(); pdf() }.apply { rise(60) } else button("Try again") { come() }.apply { rise(60) }, FrameLayout.LayoutParams(-1, -1)) } } }
        ask = { slot.removeAllViews(); slot.addView(google { come() }.apply { rise(160) }, FrameLayout.LayoutParams(-1, -1)) }
        p = Panel.middle(host, android.widget.ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(box) }, 340) { open = false; if (!at) f.delete() }; if (Net.signed) come() else ask() }
    private var ask: () -> Unit = {}

    private fun stop(note: String, owner: Boolean) = sure(if (owner) "Stop sharing this note?" else "Leave this note?", "Everything written stays on each device.", if (owner) "Stop" else "Leave") { Sync.end(note) { t -> if (t != null) say(t) } }
    fun sure(t: String, under: String, yes: String, f: () -> Unit) { lateinit var p: Panel; val box = column(); box.addView(act.label(t, 18f, bold = true)); box.addView(act.label(under, 14.5f, Ui.SOFT), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6); bottomMargin = px(16) })
        box.addView(LinearLayout(act).apply { addView(button("Cancel", false) { p.close() }, LinearLayout.LayoutParams(0, px(48), 1f).apply { marginEnd = px(10) }); addView(button(yes) { p.close(); f() }, LinearLayout.LayoutParams(0, px(48), 1f)) }); p = Panel.middle(host, box, 340) }

    /** The card of a book whose PDF isn't here. */
    fun lacking(n: NoteInfo, pick: () -> Unit) { val b = Sync.book(n.book); val q = Sync.person(b?.owner); lateinit var p: Panel; val box = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        box.addView(Face(act, q), LinearLayout.LayoutParams(px(64), px(64)).apply { bottomMargin = px(12) }); box.addView(act.label(n.title, 19f, bold = true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2))
        box.addView(act.label(if (b?.owner == Net.me) "Send the file to this device and open it there" else "Open the file ${q?.first ?: "the other"} sent you", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8); bottomMargin = px(18) })
        box.addView(button("Find the file") { p.close(); pick() }, LinearLayout.LayoutParams(-1, px(50))); p = Panel.middle(host, box, 340) }

    /** The page "People" in the settings. */
    fun people(into: LinearLayout, card: (String?, Array<View>) -> Unit, again: () -> Unit) { Sync.start(act); val me = Sync.self
        if (!Net.signed || me == null) { card(null, arrayOf(row(round(R.drawable.ic_people), "Sign in with Google", "To write together", null) { signed { again() } })); return }
        card(null, arrayOf(row(Face(act, me), me.name.ifEmpty { "You" }, when (Sync.state) { Sync.State.OUT -> "Signed out"; Sync.State.OFFLINE -> "Waiting for internet"; else -> "Signed in" }, act.label(if (Sync.state == Sync.State.OUT) "Sign in" else "Sign out", 15f, 0xFF8DB1FF.toInt(), true).apply { contentDescription = text; setPadding(px(10), px(10), px(4), px(10)); setOnClickListener { if (Sync.state == Sync.State.OUT) signed { again() } else sure("Sign out?", "Your notes stay here, but are no longer kept up to date.", "Sign out") { Drift.get(act).stop(); Sync.leaveAccount(); again() } } }, null)))
        val rows = Sync.people.map { q -> row(Face(act, q), q.name.ifEmpty { q.first }, null, act.iconButton(R.drawable.ic_close, "Remove ${q.first}", Ui.SOFT, 40, 11) { sure("Remove ${q.first}?", "You leave each other's notes. Everything written stays on each device.", "Remove") { Sync.untie(q.id) { t -> if (t != null) say(t); again() } } }, null) }
        if (rows.isNotEmpty()) card("People", rows.toTypedArray()) }
}
