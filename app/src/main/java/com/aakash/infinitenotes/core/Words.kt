package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Finding words, forgiving about capitals and punctuation, and about a wrong letter in what was read from handwriting. */
object Words {
    fun of(t: String): List<String> = t.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

    /** Whether [text] holds [word], give or take a letter in longer words. */
    fun has(text: String, word: String): Boolean {
        if (text.contains(word, true)) return true
        val slack = if (word.length >= 9) 2 else if (word.length >= 5) 1 else return false
        return of(text).any { near(it, word, slack) }
    }
    fun all(text: String, words: List<String>) = words.all { has(text, it) }

    /** At most [most] letters wrong, missing or too many. */
    fun near(a: String, b: String, most: Int): Boolean {
        if (abs(a.length - b.length) > most) return false
        var old = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { val now = IntArray(b.length + 1); now[0] = i
            for (j in 1..b.length) now[j] = minOf(old[j] + 1, now[j - 1] + 1, old[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            old = now }
        return old[b.length] <= most
    }

    /** Which of these lines to point at: those with the whole phrase, otherwise those with its longer words. */
    fun lines(texts: List<String>, words: List<String>): List<Int> {
        val phrase = words.joinToString(" ")
        texts.indices.filter { phrase in of(texts[it]).joinToString(" ") }.let { if (it.isNotEmpty()) return it }
        val long = words.filter { it.length > 3 }.ifEmpty { words }
        return texts.indices.filter { n -> long.any { has(texts[n], it) } }
    }
}

/** Sorts pen strokes into lines of writing. */
object Rows {
    class Mark(val l: Float, val t: Float, val r: Float, val b: Float) { val h get() = b - t; val mid get() = (t + b) / 2 }

    private class Row { val on = ArrayList<Int>(); var l = Float.MAX_VALUE; var r = -Float.MAX_VALUE
        fun add(n: Int, m: Mark) { on.add(n); l = min(l, m.l); r = max(r, m.r) } }

    /** Line after line from the top, each with the numbers of its strokes in the order they were written. */
    fun of(marks: List<Mark>): List<List<Int>> {
        if (marks.isEmpty()) return emptyList()
        val tall = marks.map { max(it.h, (it.r - it.l) * .3f) }.sorted().let { it[(it.size * .6f).toInt().coerceAtMost(it.size - 1)] }.coerceAtLeast(1e-3f)
        // Underlines, rules and drawings are not writing.
        val good = marks.indices.filter { val m = marks[it]; !(m.r - m.l > 2.2f * tall && m.h < .4f * tall) && m.h < 6 * tall && m.r - m.l < 14 * tall }
        val big = good.filter { marks[it].h > .4f * tall }; val rows = ArrayList<Row>()
        /** How well a stroke sits beside the nearest strokes of a row; 0 if it doesn't. */
        fun fits(m: Mark, row: Row): Float {
            val gap = max(0f, max(row.l - m.r, m.l - row.r)); if (gap > 3.5f * tall) return 0f
            val by = row.on.map { marks[it] }.sortedBy { abs((it.l + it.r) - (m.l + m.r)) }.take(6)
            val t = by.map { it.t }.average().toFloat(); val b = by.map { it.b }.average().toFloat()
            val over = (min(b, m.b) - max(t, m.t)) / min(b - t, m.h).coerceAtLeast(1e-3f)
            return if (over < .5f) 0f else over - gap / (20 * tall)
        }
        for (n in big) { val best = rows.maxByOrNull { fits(marks[n], it) }?.takeIf { fits(marks[n], it) > 0 } ?: Row().also(rows::add); best.add(n, marks[n]) }
        // Two halves of a line that were written apart.
        var again = true
        while (again) { again = false
            search@ for (a in rows) for (b in rows) if (a !== b && a.on.size >= b.on.size) {
                val m = b.on.map { marks[it] }; val whole = Mark(b.l, m.map { it.t }.average().toFloat(), b.r, m.map { it.b }.average().toFloat())
                if (fits(whole, a) > 0) { for (n in b.on) a.add(n, marks[n]); rows.remove(b); again = true; break@search }
            } }
        // Dots, commas and short dashes go to the closest line.
        for (n in good) if (marks[n].h <= .4f * tall) { val m = marks[n]
            fun far(row: Row): Float { val by = row.on.map { marks[it] }.filter { it.h > .4f * tall }.sortedBy { abs((it.l + it.r) - (m.l + m.r)) }.take(4)
                return max(0f, max(row.l - m.r, m.l - row.r)) + max(0f, max(by.minOf { it.t } - m.b, m.t - by.maxOf { it.b })) }
            rows.minByOrNull(::far)?.takeIf { far(it) < 1.3f * tall }?.add(n, m) }
        fun mid(row: Row) = row.on.map { marks[it] }.filter { it.h > .4f * tall }.map { it.mid }.average()
        // Lines beside each other are read from the left.
        val out = ArrayList<Row>(); val left = rows.sortedBy(::mid).toMutableList()
        while (left.isNotEmpty()) { val y = mid(left[0]); val same = left.filter { mid(it) - y < .5f * tall }; out.addAll(same.sortedBy { it.l }); left.removeAll(same) }
        return out.map { it.on.sorted() }
    }
}
