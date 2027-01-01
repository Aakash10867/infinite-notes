package com.aakash.infinitenotes.core

import java.io.InputStream
import java.util.zip.ZipInputStream

/** Exam papers and assignments: what the service wrote about them, and text out of office files. */
object Exam {
    /** What stands above the questions. Zero or empty where it wasn't said. */
    class Head(val title: String, val minutes: Int, val total: Int, val rules: String)
    private fun field(t: String, k: String) = Regex("(?im)^\\W*$k\\W*:\\W*(.+)$").find(t)?.groupValues?.get(1)?.replace("**", "")?.trim() ?: ""
    private fun Regex.int(t: String) = find(t)?.value?.toIntOrNull() ?: 0
    fun head(t: String): Head { val h = t.substringBefore("\n===").let { if (t.startsWith("===")) "" else it }; val n = Regex("\\d+"); return Head(field(h, "TITLE"), n.int(field(h, "TIME")), n.int(field(h, "TOTAL")), field(h, "RULES")) }

    /** A point of a model answer: "2 | names the risk" is worth two marks. */
    fun point(t: String): Pair<Double?, String> { val m = Regex("^(\\d+(?:\\.\\d+)?)\\s*(?:marks?)?\\s*\\|\\s*(.+)$", RegexOption.DOT_MATCHES_ALL).find(t.trim()); return if (m == null) null to t.trim() else m.groupValues[1].toDouble() to m.groupValues[2].trim() }

    /** Text cut into paragraphs (String) and tables (rows of cells). */
    fun blocks(t: String): List<Any> { val out = ArrayList<Any>(); val text = ArrayList<String>(); val rows = ArrayList<List<String>>(); val raw = ArrayList<String>()
        fun cells(r: String) = r.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")).map { it.trim() }
        fun end() { if (rows.size > 1) { if (text.isNotEmpty()) { out.add(text.joinToString("\n")); text.clear() }; val w = rows.maxOf { it.size }; out.add(rows.map { it + List(w - it.size) { "" } }) } else text.addAll(raw); rows.clear(); raw.clear() }
        for (r in t.split('\n')) { val bar = " | " in r || Regex("^\\s*\\|.*\\|\\s*$").matches(r)
            if (bar) { raw.add(r); if (!Regex("[\\s|:-]+").matches(r)) rows.add(cells(r)) } else { end(); text.add(r) } }
        end(); if (text.any { it.isNotBlank() }) out.add(text.joinToString("\n")); return out.map { if (it is String) it.trim('\n') else it }.filter { it !is String || it.isNotBlank() } }

    class Part(val name: String, val got: Double, val of: Double, val why: String)
    class Fix(val what: String, val where: String, val how: String)
    /** What an examiner says about an assignment. */
    class Review(val got: Double, val of: Double, val parts: List<Part>, val good: List<String>, val fixes: List<Fix>, val missing: List<String>, val wrong: List<Pair<String, String>>, val tip: String)
    fun review(t: String): Review? { val mark = Regex("(\\d+(?:\\.\\d+)?)\\s*/\\s*(\\d+(?:\\.\\d+)?)")
        fun all(k: String) = Regex("(?im)^\\W*$k\\W*:\\s*(.+)$").findAll(t).map { it.groupValues[1].replace("**", "").trim() }.filter { it.isNotEmpty() && !it.equals("none", true) }.toList()
        fun cut(s: String) = s.split('|').map { it.trim().trim('"', '“', '”') }
        val parts = all("PART").mapNotNull { s -> val f = cut(s); val i = f.indexOfFirst { mark.matches(it) }; if (i < 1) null else mark.find(f[i])!!.let { m -> Part(f[0], m.groupValues[1].toDouble(), m.groupValues[2].toDouble(), f.drop(i + 1).joinToString(" ")) } }
        val s = all("SCORE").firstNotNullOfOrNull { mark.find(it) }?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
        // The parts are the real marks: a sum that doesn't fit is made anew.
        val (got, of) = if (parts.size > 1) parts.sumOf { it.got } to parts.sumOf { it.of } else s ?: return null; if (of <= 0) return null
        return Review(got.coerceIn(0.0, of), of, parts, all("GOOD"), all("FIX").map { cut(it).let { f -> Fix(f[0], if (f.size > 2 && !f[1].startsWith("[")) f[1] else "", if (f.size > 1) f.last() else "") } }, all("MISSING"), all("WRONG").map { cut(it).let { f -> f[0] to f.drop(1).joinToString(" ") } }, all("TIP").firstOrNull() ?: "") }

    // ---- office files

    private fun String.plain() = replace(Regex("<[^>]+>"), "").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().let { n -> if (n in 1..0xFFFF) n.toChar().toString() else "" } }.replace("&amp;", "&")
    /** The text of a Word, PowerPoint or Excel file, tables with | between the cells; null if it is none of them. */
    fun office(s: InputStream): String? { val parts = HashMap<String, String>(); var size = 0L
        ZipInputStream(s).use { z -> while (true) { val e = z.nextEntry ?: break; if (Regex("word/(document|footnotes)\\.xml|ppt/(slides/slide|notesSlides/notesSlide)\\d+\\.xml|xl/(sharedStrings|workbook)\\.xml|xl/worksheets/sheet\\d+\\.xml").matches(e.name)) { val b = z.readBytes(); size += b.size; if (size > 60_000_000) break; parts[e.name] = b.toString(Charsets.UTF_8) } } }
        fun lines(x: String) = x.replace(Regex("<w:p[ >](?=(?:(?!</w:p>).)*</w:p>\\s*</w:tc>)", RegexOption.DOT_MATCHES_ALL), "<x ").replace(Regex("</w:p>\\s*</w:tc>\\s*(?=<w:tc[ >])"), " | ").replace(Regex("<w:tab/>|<a:tab/>"), " ").replace(Regex("<(w|a):br[^>]*/>"), "\n").replace(Regex("</(w|a):p>"), "\n").plain().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        parts["word/document.xml"]?.let { return lines(it) + (parts["word/footnotes.xml"]?.let { f -> lines(f).let { n -> if (n.isEmpty()) "" else "\nFOOTNOTES\n$n" } } ?: "") }
        fun num(n: String) = Regex("(\\d+)\\.xml$").find(n)!!.groupValues[1].toInt()
        val slides = parts.keys.filter { it.startsWith("ppt/slides/") }.sortedBy(::num); if (slides.isNotEmpty()) return slides.joinToString("\n\n") { "SLIDE ${num(it)}\n" + lines(parts.getValue(it).replace(Regex("</a:p>\\s*</a:txBody>\\s*<a:tcPr[^>]*/?>|</a:tc>"), " | ")) }
        val sheets = parts.keys.filter { it.startsWith("xl/worksheets/") }.sortedBy(::num); if (sheets.isEmpty()) return null
        val words = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(parts["xl/sharedStrings.xml"] ?: "").map { it.groupValues[1].plain() }.toList(); val names = Regex("<sheet [^>]*name=\"([^\"]*)\"").findAll(parts["xl/workbook.xml"] ?: "").map { it.groupValues[1].plain() }.toList()
        return sheets.withIndex().joinToString("\n\n") { (k, n) -> "SHEET ${names.getOrElse(k) { "${k + 1}" }}\n" + Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(parts.getValue(n)).mapNotNull { r ->
            Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL).findAll(r.groupValues[1]).mapNotNull { c -> val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(c.groupValues[2])?.groupValues?.get(1)?.plain() ?: Regex("<is>(.*?)</is>", RegexOption.DOT_MATCHES_ALL).find(c.groupValues[2])?.groupValues?.get(1)?.plain() ?: return@mapNotNull null
                val f = Regex("<f[^>]*>(.*?)</f>", RegexOption.DOT_MATCHES_ALL).find(c.groupValues[2])?.groupValues?.get(1)?.plain(); val at = Regex("r=\"([A-Z]+\\d+)\"").find(c.groupValues[1])?.groupValues?.get(1) ?: ""; at + ": " + (if ("t=\"s\"" in c.groupValues[1]) words.getOrElse(v.toIntOrNull() ?: -1) { "" } else v) + if (f != null) " (=$f)" else "" }.joinToString(" | ").ifEmpty { null } }.joinToString("\n") } }
}
