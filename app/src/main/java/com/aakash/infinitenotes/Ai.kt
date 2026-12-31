package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.aakash.infinitenotes.core.Ladder
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The services behind the app's own server. Their keys are kept there, never on the tablet. */
enum class Service(val label: String, val job: String, val path: String) {
    GEMINI("Gemini", "Reads, writes and thinks", "gemini"), ASSEMBLY("AssemblyAI", "Lectures with speakers", "assembly"), GROQ("Groq", "Backup for speech", "groq")
}

/** Something the person should be told, in words they can act on. */
class Trouble(message: String) : IOException(message)

/** Asks Gemini: the best free model that still has room today, then the next one, until one answers. Never called on the main thread. */
object Ai {
    enum class State { GOOD, WRONG, MISSING, UNKNOWN }
    private const val SERVER = "https://ewfvwyqatidbphrvryin.supabase.co/functions/v1/ai/"

    private fun prefs(c: Context) = c.getSharedPreferences("ai", Context.MODE_PRIVATE)

    /** What the server knows this tablet by. It stays the same when the app is installed again. Tests bring their own. */
    @Volatile var pass: String? = null
    @SuppressLint("HardwareIds")
    private fun device(c: Context) = pass ?: MessageDigest.getInstance("SHA-256").digest(("infinite notes " + Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID)).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun open(c: Context, path: String, wait: Int) = (URL(SERVER + path).openConnection() as HttpURLConnection).apply { connectTimeout = 12_000; readTimeout = wait; setRequestProperty("x-device", device(c)) }
    private fun HttpURLConnection.text() = (if (responseCode < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    /** What the server itself refused, as opposed to an answer it passed on. */
    private fun refused(h: HttpURLConnection) { if (h.getHeaderField("x-door") != null) when (h.responseCode) {
        401 -> throw Trouble("Another tablet is using your AI server"); 412 -> throw Trouble("The Gemini key is missing in Supabase") } }

    /** Which services are ready, without using any daily allowance. */
    fun status(c: Context): Map<Service, State> {
        val h = open(c, "status", 20_000); val t = h.text(); refused(h); if (h.responseCode != 200) throw Trouble("The server isn't answering")
        val j = JSONObject(t); return Service.entries.associateWith { s -> when (j.optString(s.path)) { "good" -> State.GOOD; "wrong" -> State.WRONG; "missing" -> State.MISSING; else -> State.UNKNOWN } }
    }

    private fun models(c: Context): List<String> {
        val p = prefs(c)
        if (System.currentTimeMillis() - p.getLong("learnt", 0) > 24 * 3600_000L) {
            val h = open(c, "gemini/models?pageSize=200", 15_000); val t = h.text(); refused(h)
            if (h.responseCode == 200) JSONObject(t).optJSONArray("models")?.let { a ->
                val l = (0 until a.length()).map { a.getJSONObject(it) }.filter { "generateContent" in it.optString("supportedGenerationMethods") }.map { it.getString("name").removePrefix("models/") }
                if (l.isNotEmpty()) p.edit().putString("models", l.joinToString(",")).putLong("learnt", System.currentTimeMillis()).apply() }
            else if (h.responseCode in intArrayOf(400, 401, 403)) throw Trouble("Google doesn't accept the Gemini key in Supabase")
        }
        return (p.getString("models", "") ?: "").split(',').filter { it.isNotEmpty() }
    }

    // ---- counting

    private val minute = HashMap<String, ArrayDeque<Long>>()
    private fun today(c: Context): JSONObject { val d = Ladder.day(System.currentTimeMillis()); val p = prefs(c); return if (p.getString("day", "") == d) JSONObject(p.getString("used", "{}") ?: "{}") else JSONObject().also { p.edit().putString("day", d).putString("used", "{}").apply() } }
    /** How often each model was asked today. */
    @Synchronized fun used(c: Context): List<Pair<String, Int>> = today(c).let { j -> j.keys().asSequence().map { it to j.getInt(it) }.toList() }
    private fun last(m: String): ArrayDeque<Long> { val q = minute.getOrPut(m) { ArrayDeque() }; val now = System.currentTimeMillis(); while (q.isNotEmpty() && now - q.first() > 60_000) q.removeFirst(); return q }
    @Synchronized private fun room(c: Context, m: String): Boolean { val (rpm, rpd) = Ladder.limits(m); return System.currentTimeMillis() > prefs(c).getLong("rest $m", 0) && last(m).size < rpm && today(c).optInt(m) < rpd }
    @Synchronized private fun count(c: Context, m: String) { last(m).addLast(System.currentTimeMillis()); val j = today(c); j.put(m, j.optInt(m) + 1); prefs(c).edit().putString("used", j.toString()).apply() }
    private fun rest(c: Context, m: String, secs: Int) = prefs(c).edit().putLong("rest $m", System.currentTimeMillis() + secs * 1000L).apply()

    // ---- asking

    /** The answer to [prompt] about [pictures]. [hard] work goes to the strongest model first. */
    fun ask(c: Context, prompt: String, pictures: List<Bitmap> = emptyList(), hard: Boolean = false): String {
        val parts = JSONArray()
        for (b in pictures) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.let { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) })))
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))).toString().toByteArray()
        var offline = false
        val all = try { Ladder.order(models(c), hard) } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("No internet") } catch (e: IOException) { throw Trouble("The server isn't answering") }
        // When every model is only out of breath for this minute, one short wait is enough.
        for (turn in 0..1) {
            for (m in all) {
                if (!room(c, m)) continue
                val began = System.currentTimeMillis(); count(c, m)
                try {
                    val h = open(c, "gemini/models/$m:generateContent", if ("lite" in m) 45_000 else 120_000)
                    h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(body.size)
                    h.outputStream.use { it.write(body) }
                    val t = h.text(); val code = h.responseCode; refused(h)
                    Log.i("AI", "$m $code ${System.currentTimeMillis() - began} ms")
                    if (code == 200) { val said = said(t); if (said != null) return said; rest(c, m, 20); continue }
                    if (code == 400 && "API_KEY" in t || code == 401 || code == 403) throw Trouble("Google doesn't accept the Gemini key in Supabase")
                    rest(c, m, Ladder.rest(code, t))
                } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("No internet") } catch (e: IOException) { Log.i("AI", "$m ${e.javaClass.simpleName}"); offline = true; rest(c, m, 20) }
            }
            if (turn == 0 && all.isNotEmpty()) Thread.sleep(21_000)
        }
        throw Trouble(if (offline) "Gemini isn't answering. Try again in a moment" else "Gemini's free models are busy or used up. Try again later")
    }

    /** The words of the answer, without the model's own thinking. */
    private fun said(t: String): String? {
        val p = JSONObject(t).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        return (0 until p.length()).map { p.getJSONObject(it) }.filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim().ifEmpty { null }
    }
}
