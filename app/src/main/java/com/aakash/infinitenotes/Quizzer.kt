package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aakash.infinitenotes.core.Big
import com.aakash.infinitenotes.core.Book
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Quiz
import com.aakash.infinitenotes.core.Fsrs
import com.aakash.infinitenotes.core.Recall
import com.aakash.infinitenotes.core.Scope
import java.util.UUID
import kotlin.math.max

/** Makes questions from the AI notes of a course, has each one answered a second time before it is used, and marks written answers. */
object Quizzer {
    /** One topic of a session: its notes, and how the answers about it went. */
    class Topic(val ses: Store.Ses, val name: String, val rows: List<Pair<Book.Row, List<String>>>, val level: Double?, val narrow: Boolean = false) { val tone get() = Quiz.tone(level)
        /** The smaller topics in it, and which one each line belongs to. */
        private val of: List<String> = rows.let { var at = ""; it.map { (r, _) -> if (r.line.kind == Lesson.Kind.PART) at = r.line.text; at } }
        val parts = of.distinct().filter { it.isNotEmpty() }.let { if (it.size > 1) it else emptyList() }
        val entry get() = Scope.Entry(ses.n, name, parts)
        fun within(s: Scope): Topic? = if (!s.has(ses.n, name)) null else if (parts.all { s.has(ses.n, name, it) }) this else rows.filterIndexed { n, _ -> s.has(ses.n, name, of[n]) }.let { if (it.size < 2) null else Topic(ses, name, it, level, true) } }
    /** What a quiz should be like. [kind] null mixes choices and numbers; [level] 0 mixes. [focus]: a mistake in his thinking that every question is about. [wide]: one question on each topic, untested ones first. */
    class Want(val scope: Scope, val count: Int = 5, val kind: Quiz.Kind? = null, val level: Int = 0, val focus: String = "", val wide: Boolean = false)

    /** The course as it stands: every topic that has notes. */
    fun topics(store: Store, note: String, asked: List<Store.Asked> = store.asked(note)): List<Topic> {
        val sheets = store.sheets(note).associateBy { it.number }; val talks by lazy { store.talks(note).map { it.first.id } }; val signs = store.signs(note)
        class Ev(val ses: Int, val topic: String, val at: Long, val score: Double, val weight: Double)
        // Everything that says how well a topic sits, in the order it happened. An exam answer weighs most, a covered word least.
        val said = (asked.flatMap { a -> a.scores.mapIndexed { k, x -> Ev(a.ask.ses, a.ask.topic, a.times.getOrElse(k) { a.last }, x, if (a.ask.kind == Quiz.Kind.WRITE) (if (a.ask.marks > 5) 3.0 else 2.0) else 1.0) } } + signs.map { Ev(it.ses, it.topic, it.at, it.score, it.weight) }).sortedBy { it.at }.groupBy { it.ses }
        return store.sessionsNow(note).filter { it.n > 0 && it.text.isNotEmpty() }.flatMap { s -> val known = s.links.values.toSet()
            val rows = Book.sourced(s.text) { f -> if (f.page > 0) sheets[f.page]?.id?.takeIf { "p:$it" in known } else talks.getOrNull(f.talk - 1) }
            val out = LinkedHashMap<String, ArrayList<Pair<Book.Row, List<String>>>>(); var at = s.title
            for (r in rows) { if (r.first.line.kind == Lesson.Kind.TOPIC) at = r.first.line.text; out.getOrPut(at) { ArrayList() }.add(r) }
            val good = out.filter { it.value.size > 2 }.ifEmpty { out }; val names = good.keys.toList()
            // Notes that were written again may have other headings: what was said about the old ones goes to the nearest.
            val by = said[s.n]?.groupBy { Quiz.topic(it.topic, names) } ?: emptyMap()
            good.map { (n, l) -> Topic(s, n, l, Quiz.weighed(by[n]?.map { it.score to it.weight } ?: emptyList())) } } }

    private fun prompt(app: Context, name: String) = app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    /** Which topics get how many questions: weak ones most, those that sit well least. */
    fun share(l: List<Topic>, count: Int): Map<Topic, Int> { if (l.isEmpty()) return emptyMap(); val out = LinkedHashMap<Topic, Int>(); val r = java.util.Random()
        val need = l.associateWith { when (it.tone) { Quiz.Tone.WEAK -> 3.0; Quiz.Tone.NEW -> 2.0; Quiz.Tone.FAIR -> 2.0; Quiz.Tone.GOOD -> 1.0 } + r.nextDouble() * .9 }
        repeat(count) { val t = l.maxByOrNull { need.getValue(it) / ((out[it] ?: 0) * 1.6 + 1) }!!; out.merge(t, 1, Int::plus) }; return out }

    /** Makes questions until there are enough, handing them over as they come. Runs on the thread that calls it. */
    fun make(app: Context, store: Store, note: String, want: Want, stop: () -> Boolean, got: (List<Quiz.Ask>) -> Unit) {
        val asked = store.asked(note); val all = topics(store, note, asked).mapNotNull { it.within(want.scope) }; if (all.isEmpty()) throw Trouble("No notes to ask about yet")
        fun fits(a: Quiz.Ask) = want.focus.isEmpty() && all.any { !it.narrow && it.ses.n == a.ses && it.name == a.topic } && (if (want.kind == null) a.kind != Quiz.Kind.WRITE else a.kind == want.kind) && (want.level == 0 || a.level == want.level)
        // Questions that were made but never seen come first: they are there at once.
        val ready = asked.filter { it.scores.isEmpty() && fits(it.ask) }.map { it.ask }.shuffled().let { l -> if (want.wide) l.distinctBy { it.ses to it.topic } else l }.take(want.count); if (ready.isNotEmpty()) got(ready)
        val wide = all.filter { t -> ready.none { it.ses == t.ses.n && it.topic == t.name } }.shuffled().sortedBy { when (it.tone) { Quiz.Tone.NEW -> 0; Quiz.Tone.WEAK -> 1; Quiz.Tone.FAIR -> 2; else -> 3 } }.take(want.count - ready.size).toMutableList()
        var left = want.count - ready.size; val told = asked.map { it.ask }.toMutableList(); val first = told.size; var tries = 0
        while (left > 0 && !stop() && tries++ < want.count / 10 + 3) { val n = left.coerceAtMost(if (want.kind == Quiz.Kind.WRITE) 6 else 10); val began = System.currentTimeMillis()
            val made = batch(app, store, note, if (want.wide) wide.take(n).associateWith { 1 }.ifEmpty { break } else share(all, n + if (n > 4) 1 else 0), want, told, first, stop).take(left); told += made; left -= made.size; if (want.wide) { val n0 = wide.take(n); wide.removeAll(n0); left = minOf(left, wide.size) }; Log.i("AI", "quiz: ${made.size} of $n questions in ${(System.currentTimeMillis() - began) / 1000} s")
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
    class Exam(val title: String, val about: String, val scope: Scope, val minutes: Int, val marks: Int, val open: Boolean, val papers: List<Store.Guide>)
    fun exam(app: Context, store: Store, note: String, e: Exam): Pair<com.aakash.infinitenotes.core.Exam.Head, List<Quiz.Ask>> {
        val asked = store.asked(note); val all = topics(store, note, asked).mapNotNull { it.within(e.scope) }; if (all.isEmpty()) throw Trouble("No notes to ask about yet")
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
        if (want.focus.isNotEmpty()) b.append("\nHE HAS THIS WEAK SPOT: ${want.focus}\nEvery question must show whether he has got over it, each from another side: another example, the other way round, a case where it matters. For mcq one wrong choice is what somebody with this weak spot would say. Don't give the answer away.")
        b.append("\nLevel: ").append(when (want.level) { 1 -> "only 1"; 2 -> "only 2"; 3 -> "only 3"; else -> "mixed" })
        val old = told.filter { a -> share.keys.any { it.ses.n == a.ses && it.name == a.topic } }.takeLast(40); if (old.isNotEmpty()) b.append("\n\nASKED BEFORE, don't repeat or reword\n").append(old.joinToString("\n") { "- " + it.q.take(160) })
        b.append("\n\nTHE NOTES\n").append(notes)
        val l = Quiz.read(Ai.talk(app, b.toString(), hard = true, brisk = true, most = if (told.size == first) 20_000 else 45_000).text) { UUID.randomUUID().toString() }.filter { if (want.kind == null) it.kind != Quiz.Kind.WRITE else it.kind == want.kind }.filter { a -> told.none { it.q.equals(a.q, true) } }.map { place(it, share.keys, back) }
        if (l.isEmpty() || stop()) return emptyList()
        val good = proved(app, l, notes)
        for (a in good) store.putAsk(note, a); return good }

    /** Marks a written answer, typed or as a picture of handwriting. */
    fun mark(app: Context, a: Quiz.Ask, typed: String, pics: List<Bitmap>, patient: Boolean = false): String { val p = if (told(a)) prompt(app, "tell.txt") + "\n\nTHE TOPIC\n${a.topic}\n\nHE WAS ASKED (${a.marks} marks)\n${a.q}\n\nTHE NOTES\n${a.right}\n\nWHAT HE SAID\n" + (if (typed.isNotBlank()) typed.take(9000) + "\n" else "") + (if (pics.isNotEmpty()) "See the pictures." else "") else prompt(app, "mark.txt") + "\n\nQUESTION (${a.marks} marks)\n${a.q}\n\nPOINTS\n" + a.points.joinToString("\n") { "- $it" } + "\n\nMODEL ANSWER\n${a.right}\n\nHIS ANSWER\n" + (if (pics.isNotEmpty()) "See the ${if (pics.size == 1) "picture" else "${pics.size} pictures, in order"}." else typed.take(8000))
        return Ai.talk(app, p, pics, hard = true, brisk = true, most = if (patient) 145_000 else 35_000).text.takeIf { Quiz.mark(it, a.marks) != null } ?: throw Trouble("The answer couldn't be marked. Try again") }

    /** A question explained from the ground up, for somebody who still doesn't see it. */
    fun explain(app: Context, a: Quiz.Ask, his: String): String = Ai.talk(app, "A student got stuck on this question. Explain it to him simply, in at most 120 words: first the idea behind it with a small everyday example, then why the right answer follows" + (if (his.isNotEmpty()) ", and what was wrong about his own" else "") + ". Plain sentences, no headings, no lists, no markdown; formulas in LaTeX between \\( and \\). No greeting.\n\nQUESTION\n${a.q}\n\nRIGHT\n${a.right}\n\nWHY\n${a.why}" + if (his.isNotEmpty()) "\n\nHIS ANSWER\n$his" else "", care = true).text.replace("**", "").trim()

    // ---- weak spots

    /** What he got wrong and has not set right since, the newest last. */
    fun misses(store: Store, note: String): List<Pair<Long, String>> { val fixed = store.spots(note).filter { it.fixed }; fun over(ses: Int, topic: String, at: Long) = fixed.any { it.ses == ses && it.topic == topic && it.made > at }
        val a = store.asked(note).filter { it.scores.isNotEmpty() && it.scores.last() < .7 && !over(it.ask.ses, it.ask.topic, it.last) }.map { x -> val k = x.ask; x.last to "session ${k.ses} | ${k.topic}\nasked: ${k.q.take(500)}\nhe said: ${x.his.ifEmpty { "(not recorded)" }.take(500)}\nright: ${if (k.kind == Quiz.Kind.WRITE) k.points.joinToString("; ").take(500) else k.right}" }
        // Of cards and covered words only the last result counts.
        val b = store.signs(note).filter { it.about.isNotEmpty() }.groupBy { Triple(it.ses, it.topic, it.about) }.values.map { it.last() }.filter { it.score < .5 && !over(it.ses, it.topic, it.at) }.map { it.at to "session ${it.ses} | ${it.topic}\nforgot: ${it.about.take(300)}" }
        return (a + b).sortedBy { it.first }.takeLast(45) }
    private fun weakSum(l: List<Pair<Long, String>>) = Book.sum(l.map { it.second })
    /** Whether something happened since the weak spots were last looked for. */
    fun weakStale(app: Context, note: String, l: List<Pair<Long, String>>) = l.isNotEmpty() && app.getSharedPreferences("weak", Context.MODE_PRIVATE).getString(note, "") != weakSum(l)
    /** Finds the mistakes in his thinking behind what he got wrong. */
    fun diagnose(app: Context, store: Store, note: String) { val l = misses(store, note); val all = topics(store, note); if (l.isEmpty()) return
        val near = all.filter { t -> l.any { it.second.startsWith("session ${t.ses.n} | ${t.name}\n") } }.ifEmpty { all }; val (notes, _) = notes(near, 4000)
        val t = Ai.talk(app, prompt(app, "weak.txt") + "\n\nTOPICS\n" + near.joinToString("\n") { "session ${it.ses.n} | ${it.name}" } + "\n\nHIS MISTAKES\n" + l.joinToString("\n\n") { it.second } + "\n\nTHE NOTES\n" + notes.take(90_000), hard = true, brisk = true, most = 45_000).text
        val out = Recall.spots(t).map { s -> val k = all.filter { it.ses.n == s.ses }.ifEmpty { all }; val n = Quiz.topic(s.topic, k.map { it.name }).let { x -> k.find { it.name == x } } ?: k.first(); Store.Spot(UUID.randomUUID().toString(), n.ses.n, n.name, s.his, s.right, System.currentTimeMillis(), false) }
        Log.i("AI", "weak spots: ${out.size} from ${l.size} mistakes"); if (out.isEmpty()) throw Trouble("Nothing clear came out. Try again later"); store.putSpots(note, out); app.getSharedPreferences("weak", Context.MODE_PRIVATE).edit().putString(note, weakSum(l)).apply() }

    // ---- flashcards

    fun cards(app: Context, store: Store, note: String, scope: Scope, count: Int): Int { val all = topics(store, note).mapNotNull { it.within(scope) }; if (all.isEmpty()) throw Trouble("No notes to make cards from yet"); val had = store.cards(note); val n = had.groupingBy { it.ses to it.topic }.eachCount()
        // Topics with few cards for their length come first, then weak ones.
        val need = all.sortedBy { (n[it.ses.n to it.name] ?: 0) / it.rows.size.toDouble() - if (it.tone == Quiz.Tone.WEAK) .15 else 0.0 }.take(8); val share = share(need, count); val (notes, back) = notes(share.keys, 12_000)
        val old = had.filter { c -> share.keys.any { it.ses.n == c.ses && it.name == c.topic } }.takeLast(120)
        val t = Ai.talk(app, prompt(app, "cards.txt") + "\n\nHOW MANY\n" + share.entries.joinToString("\n") { (t, k) -> "session ${t.ses.n} | ${t.name} | $k" } + (if (old.isEmpty()) "" else "\n\nCARDS HE HAS\n" + old.joinToString("\n") { "- " + it.front.take(140) }) + "\n\nTHE NOTES\n" + notes, hard = true, brisk = true, most = 30_000).text
        val l = Recall.cards(t).filter { c -> had.none { it.front.equals(c.front, true) } }; for (c in l) { val k = share.keys.filter { it.ses.n == c.ses }.ifEmpty { share.keys.toList() }; val at = Quiz.topic(c.topic, k.map { it.name }).let { x -> k.find { it.name == x } } ?: k.first()
            store.putCard(note, Store.Card(UUID.randomUUID().toString(), at.ses.n, at.name, c.front, c.back, c.from.firstNotNullOfOrNull { back["p${it.page}"] } ?: "", Fsrs.State())) }
        Log.i("AI", "cards: ${l.size} of $count"); if (l.isEmpty()) throw Trouble("No cards came out. Try again"); return l.size }

    // ---- covering words

    class Veil(val item: String, val topic: String, val from: Int, val to: Int, val words: String)
    /** The words to cover on the pages of a session. They are chosen once and kept until the pages change. */
    fun veils(app: Context, store: Store, c: Store.Course, ses: Int): List<Veil> { val s = store.sessionsNow(c.note).find { it.n == ses } ?: return emptyList(); val order = s.pages.withIndex().associate { it.value to it.index }; val names = topics(store, c.note).filter { it.ses.n == ses }.map { it.name }.toSet(); val first = names.firstOrNull() ?: s.title
        val typed = store.part(c.ai, s.pages.toSet()).items.filter { it.typed && it.id in s.items && it.id !in s.links && !it.text.isNullOrBlank() && it.text != "AI" }.sortedWith(compareBy({ order[it.page] ?: 0 }, { it.y - Big.ZERO }, { it.x - Big.ZERO })); var at = first
        val lines = typed.map { if (it.text in names) at = it.text!!; it to at }.filter { (i, _) -> i.text!! !in names && i.text != s.title && i.text!!.length > 2 }; if (lines.isEmpty()) return emptyList(); val sum = Book.sum(lines.map { it.first.id + it.first.text })
        val said = store.veil(c.note, ses, sum) ?: run { val b = StringBuilder(); for ((k, part) in lines.withIndex().toList().chunked(120).withIndex()) { val t = Ai.talk(app, prompt(app, "hide.txt") + "\n\nTHE LINES\n" + part.joinToString("\n") { (n, x) -> "${n + 1}: " + x.first.text!!.replace('\n', ' ') }, care = true).text; b.append(t).append('\n'); Log.i("AI", "cover part $k") }; b.toString().also { store.putVeil(c.note, ses, sum, it) } }
        return Recall.veils(said, lines.map { it.first.text!!.replace('\n', ' ') }).flatMap { (n, l) -> val (i, topic) = lines[n]; l.map { Veil(i.id, topic, it.first, it.last + 1, i.text!!.substring(it)) } } }

    // ---- teaching

    /** A lesson to listen to; read it with core Show. */
    fun show(app: Context, store: Store, note: String, scope: Scope, two: Boolean, minutes: Int): String { val all = topics(store, note).mapNotNull { it.within(scope) }; if (all.isEmpty()) throw Trouble("No notes to talk about yet"); val (notes, _) = notes(all, max(1500, 120_000 / all.size))
        return Ai.talk(app, prompt(app, "show.txt") + "\n\nTHE LESSON\nLength: about ${minutes * 145} words, that is $minutes minutes.\n" + (if (two) "Two voices: A explains, B is a clever friend who asks what one would really ask, doubts, and sums up in his own words. Both speak naturally, no flattery." else "One voice: every line begins with A:, a good teacher who talks to one listener.") + "\n\nTOPICS\n" + all.joinToString("\n") { "session ${it.ses.n} | ${it.name}" + if (it.tone == Quiz.Tone.WEAK) " | weak" else "" } + "\n\nTHE NOTES\n" + notes, hard = true, brisk = true, most = 60_000).text }

    /** How the topics hang together. Found once, and again when there are other topics. */
    fun links(app: Context, store: Store, note: String, l: List<Topic>): List<com.aakash.infinitenotes.core.Bond> { val sum = Book.sum(l.map { "${it.ses.n} ${it.name}" }); val names = l.groupBy({ it.ses.n }) { it.name }
        val t = store.veil(note, -1, sum) ?: Ai.talk(app, prompt(app, "links.txt") + "\n\nTOPICS\n" + l.joinToString("\n") { "${it.ses.n} | ${it.name}" } + "\n\nTHE NOTES\n" + notes(l, max(700, 100_000 / l.size)).first, hard = true, brisk = true, most = 45_000).text.also { store.putVeil(note, -1, sum, it) }
        fun near(p: Pair<Int, String>) = names[p.first]?.let { n -> Quiz.topic(p.second, n).takeIf { it in n } }?.let { p.first to it }
        return com.aakash.infinitenotes.core.Bond.read(t).mapNotNull { b -> val x = near(b.a); val y = near(b.b); if (x == null || y == null || x == y) null else com.aakash.infinitenotes.core.Bond(x, y, b.why) } }

    /** Formulas and terms to look up, as a note of its own. Returns the note. */
    fun sheet(app: Context, store: Store, note: String, scope: Scope, what: Int, pages: Int): String { val all = topics(store, note).mapNotNull { it.within(scope) }; if (all.isEmpty()) throw Trouble("No notes to write from yet"); val (notes, _) = notes(all, max(1500, 160_000 / all.size))
        val t = Ai.talk(app, prompt(app, "sheet.txt") + "\n\nWHAT\n" + listOf("formulas and key terms", "formulas only, each with its one line; where there are none, the rules for calculating", "key terms and rules, no formulas")[what] + "\nAbout ${pages * 40} lines in all.\n\nTHE NOTES\n" + notes, hard = true, brisk = true, most = 60_000).text
        val rows = Book.rows(t).filter { it.line.kind in setOf(Lesson.Kind.TOPIC, Lesson.Kind.PART, Lesson.Kind.TERM, Lesson.Kind.MATHS, Lesson.Kind.POINT, Lesson.Kind.DETAIL, Lesson.Kind.TEXT) }; if (rows.size < 3) throw Trouble("Nothing came out to look up. Try again")
        // A formula that doesn't stand in the notes is marked as the AI's own.
        fun bare(x: String) = x.replace(Regex("\\\\(left|right|,|;|!|quad|text|mathrm)|[\\s{}]"), "")
        val known = bare(notes); val tags = rows.map { r -> if (r.line.kind == Lesson.Kind.MATHS && bare(r.line.text) !in known) listOf("AI" to "") else emptyList() }; Log.i("AI", "sheet: ${rows.size} lines, ${tags.count { it.isNotEmpty() }} formulas not in the notes")
        return Course.sheet(app, store, note, listOf("Formula sheet", "Formulas", "Key terms")[what], scope.name(all.map { it.entry }), rows.map { it.line }, tags) }

    /** The question for explaining a topic back. Its notes stand in for the model answer. */
    fun tell(t: Topic, q: String = "Explain “${t.name}” in your own words, as if to a friend who missed the class. What is it, and why is it so?", marks: Int = 10) = Quiz.Ask("x-" + UUID.randomUUID(), t.ses.n, t.name, Quiz.Kind.WRITE, 2, q, t.rows.joinToString("\n") { Lesson.write(it.first.line).substringAfter(" | ") }.take(7000), emptyList(), emptyList(), "", emptyList(), marks, t.rows.flatMap { it.second }.distinct().take(3))
    fun told(a: Quiz.Ask) = a.id.startsWith("x-")
    /** The question that comes back after an explanation. */
    fun back(said: String) = Regex("(?im)^\\W*ASK\\W*:\\s*(.+)$").find(said)?.groupValues?.get(1)?.replace("**", "")?.trim()
}
