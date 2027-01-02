package com.aakash.infinitenotes

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.aakash.infinitenotes.core.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A line to everybody who has the same note open. What is said on it is heard at once and never kept.
 * It speaks the language of Supabase's live server, and finds its way back by itself when it breaks.
 */
class Wireline(private val address: String, private val topic: String, private val pass: () -> String, private val hear: (JSONObject) -> Unit, private val turned: (Boolean) -> Unit) {
    private val work = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "live") }
    private var socket: WebSocket? = null; private var used = ""; private var tries = 0; private var owed = false; private var ref = 1; private var waiting = false
    @Volatile var up = false; private set(v) { if (v != field) { field = v; turned(v) } }
    @Volatile private var over = false
    init { work.execute { join() }; work.scheduleWithFixedDelay({ runCatching { beat() } }, 20, 20, TimeUnit.SECONDS) }

    private fun say(event: String, body: JSONObject, to: String = "realtime:$topic") = socket?.send(JSONObject().put("topic", to).put("event", event).put("payload", body).put("ref", "${++ref}").apply { if (to != "phoenix") put("join_ref", "1") }.toString()) == true
    private fun join() { if (over || socket != null) return; waiting = false
        try { used = pass() } catch (e: SignedOut) { return } catch (e: java.io.IOException) { lost("no pass"); return }
        socket = client.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            private fun mine(w: WebSocket, f: () -> Unit) { runCatching { work.execute { if (w === socket) f() } } }
            override fun onOpen(w: WebSocket, r: Response) = mine(w) { owed = false; say("phx_join", JSONObject().put("config", JSONObject().put("private", true).put("broadcast", JSONObject().put("ack", false).put("self", false)).put("presence", JSONObject().put("enabled", false))).put("access_token", used)) }
            override fun onMessage(w: WebSocket, text: String) { val j = runCatching { JSONObject(text) }.getOrNull() ?: return; val body = j.optJSONObject("payload") ?: JSONObject()
                when (j.optString("event")) {
                    "broadcast" -> body.optJSONObject("payload")?.let(hear)
                    "phx_reply" -> mine(w) { if (j.optString("topic") == "phoenix") owed = false else if (!up) { if (body.optString("status") == "ok") { tries = 0; up = true } else { Log.w("LIVE", "refused: ${body.toString().take(200)}"); tries = 4; drop("refused") } } }
                    "phx_error", "phx_close" -> mine(w) { drop("closed") }
                } }
            override fun onClosing(w: WebSocket, code: Int, reason: String) { w.close(1000, null); mine(w) { lost("closing $code") } }
            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) = mine(w) { lost("${t.javaClass.simpleName} ${r?.code ?: ""}") }
        }) }
    private fun drop(why: String) { socket?.cancel(); lost(why) }
    private fun lost(why: String) { socket = null; up = false; if (over || waiting) return; waiting = true; val wait = longArrayOf(1, 2, 5, 10, 30)[minOf(4, tries++)]; Log.i("LIVE", "line lost ($why), again in $wait s"); runCatching { work.schedule({ join() }, wait, TimeUnit.SECONDS) } }
    /** Shows that somebody is still there, and hands over a new pass before the old one runs out. */
    private fun beat() { if (socket == null || !up) return; if (owed) { drop("silent"); return }; owed = true; say("heartbeat", JSONObject(), "phoenix")
        runCatching { pass() }.getOrNull()?.let { if (it != used) { used = it; say("access_token", JSONObject().put("access_token", it)) } } }
    fun send(j: JSONObject) { if (up) runCatching { work.execute { if (up) say("broadcast", JSONObject().put("type", "broadcast").put("event", "m").put("payload", j)) } } }
    /** There is internet again. */
    fun wake() { runCatching { work.execute { tries = 0; if (socket == null) join() } } }
    fun close() { runCatching { work.execute { over = true; up = false; socket?.close(1000, null); socket = null; work.shutdown() } } }

    companion object { private val client by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }
        fun address(server: String, key: String) = server.replaceFirst("http", "ws") + "/realtime/v1/websocket?apikey=$key&vsn=1.0.0" }
}

/** Being in a note together: who is here and where, and the lines that are being drawn right now. All of it on the main thread. */
object Live {
    /** A place in a note: on a page, counted from its corner, or anywhere on an infinite canvas. It is the middle of the screen. */
    class Spot(val page: String, val x: Big, val y: Big, val scale: Double)
    class Guest(val device: String, val who: String) { var spot: Spot? = null; var heard = 0L }

    private val main = Handler(Looper.getMainLooper())
    val device = UUID.randomUUID().toString().take(8)
    private var line: Wireline? = null; private var book: String? = null
    private val guests = LinkedHashMap<String, Guest>()
    /** The others who have this note open now. One's own second device counts for the pen, but not as company. */
    val here get() = guests.values.filter { it.who != Net.me }
    val someone get() = guests.isNotEmpty()
    @Volatile var up = false; private set
    /** Pages are turned for both. */
    var together = false; private set

    /** Who is here, or where, has changed. The flag says that it was a hand that moved there. */
    var onHere: (Guest?, Boolean) -> Unit = { _, _ -> }
    var onTogether: (Guest?) -> Unit = {}
    var onPen: (Guest, JSONObject) -> Unit = { _, _ -> }
    /** Somebody points at something, or keeps the place where both are. */
    var onLook: (Guest, JSONObject) -> Unit = { _, _ -> }
    var onStop: (Guest, JSONObject) -> Unit = { _, _ -> }
    /** Somebody has sent something to the server: it can be fetched. */
    var onNews: () -> Unit = {}

    fun open(id: String) { if (book == id && line != null) return; close(); book = id
        line = Wireline(Wireline.address(Net.server, BuildConfig.SHARED_KEY), "note:$id", { Net.token() }, { j -> main.post { if (book == id) hear(j) } }) { on -> up = on; main.post { if (book == id) { if (on) { Log.i("LIVE", "line is up"); tell("hi") } else if (guests.isNotEmpty()) { guests.clear(); end(); onHere(null, false) } else onHere(null, false) } } }
        main.removeCallbacks(beat); main.postDelayed(beat, BEAT) }
    fun close() { val l = line ?: return; if (l.up) l.send(say("bye")); l.close(); line = null; book = null; up = false; spot = null; main.removeCallbacks(beat); main.removeCallbacks(later); main.removeCallbacks(flush); pens.clear(); val any = guests.isNotEmpty(); guests.clear(); together = false; if (any) onHere(null, false) }
    fun wake() = line?.wake()

    private fun say(k: String) = JSONObject().put("d", device).put("w", Net.me ?: "").put("k", k)
    private const val BEAT = 9_000L
    private val beat: Runnable = object : Runnable { override fun run() { main.postDelayed(this, BEAT); if (up && guests.isNotEmpty()) tell("at"); val now = SystemClock.elapsedRealtime(); val gone = guests.values.filter { now - it.heard > 2.6 * BEAT }; if (gone.isNotEmpty()) { for (g in gone) guests.remove(g.device); end(); onHere(null, false) } } }

    private fun hear(j: JSONObject) { val d = j.optString("d"); val k = j.optString("k"); if (d.isEmpty() || d == device) return
        if (k == "bye") { if (guests.remove(d) != null) { end(); onHere(null, false) }; return }
        val new = d !in guests; val g = guests.getOrPut(d) { Guest(d, j.optString("w")) }; g.heard = SystemClock.elapsedRealtime()
        if (k == "hi" || new && k != "at") tell("at")
        when (k) {
            "hi", "at" -> { j.optString("y").takeIf { it.isNotEmpty() }?.let { y -> runCatching { g.spot = Spot(j.optString("p"), Big.parse(j.getString("x")), Big.parse(y), j.optDouble("s", 1.0).let { if (it > 0 && it.isFinite()) it else 1.0 }) } }; if (new && g.who != Net.me) Log.i("LIVE", "somebody is here"); onHere(g, j.optInt("m") == 1) }
            "pen" -> { if (new) onHere(g, false); onPen(g, j) }
            "look" -> { if (new) onHere(g, false); onLook(g, j) }
            "stop" -> { if (new) onHere(g, false); onStop(g, j) }
            "new" -> { if (new) onHere(g, false); onNews() }
            "tog" -> { val on = j.optBoolean("on"); if (on != together) { together = on; onTogether(g) } }
        } }
    private fun end() { if (here.isEmpty() && together) { together = false; onTogether(null) } }

    // ---- where one is oneself

    private var spot: Spot? = null; private var byHand = false; private var toldAt = 0L
    private fun tell(k: String, hand: Boolean = false) { line?.send(say(k).apply { spot?.let { put("p", it.page).put("x", it.x.toString()).put("y", it.y.toString()).put("s", it.scale) }; if (hand) put("m", 1) }); toldAt = SystemClock.uptimeMillis() }
    private val later = Runnable { if (guests.isNotEmpty()) tell("at", byHand); byHand = false }
    /** The page on screen has moved, by [hand] or because it follows somebody. */
    fun at(s: Spot, hand: Boolean) { spot = s; if (!up || guests.isEmpty()) return; byHand = byHand || hand; main.removeCallbacks(later); main.postDelayed(later, (220 - (SystemClock.uptimeMillis() - toldAt)).coerceIn(0, 220)) }
    fun together(on: Boolean) { if (on == together) return; together = on; line?.send(say("tog").put("on", on)); if (on) tell("at", true) }
    // ---- pointing

    private var pointing: JSONObject? = null; private var pointed = false; private var pointedAt = 0L
    private val point = Runnable { pointing?.let { line?.send(it); pointed = true; pointedAt = SystemClock.uptimeMillis() }; pointing = null }
    /** What is being selected here glows for the others, and grows with the selection. */
    fun look(f: JSONObject.() -> Unit) { if (!up || guests.isEmpty()) return; pointing = say("look").apply(f); main.removeCallbacks(point); main.postDelayed(point, (110 - (SystemClock.uptimeMillis() - pointedAt)).coerceIn(0, 110)) }
    /** The selection is over. */
    fun lookAway() { if (pointing != null) { main.removeCallbacks(point); point.run() }; if (pointed) { pointed = false; line?.send(say("look").put("g", 1)) } }
    fun stop(s: Store.Stop, moved: Boolean) { if (up && guests.isNotEmpty()) line?.send(say("stop").put("p", s.page).put("y", s.y).put("r", s.rev).apply { if (moved) put("m", 1) }) }
    fun news() { main.post { if (up && guests.isNotEmpty()) line?.send(say("new")) } }

    // ---- the pen in one's own hand

    /** A line under way, and how much of it has been sent. */
    private class Pen(val head: Item) { var x = FloatArray(256); var y = FloatArray(256); var t = IntArray(256); var p = FloatArray(256); var tilt = FloatArray(256); var n = 0; var sent = 0; var begun = false; var whole: Item? = null; var over = false }
    private val pens = LinkedHashMap<String, Pen>()
    private const val PACE = 75L
    private val flush = Runnable { for ((id, p) in pens.entries.toList()) { val j = say("pen").put("i", id); val w = p.whole
        if (w != null) { j.put("a", text(Wire.pack(w))).put("p", w.page ?: ""); p.whole = null } else { if (!p.begun) j.put("b", text(Wire.pack(p.head))).put("p", p.head.page ?: ""); if (p.n > p.sent) j.put("q", text(Piece.pack(p.x, p.y, p.t, p.p, p.tilt, p.sent, p.n))) else if (!p.over && p.begun) continue; p.sent = p.n }
        p.begun = true; if (p.over) { j.put("e", 1); pens.remove(id) }; line?.send(j) }; running = false; if (pens.isNotEmpty()) soon() }
    private var running = false
    private fun soon() { if (!running) { running = true; main.postDelayed(flush, PACE) } }
    private fun text(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    /** A line begins; [i] says how it will look and has its first point. */
    fun begin(i: Item) { if (!up || guests.isEmpty()) return; running = false; main.removeCallbacks(flush); pens[i.id] = Pen(i); soon() }
    fun more(id: String, x: Float, y: Float, t: Int, pressure: Float, tilt: Float) { val p = pens[id] ?: return; if (p.n > 0 && (t < p.t[p.n - 1] || t == p.t[p.n - 1] && x == p.x[p.n - 1] && y == p.y[p.n - 1])) return
        if (p.n == p.x.size) { val s = p.n * 2; p.x = p.x.copyOf(s); p.y = p.y.copyOf(s); p.t = p.t.copyOf(s); p.p = p.p.copyOf(s); p.tilt = p.tilt.copyOf(s) }
        p.x[p.n] = x; p.y[p.n] = y; p.t[p.n] = t; p.p[p.n] = pressure; p.tilt[p.n] = tilt; p.n++; soon() }
    /** It is a clean line or shape now, which changes as a whole. */
    fun whole(i: Item) { val p = pens[i.id] ?: if (up && guests.isNotEmpty()) Pen(i).also { pens[i.id] = it } else return; p.whole = i; soon() }
    fun lift(id: String) { val p = pens[id] ?: return; p.over = true; soon() }
    /** It comes to nothing. */
    fun cancel(id: String) { if (pens.remove(id) != null) line?.send(say("pen").put("i", id).put("c", 1)) }
}
