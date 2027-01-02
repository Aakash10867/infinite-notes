package com.aakash.infinitenotes.core

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64

/**
 * A PDF that is also an invitation. It starts with an ordinary, complete PDF that any app can open. Behind its end follow
 * other files the note needs, then one line with the invitation, and last of all a copy of the PDF's own closing words,
 * because that is where PDF readers start. Tried through WhatsApp both ways on 2 Jan 2027: it arrives byte for byte.
 */
object Pack {
    /** A file the note shows: its print, how long it is, and whether it is a page style of someone's own. */
    class Part(val sha: String, val size: Long, val style: Boolean)
    /** [base] is how long the PDF at the front is, [sha] its print if the note shows that very file. */
    class Info(val invite: String, val title: String, val name: String, val picture: String, val base: Long, val sha: String?, val parts: List<Part>)
    class Source(val sha: String, val file: File, val style: Boolean)

    private const val MARK = "%INFINITE-NOTES "
    private const val TAIL = 1 shl 17
    private fun flat(t: String) = t.replace(Regex("[\\r\\n]+"), " ").trim()

    fun write(to: File, pdf: File, sha: String?, more: List<Source>, invite: String, title: String, name: String, picture: String) {
        val lines = listOf("1", invite, flat(title), flat(name), flat(picture), "${pdf.length()}", sha ?: "-") + more.map { "${it.sha} ${it.file.length()} ${if (it.style) 1 else 0}" }
        val end = ends(pdf)
        to.outputStream().buffered(1 shl 16).use { o ->
            pdf.inputStream().use { it.copyTo(o) }; o.write('\n'.code); for (m in more) m.file.inputStream().use { it.copyTo(o) }
            o.write(("\n" + MARK + Base64.getUrlEncoder().withoutPadding().encodeToString(lines.joinToString("\n").toByteArray()) + "\n").toByteArray())
            if (end != null) o.write("startxref\n$end\n%%EOF\n".toByteArray())
        }
    }
    /** Where the PDF says its table of contents is. */
    private fun ends(f: File): String? { val t = tail(f, 4096).first; val k = t.lastIndexOf("startxref"); return if (k < 0) null else Regex("^startxref\\s+(\\d+)").find(t.substring(k))?.groupValues?.get(1) }
    /** The last bytes as letters, one for each, and where they start. */
    private fun tail(f: File, most: Int): Pair<String, Long> = RandomAccessFile(f, "r").use { r -> val from = maxOf(0, r.length() - most); r.seek(from); val b = ByteArray((r.length() - from).toInt()); r.readFully(b); String(b, Charsets.ISO_8859_1) to from }

    /** The invitation in a file, or null if it is an ordinary one. */
    fun read(f: File): Info? = runCatching {
        val (t, from) = tail(f, TAIL); val k = t.lastIndexOf("\n" + MARK); if (k < 0) return null
        val l = String(Base64.getUrlDecoder().decode(t.substring(k + 1 + MARK.length).substringBefore('\n').trim()), Charsets.UTF_8).split('\n')
        if (l[0] != "1" || !Regex("[0-9a-f]{20,80}").matches(l[1])) return null
        val parts = l.drop(7).map { x -> val (s, n, o) = x.split(' '); Part(s, n.toLong(), o == "1") }; val print = Regex("[0-9a-f]{64}")
        val base = l[5].toLong(); val sha = l[6].takeIf { it != "-" }
        if (base <= 0 || parts.any { it.size < 0 || !print.matches(it.sha) } || sha != null && !print.matches(sha) || base + 1 + parts.sumOf { it.size } != from + k) return null
        Info(l[1], l[2], l[3], l[4], base, sha, parts)
    }.getOrNull()

    /** Takes out the files that are [wanted], each to the place given for it. One that isn't what it should be is an error. */
    fun unpack(f: File, i: Info, wanted: (String, Boolean) -> File?) = f.inputStream().buffered(1 shl 16).use { s ->
        fun part(size: Long, sha: String?, to: File?) {
            if (sha == null || to == null) { copy(s, null, size, null); return }
            val tmp = File(to.path + ".part")
            try { val d = MessageDigest.getInstance("SHA-256"); tmp.outputStream().buffered(1 shl 16).use { copy(s, it, size, d) }
                if (d.digest().joinToString("") { "%02x".format(it) } != sha) throw IOException("damaged on the way"); if (!tmp.renameTo(to)) throw IOException("no room") } finally { tmp.delete() }
        }
        part(i.base, i.sha, i.sha?.let { wanted(it, false) }); copy(s, null, 1, null); for (p in i.parts) part(p.size, p.sha, wanted(p.sha, p.style))
    }
    private fun copy(s: InputStream, o: OutputStream?, size: Long, d: MessageDigest?) { val b = ByteArray(1 shl 16); var left = size
        while (left > 0) { val n = s.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw IOException("too short"); o?.write(b, 0, n); d?.update(b, 0, n); left -= n } }
}
