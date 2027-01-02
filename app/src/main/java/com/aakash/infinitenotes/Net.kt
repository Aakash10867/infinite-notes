package com.aakash.infinitenotes

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** A person as Google names them. */
class Person(val id: String, val name: String, val picture: String) {
    val first get() = name.trim().substringBefore(' ').ifEmpty { "Someone" }
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("picture", picture)
    companion object { fun of(j: JSONObject) = Person(j.getString("id"), j.optString("name"), j.optString("picture")) }
}

/** Nobody is signed in any more, or never was. */
class SignedOut : IOException("signed out")

/** Who is signed in on this device, and the way to the server that keeps shared books. */
object Net {
    /** Addresses and public names. None of these is a secret: what somebody may see is decided by the server. */
    private const val SERVER = BuildConfig.SHARED_URL
    /** Tests bring a server of their own, on the computer that runs the simulator. */
    @Volatile internal var server = SERVER
    private const val KEY = BuildConfig.SHARED_KEY
    private const val GOOGLE = BuildConfig.GOOGLE_CLIENT
    val ready get() = SERVER.isNotEmpty() && GOOGLE.isNotEmpty()

    private lateinit var app: Context
    private val prefs by lazy { app.getSharedPreferences("net", Context.MODE_PRIVATE) }
    fun start(c: Context) { if (!::app.isInitialized) app = c.applicationContext }

    /** The account on this device. */
    val me: String? get() = if (::app.isInitialized) prefs.getString("me", null) else null
    val signed get() = me != null
    /** The address of the Google account that is signed in, as Google wrote it into the session. Only used on this device, to ask for the same account's Drive. */
    val mail: String? get() = runCatching { JSONObject(String(android.util.Base64.decode(prefs.getString("token", "")!!.split('.')[1], android.util.Base64.URL_SAFE))).optString("email").ifEmpty { null } }.getOrNull()

    private fun open(path: String, wait: Int = 20_000) = (URL(server + path).openConnection() as HttpURLConnection).apply { connectTimeout = 8_000; readTimeout = wait; setRequestProperty("apikey", KEY) }
    private fun HttpURLConnection.said() = (if (responseCode < 400) inputStream else errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
    private fun HttpURLConnection.give(b: ByteArray, type: String = "application/json") = apply { requestMethod = "POST"; doOutput = true; setRequestProperty("Content-Type", type); setFixedLengthStreamingMode(b.size); outputStream.use { it.write(b) } }

    // ---- signing in

    /** Shows Google's own window. [done] gets null when it worked, or what to tell the person; an empty text when they changed their mind. */
    fun signIn(act: Activity, done: (String?) -> Unit) {
        start(act); if (!ready) { done("Google login isn't set up yet"); return }
        val once = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        // Google signs a print of the number, the server gets the number itself: an old answer can't be used again.
        val print = MessageDigest.getInstance("SHA-256").digest(once.toByteArray()).joinToString("") { "%02x".format(it) }
        val ask = GetCredentialRequest.Builder().addCredentialOption(GetSignInWithGoogleOption.Builder(GOOGLE).setNonce(print).build()).build()
        CredentialManager.create(act).getCredentialAsync(act, ask, null, act.mainExecutor, object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
            override fun onError(e: GetCredentialException) { Log.w("SYNC", "google: ${e.type} ${e.message}"); done(if (e is GetCredentialCancellationException) "" else "Google login didn't work. Check the internet and the Google account on this device") }
            override fun onResult(result: GetCredentialResponse) {
                val c = result.credential
                val id = if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) runCatching { GoogleIdTokenCredential.createFrom(c.data).idToken }.getOrNull() else null
                if (id == null) { done("Google login didn't work"); return }
                kotlin.concurrent.thread {
                    val trouble = try { enter("id_token", JSONObject().put("provider", "google").put("id_token", id).put("nonce", once)); null } catch (e: IOException) { Log.w("SYNC", "login: ${e.message}"); "The server isn't answering. Try again" }
                    act.runOnUiThread { done(trouble) }
                }
            }
        })
    }

    /** A pass that was made for the tests' own server. */
    internal fun lend(id: String, pass: String) = prefs.edit().putString("token", pass).putLong("until", System.currentTimeMillis() + 86_400_000).putString("me", id).apply()
    /** Exchanges a proof for a session. */
    private fun enter(grant: String, proof: JSONObject) { val h = open("/auth/v1/token?grant_type=$grant").give(proof.toString().toByteArray()); val t = h.said(); if (h.responseCode != 200) throw IOException("${h.responseCode} ${t.take(160)}"); keep(JSONObject(t)) }
    @Synchronized private fun keep(j: JSONObject) = prefs.edit().putString("token", j.getString("access_token")).putString("again", j.getString("refresh_token")).putLong("until", System.currentTimeMillis() + j.getLong("expires_in") * 1000).putString("me", j.getJSONObject("user").getString("id")).apply()
    fun signOut() { val t = prefs.getString("token", null); prefs.edit().clear().apply(); if (t != null) kotlin.concurrent.thread { runCatching { open("/auth/v1/logout?scope=local").apply { setRequestProperty("Authorization", "Bearer $t") }.give(ByteArray(0)).responseCode } } }

    /** What proves to the server who is asking. Good for an hour, then a new one is fetched. Not for the main thread. */
    @Synchronized fun token(fresh: Boolean = false): String {
        if (!signed) throw SignedOut()
        val now = prefs.getString("token", "")!!; if (!fresh && System.currentTimeMillis() < prefs.getLong("until", 0) - 90_000) return now
        val h = open("/auth/v1/token?grant_type=refresh_token").give(JSONObject().put("refresh_token", prefs.getString("again", "")).toString().toByteArray()); val t = h.said()
        // Only a clear no ends the session; anything else is tried again later.
        if (h.responseCode in intArrayOf(400, 401, 403)) { Log.w("SYNC", "session over: ${t.take(160)}"); prefs.edit().clear().apply(); throw SignedOut() }
        if (h.responseCode != 200) throw IOException("session ${h.responseCode}")
        keep(JSONObject(t)); return prefs.getString("token", "")!!
    }

    // ---- asking

    private fun <T> proved(ask: (String) -> Pair<Int, T>): T { var (code, r) = ask(token()); if (code == 401) { val again = ask(token(true)); code = again.first; r = again.second }; if (code !in 200..299) throw IOException("$code ${r.toString().take(200)}"); return r }
    /** Calls one of the server's functions. */
    fun call(name: String, vararg a: Pair<String, Any>): Any? { val body = JSONObject().apply { for ((k, v) in a) put(k, v) }.toString().toByteArray()
        val t = proved { p -> val h = open("/rest/v1/rpc/$name").apply { setRequestProperty("Authorization", "Bearer $p") }.give(body); h.said().let { h.responseCode to it } }
        return if (t.isBlank()) null else JSONTokener(t).nextValue() }
    fun ask(name: String, vararg a: Pair<String, Any>) = call(name, *a) as? JSONObject ?: throw IOException("no answer from $name")

    fun sendPicture(book: String, id: String, b: ByteArray) { proved { p -> val h = open("/storage/v1/object/pics/$book/$id", 60_000).apply { setRequestProperty("Authorization", "Bearer $p") }.give(b, "application/octet-stream"); val t = h.said()
        // It is there already.
        (if (h.responseCode == 409 || "Duplicate" in t || "already exists" in t) 200 else h.responseCode) to t } }
    fun fetchPicture(book: String, id: String, to: File) { val part = File(to.path + ".part")
        try { proved { p -> val h = open("/storage/v1/object/authenticated/pics/$book/$id", 60_000).apply { setRequestProperty("Authorization", "Bearer $p") }; if (h.responseCode == 200) { h.inputStream.use { a -> part.outputStream().use { a.copyTo(it) } }; 200 to "" } else h.responseCode to h.said() }; if (!part.renameTo(to)) throw IOException("picture") } finally { part.delete() } }
}
