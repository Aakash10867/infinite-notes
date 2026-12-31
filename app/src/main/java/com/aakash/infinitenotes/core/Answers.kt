package com.aakash.infinitenotes.core

import kotlin.math.ln

/** Reading what comes back when the notes are checked, translated or asked about. */
object Answers {
    /** Something to correct in the piece called [where]: "B3" is a text box, "P2" the writing on a page. */
    class Fix(val where: String, val wrong: String, val right: String, val why: String)

    private val FIX = Regex("""^\W*([BP]\d+)\W*\|\s*(.+?)\s*=>\s*(.*?)\s*(?:\|\s*(.*))?$""")
    fun fixes(t: String): List<Fix> = t.split('\n').mapNotNull { l -> FIX.find(l.trim())?.groupValues?.let { Fix(it[1], it[2].trim(), it[3].trim(), it[4].trim()) } }.filter { it.wrong != it.right && it.wrong.isNotEmpty() }.distinctBy { Triple(it.where, it.wrong, it.right) }

    /** [text] with the first [wrong] put right: the whole word if there is one, otherwise wherever it stands. Null when it isn't there any more. */
    fun mend(text: String, wrong: String, right: String): String? {
        val q = Regex.escape(wrong); val edge = "[\\p{L}\\p{N}]"
        for (o in listOf(emptySet(), setOf(RegexOption.IGNORE_CASE))) { val m = Regex("(?<!$edge)$q(?!$edge)", o).find(text) ?: Regex(q, o).find(text) ?: continue; return text.replaceRange(m.range, right) }
        return null
    }

    private val ROW = Regex("""^\W*(\d+)\s*\|\s?(.*)$""")
    /** Numbered pieces: "12 | text". Lines without a number belong to the piece before. */
    fun pieces(t: String): Map<Int, String> { val out = LinkedHashMap<Int, String>(); var last = -1
        for (l in t.trim().split('\n')) { val m = ROW.find(l); if (m != null) { last = m.groupValues[1].toInt(); out[last] = m.groupValues[2].trim() } else if (last >= 0 && l.isNotBlank() && !l.startsWith("```")) out[last] = out[last] + "\n" + l.trim() }
        return out }

    /** Where an answer comes from: "[p3]", "[L2 12:30]", or in another note "[N4 p3]". */
    class Source(val note: Int, val page: Int, val lecture: Int, val at: Long)
    val TAG = Regex("""\[(?:N\d+|p\.?\s*\d+|L\d+)[^\[\]\n]{0,60}]""")
    fun sources(tag: String): List<Source> { var note = 0
        return tag.trim('[', ']').split(',', ';').mapNotNull { x -> val t = x.trim(); Regex("""N(\d+)""").find(t)?.let { note = it.groupValues[1].toInt() }
            val p = Regex("""p\.?\s*(\d+)""").find(t); val l = Regex("""L(\d+)""").find(t); val c = Regex("""((?:\d+:)?\d+:\d\d)""").find(t)?.value
            if (p == null && l == null && note == 0) null else Source(note, p?.groupValues?.get(1)?.toInt() ?: 0, l?.groupValues?.get(1)?.toInt() ?: 0, c?.split(':')?.fold(0L) { a, y -> a * 60 + y.toLong() }?.times(1000) ?: -1) } }
    fun untag(t: String) = t.replace(TAG, "").replace(Regex(" +([.,;:])"), "$1").replace(Regex(" {2,}"), " ").trim()

    /** Whether [text] can be in the language [to]. A model now and then only copies what it should translate: that shows in the letters, or, where the letters are the same, in the words of [from]. */
    fun into(text: String, to: String, from: String): Boolean {
        val plain = text.replace(Regex("""\\\\\(.*?\\\\\)|\\([^()]*\\)"""), " "); val letters = plain.filter { it.isLetter() }; if (letters.length < 4) return true
        fun share(vararg s: Character.UnicodeScript) = letters.count { Character.UnicodeScript.of(it.code) in s } / letters.length.toDouble()
        return when (to) {
            "Hindi", "Marathi" -> share(Character.UnicodeScript.DEVANAGARI) > .4; "Bengali" -> share(Character.UnicodeScript.BENGALI) > .4; "Gujarati" -> share(Character.UnicodeScript.GUJARATI) > .4; "Kannada" -> share(Character.UnicodeScript.KANNADA) > .4; "Malayalam" -> share(Character.UnicodeScript.MALAYALAM) > .4
            "Punjabi" -> share(Character.UnicodeScript.GURMUKHI) > .4; "Tamil" -> share(Character.UnicodeScript.TAMIL) > .4; "Telugu" -> share(Character.UnicodeScript.TELUGU) > .4; "Urdu", "Arabic" -> share(Character.UnicodeScript.ARABIC) > .4
            "Chinese" -> share(Character.UnicodeScript.HAN) > .3; "Japanese" -> share(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA) > .3
            "English" -> share(Character.UnicodeScript.LATIN) > .6
            else -> { val old = Words.of(from).filter { it.length > 3 }.toSet(); val new = Words.of(plain).filter { it.length > 3 }; new.size < 4 || old.isEmpty() || new.count { it in old } < new.size * .6 }
        }
    }

    private val COMMON = "a an and are as at be been but by can could did do does for from had has have he her his how i if in into is it its me my no not of on or our she should so than that the their them then there these they this those to was we were what when where which who why will with would you your about explain tell give".split(' ').toSet()
    fun terms(q: String) = Words.of(q).filter { it.length > 1 && it !in COMMON }.distinct()

    /** The pieces that say most about [terms]; words that stand everywhere count little. Gives their positions, best first. */
    fun best(texts: List<String>, terms: List<String>, most: Int): List<Int> {
        val low = texts.map { it.lowercase() }; val weight = terms.associateWith { t -> val n = low.count { t in it }; if (n == 0) 0.0 else ln(1.0 + texts.size.toDouble() / n) }
        return low.indices.map { n -> n to terms.sumOf { t -> var c = 0; var at = low[n].indexOf(t); while (at >= 0 && c < 6) { c++; at = low[n].indexOf(t, at + t.length) }; weight.getValue(t) * (if (c == 0) 0.0 else 1 + ln(c.toDouble())) } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(most).map { it.first }
    }
}
