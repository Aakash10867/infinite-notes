package com.aakash.infinitenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.aakash.infinitenotes.core.Show
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The voice of the tablet itself: free, without limits and without internet. */
private class Mouth(private val c: Context) {
    private var tts: TextToSpeech? = null; private val waits = HashMap<String, CountDownLatch>(); private val bad = HashSet<String>(); private var voices: List<android.speech.tts.Voice> = emptyList()
    fun ready(): Boolean { val gate = CountDownLatch(1); var ok = false; Handler(Looper.getMainLooper()).post { tts = TextToSpeech(c) { ok = it == TextToSpeech.SUCCESS; gate.countDown() } }; gate.await(20, TimeUnit.SECONDS); val t = tts; if (!ok || t == null) return false
        val lang = listOf(Locale("en", "IN"), Locale.US, Locale.UK).firstOrNull { t.isLanguageAvailable(it) >= TextToSpeech.LANG_COUNTRY_AVAILABLE } ?: return false; t.language = lang
        voices = runCatching { t.voices.filter { it.locale.language == "en" && !it.isNetworkConnectionRequired && "notInstalled" !in it.features }.sortedByDescending { (if (it.locale.country == lang.country) 1000 else 0) + it.quality } }.getOrDefault(emptyList()).filter { it.locale.country == lang.country }.ifEmpty { emptyList() }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(id: String?) = Unit; override fun onDone(id: String?) { synchronized(waits) { waits[id] }?.countDown() }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { id?.let { bad.add(it) }; synchronized(waits) { waits[id] }?.countDown() } }); return true }
    /** Speaks a line into a file. */
    fun say(text: String, who: Int, to: File): Boolean { val t = tts ?: return false; val id = to.name + System.nanoTime(); val gate = CountDownLatch(1); synchronized(waits) { waits[id] = gate }; val v = voices.getOrNull(if (who == 0) 0 else voices.indexOfFirst { it.name != voices[0].name }.coerceAtLeast(0)); if (v != null) t.voice = v
        t.setPitch(if (who == 1 && voices.size < 2) .8f else 1f); val part = File(to.path + ".part"); if (t.synthesizeToFile(text.take(3900), null, part, id) != TextToSpeech.SUCCESS) return false; val done = gate.await(60, TimeUnit.SECONDS) && id !in bad && part.length() > 100; if (done) part.renameTo(to) else part.delete(); return done }
    fun end() { tts?.shutdown(); tts = null }
}

/** A lesson being listened to. It goes on with the screen off and with other apps open. */
object Listen {
    enum class State { NONE, WAITING, PLAYING, PAUSED, DONE }
    var id = ""; private set; var note = ""; private set; var title = ""; private set
    var lines: List<Show.Line> = emptyList(); private set
    var state = State.NONE; private set
    var trouble: String? = null; private set
    var natural = false; private set
    private var pieces: List<IntRange> = emptyList(); private var ready = BooleanArray(0); private var at = 0
    /** How fast it is spoken. */
    var speed = 1f; private set
    val watch = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper()); private var player: MediaPlayer? = null; private var turn = 0; private lateinit var app: Context; private var focus: AudioFocusRequest? = null
    private fun tell() { watch.toList().forEach { it() } }
    fun dir(c: Context, id: String) = File(c.filesDir, "listen/$id")
    private fun file(n: Int) = File(dir(app, id), "${if (natural) "n" else "t"}$n.wav")
    val on get() = state != State.NONE
    /** The line that is heard now. */
    val line: Int get() { val p = pieces.getOrNull(at) ?: return 0; val m = player; val d = m?.duration ?: 0; return if (m == null || d <= 0) p.first else Show.at(lines, p, m.currentPosition / d.toDouble()) }
    val part: Float get() = if (lines.isEmpty()) 0f else if (state == State.DONE) 1f else line / lines.size.toFloat()

    fun start(c: Context, note: String, id: String, title: String, lines: List<Show.Line>, natural: Boolean) { stop(); app = c.applicationContext; this.id = id; this.note = note; this.title = title; this.lines = lines; trouble = null; state = State.WAITING; cut(natural); app.startForegroundService(Intent(app, ListenService::class.java)); speakAll(); tell() }
    private fun cut(n: Boolean) { natural = n; pieces = if (n) Show.pieces(lines, 2200) else lines.indices.map { it..it }; ready = BooleanArray(pieces.size) { file(it).exists() } }
    private fun speakAll() { val mine = ++turn; val all = pieces; val l = lines; val n = natural; dir(app, id).mkdirs()
        thread(name = "voice") { var why: String? = null; val mouth = if (n) null else Mouth(app); try {
            if (mouth != null && all.indices.any { !file(it).exists() } && !mouth.ready()) why = "This tablet has no voice. Install one in Settings, Text-to-speech"
            else for (i in all.indices) { if (turn != mine) break; val f = file(i); if (!f.exists()) { if (n) Ai.speak(app, all[i].map { l[it].who to l[it].text + if (l[it].quiet) " …" else "" }, f) else if (!mouth!!.say(l[i].text, l[i].who, f)) { Log.i("AI", "voice failed on line $i"); f.parentFile?.mkdirs(); silence(f) } }
                main.post { if (turn == mine) { ready[i] = true; if (state == State.WAITING && at == i) play() } } } } catch (e: Exception) { Log.i("AI", "voice: $e"); why = if (e is Trouble) e.message else "The voice didn't work" } finally { mouth?.end() }
            if (why != null) main.post { if (turn == mine) { if (n) { // The natural voices are used up: the tablet's own voice goes on from here.
                val from = pieces.getOrNull(at)?.first ?: 0; trouble = "Google's voices are used up for now. The tablet's voice goes on"; cut(false); at = from; if (state != State.PAUSED) state = State.WAITING; quiet(); speakAll() } else { trouble = why; state = State.PAUSED }; tell() } } } }
    private fun silence(f: File) { val n = 8000; f.writeBytes(Ai.wav(ByteArray(n), 16000)) }
    private fun quiet() { player?.release(); player = null; main.removeCallbacksAndMessages(null) }
    private fun play(from: Double = 0.0) { quiet(); if (at >= pieces.size) { state = State.DONE; tell(); return }; if (!ready[at]) { state = State.WAITING; tell(); return }; if (!ask()) { state = State.PAUSED; tell(); return }
        try { player = MediaPlayer().apply { setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()); setDataSource(file(at).path); prepare(); if (from > 0) seekTo((duration * from).toInt()); setOnCompletionListener { done() }; playbackParams = playbackParams.setSpeed(speed) ; start() }; state = State.PLAYING } catch (e: Exception) { Log.i("AI", "playing: $e"); file(at).delete(); at++; main.postDelayed({ play() }, 200) }; beat(); tell() }
    /** A question gets a few seconds to think before the answer comes. */
    private fun done() { val think = !natural && lines.getOrNull(pieces[at].last)?.quiet == true; at++; player?.release(); player = null; if (think) main.postDelayed({ play() }, (4500 / speed).toLong()) else play() }
    private val beat = Runnable { if (state == State.PLAYING) { tell(); beat() } }
    private fun beat() { main.removeCallbacks(beat); main.postDelayed(beat, 400) }
    private fun ask(): Boolean { val m = app.getSystemService(AudioManager::class.java); val f = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setOnAudioFocusChangeListener({ if (it < 0) pause() }, main).build().also { focus = it }; return m.requestAudioFocus(f) != AudioManager.AUDIOFOCUS_REQUEST_FAILED }
    fun pause() { if (state != State.PLAYING && state != State.WAITING) return; runCatching { player?.pause() }; main.removeCallbacksAndMessages(null); state = State.PAUSED; tell() }
    fun go() { when (state) { State.PAUSED -> { val p = player; if (p != null) { ask(); p.start(); runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) }; state = State.PLAYING; beat(); tell() } else play() }; State.DONE -> { at = 0; play() }; else -> Unit } }
    fun jump(n: Int) { val k = pieces.indexOfFirst { n in it }; if (k < 0) return; at = k; val p = pieces[k]; val all = p.sumOf { lines[it].text.length + 12 }; play((p.first until n).sumOf { lines[it].text.length + 12 } / all.toDouble()) }
    fun skip(by: Int) { jump((line + by).coerceIn(0, lines.size - 1)) }
    fun pace(s: Float) { speed = s; if (state == State.PLAYING) runCatching { player?.let { it.playbackParams = it.playbackParams.setSpeed(s) } }; tell() }
    fun stop() { if (state == State.NONE) return; turn++; quiet(); focus?.let { app.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }; focus = null; state = State.NONE; at = 0; tell() }
}

/** Keeps the lesson going while the app is not on screen, with buttons on the lock screen and on headphones. */
class ListenService : android.app.Service() {
    private var session: MediaSession? = null; private var lock: PowerManager.WakeLock? = null; private var shown = ""
    private val noisy = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = Listen.pause() }
    private val change: () -> Unit = { fresh() }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, start: Int): Int {
        when (i?.action) { "toggle" -> { if (Listen.state == Listen.State.PLAYING || Listen.state == Listen.State.WAITING) Listen.pause() else Listen.go(); return START_NOT_STICKY }; "back" -> { Listen.skip(-1); return START_NOT_STICKY }; "next" -> { Listen.skip(1); return START_NOT_STICKY }; "stop" -> { Listen.stop(); return START_NOT_STICKY } }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("listen", "Listening", NotificationManager.IMPORTANCE_LOW))
        if (session == null) { session = MediaSession(this, "notes").apply { setCallback(object : MediaSession.Callback() { override fun onPlay() = Listen.go(); override fun onPause() = Listen.pause(); override fun onSkipToNext() = Listen.skip(1); override fun onSkipToPrevious() = Listen.skip(-1); override fun onStop() = Listen.stop() }); isActive = true }
            registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)); lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notes:listen").apply { acquire(3 * 3600_000L) }; Listen.watch.add(change) }
        startForeground(9, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK); if (!Listen.on) end(); return START_NOT_STICKY }
    private fun fresh() { if (!Listen.on) { end(); return }; val now = "${Listen.state}${Listen.lines.getOrNull(Listen.line)?.topic}"; if (now == shown) return; shown = now; val going = Listen.state == Listen.State.PLAYING || Listen.state == Listen.State.WAITING
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, Listen.lines.getOrNull(Listen.line)?.topic?.ifEmpty { Listen.title } ?: Listen.title).putString(MediaMetadata.METADATA_KEY_ARTIST, Listen.title).build())
        session?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP).setState(if (going) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (going) Listen.speed else 0f).build())
        getSystemService(NotificationManager::class.java).notify(9, note()) }
    private fun note(): Notification { fun go(a: String) = PendingIntent.getService(this, ("listen$a").hashCode(), Intent(this, ListenService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val going = Listen.state == Listen.State.PLAYING || Listen.state == Listen.State.WAITING
        fun button(i: Int, n: String, a: String) = Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, i), n, go(a)).build()
        val open = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).putExtra("note", Listen.note).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "listen").setSmallIcon(R.drawable.ic_listen).setContentTitle(Listen.lines.getOrNull(Listen.line)?.topic?.ifEmpty { Listen.title } ?: Listen.title).setContentText(Listen.title).setContentIntent(open).setOngoing(going).setVisibility(Notification.VISIBILITY_PUBLIC).setDeleteIntent(go("stop"))
            .addAction(button(R.drawable.ic_before, "Back", "back")).addAction(button(if (going) R.drawable.ic_pause else R.drawable.ic_play, if (going) "Pause" else "Play", "toggle")).addAction(button(R.drawable.ic_after, "Next", "next")).addAction(button(R.drawable.ic_close, "Stop", "stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1, 2)).build() }
    private fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { Listen.watch.remove(change); runCatching { unregisterReceiver(noisy) }; session?.release(); session = null; lock?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
