package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Quiz
import java.util.UUID
import kotlin.math.max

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

    /** The notes of [topics]. Every source gets a short name of its own, so an answer can't point to a page that isn't there. */
    private fun notes(topics: Collection<Topic>, most: Int): Pair<String, Map<String, String>> { val names = LinkedHashMap<String, String>(); fun name(l: String) = names.getOrPut(l) { "p${names.size + 1}" }
        val t = topics.groupBy { it.ses }.map { (s, l) -> "SESSION ${s.n}: ${s.title}\n" + l.joinToString("\n") { t -> t.rows.joinToString("\n") { (r, f) -> Lesson.write(r.line).substringAfter(" | ") + if (r.from.any { it.own } && f.isEmpty()) " {+}" else if (f.isEmpty()) "" else f.joinToString(", ", " {", "}") { name(it) } }.take(most) } }.joinToString("\n\n")
        return t to names.entries.associate { it.value to it.key } }
    private fun place(a: Quiz.Ask, topics: Collection<Topic>, back: Map<String, String>): Quiz.Ask { val near = topics.filter { it.ses.n == a.ses }.ifEmpty { topics.toList() }; val t = Quiz.topic(a.topic, near.map { it.name }).let { n -> near.find { it.name == n } } ?: near.first()
        return a.at(t.ses.n, t.name, a.from.mapNotNull { back["p${it.page}"] }.distinct().take(3)) }
    private fun proved(app: Context, l: List<Quiz.Ask>, notes: String, exam: Boolean = false): List<Quiz.Ask> {
        // Somebody else answers them without seeing the key. What he gets differently is thrown away.
        val test = l.mapIndexed { n, a -> "${n + 1}. ${a.q}" + if (a.kind == Quiz.Kind.MCQ) a.choices().first.mapIndexed { k, c -> "\n${'A' + k}) $c" }.joinToString("") else if (a.kind == Quiz.Kind.SUM) "\n(a number)" else "\n(written; model answer: ${a.right})" }.joinToString("\n\n")
        fun ask(tool: Boolean) = Ai.talk(app, prompt(app, "check.txt") + (if (exam) "\n\nThis is an exam. Its written questions may bring their own case and ask him to apply, judge and recommend beyond the notes; that is no reason for BAD." else "") + "\n\nTHE QUESTIONS\n$test\n\nTHE NOTES\n$notes", care = true, tool = tool).text
        var said = Quiz.checked(ask(l.any { it.kind == Quiz.Kind.SUM || Regex("\\d.*\\d").containsMatchIn(it.right) }))
        // With a program to run it sometimes forgets to write its answers down.
        if (said.size * 2 < l.size) said = Quiz.checked(ask(false))
        return l.filterIndexed { n, a -> (Quiz.agrees(a, said[n + 1]) || exam && a.kind == Quiz.Kind.WRITE && Regex("(?i)^BAD.*\\b(notes|support)").containsMatchIn(said[n + 1] ?: "")).also { if (!it) Log.i("AI", "quiz drops: ${a.q.take(90)} | ${a.kind} ${a.right.take(40)} | ${said[n + 1]?.take(80)}") } } }

    /** What an exam should be like; 0 minutes or marks: as usual for it. [papers] are old ones, for their style. */
    class Exam(val title: String, val about: String, val ses: Set<Int>, val minutes: Int, val marks: Int, val open: Boolean, val papers: List<Store.Guide>)
    fun exam(app: Context, store: Store, note: String, e: Exam): Pair<com.aakash.infinitenotes.core.Exam.Head, List<Quiz.Ask>> {
        val asked = store.asked(note); val all = topics(store, note, asked).filter { it.ses.n in e.ses }; if (all.isEmpty()) throw Trouble("No notes to ask about yet")
        val (notes, back) = notes(all, max(1500, 170_000 / all.size)); val b = StringBuilder(prompt(app, "exam.txt")).append("\n\nTHE EXAM\n${e.title}"); if (e.about.isNotEmpty()) b.append("\nFrom the course outline: ${e.about}")
        b.append("\nTime: ").append(if (e.minutes > 0) "${e.minutes} minutes" else if (e.papers.isNotEmpty()) "as in the old papers" else "as usual").append("\nMarks: ").append(if (e.marks > 0) "${e.marks}" else if (e.papers.isNotEmpty()) "as in the old papers" else "40").append(if (e.open) "\nOpen book: nothing that can be copied out of the notes" else "\nClosed book")
        b.append("\nHe answers by hand on paper, with a calculator; no computer.")
        if (e.papers.isNotEmpty()) b.append("\n\nOLD PAPERS, for their style only\n").append(e.papers.joinToString("\n\n") { "PAPER \"${it.name}\"\n${it.text.take(60_000 / e.papers.size)}" }) else b.append("\n\nThere are no old papers.")
        val told = asked.map { it.ask }.filter { it.kind == Quiz.Kind.WRITE }.takeLast(30); if (told.isNotEmpty()) b.append("\n\nASKED BEFORE, don't repeat\n").append(told.joinToString("\n") { "- " + it.q.replace('\n', ' ').take(160) })
        b.append("\n\nTOPICS\n").append(all.joinToString("\n") { "session ${it.ses.n} | ${it.name}" + if (it.tone == Quiz.Tone.WEAK) " | he is weak here" else "" }).append("\n\nTHE NOTES\n").append(notes)
        fun write(more: String) = Ai.talk(app, b.toString() + more, hard = true, brisk = true).text
        fun read(t: String) = Quiz.read(t) { UUID.randomUUID().toString() }.map { place(it, all, back) }
        var t = write(""); var l = read(t); if (l.isEmpty()) { Log.i("AI", "no exam in: ${t.take(400)}"); t = write(""); l = read(t) }; if (l.isEmpty()) throw Trouble("The exam couldn't be written. Try again"); val head = com.aakash.infinitenotes.core.Exam.head(t)
        val good = proved(app, l, notes, true).toMutableList(); val bad = l.filter { x -> good.none { it === x } }; Log.i("AI", "exam: ${l.size} questions, ${l.sumOf { it.marks }} marks, ${bad.size} thrown out")
        // What was thrown out is written again once, with the same marks.
        if (bad.isNotEmpty()) good += runCatching { val n = read(write("\n\nThe rest of this exam is written already. Write only these ${bad.size} questions, without a heading, new ones with other content:\n" + bad.joinToString("\n") { "${it.marks} marks, ${it.kind.name.lowercase()}, about ${it.topic}" } + "\n\nAlready in the exam:\n" + good.joinToString("\n") { "- " + it.q.take(200) })); proved(app, n, notes, true).take(bad.size) }.getOrDefault(emptyList())
        if (good.isEmpty()) throw Trouble("No good questions came out. Try again")
        val order = l.map { it.id }; val out = good.sortedBy { order.indexOf(it.id).let { i -> if (i < 0) 999 else i } }; for (a in out) store.putAsk(note, a); return head to out }

    /** What an examiner would say about an assignment before it is handed in, in his own words: read it with core Exam.review. */
    fun assess(app: Context, store: Store, note: String, task: String, scheme: String, work: String): String { val (notes, _) = notes(topics(store, note, emptyList()), 2500)
        val t = Ai.talk(app, prompt(app, "assess.txt") + "\n\nTHE TASK\n" + task.ifEmpty { "Not given. Judge it as an assignment of this course." }.take(40_000) + (if (scheme.isNotEmpty()) "\n\nTHE MARKING SCHEME\n" + scheme.take(20_000) else "") + "\n\nHIS WORK\n" + work.take(150_000) + "\n\nNOTES OF THE COURSE\n" + notes.take(90_000), hard = true, brisk = true).text
        if (com.aakash.infinitenotes.core.Exam.review(t) == null) { Log.i("AI", "no review in: ${t.take(300)}"); throw Trouble("The work couldn't be checked. Try again") }; return t }

    private fun batch(app: Context, store: Store, note: String, share: Map<Topic, Int>, want: Want, told: List<Quiz.Ask>, first: Int, stop: () -> Boolean): List<Quiz.Ask> {
        val (notes, back) = notes(share.keys, 24_000)
        val b = StringBuilder(prompt(app, "quiz.txt")).append("\n\nWHAT TO ASK\n").append(share.entries.joinToString("\n") { (t, n) -> "session ${t.ses.n} | ${t.name} | $n" })
        b.append("\nTypes: ").append(when (want.kind) { Quiz.Kind.MCQ -> "only mcq"; Quiz.Kind.SUM -> "only sum, each with new numbers"; Quiz.Kind.WRITE -> "only write, with a line \"marks: 5\" or \"marks: 10\" after the level"; null -> "mcq, and sum for topics that are about calculating" })
        b.append("\nLevel: ").append(when (want.level) { 1 -> "only 1"; 2 -> "only 2"; 3 -> "only 3"; else -> "mixed" })
        val old = told.filter { a -> share.keys.any { it.ses.n == a.ses && it.name == a.topic } }.takeLast(40); if (old.isNotEmpty()) b.append("\n\nASKED BEFORE, don't repeat or reword\n").append(old.joinToString("\n") { "- " + it.q.take(160) })
        b.append("\n\nTHE NOTES\n").append(notes)
        val l = Quiz.read(Ai.talk(app, b.toString(), hard = true, brisk = true, most = if (told.size == first) 20_000 else 45_000).text) { UUID.randomUUID().toString() }.filter { if (want.kind == null) it.kind != Quiz.Kind.WRITE else it.kind == want.kind }.filter { a -> told.none { it.q.equals(a.q, true) } }.map { place(it, share.keys, back) }
        if (l.isEmpty() || stop()) return emptyList()
        val good = proved(app, l, notes)
        for (a in good) store.putAsk(note, a); return good }

    /** Marks a written answer, typed or as a picture of handwriting. */
    fun mark(app: Context, a: Quiz.Ask, typed: String, pics: List<Bitmap>, patient: Boolean = false): String { val p = prompt(app, "mark.txt") + "\n\nQUESTION (${a.marks} marks)\n${a.q}\n\nPOINTS\n" + a.points.joinToString("\n") { "- $it" } + "\n\nMODEL ANSWER\n${a.right}\n\nHIS ANSWER\n" + (if (pics.isNotEmpty()) "See the ${if (pics.size == 1) "picture" else "${pics.size} pictures, in order"}." else typed.take(8000))
        return Ai.talk(app, p, pics, hard = true, brisk = true, most = if (patient) 145_000 else 35_000).text.takeIf { Quiz.mark(it, a.marks) != null } ?: throw Trouble("The answer couldn't be marked. Try again") }

    /** A question explained from the ground up, for somebody who still doesn't see it. */
    fun explain(app: Context, a: Quiz.Ask, his: String): String = Ai.talk(app, "A student got stuck on this question. Explain it to him simply, in at most 120 words: first the idea behind it with a small everyday example, then why the right answer follows" + (if (his.isNotEmpty()) ", and what was wrong about his own" else "") + ". Plain sentences, no headings, no lists, no markdown; formulas in LaTeX between \\( and \\). No greeting.\n\nQUESTION\n${a.q}\n\nRIGHT\n${a.right}\n\nWHY\n${a.why}" + if (his.isNotEmpty()) "\n\nHIS ANSWER\n$his" else "", care = true).text.replace("**", "").trim()
}
