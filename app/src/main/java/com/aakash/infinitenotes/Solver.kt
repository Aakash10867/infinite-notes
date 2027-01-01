package com.aakash.infinitenotes

import android.content.Context
import android.graphics.Bitmap
import com.aakash.infinitenotes.core.Lesson
import com.aakash.infinitenotes.core.Tex

/** Reads, solves, proves and checks maths. Everything here waits for the internet, so it never runs on the main thread. */
class Solver(private val c: Context) {
    enum class Job(val label: String) { SOLVE("Solve"), PROVE("Prove"), DERIVE("Derive"), CHECK("Check my work"), HINT("Hint"), EXPLAIN("Explain"), SUBJECT("Solve for"), SIMPLIFY("Simplify"), OTHER("Another way"), GRAPH("Graph"), PRACTICE("Practice") }
    enum class Truth { YES, NO, OPEN }
    /** What a program said about a result, and how it was tested. */
    class Verdict(val truth: Truth, val how: String)
    class Mark(val line: Int, val state: Int, val why: String, val right: String) { companion object { const val FINE = 0; const val WRONG = 1; const val AFTER = 2 } }

    /** The jobs that make sense for a problem, the most likely first. */
    fun jobs(kind: String, rows: Int): List<Job> { val k = kind.lowercase()
        val first = when { "work" in k -> listOf(Job.CHECK, Job.SOLVE, Job.HINT, Job.EXPLAIN); "ident" in k -> listOf(Job.PROVE, Job.HINT, Job.EXPLAIN); "formula" in k -> listOf(Job.DERIVE, Job.EXPLAIN, Job.GRAPH, Job.SUBJECT)
            "expr" in k -> listOf(Job.SOLVE, Job.HINT, Job.GRAPH, Job.EXPLAIN, Job.SIMPLIFY); "equ" in k || "system" in k -> listOf(Job.SOLVE, Job.GRAPH, Job.HINT, Job.EXPLAIN); else -> listOf(Job.SOLVE, Job.HINT, Job.EXPLAIN) }
        return (first + (if (rows > 1) listOf(Job.CHECK) else emptyList()) + listOf(Job.PRACTICE, Job.GRAPH, Job.SOLVE, Job.PROVE, Job.DERIVE, Job.SUBJECT, Job.SIMPLIFY)).distinct() }
    /** What "Solve all" does with a problem; null for a law that has nothing to solve. */
    fun plain(kind: String): Job? = when { "work" in kind -> Job.CHECK; "ident" in kind -> Job.PROVE; "formula" in kind -> null; else -> Job.SOLVE }

    fun find(p: Bitmap): List<Tex.Problem> = Tex.problems(Ai.talk(c, FIND, listOf(p), care = true).text)

    /** A symbol or piece written by hand, to stand at the marked place in a formula. */
    fun piece(p: Bitmap, around: String, not: String): String {
        val a = Ai.talk(c, "The picture shows one symbol or one small piece of maths that a student wrote by hand. Say what it is, judging by the shape of the strokes." + (if (not.isEmpty()) "" else " It replaces $not, which was wrong, so it is not $not.") + (if (around.isEmpty()) "" else " Only if two readings look equally likely, let the place decide: it will stand at [HERE] in $around") +
            "\nAnswer with one line: the LaTeX of what is in the picture, for example \\sum or \\int or \\partial or x^{2}, and nothing else. Not the formula around it, no dollar signs, no words.", listOf(p), care = true).text
        android.util.Log.i("AI", "written piece: ${a.take(80)}"); return Tex.clean(Tex.plainly(a.lines().firstOrNull { it.isNotBlank() }?.trim('`', ' ') ?: "")) }

    fun said(rows: List<Tex.Row>) = rows.withIndex().joinToString("\n") { (n, r) -> "L${n + 1}: " + if (r.words) r.text else "\\[${r.text}\\]" }
    private fun head(rows: List<Tex.Row>, picture: Boolean) = "THE PROBLEM\n${said(rows)}\n" + if (picture) "The picture shows where it stands in the notes. Use it for sketches and context; where the lines above differ from it, the lines above are right, because the student corrected them.\n" else ""

    class Reply(val lines: List<Lesson.Line>, val raw: String, val model: String)
    fun work(job: Job, rows: List<Tex.Row>, p: Bitmap?, hard: Boolean, past: List<Pair<String, String>>, extra: String = "", deep: Boolean = false): Reply {
        val ask = when (job) {
            Job.SOLVE -> "Solve it completely. If it is an expression, work it out. If it is a law or relation with numbers given, find what is asked, with units."
            Job.PROVE -> "Prove the statement. Start from one side and reach the other, or from known facts, whichever is clearest, and leave no step out. Name every theorem or identity you use and any condition that is needed. If the statement is false as it stands, do not force it: make the first line \"! False: \" with a counterexample worked out in numbers, then say what the correct statement probably is."
            Job.DERIVE -> if (rows.count { !it.words } > 1) "Derive the last line from the first one. Keep every line that is given and fill in all the steps between them that were skipped." else "Derive this result from first principles. Say at the start what you begin from, such as the basic law or definition, and any assumption."
            Job.HINT -> "The student wants to solve it alone. Give only the next small hint, one or two sentences, without the answer and without doing the step. Do not repeat hints that were already given; go one step further. Write it as one line starting with \"= \"."
            Job.EXPLAIN -> "Explain it to a student. Do not solve it. First line: \"! Meaning: \" and what it says, in one or two sentences. Then one line for every symbol, in this form: \"- \\(F\\): the force between them, in newtons\". Then one or two lines starting with \"= \": why it is true or where it comes from. Last, only if it matters, a line starting with \"> \": when it can be used and when not."
            Job.SUBJECT -> "Solve for \\($extra\\): make it stand alone on one side, step by step. Give all branches and the conditions, such as what must not be zero."
            Job.SIMPLIFY -> "Bring it to its simplest useful form, step by step. Do not solve for anything."
            Job.OTHER -> "Do it again with a clearly different method than before."
            else -> error("has its own way")
        }
        val a = Ai.talk(c, "You are a careful teacher of mathematics, physics, statistics and finance at university level.\n\n" + head(rows, p != null) + story(past) + "\nWHAT TO DO\n$ask\n" + (if (job == Job.HINT || job == Job.EXPLAIN) "" else FORM) + FORMULAS, listOfNotNull(p), hard, brisk = hard && !deep, care = true, most = if (deep) 145_000 else 50_000)
        return Reply(tidy(a.text), a.text, a.model)
    }

    fun ask(q: String, rows: List<Tex.Row>, p: Bitmap?, past: List<Pair<String, String>>): Reply {
        val a = Ai.talk(c, "You are a careful teacher of mathematics, physics, statistics and finance at university level.\n\n" + head(rows, p != null) + story(past) + "\nThe student now says: $q\n\nAnswer that, as short as it can be while being complete. Every line starts with one of: \"= \" a sentence, \"- \" a point or the reason for a step, \"$ \" a formula alone on its line.\n" + FORMULAS, listOfNotNull(p), hard = true, brisk = true, most = 45_000)
        return Reply(tidy(a.text), a.text, a.model)
    }
    private fun story(past: List<Pair<String, String>>) = if (past.isEmpty()) "" else "\nSO FAR\n" + past.takeLast(6).joinToString("\n") { (q, a) -> "Student: $q\nYou: ${a.take(2500)}" } + "\n"

    /** Lets a program test a result, apart from whoever found it. */
    fun verify(rows: List<Tex.Row>, reply: Reply): Verdict {
        val claim = reply.lines.firstOrNull { it.kind == Lesson.Kind.TERM }?.text ?: return Verdict(Truth.OPEN, "")
        // For a statement the program only says whether it holds; whether that fits the reply is settled here.
        val told = Regex("^(Proven|False)", RegexOption.IGNORE_CASE).find(claim)?.value?.lowercase()
        val a = Ai.talk(c, "THE PROBLEM\n${said(rows)}\n\n" + (if (told != null) "The result to test is the statement in the problem itself, exactly as it stands there: VERDICT: TRUE if both sides are always equal under its conditions, VERDICT: FALSE if there is a counterexample." else "SOMEONE'S RESULT\n$claim") + "\n\n" + VERIFY, tool = true)
        val all = Regex("""VERDICT:\s*(TRUE|FALSE|UNKNOWN)""").findAll(a.out).map { it.groupValues[1] }.toSet()
        // A program that said both yes and no proves nothing.
        val v = if ("TRUE" in all && "FALSE" in all) "UNKNOWN" else (all - "UNKNOWN").firstOrNull()
        android.util.Log.i("AI", "verified by ${a.model}: $v, printed ${a.out.take(160).replace('\n', '/')}")
        val how = Regex("""TESTED:\s*(.+)""").find(a.text)?.groupValues?.get(1)?.trim()?.take(220) ?: ""
        return Verdict(when (v) { "TRUE" -> if (told == "false") Truth.NO else Truth.YES; "FALSE" -> if (told == "false") Truth.YES else Truth.NO; else -> Truth.OPEN }, how)
    }

    /** Goes through a student's own lines. Null for lines nothing was said about. */
    fun marks(rows: List<Tex.Row>, p: Bitmap?, hard: Boolean): String = Ai.talk(c, head(rows, p != null) + "\n" + MARKS + FORMULAS, listOfNotNull(p), hard = hard, brisk = hard, tool = true, care = true).text
    /** Takes the verdicts on single lines out of an answer; what is left is the rest of it. */
    fun marks(rows: List<Tex.Row>, t: String): Pair<List<Mark>, Reply> {
        val out = ArrayList<Mark>(); val rest = ArrayList<String>()
        for (l in t.lines()) { val m = Regex("""^\W*L(\d+)\s*[:|]?\s*(ok|wrong|after)\b\s*\|?\s*(.*)$""", RegexOption.IGNORE_CASE).find(l.trim()); if (m == null) { rest.add(l); continue }; val n = m.groupValues[1].toInt() - 1; if (n !in rows.indices) continue
            val f = m.groupValues[3].split(" | "); out.add(Mark(n, when (m.groupValues[2].lowercase()) { "ok" -> Mark.FINE; "wrong" -> Mark.WRONG; else -> Mark.AFTER }, Maths.tidy(f[0].trim()), f.getOrElse(1) { "" }.trim().removePrefix("\\(").removeSuffix("\\)").trim())) }
        return out.filter { !rows[it.line].words || it.state == Mark.WRONG } to reply(rest.joinToString("\n"))
    }
    fun reply(t: String) = Reply(tidy(t), t, "")

    /** Describes what can be drawn, in a form the tablet works out itself. */
    fun graph(rows: List<Tex.Row>, p: Bitmap?, wish: String): String = Ai.talk(c, head(rows, p != null) + "\n" + GRAPH + (if (wish.isEmpty()) "" else "\nThe student wants: $wish"), listOfNotNull(p), care = true).text

    /** A new problem like this one, with its solution. */
    fun practice(rows: List<Tex.Row>, level: String, past: List<String>): String = Ai.talk(c, head(rows, false) + "\n" + PRACTICE.replace("[LEVEL]", when (level) { "easier" -> "clearly easier than the last one"; "harder" -> "clearly harder than the last one: one more idea or one more step"; else -> "about as hard as this one" }) + (if (past.isEmpty()) "" else "\nThese were given already, so make a different one:\n" + past.takeLast(4).joinToString("\n---\n")) + FORMULAS, care = true).text
    /** The problem and its solution, apart. */
    fun practice(t: String): Pair<List<Tex.Row>, Reply>? { val k = Regex("""(?m)^\W*SOLUTION\W*$""").find(t) ?: return null
        val rows = tidy(t.substring(0, k.range.first).lines().filter { !Regex("""^\W*PROBLEM\W*$""").matches(it) && it.isNotBlank() }.joinToString("\n")).map { l -> Tex.Row(intArrayOf(0, 0, 1000, 1000), l.text, emptyMap(), l.kind != Lesson.Kind.MATHS) }
        val r = reply(t.substring(k.range.last + 1)); return if (rows.isEmpty() || r.lines.isEmpty()) null else rows to r }

    /** "Answer: x^2" keeps its word in front. */
    private fun bare(t: String): String { val k = Regex("""^[A-Z][a-z]+: """).find(t)?.value ?: ""; val x = t.removePrefix(k).trim(); return k + if (k.isNotEmpty() && Tex.bare(x)) "\\(${x.trimEnd('.')}\\)" else Tex.mark(x) }
    private fun tidy(t: String) = Lesson.loose(Maths.tidy(t)).map { x -> if (x.kind == Lesson.Kind.MATHS) Lesson.Line(0, x.kind, x.text.removePrefix("\\[").removeSuffix("\\]").removePrefix("\\(").removeSuffix("\\)").trim()) else Lesson.Line(0, x.kind, bare(x.text.replace("\\[", "\\(").replace("\\]", "\\)"))) }.filter { it.kind != Lesson.Kind.GRAPH && it.kind != Lesson.Kind.FLOW }

    companion object {
        private const val FORMULAS = "Formulas are LaTeX with common commands only. Inside a sentence every formula, even a single letter, stands between \\( and \\), as in: Let \\(u = x^{2}\\), so \\(du = 2x\\,dx\\). On a \"$ \" line without any marks around them. No other markdown, no greeting."
        private const val FORM = "\nHOW TO WRITE\nThe first line gives the result: \"! Answer: \" and the result in one formula or sentence (\"! Proven: \" and the statement for a proof, \"! Result: \" for a derivation).\nThen the way there, one line per step. Every line starts with one of: \"- \" the reason for the next step, in a few plain words; \"$ \" a formula alone on its line; \"## \" a heading, only when there are clearly separate parts; \"> \" a condition or a common mistake to watch out for, only if it matters.\nBefore a formula line say in a short \"- \" line what is done. Steps small enough to follow without paper.\n"
        private const val FIND = "The picture shows a page of notes, written by hand or printed. Find the mathematics, physics and calculations on it and copy them out.\n" +
            "Put together what belongs together: a system of equations, a worked solution of several lines, or a problem told in words with its question is ONE problem. Things that have nothing to do with each other are separate problems.\n" +
            "For each problem write a line \"PROBLEM\" and its kind: equation (something to be solved), expression (something to be worked out: an integral, a sum, matrices, arithmetic), identity (a statement that both sides are equal, to be shown), formula (a law, definition or model), work (several lines where one follows from the other: the writer's own solution), words (a problem told in words).\n" +
            "Under it, for every written line of the problem, one line: top left bottom right | what is written\nThe four numbers say where that line stands, in thousandths of the picture's height and width. What is written is LaTeX without dollar signs. A line made of ordinary words goes in double quotes, with its formulas between \\( and \\).\n" +
            "Never put two written lines into one line of your answer, not even with \\\\ between them: each has its own four numbers.\n" +
            "Copy exactly what is there, mistakes too. Never solve, continue or correct anything.\n" +
            "Look twice at symbols that are easily mixed up, such as a sum and an integral sign, x and a times sign, l and 1, nu and v, partial and d. When you are really not sure of one, add under that line: ? the symbol as you wrote it | what else it could be | another possibility\n" +
            "If there is nothing of the kind on the page, answer only NONE. No other words."
        private const val GRAPH = "Make the most useful graph for this. The program that draws it works everything out itself, so describe it exactly in these lines and write nothing else:\n" +
            "TITLE: a few words\nX: name and unit of the horizontal axis | from | to\nY: name and unit of the vertical axis | from | to   (leave the range out unless it matters)\n" +
            "SLIDER: a = 1 | smallest | largest | what it is\nCURVE: short name | formula in x\nIMPLICIT: short name | left side = right side, in x and y\nPARAMETRIC: short name | x in t | y in t | t from | t to\nPOINT: short name | x | y\n" +
            "Write formulas in plain text, never LaTeX: * for every multiplication, / ^ ( ), sqrt, exp, ln, log (base 10), sin, cos, tan, asin, acos, atan, sinh, cosh, tanh, abs, min(a,b), max(a,b), if(c,a,b) for a when c > 0 and otherwise b, gamma, phi (the normal distribution function), normal(x,mean,sd), sum(k,1,n,term), ! and the constants pi and e.\n" +
            "The variable on the horizontal axis is always called x in the formulas, whatever it is in the problem, and the vertical one y. Every other letter needs a SLIDER with a sensible starting value and range; a slider's name is letters and digits only, such as m1. There should nearly always be 1 to 4 sliders: turn the numbers that the problem gives into letters that start at their value, such as x^2 - 5x + 6 into a*x^2 + b*x + c with a = 1, b = -5, c = 6, so that the student can see what each of them does. Name the curve after the formula with letters then.\n" +
            "For an equation to be solved, draw both sides as two curves, or one side minus the other if the right side is 0, and give no POINTs for the solutions: the program marks zeros, crossings and highest and lowest places by itself. For an integral draw the function and its limits. For a law draw how the result depends on the most interesting quantity. Choose the range so that what matters is in view.\n" +
            "If there is nothing sensible to draw, answer only NONE: and why, in one short sentence."
        private const val PRACTICE = "Make one new problem that trains the same idea, [LEVEL]. Change the numbers and the setting, and make sure that it comes out cleanly. Work it out fully before you write it down.\n" +
            "Answer like this:\nPROBLEM\nthe problem as a student would get it: lines starting with \"= \" for sentences and \"$ \" for a formula alone on its line\nSOLUTION\n! Answer: the result\nthen the steps, each line starting with \"- \" for a reason in a few words or \"$ \" for a formula alone on its line.\n"
        private const val VERIFY = "Find out with a Python program whether this result is right. Do not trust it.\n" +
            "Write the program so that it computes: solve the problem again with sympy, or put the result back into the original problem, or compare both sides at several random points with mpmath to 15 digits, whichever tests it best. For something said to be proven, test the statement itself, both symbolically and at random points inside its conditions; for something said to be false, compute the counterexample. Use the units and numbers of the problem. Compare within a sensible rounding of the result that is given. Check that no solution is missing and none is extra.\n" +
            "The program must decide by a comparison and print as its last line VERDICT: TRUE if the result holds, VERDICT: FALSE if it does not, or VERDICT: UNKNOWN if it could not be computed. Never print a verdict that was not computed.\n" +
            "Run it. If it fails, repair it and run it again, at most three times. Then answer with one line: TESTED: and in a few plain words how it was tested, for a student."
        private const val MARKS = "The lines above are a student's own work. Check them one after the other: does each line follow from the ones before it and from the problem? Compute with a Python program (sympy, or numbers at random points) wherever that is possible.\n" +
            "Answer with one line for every line L1, L2 and so on:\nL1 ok\nL2 wrong | what went wrong, in one short sentence to the student | the whole corrected line in LaTeX\nL3 after | (the line would be right if the mistake above were not there)\n" +
            "The first line is usually what is given; it is ok unless it contradicts something. A shorter way of writing is not a mistake. Do not call something wrong when you are not sure.\n" +
            "After that, one line starting with \"! Result: \": either that everything is right, or what the correct final answer is.\n"
    }
}
