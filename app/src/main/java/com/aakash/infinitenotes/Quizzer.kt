package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Quiz
import java.util.UUID

/** Makes questions from the AI notes of a course, has each one answered a second time before it is used, and marks written answers. */
object Quizzer {
    /** One topic of a session: its notes, and how the answers about it went. */
    class Topic(val ses: Store.Ses, val name: String, val rows: List<Pair<Book.Row, List<String>>>, val level: Double?) { val tone get() = Quiz.tone(level) }
    /** What a quiz should be like. [topic] narrows it to one; [kind] null mixes choices and numbers; [level] 0 mixes. */
    class Want(val ses: Set<Int>, val topic: String? = null, val count: Int = 5, val kind: Quiz.Kind? = null, val level: Int = 0)

    /** The course as it stands: every topic that has notes. */
    fun topics(store: Store, note: String, asked: List<Store.Asked> = store.asked(note)): List<Topic> {
        val sheets = store.sheets(note).associateBy { it.number }; val talks by lazy { store.talks(note).map { it.first.id } }; val scores = asked.filter { it.scores.isNotEmpty() }.sortedBy { it.last }.groupBy { it.ask.ses to it.ask.topic }
        return store.sessionsNow(note).filter { it.n > 0 && it.text.isNotEmpty() }.flatMap { s -> val known = s.links.values.toSet()
            val rows = Book.sourced(s.text) { f -> if (f.page > 0) sheets[f.page]?.id?.takeIf { "p:$it" in known } else talks.getOrNull(f.talk - 1) }
            val out = LinkedHashMap<String, ArrayList<Pair<Book.Row, List<String>>>>(); var at = s.title
            for (r in rows) { if (r.first.line.kind == Lesson.Kind.TOPIC) at = r.first.line.text; out.getOrPut(at) { ArrayList() }.add(r) }
            out.filter { it.value.size > 2 }.ifEmpty { out }.map { (n, l) -> Topic(s, n, l, Quiz.level(scores[s.n to n]?.flatMap { it.scores } ?: emptyList())) } } }

    private fun prompt(app: Context, name: String) = app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    /** Which topics get how many questions: weak ones most, those that sit well least. */
    fun share(l: List<Topic>, count: Int): Map<Topic, Int> { if (l.isEmpty()) return emptyMap(); val out = LinkedHashMap<Topic, Int>(); val r = java.util.Random()
        val need = l.associateWith { when (it.tone) { Quiz.Tone.WEAK -> 3.0; Quiz.Tone.NEW -> 2.0; Quiz.Tone.FAIR -> 2.0; Quiz.Tone.GOOD -> 1.0 } + r.nextDouble() * .9 }
        repeat(count) { val t = l.maxByOrNull { need.getValue(it) / ((out[it] ?: 0) * 1.6 + 1) }!!; out.merge(t, 1, Int::plus) }; return out }

    /** Makes questions until there are enough, handing them over as they come. Runs on the thread that calls it. */
    fun make(app: Context, store: Store, note: String, want: Want, stop: () -> Boolean, got: (List<Quiz.Ask>) -> Unit) {
        val asked = store.asked(note); val all = topics(store, note, asked).filter { it.ses.n in want.ses && (want.topic == null || it.name == want.topic) }; if (all.isEmpty()) throw Trouble("No notes to ask about yet")
        fun fits(a: Quiz.Ask) = a.ses in want.ses && (want.topic == null || a.topic == want.topic) && (if (want.kind == null) a.kind != Quiz.Kind.WRITE else a.kind == want.kind) && (want.level == 0 || a.level == want.level)
        // Questions that were made but never seen come first: they are there at once.
        val ready = asked.filter { it.scores.isEmpty() && fits(it.ask) && all.any { t -> t.ses.n == it.ask.ses && t.name == it.ask.topic } }.map { it.ask }.shuffled().take(want.count); if (ready.isNotEmpty()) got(ready)
        var left = want.count - ready.size; val told = asked.map { it.ask }.toMutableList(); val first = told.size; var tries = 0
        while (left > 0 && !stop() && tries++ < want.count / 10 + 3) { val n = left.coerceAtMost(if (want.kind == Quiz.Kind.WRITE) 6 else 10); val began = System.currentTimeMillis()
            val made = batch(app, store, note, share(all, n + if (n > 4) 1 else 0), want, told, first, stop).take(left); told += made; left -= made.size; Log.i("AI", "quiz: ${made.size} of $n questions in ${(System.currentTimeMillis() - began) / 1000} s")
            if (made.isNotEmpty() && !stop()) got(made) }
        if (left == want.count) throw Trouble("No good questions came out. Try again") }

    private fun batch(app: Context, store: Store, note: String, share: Map<Topic, Int>, want: Want, told: List<Quiz.Ask>, first: Int, stop: () -> Boolean): List<Quiz.Ask> {
        // Every source gets a short name of its own, so an answer can't point to a page that isn't there.
        val names = LinkedHashMap<String, String>(); fun name(l: String) = names.getOrPut(l) { "p${names.size + 1}" }
        val notes = share.keys.groupBy { it.ses }.map { (s, l) -> "SESSION ${s.n}: ${s.title}\n" + l.joinToString("\n") { t -> t.rows.joinToString("\n") { (r, f) -> Lesson.write(r.line).substringAfter(" | ") + if (r.from.any { it.own } && f.isEmpty()) " {+}" else if (f.isEmpty()) "" else f.joinToString(", ", " {", "}") { name(it) } }.take(24_000) } }.joinToString("\n\n")
        val b = StringBuilder(prompt(app, "quiz.txt")).append("\n\nWHAT TO ASK\n").append(share.entries.joinToString("\n") { (t, n) -> "session ${t.ses.n} | ${t.name} | $n" })
        b.append("\nTypes: ").append(when (want.kind) { Quiz.Kind.MCQ -> "only mcq"; Quiz.Kind.SUM -> "only sum, each with new numbers"; Quiz.Kind.WRITE -> "only write, with a line \"marks: 5\" or \"marks: 10\" after the level"; null -> "mcq, and sum for topics that are about calculating" })
        b.append("\nLevel: ").append(when (want.level) { 1 -> "only 1"; 2 -> "only 2"; 3 -> "only 3"; else -> "mixed" })
        val old = told.filter { a -> share.keys.any { it.ses.n == a.ses && it.name == a.topic } }.takeLast(40); if (old.isNotEmpty()) b.append("\n\nASKED BEFORE, don't repeat or reword\n").append(old.joinToString("\n") { "- " + it.q.take(160) })
        b.append("\n\nTHE NOTES\n").append(notes)
        val back = names.entries.associate { it.value to it.key }; val topics = share.keys
        val l = Quiz.read(Ai.talk(app, b.toString(), hard = true, brisk = true, most = if (told.size == first) 20_000 else 45_000).text) { UUID.randomUUID().toString() }.filter { if (want.kind == null) it.kind != Quiz.Kind.WRITE else it.kind == want.kind }.filter { a -> told.none { it.q.equals(a.q, true) } }.map { a ->
            val near = topics.filter { it.ses.n == a.ses }.ifEmpty { topics.toList() }; val t = Quiz.topic(a.topic, near.map { it.name }).let { n -> near.find { it.name == n } } ?: near.first()
            a.at(t.ses.n, t.name, a.from.mapNotNull { back["p${it.page}"] }.distinct().take(3)) }
        if (l.isEmpty() || stop()) return emptyList()
        // Somebody else answers them without seeing the key. What he gets differently is thrown away.
        val test = l.mapIndexed { n, a -> "${n + 1}. ${a.q}" + if (a.kind == Quiz.Kind.MCQ) a.choices().first.mapIndexed { k, c -> "\n${'A' + k}) $c" }.joinToString("") else if (a.kind == Quiz.Kind.SUM) "\n(a number)" else "\n(written)" }.joinToString("\n\n")
        fun ask(tool: Boolean) = Ai.talk(app, prompt(app, "check.txt") + "\n\nTHE QUESTIONS\n$test\n\nTHE NOTES\n$notes", care = true, tool = tool).text
        var said = Quiz.checked(ask(l.any { it.kind == Quiz.Kind.SUM || Regex("\\d.*\\d").containsMatchIn(it.right) }))
        // With a program to run it sometimes forgets to write its answers down.
        if (said.size * 2 < l.size) said = Quiz.checked(ask(false))
        val good = l.filterIndexed { n, a -> Quiz.agrees(a, said[n + 1]).also { if (!it) Log.i("AI", "quiz drops: ${a.q.take(90)} | ${a.kind} ${a.right.take(40)} | ${said[n + 1]?.take(80)}") } }
        for (a in good) store.putAsk(note, a); return good }

    /** Marks a written answer, typed or as a picture of handwriting. */
    fun mark(app: Context, a: Quiz.Ask, typed: String, pic: Bitmap?): Quiz.Mark { val p = prompt(app, "mark.txt") + "\n\nQUESTION (${a.marks} marks)\n${a.q}\n\nPOINTS\n" + a.points.joinToString("\n") { "- $it" } + "\n\nMODEL ANSWER\n${a.right}\n\nHIS ANSWER\n" + (if (pic != null) "See the picture." else typed.take(8000))
        return Quiz.mark(Ai.talk(app, p, listOfNotNull(pic), hard = true, brisk = true, most = 35_000).text, a.marks) ?: throw Trouble("The answer couldn't be marked. Try again") }

    /** A question explained from the ground up, for somebody who still doesn't see it. */
    fun explain(app: Context, a: Quiz.Ask, his: String): String = Ai.talk(app, "A student got stuck on this question. Explain it to him simply, in at most 120 words: first the idea behind it with a small everyday example, then why the right answer follows" + (if (his.isNotEmpty()) ", and what was wrong about his own" else "") + ". Plain sentences, no headings, no lists, no markdown; formulas in LaTeX between \\( and \\). No greeting.\n\nQUESTION\n${a.q}\n\nRIGHT\n${a.right}\n\nWHY\n${a.why}" + if (his.isNotEmpty()) "\n\nHIS ANSWER\n$his" else "", care = true).text.replace("**", "").trim()
}
