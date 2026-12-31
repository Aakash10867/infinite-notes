package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.aakash.infinitenotes.core.Ladder
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The services the app can use with a key of your own. */
enum class Service(val label: String, val job: String, val site: String, val probe: String) {
    GEMINI("Gemini", "Reads, writes and thinks", "https://aistudio.google.com/apikey", "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200"),
    ASSEMBLY("AssemblyAI", "Lectures with speakers", "https://www.assemblyai.com/dashboard/api-keys", "https://api.assemblyai.com/v2/transcript?limit=1"),
    GROQ("Groq", "Backup for speech", "https://console.groq.com/keys", "https://api.groq.com/openai/v1/models");

    fun sign(c: HttpURLConnection, key: String) = when (this) { GEMINI -> c.setRequestProperty("x-goog-api-key", key); ASSEMBLY -> c.setRequestProperty("Authorization", key); GROQ -> c.setRequestProperty("Authorization", "Bearer $key") }
}

/** Keys, locked with a secret that never leaves this tablet's secure chip. */
object Keys {
    private const val NAME = "service keys"
    private fun prefs(c: Context) = c.getSharedPreferences("keys", Context.MODE_PRIVATE)
    private fun secret(): SecretKey {
        val s = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (s.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun has(c: Context, s: Service) = prefs(c).contains(s.name)
    @Synchronized fun get(c: Context, s: Service): String? = runCatching {
        val a = Base64.decode(prefs(c).getString(s.name, null) ?: return null, Base64.NO_WRAP)
        String(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, a, 0, 12)) }.doFinal(a, 12, a.size - 12))
    }.getOrNull()
    @Synchronized fun set(c: Context, s: Service, key: String?) {
        if (key == null) { prefs(c).edit().remove(s.name).apply(); return }
        val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        prefs(c).edit().putString(s.name, Base64.encodeToString(x.iv + x.doFinal(key.toByteArray()), Base64.NO_WRAP)).apply()
    }
}

/** Something the person should be told, in words they can act on. */
class Trouble(message: String) : IOException(message)

/** Asks Gemini: the best free model that still has room today, then the next one, until one answers. Never called on the main thread. */
object Ai {
    enum class Check { GOOD, WRONG, OFFLINE }

    private fun prefs(c: Context) = c.getSharedPreferences("ai", Context.MODE_PRIVATE)
    private fun open(url: String, s: Service, key: String, wait: Int) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 12_000; readTimeout = wait; s.sign(this, key) }
    private fun HttpURLConnection.text() = (if (responseCode < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    /** Tries a key without using any of its daily allowance. */
    fun check(c: Context, s: Service, key: String): Check = try {
        val h = open(s.probe, s, key, 15_000); val t = h.text()
        when (h.responseCode) { 200 -> { if (s == Service.GEMINI) learn(c, t); Check.GOOD }; 400, 401, 403 -> Check.WRONG; else -> Check.OFFLINE }
    } catch (e: IOException) { Check.OFFLINE }

    private fun learn(c: Context, t: String) {
        val a = JSONObject(t).optJSONArray("models") ?: return
        val l = (0 until a.length()).map { a.getJSONObject(it) }.filter { "generateContent" in it.optString("supportedGenerationMethods") }.map { it.getString("name").removePrefix("models/") }
        if (l.isNotEmpty()) prefs(c).edit().putString("models", l.joinToString(",")).putLong("learnt", System.currentTimeMillis()).apply()
    }
    private fun models(c: Context, key: String): List<String> {
        val p = prefs(c)
        if (System.currentTimeMillis() - p.getLong("learnt", 0) > 24 * 3600_000L) check(c, Service.GEMINI, key)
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
        val key = Keys.get(c, Service.GEMINI) ?: throw Trouble("Add your Gemini key first")
        val parts = JSONArray()
        for (b in pictures) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.let { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) })))
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))).toString().toByteArray()
        val all = Ladder.order(models(c, key), hard); var offline = false
        // When every model is only out of breath for this minute, one short wait is enough.
        for (turn in 0..1) {
            for (m in all) {
                if (!room(c, m)) continue
                val began = System.currentTimeMillis(); count(c, m)
                try {
                    val h = open("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent", Service.GEMINI, key, if ("lite" in m) 45_000 else 120_000)
                    h.requestMethod = "POST"; h.doOutput = true; h.setRequestProperty("Content-Type", "application/json"); h.setFixedLengthStreamingMode(body.size)
                    h.outputStream.use { it.write(body) }
                    val t = h.text(); val code = h.responseCode
                    Log.i("AI", "$m $code ${System.currentTimeMillis() - began} ms")
                    if (code == 200) { val said = said(t); if (said != null) return said; rest(c, m, 20); continue }
                    if (code == 400 && "API_KEY" in t || code == 401 || code == 403) throw Trouble("The Gemini key isn't accepted. Check it in Settings")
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
