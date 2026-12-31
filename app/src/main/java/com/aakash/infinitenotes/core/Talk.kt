package com.aakash.infinitenotes.core

import java.io.InputStream

/** What was said in a recording, by whom and when. Times are milliseconds from its start. */
object Talk {
    class Word(val text: String, val at: Long, val end: Long)
    /** Somebody speaking without a break. In a piece [who] is the service's own label; once joined, 0 is the professor and 1, 2... are students. */
    class Say<T>(val who: T, val words: List<Word>) { val at get() = words.first().at; val end get() = words.last().end; val text get() = words.joinToString(" ") { it.text } }
    /** A part of a recording that was sent off on its own. Neighbours overlap, so the voices in them can be matched. */
    class Piece(val from: Long, val to: Long, val says: List<Say<String>>)

    const val PIECE = 12 * 60_000L
    const val OVERLAP = 20_000L

    /** The next part to send: from and to. Null when nothing is left, or when a running recording has not got far enough. */
    fun next(covered: Long, length: Long, live: Boolean, piece: Long = PIECE, overlap: Long = OVERLAP): Pair<Long, Long>? {
        val left = length - covered; if (left < (if (live) piece else 300)) return null
        return maxOf(0, covered - overlap) to if (live || left > piece + 30_000) covered + piece else length
    }

    private fun shared(a: Word, b: Word) = minOf(a.end, b.end) - maxOf(a.at, b.at)

    fun join(pieces: List<Piece>): List<Say<Int>> {
        val out = ArrayList<Say<Int>>(); var last: Pair<Piece, List<Say<Int>>>? = null; var next = 1
        for (p in pieces.sortedBy { it.from }) {
            val talk = HashMap<String, Long>(); for (s in p.says) talk[s.who] = (talk[s.who] ?: 0) + s.words.sumOf { it.end - it.at }
            val name = HashMap<String, Int>(); val was = last
            // The same moment heard twice tells which voice is which.
            if (was != null && was.first.to > p.from) {
                val near = p.says.map { Say(it.who, it.words.filter { w -> w.at < was.first.to }) }.filter { it.words.isNotEmpty() }; val then = was.second.map { Say(it.who, it.words.filter { w -> w.end > p.from }) }.filter { it.words.isNotEmpty() }
                val score = HashMap<Pair<String, Int>, Long>()
                for (a in near) for (b in then) { val t = a.words.sumOf { x -> b.words.sumOf { y -> maxOf(0, shared(x, y)) } }; if (t > 0) score[a.who to b.who] = (score[a.who to b.who] ?: 0) + t }
                for ((k, v) in score.entries.sortedByDescending { it.value }) if (v > 700 && k.first !in name && k.second !in name.values) name[k.first] = k.second
            }
            // Otherwise the professor is whoever talks most.
            val most = talk.maxByOrNull { it.value }
            if (most != null && most.key !in name && 0 !in name.values && most.value > talk.values.sum() * .45) name[most.key] = 0
            for (s in p.says) name.getOrPut(s.who) { next++ }
            val all = p.says.map { Say(name.getValue(it.who), it.words) }
            val seam = if (was == null) Long.MIN_VALUE else (p.from + was.first.to) / 2
            if (was != null) { val keep = out.mapNotNull { s -> s.words.filter { it.at < seam }.let { if (it.isEmpty()) null else Say(s.who, it) } }; out.clear(); out.addAll(keep) }
            for (s in all) { val w = s.words.filter { it.at >= seam }; if (w.isNotEmpty()) out.add(Say(s.who, w)) }
            last = p to all
        }
        return paragraphs(out)
    }

    /** Runs of the same voice become paragraphs of a comfortable length. */
    private fun paragraphs(l: List<Say<Int>>): List<Say<Int>> {
        val out = ArrayList<Say<Int>>(); var who = -1; var now = ArrayList<Word>()
        fun flush() { if (now.isNotEmpty()) out.add(Say(who, now)); now = ArrayList() }
        for (s in l) { if (s.who != who) { flush(); who = s.who }
            for (w in s.words) { val prev = now.lastOrNull(); val stop = prev != null && (prev.text.lastOrNull() ?: ' ') in ".?!।"
                if (prev != null && (w.at - prev.end > 4000 || stop && (w.at - prev.end > 1500 && now.size > 12 || now.size > 55) || now.size > 110)) flush()
                now.add(w) } }
        flush(); return out
    }

    // ---- keeping it

    fun pack(says: List<Say<String>>) = says.joinToString("\n") { s -> s.who.replace(Regex("\\s"), "_") + s.words.joinToString("") { "\t${it.at} ${it.end} ${it.text.replace(Regex("\\s+"), "_")}" } }
    fun unpack(t: String): List<Say<String>> = t.split('\n').mapNotNull { l -> val f = l.split('\t'); if (f.size < 2) null else Say(f[0], f.drop(1).mapNotNull { w -> val q = w.split(' ', limit = 3); if (q.size < 3) null else Word(q[2], q[0].toLong(), q[1].toLong()) }).takeIf { it.words.isNotEmpty() } }

    /** "1:02:09" */
    fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
}

/** Raw AAC sound: short frames, each with its own small header, so a recording can be cut anywhere and survives a crash. */
object Adts {
    const val RATE = 16000
    const val FRAME_MS = 64.0 // 1024 samples
    fun header(size: Int): ByteArray { val n = size + 7 // MPEG-4 AAC LC, 16 kHz, one channel
        return byteArrayOf(0xFF.toByte(), 0xF1.toByte(), ((1 shl 6) or (8 shl 2)).toByte(), ((1 shl 6) or (n shr 11)).toByte(), (n shr 3 and 0xFF).toByte(), ((n and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte()) }

    /** Calls [frame] with each frame's number, start and size in bytes. A last frame that was cut off is left out. */
    fun scan(s: InputStream, size: Long, frame: (Int, Long, Int) -> Unit) {
        val b = s.buffered(1 shl 16); val h = ByteArray(7); var at = 0L; var n = 0
        while (at + 7 <= size) {
            var got = 0; while (got < 7) { val r = b.read(h, got, 7 - got); if (r < 0) return; got += r }
            if (h[0].toInt() and 0xFF != 0xFF || h[1].toInt() and 0xF0 != 0xF0) return
            val len = (h[3].toInt() and 3 shl 11) or (h[4].toInt() and 0xFF shl 3) or (h[5].toInt() and 0xFF shr 5); if (len < 7 || at + len > size) return
            frame(n++, at, len); at += len; var skip = (len - 7).toLong(); while (skip > 0) { val k = b.skip(skip); if (k <= 0) { if (b.read() < 0) return; skip-- } else skip -= k }
        }
    }
}
