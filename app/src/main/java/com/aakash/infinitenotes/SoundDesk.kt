package com.aakash.infinitenotes

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaPlayer
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aakash.infinitenotes.core.Item
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Talk
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** Who the voices of one recording are: names given by hand, and voices that turned out to be somebody else. */
class Voices(text: String, private val teacher: String?) {
    private val j = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
    fun who(n: Int): Int = j.optInt("m$n", n)
    fun name(n: Int) = j.optString("n$n").ifEmpty { if (n == 0) teacher ?: "Professor" else "Student $n" }
    fun call(n: Int, name: String) { j.put("n$n", name) }
    /** Voice [n], as it is shown now, is really [to]. */
    fun same(n: Int, to: Int, all: Collection<Int>) { for (k in all) if (who(k) == n) j.put("m$k", to) }
    fun swap(a: Int, b: Int, all: Collection<Int>) { val was = all.associateWith { who(it) }; for ((k, w) in was) if (w == a) j.put("m$k", b) else if (w == b) j.put("m$k", a); val x = j.optString("n$a"); val y = j.optString("n$b"); j.put("n$a", y); j.put("n$b", x) }
    fun text() = j.toString()
    companion object { private val TONES = intArrayOf(0xFF6C9BFF.toInt(), 0xFFFFB454.toInt(), 0xFF5CC46B.toInt(), 0xFFE57FE0.toInt(), 0xFF35C9BD.toInt(), 0xFFFF7D73.toInt(), 0xFFD6C04A.toInt(), 0xFFA899FF.toInt())
        fun tone(n: Int) = if (n == 0) TONES[0] else TONES[1 + (n - 1) % (TONES.size - 1)] }
}

/** Everything about a note's recordings: the bar under the toolbar, playing in step with the pen, and what was said. */
class SoundDesk(private val act: MainActivity, private val frame: FrameLayout, private val area: FrameLayout, private val page: PageView, private val store: Store) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Number) = (v.toFloat() * dp).toInt()
    private var note = ""
    private var all: List<Sound> = emptyList()
    private var now: Sound? = null
    private var says: List<Talk.Say<Int>> = emptyList()
    private var voices = Voices("", null)
    private var player: MediaPlayer? = null
    private var speed = 1f
    private var shown = false
    private var panel: SpeechPanel? = null
    private var order: List<Pair<Long, Item>> = emptyList()
    /** Where the notes of the chosen lecture stand in the note. */
    private var placings: List<Store.Placing> = emptyList()
    private val folder = act.getSharedPreferences("voices", Context.MODE_PRIVATE)

    val bar = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(px(10), 0, px(8), 0); contentDescription = "Recording bar"; isClickable = true }
    private val dot = View(act).apply { background = Ui.oval(0xFFE5342B.toInt()) }
    private val play = act.iconButton(R.drawable.ic_play, "Play", INK, 42, 9) { if (Tape.id != null) Tape.pause(!Tape.paused) else playOrPause() }
    private val time = act.label("0:00", 14.5f, INK, true).apply { contentDescription = "Recording time"; setPadding(px(6), 0, px(10), 0); fontFeatureSettings = "tnum" }
    private val line = TimeLine(act) { t, done -> seek(t); if (done) lastDrag = 0 else lastDrag = System.currentTimeMillis() }
    private var lastDrag = 0L
    private val pace = act.label("1×", 14f, INK, true).apply { gravity = Gravity.CENTER; contentDescription = "Speed"; background = Ui.ripple(null, 18 * dp, false); setOnClickListener { v -> Panel.menu(frame, v, listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { s -> Choice(name(s), checked = s == speed) { speed = s; pace(s) } }) } }
    private val words = act.iconButton(R.drawable.ic_speech, "Transcript", INK, 42, 10) { tab(false) }
    private val stars = act.iconButton(R.drawable.ic_stars, "Lecture notes", INK, 42, 10) { tab(true) }
    private val camera = act.iconButton(R.drawable.ic_camera, "Photo for the notes", INK, 42, 10) { shoot(null) }
    private val stop = act.iconButton(R.drawable.ic_stop, "Stop recording", 0xFFE5342B.toInt(), 42, 9) { Tape.stop() }
    private val more = act.iconButton(R.drawable.ic_more, "Recording options", INK, 38, 9) { options(it) }
    private val shut = act.iconButton(R.drawable.ic_close, "Close recording bar", INK, 38, 11) { show(false) }

    init {
        bar.addView(dot, LinearLayout.LayoutParams(px(10), px(10)).apply { marginStart = px(10); marginEnd = px(4) }); bar.addView(play); bar.addView(time); bar.addView(line, LinearLayout.LayoutParams(0, px(44), 1f))
        bar.addView(pace, LinearLayout.LayoutParams(px(50), px(36))); bar.addView(camera); bar.addView(stars); bar.addView(words); bar.addView(stop); bar.addView(more); bar.addView(shut)
        page.onInk = { i -> val s = now; val at = if (s == null || !shown || Tape.id != null) -1L else s.at(i.born); if (at >= 0) { seek((at - 1500).coerceAtLeast(0)); if (player?.isPlaying != true) playOrPause(); true } else false }
    }
    private fun name(s: Float) = (if (s % 1f == 0f) "${s.toInt()}" else "$s") + "×"
    private fun pace(s: Float) { pace.text = name(s); player?.let { if (it.isPlaying) it.playbackParams = it.playbackParams.setSpeed(s) } }

    private val taped: () -> Unit = { val wasMine = Tape.id == null; refresh(); if (Tape.id != null) show(true) else if (wasMine) load(pick = true); if (Tape.id == null) unchip() }
    private val heard: () -> Unit = { loadSpeech() }
    private val taught: () -> Unit = { loadLesson(); place() }
    /** What the panel is about: the recording being made, or the chosen one. */
    private val subject get() = Tape.id ?: now?.id

    fun open(id: String) {
        if (id != note) { halt(); note = id; now = null; says = emptyList(); all = emptyList(); panel?.close(now = true); show(Tape.id != null, quick = true) }
        Tape.watch.add(taped); Speech.watch.add(heard); Lecture.watch.add(taught); load(); place()
    }

    private fun load(pick: Boolean = false, then: () -> Unit = {}) = store.sounds(note) { l ->
        all = l; val done = l.filter { it.id != Tape.id }
        now = (if (pick) done.lastOrNull() else null) ?: done.find { it.id == now?.id } ?: done.lastOrNull()
        if (l.isEmpty() && Tape.id == null) show(false)
        refresh(); loadSpeech(); then()
    }

    private fun loadSpeech() { val s = subject ?: run { panel?.fill(emptyList(), voices, null); return }; loadLesson()
        store.oneSound(s) { f -> if (f == null || subject != f.id) return@oneSound; if (Tape.id == null) now = f
            store.speech(f.id) { p -> if (subject != f.id) return@speech
                voices = Voices(f.names, folder.getString("in ${act.folderNow}", null)); says = Talk.join(p).map { Talk.Say(it.who, it.words) }; if (Tape.id != null) { panel?.fill(says, voices, Speech.trouble ?: ""); return@speech }
                val far = p.maxOfOrNull { it.to } ?: 0L; line.show(f.length, says.map { Triple(it.at, it.end, voices.who(it.who)) })
                panel?.fill(says, voices, if (f.said) null else if (Speech.trouble != null) Speech.trouble else if (f.length > 0) "${(far * 100 / f.length.coerceAtLeast(1)).coerceAtMost(99)}%" else "") } } }

    // ---------------------------------------------------------------- notes of the lecture

    private var lesson: List<Lesson.Line> = emptyList()
    private var early = false
    private var finished = false
    private var asked = HashSet<Lesson.Line>()
    private var shotAt = 0L
    private var shotGap: Lesson.Line? = null

    private fun loadLesson() { val id = subject ?: return
        store.oneSound(id) { f -> if (f == null || subject != id) return@oneSound
            store.placings(id) { if (subject == id) placings = it }; store.taught(id) { live, whole, shots -> if (subject != id) return@taught
                val taping = Tape.id != null; lesson = (if (whole != null && !early) whole else live)?.lines ?: emptyList(); finished = whole != null
                val trouble = Lecture.trouble ?: Speech.trouble
                val state = when { whole != null -> if (early) "From class" else ""; !f.notes -> ""; trouble != null -> trouble; taping -> "Live"; f.said -> "Finishing…"; else -> "Listening…" }
                val say = when { !f.notes -> if (taping) "Lecture notes are off. Turn them on in AI settings" else ""; whole != null -> "There was nothing to note"; taping -> "Notes appear here every few minutes"; else -> trouble ?: "Making the notes…" }
                panel?.teach(lesson, shots.associate { it.n to it.file }, say, !f.notes && !taping, whole != null, state, whole != null && !early && placings.any(page::holds))
                // The professor points at something: a quiet offer to photograph it, once.
                if (taping) lesson.lastOrNull { it.gap }?.let { g -> if (Tape.ms - g.at < 8 * 60_000 && asked.none { it.at == g.at }) { asked.add(g); if (panel?.notes != true || act.dock.tucked(panel)) chip(g) } } } } }

    private fun unchip() { area.findViewWithTag<View>("chip")?.let { area.removeView(it) } }
    private fun chip(g: Lesson.Line) { area.findViewWithTag<View>("chip")?.let { area.removeView(it) }
        val v = LinearLayout(act).apply { tag = "chip"; contentDescription = "Take the photo"; gravity = Gravity.CENTER_VERTICAL; background = Ui.ripple(Ui.round(0xF02F2F32.toInt(), 22 * dp), 22 * dp); elevation = 8 * dp; setPadding(px(14), 0, px(18), 0)
            addView(ImageView(act).apply { setImageResource(R.drawable.ic_camera); imageTintList = ColorStateList.valueOf(0xFF8DB1FF.toInt()) }, LinearLayout.LayoutParams(px(21), px(21)).apply { marginEnd = px(10) }); addView(act.label(g.text.replaceFirstChar { it.uppercase() }, 14.5f).apply { maxLines = 1; maxWidth = px(340); ellipsize = android.text.TextUtils.TruncateAt.END }) }
        fun gone() = v.animate().alpha(0f).translationY(-14 * dp).setDuration(180).withEndAction { area.removeView(v) }.start()
        v.setOnClickListener { gone(); shoot(g) }; area.addView(v, FrameLayout.LayoutParams(-2, px(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = px(12) })
        v.alpha = 0f; v.translationY = -14 * dp; v.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Ui.EASE).start(); v.postDelayed({ if (v.parent != null) gone() }, 25_000) }

    private fun shoot(gap: Lesson.Line?) { unchip(); if (Tape.id == null) return; shotAt = Tape.ms; shotGap = gap; act.boardPhoto() }
    /** The photo that was asked for has been taken. */
    fun shot(from: Uri) { val id = Tape.id ?: now?.id ?: return; val at = shotAt; val gap = shotGap; val app = act.applicationContext
        kotlin.concurrent.thread { val p = runCatching { Photos.take(from) }.getOrNull(); if (p == null) act.runOnUiThread { act.say("This photo can't be used") } else { Lecture.photo(app, id, at, p.id, gap); act.runOnUiThread { act.say("Added to the notes") } } } }

    private fun tab(notes: Boolean) { val p = panel; if (p == null) openPanel(notes) else if (act.dock.tucked(p)) { act.dock.show(p); p.show(notes); if (notes) unchip() } else if (p.notes == notes) p.close() else { p.show(notes); if (notes) unchip() } }

    /** Puts the finished notes of [q] at the end of the note, in place of earlier ones that nobody has touched. */
    private fun put(q: Sound, l: List<Lesson.Line>?, then: () -> Unit = {}) { val mine = note
        store.taught(q.id) { _, whole, shots -> store.placings(q.id) { old -> val all = l ?: whole?.lines ?: emptyList(); if (all.none { !it.gap }) { store.placed(q.id, null); then(); return@placings }; val need = all.mapNotNull { it.photo.takeIf { n -> n > 0 } }.toSet()
            kotlin.concurrent.thread { val pics = shots.filter { it.n in need }.mapNotNull { s -> val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }; android.graphics.BitmapFactory.decodeFile(Photos.file(s.file).path, o); if (o.outWidth > 0) s.n to Photos.Pic(s.file, o.outWidth, o.outHeight) else null }.toMap()
                act.runOnUiThread { if (note == mine && page.loaded) { val had = old.filter(page::holds)
                    val p = page.addLesson(q.title.ifEmpty { whole?.title ?: "" }, java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(q.began)), all, pics, had)
                    store.placed(q.id, p, old); if (subject == q.id) placings = listOf(p); act.snack("Lecture notes added", listOf("Open" to { panel?.close(); page.goTo(p) }, "Undo" to { page.takeBack(p); loadLesson() })); then() } } } } } }

    private var placing = false
    private var round = 0
    /** Finished notes come into the note by themselves, as soon as nobody is in the middle of writing. */
    private fun place() { if (!Prefs.get(act).lectureHere) { if (!page.loaded) { bar.removeCallbacks(again); bar.postDelayed(again, 1500); return }; if (page.paged) return }; if (placing || Tape.id != null && Tape.note == note) return; placing = true; val mine = note
        store.unplaced(note) { l -> placing = false; val q = l.firstOrNull(); if (q == null || note != mine) return@unplaced
            if (!page.calm) { bar.removeCallbacks(again); bar.postDelayed(again, 2000); return@unplaced }
            placing = true; val turn = ++round; bar.postDelayed({ if (placing && turn == round) { placing = false; place() } }, 10_000); put(q, null) { placing = false; loadLesson(); place() } } }
    private val again = Runnable { place() }

    private fun addNotes() { val id = subject ?: return; val q = all.find { it.id == id } ?: return; val there = placings.lastOrNull(page::holds)
        panel?.close(); if (there != null && !early) page.goTo(there) else put(q, lesson) { loadLesson() } }

    private fun versions(v: View) { val id = subject ?: return
        Panel.menu(frame, v, listOfNotNull(if (finished) Choice("Finished notes", checked = !early) { early = false; loadLesson() } else null, if (finished) Choice("Notes from class", checked = early) { early = true; loadLesson() } else null,
            if (finished) Choice("Make again") { early = false; Lecture.make(act.applicationContext, id); bar.postDelayed({ loadLesson() }, 300) } else null, Choice("AI settings") { act.aiSettings() })) }

    private fun show(on: Boolean, quick: Boolean = false) {
        if (!on && !quick && Tape.id != null) { act.say("Still recording"); return }
        if (!on) { halt(); panel?.close(); page.later = null }
        if (shown == on) return; shown = on
        if (quick) { bar.layoutParams.height = if (on) px(52) else 0; bar.requestLayout(); bar.alpha = 1f; bar.translationY = 0f } else act.slide(bar, on, 52)
        refresh()
    }

    private fun refresh() {
        val taping = Tape.id != null
        for (v in listOf(dot, stop, camera)) v.visibility = if (taping) View.VISIBLE else View.GONE; for (v in listOf(pace, more, shut)) v.visibility = if (taping) View.GONE else View.VISIBLE
        line.live = taping; bar.removeCallbacks(tick); if (shown) tick.run()
        val on = if (taping) !Tape.paused else player?.isPlaying == true
        play.setImageResource(if (on) R.drawable.ic_pause else if (taping) R.drawable.ic_mic else R.drawable.ic_play); play.contentDescription = if (on) "Pause" else if (taping) "Resume recording" else "Play"
    }

    private var beat = 0
    private val tick = object : Runnable { override fun run() {
        bar.removeCallbacks(this); if (!shown || away) return
        if (Tape.id != null) { time.text = Talk.clock(Tape.ms); dot.alpha = if (Tape.paused) .35f else if (++beat / 8 % 2 == 0) 1f else .35f; line.invalidate(); bar.postDelayed(this, 70); return }
        val p = player; val s = now; val at = position()
        time.text = if (s == null) "0:00" else "${Talk.clock(at)} / ${Talk.clock(s.length)}"; line.at = at
        if (p != null && p.isPlaying) { panel?.mark(at); replay(at); bar.postDelayed(this, 90) }
    } }

    // ---------------------------------------------------------------- playing

    private var held = 0L
    private fun position() = player?.let { runCatching { it.currentPosition.toLong() }.getOrNull() } ?: held

    private fun playOrPause() {
        val s = now ?: return; val p = player
        if (p != null && p.isPlaying) { p.pause(); held = p.currentPosition.toLong(); refresh(); return }
        val q = p ?: runCatching { MediaPlayer().apply { setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()); setDataSource(Sound.file(act, s.id).path); prepare(); setOnCompletionListener { held = 0; it.seekTo(0); refresh(); line.at = 0; page.later = null } } }.getOrElse { act.say("This recording can't be played"); return }
        player = q; if (held >= s.length - 300) held = 0; if (p == null && held > 0) q.seekTo(held, MediaPlayer.SEEK_CLOSEST)
        // What was written during this recording, in the order it was written.
        order = page.scene.items.mapNotNull { i -> s.at(i.born).takeIf { it >= 0 }?.let { it to i } }.sortedBy { it.first }
        q.start(); q.playbackParams = q.playbackParams.setSpeed(speed); page.requestFocus(); refresh()
    }
    private fun seek(t: Long) { held = t.coerceIn(0, now?.length ?: 0); player?.seekTo(held, MediaPlayer.SEEK_CLOSEST); line.at = held; now?.let { time.text = "${Talk.clock(held)} / ${Talk.clock(it.length)}" }; panel?.mark(held, true); if (player != null) replay(held) }
    private fun halt() { player?.let { held = 0; runCatching { it.stop() }; it.release() }; player = null; held = 0; page.later = null; line.at = 0; bar.removeCallbacks(tick) }

    private var drawnTo = -1
    /** Writing appears as it did in class; what came later is only faint. */
    private fun replay(at: Long) {
        val s = now ?: return; if (order.isEmpty()) return
        val n = order.count { it.first <= at }; if (n == drawnTo && page.later != null) return
        val fresh = n > drawnTo && drawnTo >= 0; drawnTo = n; page.later = { i -> i.born > 0 && s.at(i.born) > position() + 60 }
        if (fresh && n > 0) page.follow(order[n - 1].second)
    }

    /** Plays lecture number [n] of this note from a moment on. */
    fun hear(n: Int, at: Long) { val s = all.getOrNull(n) ?: return; choose(s); bar.postDelayed({ seek(at); if (player?.isPlaying != true) playOrPause() }, 400) }
    /** Shows the moment when something was said. */
    fun reveal(sound: String, at: Long) { val s = all.find { it.id == sound } ?: return; if (now?.id != s.id) { halt(); now = s; loadSpeech() }; if (!shown) show(true); raise(false); bar.postDelayed({ seek(at) }, 350) }

    /** Takes lecture notes that stand in the note out again; pages that were written on stay. They go into the AI notes. */
    fun lift() { val mine = note; store.lectures(note) { l -> if (note == mine) l.flatMap { it.placings }.filter(page::holds).forEach(page::takeBack) } }
    private fun raise(notes: Boolean) { val p = panel; if (p == null) openPanel(notes) else { act.dock.show(p); p.show(notes) } }
    /** The bar stands still while another screen is in front. */
    private var away = false
    fun leave() { player?.let { if (it.isPlaying) playOrPause() }; away = true; bar.removeCallbacks(tick) }
    fun come() { away = false; refresh() }
    fun close() { halt(); Tape.watch.remove(taped); Speech.watch.remove(heard); Lecture.watch.remove(taught) }

    // ---------------------------------------------------------------- making

    private var more9: Sound? = null
    /** Records the next lecture, or goes on with [more]. */
    fun record(more: Sound? = null) {
        if (Tape.id != null) { show(true); return }; more9 = more
        val need = listOfNotNull(Manifest.permission.RECORD_AUDIO, if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).filter { act.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (Manifest.permission.RECORD_AUDIO in need) { act.requestPermissions(need.toTypedArray(), 16); return }
        act.closeAssist(); halt(); panel?.close(); early = false; asked.clear(); Tape.start(act.applicationContext, note, more)
    }
    fun allowed() { if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record(more9) else act.say("Allow the microphone to record") }

    /** A sound file from elsewhere becomes a recording of this note. */
    fun take(from: Uri) {
        val id = java.util.UUID.randomUUID().toString(); val mine = note; val app = act.applicationContext; show(true); act.say("Adding the audio…")
        val title = runCatching { act.contentResolver.query(from, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.substringBeforeLast('.') ?: from.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: ""
        kotlin.concurrent.thread {
            val to = Sound.file(app, id); val long = runCatching { Importer.take(app, from, to) { p -> act.runOnUiThread { if (note == mine && Tape.id == null) time.text = "${(p * 100).toInt()}%" } } }.onFailure { android.util.Log.e("AI", "import", it) }.getOrDefault(0L)
            if (long < 500) { to.delete(); act.runOnUiThread { act.say("There is no sound in this file"); if (note == mine) load() } }
            else { store.addSound(Sound(id, mine, title, System.currentTimeMillis(), long, emptyList(), false, "", false, Prefs.get(act).lecture)); store.background { Speech.catchUp(app) }; act.runOnUiThread { if (note == mine) { halt(); load(pick = true) } } }
        }
    }

    // ---------------------------------------------------------------- menus

    private fun title(s: Sound) = s.title.ifEmpty { java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(s.began)) }
    private fun rename(s: Sound) = Panel.ask(frame, "Name", title(s), null) { t, _ -> store.nameSound(s.id, t); load() }
    private fun share(s: Sound) { val f = File(Export.folder(act), title(s).replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").trim().ifEmpty { "Recording" } + ".aac"); Sound.file(act, s.id).copyTo(f, true)
        act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/aac").putExtra(Intent.EXTRA_STREAM, Export.uri(act, f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }
    private fun drop(s: Sound) = sure(frame, "Delete this recording?") { if (now?.id == s.id) { halt(); now = null }; store.dropSound(s.id, true); load(); act.snack("Recording deleted", "Undo") { store.dropSound(s.id, false); load() } }
    private fun options(v: View) { val s = now ?: return
        Panel.menu(frame, v, listOf(Choice("All recordings", R.drawable.ic_mic) { list(act.soundButton) }, Choice("Rename", R.drawable.ic_pen) { rename(s) }, Choice("Share audio", R.drawable.ic_share) { share(s) }, Choice("Delete", R.drawable.ic_trash) { drop(s) })) }

    // ---------------------------------------------------------------- the lectures of this note

    private fun choose(s: Sound) { if (now?.id != s.id) { early = false; halt(); now = s; refresh(); loadSpeech() }; if (!shown) show(true) }

    /** Every recording of the note like the episodes of a podcast, the newest on top, with one button for the next. */
    fun list(from: View) {
        if (Tape.id != null) { show(true); if (Tape.note != note) act.say("Recording in another note"); return }
        store.lectures(note) { l -> lateinit var p: Panel
            val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), px(14), px(12), px(12)); contentDescription = "Lectures" }
            fun pill(t: String, icon: View, back: Int, f: () -> Unit) = LinearLayout(act).apply { gravity = Gravity.CENTER; contentDescription = t; background = Ui.ripple(Ui.round(back, 25 * dp), 25 * dp); springy(.96f); addView(icon, LinearLayout.LayoutParams(px(17), px(17)).apply { marginEnd = px(10) }); addView(act.label(t, 16f, bold = true)); setOnClickListener { p.close(); f() } }
            val top = LinearLayout(act); val latest = l.firstOrNull()?.sound
            top.addView(pill(if (l.isEmpty()) "Record" else "Record next", View(act).apply { background = Ui.oval(0xFFFF4B3E.toInt()) }, 0xFF48484B.toInt()) { record() }, LinearLayout.LayoutParams(0, px(50), 1f))
            // After a break the same lecture can simply go on.
            if (latest != null && System.currentTimeMillis() - ((latest.parts.lastOrNull()?.let { it.first + latest.length - it.second }) ?: 0) < 4 * 3600_000L) top.addView(pill("Continue", ImageView(act).apply { setImageResource(R.drawable.ic_mic); imageTintList = ColorStateList.valueOf(Ui.TEXT) }, 0xFF3A3A3D.toInt()) { record(latest) }, LinearLayout.LayoutParams(0, px(50), 1f).apply { marginStart = px(8) })
            box.addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(if (l.isEmpty()) 2 else 8) })
            l.forEachIndexed { n, q -> val s = q.sound; val there = q.placings.lastOrNull(page::holds)
                box.addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; contentDescription = "Lecture ${title(s)}"; setPadding(px(6), px(8), 0, px(8)); background = Ui.ripple(if (s.id == now?.id && shown) Ui.round(0xFF3A3A3D.toInt(), 16 * dp) else null, 16 * dp)
                    addView(act.label("${l.size - n}", 14.5f, Ui.SOFT, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(px(34), -2))
                    addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(act.label(title(s), 16f, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; val day = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(s.began)); addView(act.label("$day  ·  ${Talk.clock(s.length)}", 13f, Ui.SOFT))
                            if (s.notes && !q.done) addView(act.label("  ·  Making notes", 13f, 0xFF8DB1FF.toInt())) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(2) }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(4) })
                    addView(act.iconButton(R.drawable.ic_more, "Options for ${title(s)}", Ui.SOFT, 40, 10) { v -> Panel.menu(frame, v, listOfNotNull(
                        Choice("Notes", R.drawable.ic_stars) { p.close(); choose(s); raise(true) }, Choice("Rename", R.drawable.ic_pen) { p.close(); rename(s) }, Choice("Share audio", R.drawable.ic_share) { share(s) },
                        if (n == 0) Choice("Continue recording", R.drawable.ic_mic) { p.close(); record(s) } else null, if (n < l.size - 1) Choice("Join with the one before", R.drawable.ic_enter) { p.close(); join(l[n + 1].sound, s) } else null, Choice("Delete", R.drawable.ic_trash) { p.close(); drop(s) })) })
                    // It opens where its notes are; until they are in the note, beside it.
                    setOnClickListener { p.close(); choose(s); if (there != null) { panel?.close(); page.goTo(there) } else raise(true) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) }) }
            p = Panel.at(frame, from, android.widget.ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(box) }, 380)
        }
    }

    private fun join(a: Sound, b: Sound) { val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(24), px(24), px(10)) }; lateinit var p: Panel
        box.addView(act.label("Join these two?", 18f, bold = true)); box.addView(act.label("${title(a)}\n${title(b)}\n\nTheir notes are made again as one.", 15f, Ui.SOFT).apply { setLineSpacing(0f, 1.2f) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
        val row = LinearLayout(act); for ((n, f) in listOf<Pair<String, () -> Unit>>("Cancel" to {}, "Join" to { halt(); now = null; Lecture.join(act.applicationContext, a.id, b.id) { load() } })) row.addView(act.label(n, 16f, bold = true).apply { gravity = Gravity.CENTER; background = Ui.ripple(null, 20 * dp); setOnClickListener { p.close(); f() } }, LinearLayout.LayoutParams(0, px(48), 1f))
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) }); p = Panel.middle(frame, box, 340) }

    // ---------------------------------------------------------------- what was said

    private fun openPanel(notes: Boolean) {
        val hear = { t: Long -> if (Tape.id == null) { seek(t); if (player?.isPlaying != true) playOrPause() } }
        val sheet = LessonView(act, hear, ::shoot, { f -> Viewer.open(frame, f) }, { subject?.let { Lecture.make(act.applicationContext, it); bar.postDelayed({ loadSpeech() }, 200) } }, ::addNotes)
        panel = SpeechPanel(act, frame, sheet, hear, ::voiceMenu, ::versions, { n ->
            val t = if (panel?.notes == true) Lesson.plain(lesson) else says.joinToString("\n\n") { "${voices.name(voices.who(it.who))} (${Talk.clock(it.at)})\n${it.text}" }
            if (n == "Copy") { act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Transcript", t)); act.say("Copied") }
            else act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)) }) { panel = null }
        panel!!.show(notes); panel!!.open(); if (notes) unchip(); loadSpeech(); if (Tape.id == null) panel!!.mark(position(), true)
    }

    private fun voiceMenu(v: View, n: Int) { val s = now ?: return; val every = says.map { it.who }.distinct(); val others = every.map { voices.who(it) }.distinct().filter { it != n }.sorted()
        fun keep() { store.nameVoices(s.id, voices.text()); loadSpeech() }
        Panel.menu(frame, v, listOfNotNull(
            Choice("Rename", R.drawable.ic_pen) { Panel.ask(frame, "Name", voices.name(n), null) { t, _ -> voices.call(n, t); if (n == 0) folder.edit().putString("in ${act.folderNow}", t).apply(); keep() } },
            if (n != 0) Choice("This is ${voices.name(0)}", R.drawable.ic_star) { voices.swap(n, 0, every + 0); keep() } else null,
            if (others.isNotEmpty()) Choice("Same person as…", R.drawable.ic_restore) { Panel.menu(frame, v, others.map { o -> Choice(voices.name(o)) { voices.same(n, o, every); keep() } }) } else null)) }
}

/** The length of a recording with the students' questions marked on it; while recording, how loud it is. */
@SuppressLint("ViewConstructor")
class TimeLine(c: Context, private val moved: (Long, Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var long = 0L
    private var marks: List<Triple<Long, Long, Int>> = emptyList()
    var live = false; set(v) { field = v; invalidate() }
    var at = 0L; set(v) { if (field != v && !dragging) { field = v; invalidate() } }
    private var dragging = false
    init { contentDescription = "Timeline" }
    fun show(length: Long, m: List<Triple<Long, Long, Int>>) { long = length; marks = m.filter { it.third != 0 }; invalidate() }
    private val l get() = 12 * dp
    private val r get() = width - 12 * dp
    override fun onDraw(c: Canvas) {
        val y = height / 2f
        if (live) { p.color = 0xFFE5342B.toInt(); p.strokeWidth = 2.4f * dp; val gap = 4.4f * dp; val n = ((r - l) / gap).toInt(); val s = synchronized(Tape.levels) { Tape.levels.toList() }.takeLast(n)
            for ((k, v) in s.withIndex()) { val x = r - (s.size - 1 - k) * gap; val h = (1.2f + kotlin.math.sqrt(v) * 15) * dp; p.alpha = (60 + 195f * (x - l) / (r - l)).toInt().coerceIn(40, 255); c.drawLine(x, y - h, x, y + h, p) }; return }
        p.alpha = 255; val h = 2.5f * dp; val part = if (long > 0) (at.toFloat() / long).coerceIn(0f, 1f) else 0f; val x = l + (r - l) * part
        p.color = 0xFFDADBE0.toInt(); c.drawRoundRect(l, y - h, r, y + h, h, h, p); p.color = 0xFF3E7BFA.toInt(); c.drawRoundRect(l, y - h, x, y + h, h, h, p)
        if (long > 0) for (m in marks) { p.color = Voices.tone(m.third); val a = l + (r - l) * m.first / long; c.drawRoundRect(a, y - 5.5f * dp, maxOf(a + 3 * dp, l + (r - l) * m.second / long), y + 5.5f * dp, 1.5f * dp, 1.5f * dp, p) }
        p.color = 0xFF3E7BFA.toInt(); c.drawCircle(x, y, (if (dragging) 9 else 7) * dp, p)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (live || long <= 0) return false
        val t = (((e.x - l) / (r - l)).coerceIn(0f, 1f) * long).toLong()
        when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { dragging = false; at = t; dragging = true; moved(t, false); invalidate() }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; moved(at, true); invalidate() } }
        return true
    }
}

/** What was said, by whom, down the right side. Tap words to hear them; tap a name to say who it is. */
@SuppressLint("ViewConstructor")
class SpeechPanel(c: Context, private val host: FrameLayout, private val sheet: LessonView, private val hear: (Long) -> Unit, private val who: (View, Int) -> Unit, private val more: (View) -> Unit, private val give: (String) -> Unit, private val closed: () -> Unit) : LinearLayout(c), Side {
    override val sideName get() = if (notes) "Lecture notes" else "Transcript"; override val sideIcon get() = R.drawable.ic_mic; override val sideWide get() = wide
    override fun sideGone() { if (!closing) { closing = true; closed() } }
    private val list = RecyclerView(c); private val state = c.label("", 13f, Ui.SOFT).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }; private val empty = c.label("", 15f, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(px(30), px(50), px(30), 0) }
    private var says: List<Talk.Say<Int>> = emptyList(); private var voices = Voices("", null)
    private var turn = -1; private var word = -1; private var touched = 0L
    private fun head(t: String, n: Boolean) = context.label(t, 16.5f, bold = true).apply { gravity = Gravity.CENTER; contentDescription = "$t tab"; setPadding(px(12), px(8), px(12), px(8)); background = Ui.ripple(null, 18 * dp); setOnClickListener { show(n) } }
    private val first = head("Notes", true); private val second = head("Transcript", false)
    private val more9 = c.iconButton(R.drawable.ic_more, "Notes options", Ui.TEXT, 36, 9) { more(it) }
    /** Whether the notes are shown, or what was said. */
    var notes = true; private set
    private var talk = ""; private var taught = ""
    fun show(n: Boolean) { notes = n; first.setTextColor(if (n) Ui.TEXT else 0xFF77777C.toInt()); second.setTextColor(if (n) 0xFF77777C.toInt() else Ui.TEXT); more9.visibility = if (n) VISIBLE else GONE
        sheet.visibility = if (n) VISIBLE else GONE; list.visibility = if (n) GONE else VISIBLE; empty.visibility = if (!n && says.isEmpty()) VISIBLE else GONE; state.text = if (n) taught else talk }
    fun teach(l: List<Lesson.Line>, shots: Map<Int, String>, say: String, ask: Boolean, whole: Boolean, now: String, there: Boolean) { taught = now; if (notes) state.text = now; sheet.fill(l, shots, say, ask, whole, wide, there) }
    private val wide get() = minOf(px(400), (host.width * .56f).toInt())

    private inner class Row : LinearLayout(context) {
        val face = context.label("", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER }; val name = context.label("", 14f, bold = true); val time = context.label("", 12.5f, Ui.SOFT); val text = context.label("", 15.5f).apply { setLineSpacing(0f, 1.22f) }
        var starts = IntArray(0)
        init { orientation = VERTICAL; setPadding(px(14), px(9), px(14), px(11)); layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(px(8), px(3), px(8), px(3)) }
            addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(face, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(9) }); addView(name); addView(time, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(9) }) }); addView(text, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(5) }) }
    }
    private class Holder(v: View) : RecyclerView.ViewHolder(v)
    private val rows = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = says.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = Holder(Row())
        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(h: Holder, n: Int) { val v = h.itemView as Row; val s = says[n]; val w = voices.who(s.who); val tone = Voices.tone(w); val called = voices.name(w)
            v.background = if (w == 0) null else Ui.round(0xFF26262A.toInt(), 16 * dp); v.face.background = Ui.oval(tone); v.face.setTextColor(0xFF171717.toInt()); v.face.text = if (called.startsWith("Student ")) called.removePrefix("Student ") else called.take(1).uppercase(); v.name.text = called; v.name.setTextColor(tone); v.name.contentDescription = "Voice $called"; v.time.text = Talk.clock(s.at)
            val b = StringBuilder(); v.starts = IntArray(s.words.size) { k -> if (k > 0) b.append(' '); b.length.also { _ -> b.append(s.words[k].text) } }
            v.text.text = if (n == turn && word in s.words.indices) SpannableString(b).apply { setSpan(BackgroundColorSpan(0x803E7BFA.toInt()), v.starts[word], v.starts[word] + s.words[word].text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } else b
            v.name.setOnClickListener { who(v.name, w) }; v.face.setOnClickListener { who(v.name, w) }
            v.text.setOnTouchListener { t, e -> if (e.actionMasked == MotionEvent.ACTION_UP && e.eventTime - e.downTime < 400) { val at = (t as TextView).getOffsetForPosition(e.x, e.y); val k = v.starts.indexOfLast { it <= at }.coerceAtLeast(0); touched = 0; hear(s.words[k].at) }; true } }
    }

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF171717.toInt()); isClickable = true; elevation = 10 * dp; contentDescription = "Transcript panel"
        addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(8), 0, px(8), 0); addView(first); addView(second); addView(state, LayoutParams(0, -2, 1f).apply { marginStart = px(6) })
            addView(more9); addView(c.iconButton(R.drawable.ic_copy, "Copy transcript", Ui.TEXT, 40, 10) { give("Copy") }); addView(c.iconButton(R.drawable.ic_share, "Share transcript", Ui.TEXT, 40, 10) { give("Share") }); sideButtons(c as MainActivity, this@SpeechPanel, "Close transcript") { close() } }, LayoutParams(-1, px(58)))
        list.layoutManager = LinearLayoutManager(c); list.adapter = rows; list.itemAnimator = null; list.clipToPadding = false; list.setPadding(0, 0, 0, px(60)); addView(empty, LayoutParams(-1, -2)); addView(list, LayoutParams(-1, 0, 1f)); addView(sheet, LayoutParams(-1, 0, 1f))
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() { override fun onScrollStateChanged(v: RecyclerView, s: Int) { if (s == RecyclerView.SCROLL_STATE_DRAGGING) touched = System.currentTimeMillis() } })
    }

    /** [busy] says how far it is, or what it waits for; null when everything is written down. */
    @SuppressLint("NotifyDataSetChanged")
    fun fill(l: List<Talk.Say<Int>>, v: Voices, busy: String?) { says = l; voices = v; turn = -1; word = -1; rows.notifyDataSetChanged(); talk = busy ?: ""; if (!notes) state.text = talk; empty.visibility = if (l.isEmpty() && !notes) VISIBLE else GONE; empty.text = if (busy == null) "Nothing was said" else if (busy.endsWith("%") || busy.isEmpty()) "Listening…" else busy }

    /** Marks the word being heard and keeps it in view. */
    fun mark(at: Long, jump: Boolean = false) {
        if (says.isEmpty()) return
        val t = says.indexOfLast { it.at <= at }.coerceAtLeast(0); val w = says[t].words.indexOfLast { it.at <= at }; if (t == turn && w == word) return
        val old = turn; turn = t; word = w; if (old >= 0 && old != t) rows.notifyItemChanged(old); rows.notifyItemChanged(t)
        if (jump) { touched = 0; (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(t, px(90)) } else if (old != t && System.currentTimeMillis() - touched > 4000) (list.layoutManager as LinearLayoutManager).startSmoothScroll(object : androidx.recyclerview.widget.LinearSmoothScroller(context) {
            override fun getVerticalSnapPreference() = SNAP_TO_START
            override fun calculateDtToFit(a: Int, b: Int, c: Int, d: Int, s: Int) = super.calculateDtToFit(a, b, c, d, s) + px(90)
            override fun calculateSpeedPerPixel(m: android.util.DisplayMetrics) = 60f / m.densityDpi }.apply { targetPosition = t })
    }

    fun open() = (context as MainActivity).dock.show(this)
    private var closing = false
    fun close(now: Boolean = false) { if (!closing) (context as MainActivity).dock.drop(this, now) }
}

/** One photo over the whole screen. A tap closes it. */
object Viewer {
    fun open(host: FrameLayout, file: String) = put(host).let { v -> kotlin.concurrent.thread { val b = Photos.get(file, 3000f); v.post { v.setImageBitmap(b) } } }
    fun show(host: FrameLayout, b: android.graphics.Bitmap) = put(host).setImageBitmap(b)
    private fun put(host: FrameLayout): ImageView { val v = ImageView(host.context).apply { contentDescription = "Photo"; setBackgroundColor(0xF2000000.toInt()); elevation = 24 * dp; scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0f; setOnClickListener { animate().alpha(0f).setDuration(160).withEndAction { host.removeView(this) }.start() } }
        host.addView(v, FrameLayout.LayoutParams(-1, -1)); v.animate().alpha(1f).setDuration(200).start(); return v }
    /** Closes the photo, if one is open. */
    fun close(host: FrameLayout): Boolean { val v = (0 until host.childCount).map { host.getChildAt(it) }.find { it is ImageView && it.contentDescription == "Photo" } ?: return false; v.performClick(); return true }
}
