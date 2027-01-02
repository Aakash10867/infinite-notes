package com.aakash.infinitenotes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.aakash.infinitenotes.core.Ladder
import com.aakash.infinitenotes.core.Talk
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The services behind the app's own server. Their keys are kept there, never on the tablet. */
enum class Service(val label: String, val job: String, val path: String) {
    GEMINI("Gemini", "Reads, writes and thinks", "gemini"), ASSEMBLY("AssemblyAI", "Backup for recordings", "assembly"), GROQ("Groq", "In reserve", "groq")
}

/** Something the person should be told, in words they can act on. */
open class Trouble(message: String) : IOException(message)
/** Google would not give out this answer, because it looks like copied text or because of its subject. Asking again in the same way doesn't help. */
class Blocked(val why: String) : Trouble("Google doesn't give out this text")

/** Asks Gemini: the best free model that still has room today, then the next one, until one answers. Never called on the main thread. */
object Ai {
    enum class State { GOOD, WRONG, MISSING, UNKNOWN }
    private const val SERVER = "https://ewfvwyqatidbphrvryin.supabase.co/functions/v1/ai/"

    private fun prefs(c: Context) = c.getSharedPreferences("ai", Context.MODE_PRIVATE)

    /** What the server knows this tablet by. It stays the same when the app is installed again. Tests bring their own. */
    @Volatile var pass: String? = null
    @SuppressLint("HardwareIds")
    private fun device(c: Context) = pass ?: MessageDigest.getInstance("SHA-256").digest(("infinite notes " + Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID)).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun open(c: Context, path: String, wait: Int) = (URL(SERVER + path).openConnection() as HttpURLConnection).apply { connectTimeout = 12_000; readTimeout = wait; setRequestProperty("x-device", device(c)); Net.start(c); if (Net.signed) runCatching { Net.token() }.getOrNull()?.let { setRequestProperty("x-person", it) } }
    private fun HttpURLConnection.text() = (if (responseCode < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    /** What the server itself refused, as opposed to an answer it passed on. */
    private fun refused(h: HttpURLConnection) { if (h.getHeaderField("x-door") != null) when (h.responseCode) {
        401 -> throw Trouble(if (Net.signed) "AI works for the owner of this app and the people connected with them" else "Sign in to use AI: Settings, People"); 412 -> throw Trouble("The Gemini key is missing in Supabase") } }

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
    /** With [slow], only part of what a model gives in a minute and a day is used, so that there is always room for what is asked by hand. */
    @Synchronized private fun room(c: Context, m: String, slow: Boolean = false): Boolean { val (rpm, rpd) = Ladder.limits(m).let { if (slow) maxOf(1, it.first * 2 / 5) to it.second * 3 / 5 else it }; return System.currentTimeMillis() > prefs(c).getLong("rest $m", 0) && last(m).size < rpm && today(c).optInt(m) < rpd }
    /** When a model may be asked again. */
    @Synchronized private fun free(c: Context, m: String, slow: Boolean): Long { val now = System.currentTimeMillis(); val rest = prefs(c).getLong("rest $m", 0); val day = Ladder.limits(m).second.let { if (slow) it * 3 / 5 else it }; val full = if (today(c).optInt(m) >= day) Ladder.midnight(now) else 0; return maxOf(now, rest, full) }
    /** Lets every model try again that only had to catch its breath. */
    fun wake(c: Context) { val p = prefs(c); val now = System.currentTimeMillis(); p.edit().apply { for ((k, v) in p.all) if (k.startsWith("rest ") && v is Long && v - now < 3600_000) remove(k) }.apply() }
    @Synchronized private fun count(c: Context, m: String) { last(m).addLast(System.currentTimeMillis()); val j = today(c); j.put(m, j.optInt(m) + 1); prefs(c).edit().putString("used", j.toString()).apply() }
    private fun rest(c: Context, m: String, secs: Int) = prefs(c).edit().putLong("rest $m", System.currentTimeMillis() + secs * 1000L).apply()

    // ---- asking

    /** The answer to [prompt] about [pictures]. [hard] work goes to the strongest model first; [brisk] keeps it from thinking too long. */
    fun ask(c: Context, prompt: String, pictures: List<Bitmap> = emptyList(), hard: Boolean = false, brisk: Boolean = false): String = talk(c, prompt, pictures, hard, brisk).text

    /** An answer, and what the programs printed that the model ran on Google's side to get it; [out] is empty when none ran without an error. */
    class Answer(val text: String, val out: String, val model: String)
    /** Like [ask]; with [tool] the model may write a Python program and really run it. */
    fun talk(c: Context, prompt: String, pictures: List<Bitmap> = emptyList(), hard: Boolean = false, brisk: Boolean = false, tool: Boolean = false, care: Boolean = false, most: Int = 145_000, slow: Boolean = false): Answer {
        val parts = JSONArray()
        for (b in pictures) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.let { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) })))
        parts.put(JSONObject().put("text", prompt))
        val plain = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        if (tool) plain.put("tools", JSONArray().put(JSONObject().put("code_execution", JSONObject())))
        fun level(t: String) = JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", t))
        // The small models answer without thinking unless they are told to take [care].
        val easy = (if (care) JSONObject(plain.toString()).put("generationConfig", level("medium")) else plain).toString().toByteArray()
        // Long pieces of writing must be ready before the server gives up, so there the strong models think less.
        val quick = if (brisk) plain.put("generationConfig", level("low")).toString().toByteArray() else plain.toString().toByteArray()
        var offline = false
        val all = try { Ladder.order(models(c), hard, pictures.isNotEmpty()) } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("No internet") } catch (e: IOException) { throw Trouble("The server isn't answering") }
        // Somebody who is waiting shouldn't wait for one slow model after the other.
        var hurry = false; var blocked = 0
        // When every model is only out of breath for this minute, one short wait is enough.
        for (turn in 0..1) {
            for (m in all) {
                if (hurry && "lite" !in m || !room(c, m, slow)) continue
                val began = System.currentTimeMillis(); count(c, m)
                try {
                    val h = open(c, "gemini/models/$m:generateContent", if ("lite" in m) 60_000 else if (m.startsWith("gemma")) minOf(most, 90_000) else most); val body = if (m.startsWith("gemini-") && "lite" !in m) quick else easy
                    h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(body.size)
                    h.outputStream.use { it.write(body) }
                    val t = h.text(); val code = h.responseCode; refused(h)
                    Log.i("AI", "$m $code ${System.currentTimeMillis() - began} ms")
                    if (code == 200) { val said = said(t); if (said != null) return Answer(said, ran(t), m); val j = JSONObject(t); val why = j.optJSONObject("promptFeedback")?.optString("blockReason") ?: j.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason") ?: ""; Log.i("AI", "$m gave nothing: $why")
                        // A second model may see it differently; after that it is the question that has to change.
                        if (why in setOf("RECITATION", "PROHIBITED_CONTENT", "SAFETY", "BLOCKLIST", "OTHER")) { if (++blocked >= 2) throw Blocked(why) } else rest(c, m, 20); continue }
                    if (code == 400 && "API_KEY" in t || code == 401 || code == 403) throw Trouble("Google doesn't accept the Gemini key in Supabase")
                    if (tool && code == 400) { Log.i("AI", "$m runs no programs"); continue }
                    // One that is too slow today would be too slow for the next part as well.
                    rest(c, m, if (brisk && (code in 502..504 || code == 546)) 900 else Ladder.rest(code, t))
                } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("No internet") } catch (e: IOException) { Log.i("AI", "$m ${e.javaClass.simpleName}"); offline = true; if (most < 145_000 && e is java.net.SocketTimeoutException) hurry = true; rest(c, m, if (brisk && e is java.net.SocketTimeoutException) 900 else 20) }
            }
            if (blocked > 0) throw Blocked("blocked")
            if (turn == 0 && all.isNotEmpty()) Thread.sleep(21_000)
        }
        throw Trouble(if (offline) "Gemini isn't answering. Try again in a moment" else { val free = all.minOfOrNull { free(c, it, slow) } ?: 0; if (free - System.currentTimeMillis() > 40 * 60_000) "Today's free limit is reached. It is free again at ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH).format(free)}" else "Google's free models are busy just now" })
    }

    // ---- speaking

    /** A sound file from bare samples. */
    fun wav(pcm: ByteArray, rate: Int): ByteArray { val b = java.nio.ByteBuffer.allocate(44 + pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size).put(pcm); return b.array() }
    /** Speaks lines with one or two natural voices into a file. */
    fun speak(c: Context, l: List<Pair<Int, String>>, to: java.io.File) { val two = l.map { it.first }.distinct().size > 1; fun voice(n: String) = JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", n))
        val how = if (two) JSONObject().put("multiSpeakerVoiceConfig", JSONObject().put("speakerVoiceConfigs", JSONArray().put(JSONObject().put("speaker", "Asha").put("voiceConfig", voice("Kore"))).put(JSONObject().put("speaker", "Ravi").put("voiceConfig", voice("Puck"))))) else JSONObject().put("voiceConfig", voice(if (l.first().first == 0) "Kore" else "Puck"))
        val text = (if (two) "Read this conversation between Asha and Ravi aloud, warm, lively and clear, like two good teachers, with short pauses:\n" else "Read this aloud like a good teacher, warm and clear, with short pauses:\n") + l.joinToString("\n") { (w, t) -> if (two) (if (w == 0) "Asha: " else "Ravi: ") + t else t }
        // The newest voices take each turn by itself, with the speaker beside it, and read exactly what is written.
        fun body(turns: Boolean) = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", if (!turns) JSONArray().put(JSONObject().put("text", text)) else JSONArray().also { a -> l.forEach { (w, t) -> a.put(JSONObject().put("text", t).apply { if (two) put("speechMetadata", JSONObject().put("speaker", if (w == 0) "Asha" else "Ravi")) }) } }))).put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")).put("speechConfig", how)).toString().toByteArray()
        val all = Ladder.voices(models(c)); if (all.isEmpty()) throw Trouble("Google offers no voice")
        for (m in all) { if (!room(c, m)) continue; val began = System.currentTimeMillis(); count(c, m); val body = body((Regex("gemini-(\\d+(?:\\.\\d+)?)").find(m)?.groupValues?.get(1)?.toDouble() ?: 0.0) >= 3.5)
            try { val h = open(c, "gemini/models/$m:generateContent", 145_000); h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(body.size); h.outputStream.use { it.write(body) }; val t = h.text(); val code = h.responseCode; refused(h); Log.i("AI", "$m $code ${System.currentTimeMillis() - began} ms, ${text.length} letters" + if (code == 200) "" else " ${t.replace(Regex("\\s+"), " ").take(200)}")
                if (code != 200) { rest(c, m, if (code == 400) 6 * 3600 else Ladder.rest(code, t)); continue }
                val p = JSONObject(t).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: continue; val out = ByteArrayOutputStream(); var rate = 24000
                for (i in 0 until p.length()) { val d = p.getJSONObject(i).let { it.optJSONObject("inlineData") ?: it.optJSONObject("inline_data") } ?: continue; Regex("rate=(\\d+)").find(d.optString("mimeType"))?.let { rate = it.groupValues[1].toInt() }; val b = Base64.decode(d.getString("data"), Base64.DEFAULT); if (b.size > 44 && String(b, 0, 4) == "RIFF") out.write(b, 44, b.size - 44) else out.write(b) }
                if (out.size() < 2000) continue; val part = java.io.File(to.path + ".part"); part.writeBytes(wav(out.toByteArray(), rate)); part.renameTo(to); Log.i("AI", "spoken: ${out.size() / 2 / rate} s"); return
            } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("No internet") } catch (e: IOException) { Log.i("AI", "$m ${e.javaClass.simpleName}"); rest(c, m, 120) } }
        throw Trouble("Google's voices are used up for now") }

    // ---- hearing

    /** What is said in [sound], a part of a recording between two moments, and by which voice. */
    fun hear(c: Context, sound: ByteArray, from: Long, to: Long): List<Talk.Say<String>> {
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/aac").put("data", Base64.encodeToString(sound, Base64.NO_WRAP)))))))
            .put("generationConfig", JSONObject().put("audioTranscriptionConfig", JSONObject().put("diarization", true).put("wordTimestamp", true))).toString().toByteArray()
        var best: List<Talk.Say<String>>? = null; var offline = false
        fun reach(l: List<Talk.Say<String>>?) = l?.maxOfOrNull { it.end } ?: from
        for (m in listOf("gemini-transcribe-1", "gemini-3.5-transcribe")) {
            if (!room(c, m)) continue
            val began = System.currentTimeMillis(); count(c, m)
            try {
                val h = open(c, "gemini/models/$m:generateContent", (40_000 + (to - from) / 7).toInt()); h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(body.size); h.outputStream.use { it.write(body) }
                val t = h.text(); val code = h.responseCode; refused(h); Log.i("AI", "$m $code ${System.currentTimeMillis() - began} ms, ${(to - from) / 1000} s of sound")
                if (code != 200) { rest(c, m, Ladder.rest(code, t)); continue }
                val got = heard(t, from); if (best == null || reach(got) > reach(best)) best = got
                // Now and then a model quietly returns only a part. Then the next one is asked too.
                if (reach(got) - from > (to - from) * .6) return got
            } catch (e: Trouble) { throw e } catch (e: java.net.UnknownHostException) { throw Trouble("Waiting for internet") } catch (e: IOException) { Log.i("AI", "$m ${e.javaClass.simpleName}"); offline = true; rest(c, m, 20) }
        }
        // Silence is an answer as well.
        if (best != null) return best
        return try { assembly(c, sound, from) } catch (e: Trouble) { throw e } catch (e: IOException) { throw Trouble(if (offline) "Waiting for internet" else "The speech services are busy. Trying again soon") }
    }

    private fun heard(t: String, from: Long): List<Talk.Say<String>> {
        val p = JSONObject(t).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return emptyList()
        fun ms(s: String) = ((s.removeSuffix("s").toDoubleOrNull() ?: 0.0) * 1000).toLong() + from
        return (0 until p.length()).mapNotNull { n -> val a = p.getJSONObject(n).optJSONObject("audioTranscription") ?: return@mapNotNull null; val w = a.optJSONArray("words") ?: return@mapNotNull null
            val l = (0 until w.length()).map { w.getJSONObject(it) }.map { Talk.Word(it.optString("word"), ms(it.optString("startOffset")), ms(it.optString("endOffset"))) }.filter { it.text.isNotBlank() }
            if (l.isEmpty()) null else Talk.Say(a.optString("speakerLabel", "one"), l) }
    }

    private fun assembly(c: Context, sound: ByteArray, from: Long): List<Talk.Say<String>> {
        fun ask(path: String, body: ByteArray?, type: String): JSONObject { val h = open(c, "assembly/$path", 145_000); if (body != null) { h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", type); h.setFixedLengthStreamingMode(body.size); h.outputStream.use { it.write(body) } }
            val t = h.text(); refused(h); if (h.responseCode != 200) { Log.i("AI", "assembly $path ${h.responseCode}"); throw IOException("assembly ${h.responseCode}") }; return JSONObject(t) }
        val url = ask("upload", sound, "application/octet-stream").getString("upload_url")
        val id = ask("transcript", JSONObject().put("audio_url", url).put("speech_models", JSONArray().put("assemblyai-stt-3-7")).put("language_detection", true).put("speaker_labels", true).put("disfluencies", false).toString().toByteArray(), "application/json").getString("id")
        for (n in 0 until 150) { Thread.sleep(3000); val j = ask("transcript/$id", null, "")
            when (j.optString("status")) { "completed" -> { Log.i("AI", "assembly done"); val u = j.optJSONArray("utterances") ?: return emptyList()
                return (0 until u.length()).map { u.getJSONObject(it) }.mapNotNull { x -> val w = x.optJSONArray("words") ?: return@mapNotNull null; val l = (0 until w.length()).map { w.getJSONObject(it) }.map { Talk.Word(it.optString("text"), it.optLong("start") + from, it.optLong("end") + from) }; if (l.isEmpty()) null else Talk.Say(x.optString("speaker"), l) } }
                "error" -> { Log.i("AI", "assembly: ${j.optString("error").take(120)}"); return emptyList() } } }
        throw IOException("too slow")
    }

    private fun ran(t: String): String { val p = JSONObject(t).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        return (0 until p.length()).mapNotNull { p.getJSONObject(it).optJSONObject("codeExecutionResult") }.filter { it.optString("outcome") == "OUTCOME_OK" }.joinToString("\n") { it.optString("output") }.trim() }

    /** The words of the answer, without the model's own thinking. */
    private fun said(t: String): String? {
        val p = JSONObject(t).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        return (0 until p.length()).map { p.getJSONObject(it) }.filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim().ifEmpty { null }
    }
}
