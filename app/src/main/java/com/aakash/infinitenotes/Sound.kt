package com.aakash.infinitenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.aakash.infinitenotes.core.Adts
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.sqrt

/** A recording that belongs to a note. [parts] says which moment of the day each stretch of it began, for matching it with the pen. */
class Sound(val id: String, val note: String, val title: String, val began: Long, val length: Long, val parts: List<Pair<Long, Long>>, val live: Boolean, val names: String, val said: Boolean, val notes: Boolean = false) {
    /** Where in the recording something written at [wall] belongs, or -1. */
    fun at(wall: Long): Long {
        if (wall <= 0) return -1
        for ((n, p) in parts.withIndex()) { val long = (if (n + 1 < parts.size) parts[n + 1].second else if (live) Long.MAX_VALUE / 2 else length) - p.second; if (wall >= p.first - 1500 && wall <= p.first + long + 1500) return (p.second + wall - p.first).coerceAtLeast(0) }
        return -1
    }
    companion object {
        fun file(c: Context, id: String) = File(File(c.filesDir, "sound").apply { mkdirs() }, "$id.aac")
        fun pack(p: List<Pair<Long, Long>>) = p.joinToString(",") { "${it.first}:${it.second}" }
        fun unpack(t: String) = t.split(',').mapNotNull { x -> x.split(':').takeIf { it.size == 2 }?.let { it[0].toLong() to it[1].toLong() } }
        fun length(f: File): Long { var n = 0; if (f.exists()) f.inputStream().use { s -> Adts.scan(s, f.length()) { i, _, _ -> n = i + 1 } }; return (n * Adts.FRAME_MS).toLong() }
        /** Cuts off a last frame that was never finished, so that more can follow. */
        fun mend(f: File) { var end = 0L; if (!f.exists()) return; val size = f.length(); f.inputStream().use { s -> Adts.scan(s, size) { _, at, len -> end = at + len } }; if (end < size) RandomAccessFile(f, "rw").use { it.setLength(end) } }
        /** The sound between two moments, as a small file of its own. */
        fun cut(f: File, from: Long, to: Long): ByteArray {
            var a = -1L; var b = 0L; val size = f.length()
            f.inputStream().use { s -> Adts.scan(s, size) { n, at, len -> val t = n * Adts.FRAME_MS; if (t + Adts.FRAME_MS > from && t < to) { if (a < 0) a = at; b = at + len } } }
            if (a < 0) return ByteArray(0)
            return RandomAccessFile(f, "r").use { r -> r.seek(a); ByteArray((b - a).toInt()).also(r::readFully) }
        }
    }
}

/** Turns plain samples into a small sound file as they come. */
class AacWriter(file: File, more: Boolean = false) {
    private val out = java.io.FileOutputStream(file, more).buffered(4096)
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, Adts.RATE, 1).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 32000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
    private val info = MediaCodec.BufferInfo()
    var frames = 0L; private set
    private var fed = 0L
    val ms get() = (frames * Adts.FRAME_MS).toLong()

    fun feed(s: ShortArray, n: Int) { var at = 0
        while (at < n) { val i = codec.dequeueInputBuffer(20_000); if (i < 0) { drain(false); continue }
            val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear(); val k = minOf(n - at, b.remaining() / 2); b.asShortBuffer().put(s, at, k)
            codec.queueInputBuffer(i, 0, k * 2, fed * 1_000_000 / Adts.RATE, 0); at += k; fed += k; drain(false) } }
    private fun drain(end: Boolean) { while (true) { val i = codec.dequeueOutputBuffer(info, if (end) 20_000 else 0)
        if (i >= 0) { if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { val a = ByteArray(info.size); codec.getOutputBuffer(i)!!.apply { position(info.offset) }.get(a); out.write(Adts.header(a.size)); out.write(a); if (++frames % 30 == 0L) out.flush() }
            codec.releaseOutputBuffer(i, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return } else if (i == MediaCodec.INFO_TRY_AGAIN_LATER && !end) return else if (i == MediaCodec.INFO_TRY_AGAIN_LATER && ++idle > 100) return } }
    private var idle = 0
    fun close() { runCatching { val i = codec.dequeueInputBuffer(100_000); if (i >= 0) { codec.queueInputBuffer(i, 0, 0, fed * 1_000_000 / Adts.RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); drain(true) } }; runCatching { codec.stop() }; codec.release(); out.close() }
}

/** Brings in a sound file from elsewhere, in the app's own form. Not for the main thread. */
object Importer {
    fun take(c: Context, from: Uri, to: File, progress: (Float) -> Unit): Long {
        val x = MediaExtractor(); if (from.scheme == "file") x.setDataSource(from.path!!) else x.setDataSource(c, from, null)
        val n = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") } ?: error("no sound"); x.selectTrack(n); val f = x.getTrackFormat(n)
        val all = runCatching { f.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L); val d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); d.configure(f, null, null, 0); d.start()
        val w = AacWriter(to); val info = MediaCodec.BufferInfo(); var ended = false; var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ways = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var shown = 0f
        // Each new sample is the average of the old ones it covers.
        var sum = 0.0; var many = 0; var step = 0.0; val buf = ShortArray(4096); var k = 0
        fun put(v: Double) { sum += v; many++; step += Adts.RATE.toDouble() / rate; while (step >= 1) { step -= 1; buf[k++] = (sum / many).toInt().coerceIn(-32768, 32767).toShort(); if (k == buf.size) { w.feed(buf, k); k = 0 }; if (step < 1) { sum = 0.0; many = 0 } } }
        try {
            while (true) {
                if (!ended) { val i = d.dequeueInputBuffer(5000); if (i >= 0) { val z = x.readSampleData(d.getInputBuffer(i)!!, 0); if (z < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); ended = true } else { d.queueInputBuffer(i, 0, z, x.sampleTime, 0); x.advance() } } }
                val o = d.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { rate = d.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); ways = d.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                if (o >= 0) { val s = d.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (s.remaining() >= ways) { var v = 0.0; for (q in 0 until ways) v += s.get(); put(v / ways) }
                    d.releaseOutputBuffer(o, false); if (all > 0) { val part = info.presentationTimeUs.toFloat() / all; if (part > shown + .01f) { shown = part; progress(part) } }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break }
            }
            if (k > 0) w.feed(buf, k)
        } finally { w.close(); runCatching { d.stop() }; d.release(); x.release() }
        return Sound.length(to)
    }
}

/** The recording being made now, if any. It goes on whatever note is open and with the screen off. */
object Tape {
    var id: String? = null; private set
    var note = ""; private set
    @Volatile var ms = 0L; private set
    @Volatile var paused = false; private set
    /** How loud it has been lately, 0 to 1, newest last. */
    val levels = ArrayDeque<Float>()
    val parts = ArrayList<Pair<Long, Long>>()
    var began = 0L; private set
    /** Told on the main thread when recording starts, pauses, goes on or stops. */
    val watch = LinkedHashSet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private fun tell() = main.post { watch.toList().forEach { it() } }
    @Volatile private var stopping = false
    private var base = 0L

    /** Records something new, or goes on with the recording [more]. */
    fun start(c: Context, note: String, more: Sound? = null) { if (id != null) return; id = more?.id ?: UUID.randomUUID().toString(); this.note = note; ms = more?.length ?: 0; base = ms; paused = false; stopping = false; parts.clear(); more?.let { parts.addAll(it.parts) }; synchronized(levels) { levels.clear() }; began = more?.began ?: System.currentTimeMillis()
        if (more != null) Store.get(c).goOn(more.id) else Store.get(c).addSound(Sound(id!!, note, "", began, 0, emptyList(), true, "", false, Prefs.get(c).lecture)); c.startForegroundService(Intent(c, RecordService::class.java)); tell() }
    fun pause(on: Boolean) { if (id == null || paused == on) return; paused = on; tell() }
    fun stop() { if (id != null) stopping = true }

    /** The recording itself, on the service's own thread. */
    @android.annotation.SuppressLint("MissingPermission")
    fun run(c: Context) {
        val mine = id ?: return; val store = Store.get(c); val size = maxOf(AudioRecord.getMinBufferSize(Adts.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), Adts.RATE * 4)
        var mic: AudioRecord? = null; var w: AacWriter? = null
        try {
            mic = AudioRecord(MediaRecorder.AudioSource.MIC, Adts.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size); val f = Sound.file(c, mine); if (base > 0) Sound.mend(f); w = AacWriter(f, base > 0); val b = ShortArray(1024); var on = false; var saved = ms
            while (!stopping) {
                if (paused) { if (on) { mic.stop(); on = false }; Thread.sleep(80); continue }
                if (!on) { mic.startRecording(); on = true; synchronized(parts) { parts.add(System.currentTimeMillis() to ms) }; store.keepSound(mine, ms, synchronized(parts) { parts.toList() }, true) }
                val n = mic.read(b, 0, b.size); if (n <= 0) { Thread.sleep(20); continue }
                w.feed(b, n); ms = base + w.ms; var sum = 0.0; for (i in 0 until n) sum += b[i].toDouble() * b[i]
                synchronized(levels) { levels.addLast((sqrt(sum / n) / 4000).toFloat().coerceIn(0f, 1f)); while (levels.size > 400) levels.removeFirst() }
                if (ms - saved > 10_000) { saved = ms; store.keepSound(mine, ms, synchronized(parts) { parts.toList() }, true); Speech.catchUp(c) }
            }
        } catch (e: Exception) { android.util.Log.e("AI", "recording", e) } finally {
            runCatching { mic?.stop() }; mic?.release(); runCatching { w?.close() }
            val long = Sound.length(Sound.file(c, mine)); store.keepSound(mine, long, synchronized(parts) { parts.toList() }, false)
            store.background { main.post { id = null; tell(); Speech.catchUp(c) } }
        }
    }
}

/** Keeps the recording alive while the app is not on screen. */
class RecordService : android.app.Service() {
    private var lock: PowerManager.WakeLock? = null
    private val change: () -> Unit = { if (Tape.id != null) getSystemService(NotificationManager::class.java).notify(7, note()) }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, start: Int): Int {
        when (i?.action) { "stop" -> { Tape.stop(); return START_NOT_STICKY }; "pause" -> { Tape.pause(!Tape.paused); return START_NOT_STICKY } }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("record", "Voice recording", NotificationManager.IMPORTANCE_LOW))
        startForeground(7, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE.takeIf { android.os.Build.VERSION.SDK_INT >= 30 } ?: 0)
        if (Tape.id == null) { stopSelf(); return START_NOT_STICKY }
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notes:record").apply { acquire(6 * 3600_000L) }; Tape.watch.add(change)
        kotlin.concurrent.thread(name = "tape", priority = Thread.MAX_PRIORITY) { Tape.run(applicationContext); Handler(Looper.getMainLooper()).post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() } }
        return START_NOT_STICKY
    }
    private fun note(): Notification {
        fun go(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, RecordService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("note", Tape.note).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "record").setSmallIcon(R.drawable.ic_mic).setContentTitle(if (Tape.paused) "Recording paused" else "Recording").setOngoing(true).setContentIntent(open).setCategory(Notification.CATEGORY_SERVICE)
            .setUsesChronometer(!Tape.paused).setWhen(System.currentTimeMillis() - Tape.ms).setShowWhen(true)
            .addAction(Notification.Action.Builder(null, if (Tape.paused) "Resume" else "Pause", go("pause")).build()).addAction(Notification.Action.Builder(null, "Stop", go("stop")).build()).build()
    }
    override fun onDestroy() { Tape.watch.remove(change); lock?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}

/** Has recordings written down, part after part, while they are being made and afterwards. */
object Speech {
    private val work = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "speech") }
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var more = false
    /** Told on the main thread when there is more to read, or trouble. */
    val watch = LinkedHashSet<() -> Unit>()
    /** Why nothing more is being written down just now. */
    @Volatile var trouble: String? = null; private set
    @Volatile var at: String? = null; private set
    /** Tests use shorter parts. */
    var piece = com.aakash.infinitenotes.core.Talk.PIECE
    private fun tell() = main.post { watch.toList().forEach { it() } }

    @Synchronized fun catchUp(app: Context) { if (busy) { more = true; return }; busy = true
        work.execute { do { runCatching { all(app.applicationContext) }.onFailure { android.util.Log.e("AI", "speech", it); trouble = (it as? Trouble)?.message ?: "This recording couldn't be read" }; at = null; tell() } while (synchronized(this) { (more && trouble == null).also { more = false; busy = it } })
            if (trouble != null) main.postDelayed({ catchUp(app) }, 90_000) } }

    private fun all(app: Context) {
        val store = Store.get(app); trouble = null
        while (true) {
            // A recording cut short by a crash is finished off here.
            for (s in store.liveSounds()) if (s.id != Tape.id) store.keepSound(s.id, Sound.length(Sound.file(app, s.id)), s.parts, false)
            var did = false
            for (s in store.unsaid()) {
                val live = s.id == Tape.id; val f = Sound.file(app, s.id); val had = store.pieces(s.id); val covered = had.maxOfOrNull { it.to } ?: 0L; val long = if (live) Tape.ms - 2000 else s.length
                val (from, to) = com.aakash.infinitenotes.core.Talk.next(covered, long, live, if (live && s.notes) Lecture.step else piece) ?: run { if (!live) { store.said(s.id); index(store, s, had); Lecture.catchUp(app) }; null } ?: continue
                at = s.id; tell(); val sound = Sound.cut(f, from, to); val says = if (sound.size < 200) emptyList() else Ai.hear(app, sound, from, to)
                store.addPiece(s.id, com.aakash.infinitenotes.core.Talk.Piece(from, to, says)); index(store, s, store.pieces(s.id)); did = true; tell(); if (s.notes) Lecture.catchUp(app); break
            }
            if (!did) return
        }
    }
    /** So that search finds what was said. */
    fun index(store: Store, s: Sound, p: List<com.aakash.infinitenotes.core.Talk.Piece>) = store.read("say:${s.note}:${s.id}", com.aakash.infinitenotes.core.Talk.join(p).map { Line(it.text, android.graphics.RectF(it.at.toFloat(), 0f, 0f, 0f)) })
}
