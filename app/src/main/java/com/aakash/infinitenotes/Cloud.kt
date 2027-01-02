package com.aakash.infinitenotes

import android.accounts.Account
import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** A folder somewhere else that all devices of one person can reach. */
interface Cloud {
    class Thing(val id: String, val name: String, val size: Long)
    /** All files of a kind, or all there are. */
    fun list(kind: String?): List<Thing>
    fun find(name: String): Thing?
    fun fetch(id: String, to: File, tell: (Long) -> Unit)
    /** Takes a file up. [go] hears how much has arrived, and says whether to go on. Null when it was told to stop; the next time it goes on from there. */
    fun put(name: String, kind: String, f: File, go: (Long) -> Boolean): String?
    fun drop(id: String)

    /** The person hasn't allowed it, or has taken it back. */
    class Locked : IOException("not allowed")
    class Full : IOException("Drive is full")
    class Gone : IOException("no such file")
}

/** The private folder of this app in the person's own Google Drive. Nobody else sees it, and the app sees nothing else. */
class GoogleDrive(private val c: Context, private val base: String = "https://www.googleapis.com", private val key: () -> String = { Permit.quiet(c) }, private val stale: (String) -> Unit = { Permit.drop(c, it) }) : Cloud {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).followRedirects(false).build()
    private val links = c.getSharedPreferences("uploads", Context.MODE_PRIVATE)

    /** Asks, once more with a new pass if the old one has run out, and a few times more when Google is busy. */
    private fun <T> ask(build: Request.Builder.() -> Unit, good: (Response) -> Boolean = { it.isSuccessful }, use: (Response) -> T): T { var tries = 0; var again = false
        while (true) { val pass = key(); http.newCall(Request.Builder().apply(build).header("Authorization", "Bearer $pass").build()).execute().use { r ->
            if (good(r)) return use(r); val t = r.body?.string() ?: ""
            when { r.code == 401 && !again -> { again = true; stale(pass) }
                r.code == 401 -> throw Cloud.Locked(); r.code == 404 -> throw Cloud.Gone(); "storageQuotaExceeded" in t -> throw Cloud.Full()
                r.code == 403 && ("insufficient" in t || "PERMISSION_DENIED" in t && "ACCESS_TOKEN_SCOPE" in t) -> throw Cloud.Locked()
                (r.code >= 500 || r.code == 429 || r.code == 403 && "ateLimitExceeded" in t) && tries < 3 -> { tries++; Thread.sleep(800L shl tries) }
                else -> throw IOException("${r.code} ${t.take(240)}") } } } }

    private fun search(q: String?): List<Cloud.Thing> { val out = ArrayList<Cloud.Thing>(); var page: String? = null
        do { val u = "$base/drive/v3/files".toHttpUrl().newBuilder().addQueryParameter("spaces", "appDataFolder").addQueryParameter("pageSize", "1000").addQueryParameter("fields", "nextPageToken,files(id,name,size)").apply { if (q != null) addQueryParameter("q", q); page?.let { addQueryParameter("pageToken", it) } }.build()
            val j = ask({ url(u) }) { JSONObject(it.body!!.string()) }; val a = j.getJSONArray("files"); for (n in 0 until a.length()) a.getJSONObject(n).let { out.add(Cloud.Thing(it.getString("id"), it.getString("name"), it.optString("size").toLongOrNull() ?: 0)) }; page = j.optString("nextPageToken").ifEmpty { null } } while (page != null)
        return out }
    override fun list(kind: String?) = search(kind?.let { "mimeType='$it'" })
    override fun find(name: String) = search("name='$name'").firstOrNull()
    override fun fetch(id: String, to: File, tell: (Long) -> Unit) = ask({ url("$base/drive/v3/files/$id?alt=media") }) { r -> var n = 0L; r.body!!.byteStream().use { a -> to.outputStream().use { b -> val x = ByteArray(1 shl 16); while (true) { val k = a.read(x); if (k < 0) break; b.write(x, 0, k); n += k; tell(n) } } }; val want = r.body!!.contentLength(); if (want >= 0 && want != n) throw IOException("cut off") }
    override fun drop(id: String) { try { ask({ url("$base/drive/v3/files/$id").delete() }) { } } catch (e: Cloud.Gone) { } }

    private val json = "application/json; charset=UTF-8".toMediaType()
    private fun about(name: String, kind: String) = JSONObject().put("name", name).put("mimeType", kind).put("parents", org.json.JSONArray().put("appDataFolder")).toString()
    override fun put(name: String, kind: String, f: File, go: (Long) -> Boolean): String? = if (f.length() > SMALL) pieces(name, kind, f, go) else
        ask({ url("$base/upload/drive/v3/files?uploadType=multipart&fields=id").post(MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(about(name, kind).toRequestBody(json)).addPart(f.asRequestBody(kind.toMediaType())).build()) }) { JSONObject(it.body!!.string()).getString("id") }.also { go(f.length()) }

    /** Large files go up piece by piece. Where it stopped is kept, so that it goes on there, even after the app was closed. */
    private fun pieces(name: String, kind: String, f: File, go: (Long) -> Boolean): String? { val all = f.length(); val mark = "$name/$all"; var link = links.getString(mark, null); var at = 0L
        fun end(r: Response): String? = if (r.code == 308) { at = r.header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0; null } else JSONObject(r.body!!.string()).getString("id").also { links.edit().remove(mark).apply() }
        if (link != null) { val old = link; try { ask({ url(old).put(ByteArray(0).toRequestBody(null)).header("Content-Range", "bytes */$all") }, { it.isSuccessful || it.code == 308 }, ::end)?.let { return it } } catch (e: Cloud.Locked) { throw e } catch (e: Cloud.Full) { throw e } catch (e: IOException) { if (e !is Cloud.Gone && !e.message.orEmpty().startsWith("4")) throw e; links.edit().remove(mark).apply(); link = null; at = 0 } }
        val to = link ?: ask({ url("$base/upload/drive/v3/files?uploadType=resumable&fields=id").post(about(name, kind).toRequestBody(json)).header("X-Upload-Content-Type", kind).header("X-Upload-Content-Length", "$all") }) { it.header("Location") ?: throw IOException("no address") }.also { links.edit().putString(mark, it).apply() }
        RandomAccessFile(f, "r").use { r -> while (true) { if (!go(at)) return null; val n = minOf(PIECE, all - at).toInt(); val b = ByteArray(n); r.seek(at); r.readFully(b)
            ask({ url(to).put(b.toRequestBody(kind.toMediaType())).header("Content-Range", "bytes $at-${at + n - 1}/$all") }, { it.isSuccessful || it.code == 308 }, ::end)?.let { go(all); return it } } } }

    internal companion object { var SMALL = 2_000_000L; var PIECE = 4L * 1024 * 1024 }
}

/** Google's permission for that folder, and the pass that goes with it. */
object Permit {
    const val CODE = 41
    private const val FOLDER = "https://www.googleapis.com/auth/drive.appdata"
    private val main = Handler(Looper.getMainLooper())
    private fun request(mail: String?) = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(FOLDER))).apply { if (mail != null) setAccount(Account(mail, "com.google")) }.build()
    private var then: ((String?) -> Unit)? = null
    @Volatile private var pass = ""; private var until = 0L

    /** Shows Google's question if it hasn't been answered yet. [done] gets null when it is allowed, or what to tell the person; empty when they changed their mind. */
    fun ask(act: Activity, done: (String?) -> Unit) { Net.start(act); val mail = Net.mail
        Identity.getAuthorizationClient(act).authorize(request(mail)).addOnSuccessListener { r ->
            if (!r.hasResolution()) { done(null); return@addOnSuccessListener }
            then = done; runCatching { @Suppress("DEPRECATION") act.startIntentSenderForResult(r.pendingIntent!!.intentSender, CODE, null, 0, 0, 0) }.onFailure { then = null; done("Google's window didn't open") } }
            .addOnFailureListener { e -> Log.w("DRIFT", "permission: $e"); done(wrong(e)) } }
    private fun wrong(e: Exception) = if ("10:" in e.toString()) "Google doesn't know this app yet" else "Google Drive isn't answering. Check the internet"
    /** Google's window is closed. */
    fun answer(act: Activity, data: Intent?) { val f = then ?: return; then = null; try { val r = Identity.getAuthorizationClient(act).getAuthorizationResultFromIntent(data); f(if (r.grantedScopes.any { FOLDER in it }) null else "") } catch (e: Exception) { Log.i("DRIFT", "answer: $e"); f("") } }

    /** The pass, without showing anything. Not for the main thread. */
    @Synchronized fun quiet(c: Context): String { if (pass.isNotEmpty() && System.currentTimeMillis() < until) return pass; Net.start(c)
        val r = try { Tasks.await(Identity.getAuthorizationClient(c).authorize(request(Net.mail)), 30, TimeUnit.SECONDS) } catch (e: Exception) { Log.i("DRIFT", "pass: $e"); throw IOException("no pass: ${e.message?.take(80)}") }
        if (r.hasResolution()) throw Cloud.Locked(); pass = r.accessToken ?: throw Cloud.Locked(); until = System.currentTimeMillis() + 40 * 60_000; return pass }
    @Synchronized fun drop(c: Context, old: String) { pass = ""; runCatching { Tasks.await(Identity.getAuthorizationClient(c).clearToken(ClearTokenRequest.builder().setToken(old).build()), 15, TimeUnit.SECONDS) } }
}

/** Goes on when the app has been left, and looks in a few times a day. */
class DriftJob : JobService() {
    private val main = Handler(Looper.getMainLooper()); private var p: JobParameters? = null; private val look: Runnable = object : Runnable { override fun run() { val q = p ?: return; if (Drift.get(this@DriftJob).idle) { p = null; jobFinished(q, false) } else main.postDelayed(this, 1500) } }
    override fun onStartJob(q: JobParameters): Boolean { Sync.start(this); val d = Drift.get(this); if (!d.on) return false; p = q; d.come(); main.postDelayed(look, 3000); return true }
    override fun onStopJob(q: JobParameters): Boolean { p = null; main.removeCallbacks(look); Drift.get(this).pause = true; return true }
    companion object { private fun job(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, DriftJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        private fun plan(c: Context, j: JobInfo) { runCatching { c.getSystemService(JobScheduler::class.java).schedule(j) }.onFailure { Log.w("DRIFT", "job: $it") } }
        /** The app is being left. */
        fun soon(c: Context) { if (Drift.on(c)) plan(c, job(c, 83).setMinimumLatency(0).setOverrideDeadline(20_000).build()) }
        fun often(c: Context) = plan(c, job(c, 84).setPeriodic(4 * 3_600_000L).setPersisted(true).build())
        fun never(c: Context) { val s = c.getSystemService(JobScheduler::class.java); s.cancel(83); s.cancel(84) } }
}
