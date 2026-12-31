package com.aakash.infinitenotes.core

/** A formula in LaTeX that is changed symbol by symbol, by tapping it. */
object Tex {
    /** One symbol: where it stands in the source, and how it behaves between others. */
    class Piece(val from: Int, val to: Int, val text: String, val role: Role) { override fun toString() = text }
    enum class Role { PLAIN, BIG, NAME, LIMIT, RELATION, OPERATOR }
    const val HOLE = "\\square"

    private val BIG = setOf("\\sum", "\\prod", "\\coprod", "\\bigcup", "\\bigcap", "\\bigoplus", "\\bigotimes")
    private val INTEGRAL = setOf("\\int", "\\oint", "\\iint", "\\iiint")
    private val LIMIT = setOf("\\lim", "\\max", "\\min", "\\sup", "\\inf", "\\det", "\\limsup", "\\liminf")
    private val NAMES = setOf("\\sin", "\\cos", "\\tan", "\\cot", "\\sec", "\\csc", "\\arcsin", "\\arccos", "\\arctan", "\\sinh", "\\cosh", "\\tanh", "\\log", "\\ln", "\\lg", "\\exp", "\\arg", "\\dim", "\\ker", "\\gcd", "\\deg")
    private val RELATIONS = setOf("=", "<", ">", "\\le", "\\ge", "\\leq", "\\geq", "\\ne", "\\neq", "\\approx", "\\equiv", "\\sim", "\\simeq", "\\cong", "\\propto", "\\ll", "\\gg", "\\in", "\\notin", "\\ni", "\\subset", "\\subseteq", "\\supset", "\\supseteq", "\\to", "\\rightarrow", "\\leftarrow", "\\Rightarrow", "\\Leftrightarrow", "\\implies", "\\iff", "\\mapsto", "\\perp", "\\parallel", "\\mid", "\\leftrightarrow")
    private val OPERATORS = setOf("+", "-", "\\pm", "\\mp", "\\times", "\\div", "\\cdot", "\\ast", "*", "\\cup", "\\cap", "\\oplus", "\\otimes", "\\wedge", "\\vee", "\\circ", "\\setminus", "\\star")
    /** Commands around other things, with how many arguments they take. They are not symbols themselves. */
    private val AROUND = mapOf("\\frac" to 2, "\\dfrac" to 2, "\\tfrac" to 2, "\\binom" to 2, "\\sqrt" to 1, "\\hat" to 1, "\\widehat" to 1, "\\bar" to 1, "\\overline" to 1, "\\underline" to 1, "\\vec" to 1, "\\overrightarrow" to 1, "\\dot" to 1, "\\ddot" to 1, "\\tilde" to 1, "\\widetilde" to 1, "\\overbrace" to 1, "\\underbrace" to 1, "\\boxed" to 1)
    /** Letters in another style: one symbol together with what is inside. */
    private val WHOLE = setOf("\\text", "\\mathrm", "\\mathbf", "\\mathbb", "\\mathcal", "\\mathsf", "\\mathit", "\\boldsymbol", "\\operatorname", "\\mathfrak", "\\textbf", "\\textit", "\\bm", "\\mathscr")
    private val SILENT = setOf("\\,", "\\;", "\\:", "\\!", "\\ ", "\\quad", "\\qquad", "\\\\", "\\limits", "\\nolimits", "\\displaystyle", "\\textstyle", "\\hline", "\\nonumber")
    private val FENCES = setOf("\\left", "\\right", "\\big", "\\Big", "\\bigg", "\\Bigg", "\\bigl", "\\bigr", "\\Bigl", "\\Bigr", "\\middle")

    private fun command(s: String, i: Int): Int { if (i + 1 >= s.length) return s.length; var k = i + 1; if (!s[k].isLetter()) return k + 1; while (k < s.length && s[k].isLetter()) k++; return k }
    /** The end of the group that opens at [i]. */
    private fun close(s: String, i: Int, a: Char = '{', b: Char = '}'): Int { var d = 0; var k = i; while (k < s.length) { if (s[k] == '\\') { k += 2; continue }; if (s[k] == a) d++ else if (s[k] == b && --d == 0) return k + 1; k++ }; return s.length }
    private fun skip(s: String, i: Int): Int { var k = i; while (k < s.length && s[k] == ' ') k++; return k }

    /** Every argument, power and index gets its braces, so that each place in the formula can be found again. */
    fun clean(t: String): String {
        val s = t.trim().removeSurrounding("$$").removeSurrounding("$").removePrefix("\\[").removeSuffix("\\]").removePrefix("\\(").removeSuffix("\\)").trim().replace(Regex("\\s+"), " ").replace(Regex("""\\(limits|nolimits)(?![a-zA-Z]) ?"""), "").replace(Regex("""\\[dt]frac(?![a-zA-Z])"""), "\\\\frac").replace(Regex("""\\left\s*\\\{"""), "\\\\left\\\\{")
        val o = StringBuilder(); var i = 0
        /** Copies what one argument is, starting at [i]. */
        fun one(from: Int): Int { val k = skip(s, from); if (k >= s.length) { o.append("{").append(HOLE).append("}"); return k }
            if (s[k] == '{') { val e = close(s, k); val inner = clean(s.substring(k + 1, (e - 1).coerceAtLeast(k + 1))); o.append('{').append(inner.ifEmpty { HOLE }).append('}'); return e }
            if (s[k] == '\\') { val e = command(s, k); val name = s.substring(k, e); val n = AROUND[name] ?: if (name in WHOLE) 1 else 0; var q = e; repeat(n) { q = skip(s, q); q = if (q < s.length && s[q] == '{') close(s, q) else if (q < s.length && s[q] == '\\') command(s, q) else (q + 1).coerceAtMost(s.length) }
                o.append('{').append(clean(s.substring(k, q))).append('}'); return q }
            o.append('{').append(s[k]).append('}'); return k + 1 }
        while (i < s.length) { val c = s[i]
            if (c == '^' || c == '_') { o.append(c); i = one(i + 1); continue }
            if (c == '\\') { val e = command(s, i); val name = s.substring(i, e)
                if (name in WHOLE) { val k = skip(s, e); if (k < s.length && s[k] == '{') { val z = close(s, k); o.append(name).append(s, k, z); i = z } else { o.append(name).append('{').append(s.getOrElse(k) { ' ' }).append('}'); i = k + 1 }; continue }
                if (name == "\\begin" || name == "\\end") { val k = skip(s, e); val z = if (k < s.length && s[k] == '{') close(s, k) else e; o.append(name).append(s, k, z); i = z; if (name == "\\begin" && i < s.length && s[i] == '{') { val y = close(s, i); o.append(s, i, y); i = y }; continue }
                o.append(name); i = e; val n = AROUND[name]
                if (n != null) { var k = skip(s, i); if (name == "\\sqrt" && k < s.length && s[k] == '[') { val z = close(s, k, '[', ']'); o.append(s, k, z); k = z }; i = k; repeat(n) { i = one(i) } }
                else if (i < s.length && s[i].isLetterOrDigit() && name.last().isLetter()) o.append(' ')
                continue }
            if (c == '{') { val e = close(s, i); val inner = clean(s.substring(i + 1, (e - 1).coerceAtLeast(i + 1))); o.append('{').append(inner).append('}'); i = e; continue }
            o.append(c); i++ }
        return o.toString().trim()
    }

    /** All symbols of a [clean] formula, in the order they are written. */
    fun pieces(s: String): List<Piece> {
        val out = ArrayList<Piece>(); var i = 0
        while (i < s.length) { val c = s[i]
            when {
                c == '\\' -> { val e = command(s, i); val name = s.substring(i, e)
                    when { name in SILENT || name in AROUND -> { i = e; if (name == "\\sqrt" && i < s.length && s[i] == '[') i = close(s, i, '[', ']') }
                        name in FENCES -> { i = skip(s, e); if (i < s.length) i = if (s[i] == '\\') command(s, i) else i + 1 }
                        name == "\\begin" || name == "\\end" -> { i = if (e < s.length && s[e] == '{') close(s, e) else e; if (name == "\\begin" && i < s.length && s[i] == '{') i = close(s, i) }
                        name in WHOLE -> { val z = if (e < s.length && s[e] == '{') close(s, e) else e; out.add(Piece(i, z, s.substring(i, z), if (name == "\\operatorname") Role.NAME else Role.PLAIN)); i = z }
                        else -> { out.add(Piece(i, e, name, when (name) { in BIG, in LIMIT -> Role.LIMIT; in INTEGRAL -> Role.BIG; in NAMES -> Role.NAME; in RELATIONS -> Role.RELATION; in OPERATORS -> Role.OPERATOR; else -> Role.PLAIN })); i = e } } }
                c in "{}^_& ~" -> i++
                c.isDigit() -> { var k = i; while (k < s.length && (s[k].isDigit() || s[k] == '.' && k + 1 < s.length && s[k + 1].isDigit())) k++; out.add(Piece(i, k, s.substring(i, k), Role.PLAIN)); i = k }
                else -> { val t = c.toString(); out.add(Piece(i, i + 1, t, if (t in RELATIONS) Role.RELATION else if (t in OPERATORS) Role.OPERATOR else Role.PLAIN)); i++ }
            } }
        return out
    }

    /** The formula with every symbol in a colour of its own: [colour] gives "r,g,b" for symbol n, or null for none. */
    fun paint(s: String, colour: (Int) -> String?): String {
        val o = StringBuilder(); var at = 0
        for ((n, p) in pieces(s).withIndex()) { o.append(s, at, p.from); at = p.to; val c = colour(n)
            if (c == null || p.text == "'") { o.append(p.text); continue }
            val t = "\\textcolor{$c}{${p.text}}"
            o.append(when (p.role) { Role.PLAIN -> "{$t}"; Role.RELATION -> "\\mathrel{$t}"; Role.OPERATOR -> "\\mathbin{$t}"; Role.LIMIT -> "\\mathop{$t}\\limits "; Role.BIG, Role.NAME -> "\\mathop{$t}\\nolimits " }) }
        return o.append(s, at, s.length).toString()
    }

    // ---- changing it

    /** A formula and what is selected in it: symbol [on], or the place right [after] it; -1 is before everything. */
    class Edit(val tex: String, val on: Int, val after: Boolean) { val pieces by lazy { pieces(tex) }; val piece get() = pieces.getOrNull(on) }
    private fun glue(a: String, x: String, b: String): String { val l = if (a.isNotEmpty() && x.isNotEmpty() && x[0].isLetter() && Regex("""\\[a-zA-Z]+$""").containsMatchIn(a)) " " else ""; val r = if (b.isNotEmpty() && b[0].isLetter() && Regex("""\\[a-zA-Z]+$""").containsMatchIn(x)) " " else ""; return a + l + x + r + b }
    private fun at(s: String, pos: Int, after: Boolean): Edit { val p = pieces(s); return Edit(s, p.indexOfFirst { it.from >= pos }.let { if (it < 0) p.size - 1 else it }, after) }

    /** [x] in the place of the selected symbol, or behind it. The next one goes after it. */
    fun put(e: Edit, x: String): Edit {
        val p = e.piece; val s = e.tex
        val (a, b) = if (p == null) (if (e.on < 0) 0 to 0 else s.length to s.length) else if (e.after) { val k = beyond(s, p.to); k to k } else p.from to p.to
        val new = glue(s.substring(0, a), x, s.substring(b)); val all = pieces(new); val inside = all.withIndex().filter { it.value.from >= a && it.value.to <= new.length - (s.length - b) }
        val hole = inside.firstOrNull { it.value.text == HOLE }
        return if (hole != null) Edit(new, hole.index, false) else Edit(new, inside.lastOrNull()?.index ?: e.on, true)
    }
    /** Where the next thing goes after a symbol: behind a sign's own limits it is still the same place. */
    private fun beyond(s: String, i: Int) = i

    private fun wrap(e: Edit, make: (String) -> String): Edit { val p = e.piece ?: return put(e, make(HOLE)); val s = e.tex; val x = make(p.text); val new = s.substring(0, p.from) + x + s.substring(p.to); val all = pieces(new)
        val hole = all.withIndex().firstOrNull { it.value.from >= p.from && it.value.to <= p.from + x.length && it.value.text == HOLE }
        return if (hole != null) Edit(new, hole.index, false) else at(new, p.from, true) }
    fun over(e: Edit) = if (e.piece == null) put(e, "\\frac{$HOLE}{$HOLE}") else if (e.piece!!.text == HOLE) put(Edit(e.tex, e.on, false), "\\frac{$HOLE}{$HOLE}") else wrap(e) { "\\frac{$it}{$HOLE}" }
    fun power(e: Edit) = wrap(e) { "$it^{$HOLE}" }
    fun index(e: Edit) = wrap(e) { "${it}_{$HOLE}" }
    fun root(e: Edit) = if (e.piece == null || e.after) put(e, "\\sqrt{$HOLE}") else wrap(e) { "\\sqrt{$it}" }
    fun accent(e: Edit, name: String) = if (e.piece == null) put(e, "$name{$HOLE}") else wrap(e) { "$name{$it}" }

    /** Takes the symbol away. The last thing in a fraction or power leaves an open square; that goes together with what is around it. */
    fun drop(e: Edit): Edit {
        val p = e.piece ?: return e; val s = e.tex
        val alone = p.from > 0 && s[p.from - 1] == '{' && p.to < s.length && s[p.to] == '}'
        fun back(new: String, pos: Int): Edit { val all = pieces(new); return Edit(new, all.indexOfLast { it.to <= pos }, true) }
        if (!alone) { val a = s.substring(0, p.from).trimEnd().let { if (it.endsWith("\\")) s.substring(0, p.from) else it }; var b = s.substring(p.to)
            // A power without its base makes no sense.
            while (b.startsWith("^") || b.startsWith("_")) b = b.substring(close(b, 1).coerceAtLeast(1))
            val new = glue(a, "", b).let { if (a.isNotEmpty() && b.isNotEmpty() && b[0].isLetter() && Regex("""\\[a-zA-Z]+$""").containsMatchIn(a)) "$a $b" else it }; return back(new, a.length) }
        if (p.text != HOLE) { val new = s.substring(0, p.from) + HOLE + s.substring(p.to); return Edit(new, pieces(new).indexOfFirst { it.from == p.from }, false) }
        val open = p.from - 1; val shut = p.to + 1; val before = s.substring(0, open)
        if (before.endsWith("^") || before.endsWith("_")) { val a = before.dropLast(1); return back(a + s.substring(shut), a.length) }
        // Around commands: the one that owns this argument.
        val first = Regex("""\\[a-zA-Z]+(\[[^\]]*])?$""").find(before)
        if (first != null) { val name = first.value.substringBefore('['); if (name !in AROUND) return e
            if (AROUND[name] == 2 && shut < s.length && s[shut] == '{') { val z = close(s, shut); val other = s.substring(shut + 1, z - 1); return back(before.removeSuffix(first.value) + other + s.substring(z), first.range.first + other.length) }
            return back(before.removeSuffix(first.value) + s.substring(shut), first.range.first) }
        if (before.endsWith("}")) { var d = 0; var k = before.length - 1; while (k >= 0) { if (before[k] == '}') d++ else if (before[k] == '{' && --d == 0) break; k-- }
            val two = Regex("""\\[a-zA-Z]+$""").find(before.substring(0, k.coerceAtLeast(0))); if (two != null) { val other = before.substring(k + 1, before.length - 1); return back(before.substring(0, two.range.first) + other + s.substring(shut), two.range.first + other.length) } }
        return e
    }

    // ---- what it could have been

    private val ALIKE = listOf("\\int \\sum \\prod \\oint \\iint S f", "\\sum E \\Sigma \\epsilon \\in 3", "\\prod \\Pi \\pi n \\cap", "x \\times X \\chi \\cdot \\ast", "\\alpha a \\propto \\infty 2 d", "\\beta B \\Beta 8 13", "\\gamma y r Y v", "\\nu v u \\upsilon V", "\\mu u M \\nu", "\\rho p P \\varrho 9", "\\sigma 6 o \\delta \\varsigma", "\\delta d \\partial 8 S", "\\partial d \\delta 2 a", "\\theta 0 \\Theta O \\phi \\vartheta", "\\phi \\varphi \\psi \\emptyset \\Phi 0", "\\psi \\varphi \\Psi 4 y", "\\omega w W \\varpi", "\\lambda \\Lambda 1 h", "\\epsilon \\varepsilon E \\in e", "\\eta n \\pi h", "\\tau t T r \\gamma", "\\xi \\zeta 3 E", "\\zeta 2 z 5", "\\kappa k K x", "\\Delta \\triangle \\nabla A \\delta", "\\nabla \\Delta V 7", "\\Gamma T r 7",
        "\\Omega \\omega n", "l 1 I i | \\ell", "0 O o \\theta D Q", "1 l I 7 i |", "2 z Z \\alpha", "3 E \\epsilon B", "4 y 9 A", "5 S s", "6 b G \\sigma", "7 1 T F", "8 B \\delta \\infty", "9 g q a", "b 6 h \\beta", "c C ( e", "e c l \\epsilon", "g 9 q y", "h n b \\hbar", "\\hbar h \\bar{h}", "i j 1 l", "j i J \\int", "k K \\kappa x", "m n M \\mu", "n m u r \\eta N", "p P \\rho q", "q 9 g p", "r v \\Gamma \\gamma n", "s S 5", "t + T \\tau", "u v \\mu U", "v u \\nu r V", "w \\omega W vv", "y 4 \\gamma g Y", "z 2 Z", "a \\alpha d 9 u", "d \\partial \\delta a cl", "f \\int F \\phi", "o 0 O \\sigma", "= \\ne \\equiv \\approx - \\sim", "\\ne = \\neq \\equiv", "+ t - \\pm \\times", "- = + \\sim \\cdot", "\\pm + \\mp \\ge", "\\cdot . , \\times \\circ", "\\times x + \\ast \\cdot", "< \\le ( \\langle L", "> \\ge ) \\rangle", "\\le \\leq < \\ll =", "\\leq < \\ll = \\geq", "\\ge > \\geq \\gg", "\\geq > \\gg = \\leq", "\\approx = \\sim \\simeq \\equiv", "\\sim - \\approx \\propto", "\\propto \\alpha \\infty \\sim", "\\infty \\alpha 8 \\propto 00", "\\in \\epsilon E \\subset \\notin", "\\to = - \\Rightarrow \\mapsto", "\\rightarrow \\Rightarrow \\to -", "\\Rightarrow \\to \\Leftrightarrow =", ". \\cdot ,", ", . '", "( C [ c", ") ] >", "| 1 l /", "/ | 1 \\div", "\\equiv = \\cong", "\\lim \\max \\min \\sup", "\\log \\ln \\lg", "\\ln \\log \\sin", "\\sin \\sinh \\cos \\arcsin", "\\cos \\cosh \\sin \\arccos", "\\tan \\tanh \\arctan \\cot", "\\oint \\int \\iint", "\\iint \\int \\oint", "A \\Delta \\Lambda 4", "B \\beta 8 13", "C c (", "D O 0 \\Delta", "E \\sum \\epsilon F \\varepsilon", "F E f 7", "G 6 C", "H \\hbar N h", "I 1 l \\int", "K k \\kappa", "L l < \\lambda", "M m \\mu", "N n \\nu H", "O 0 o Q", "P p \\rho \\partial", "R r \\mathbb{R}", "S 5 s \\int", "T t \\tau 7", "U u \\cup V", "V v \\nabla U", "W w \\omega", "X x \\chi \\times", "Y y \\gamma", "Z z 2 \\mathbb{Z}")
        .map { it.split(' ') }.associate { it[0] to it.drop(1) }
    /** What a symbol is easily taken for, the likeliest first; [doubt] holds the reader's own second thoughts. */
    fun alike(t: String, doubt: List<String> = emptyList()): List<String> = (doubt + (ALIKE[t] ?: if (t.length > 1 && t.all { it.isDigit() }) emptyList() else ALIKE.filter { t in it.value }.keys.toList())).filter { it != t && it.isNotBlank() }.distinct().take(7)

    /** Letters that stand for something in this formula: what it could be solved for. */
    fun letters(s: String): List<String> { val p = pieces(s); val out = LinkedHashSet<String>()
        for ((n, x) in p.withIndex()) { val t = x.text; val sym = t.length == 1 && t[0].isLetter() || Regex("""\\(alpha|beta|gamma|delta|epsilon|varepsilon|zeta|eta|theta|kappa|lambda|mu|nu|xi|rho|sigma|tau|phi|varphi|chi|psi|omega|Gamma|Delta|Lambda|Sigma|Phi|Psi|Omega|Theta)""").matches(t); if (!sym || t == "d" && n + 1 < p.size && p[n + 1].text.length == 1 || t in setOf("e", "i")) continue
            var e = x.to; if (e < s.length && s[e] == '_') { e = close(s, e + 1); out.add(s.substring(x.from, e)) } else { val a = x.from; if (a > 1 && s.substring(0, a).let { it.endsWith("_{") }) continue; out.add(t) } }
        return out.toList() }

    private val STRONG = Regex("""[\\^_]|[A-Za-z0-9)]=[A-Za-z0-9(\\-]"""); private val WEAK = Regex("""^[-+*/=<>(]*([A-Za-z]|\d+(\.\d+)?|[A-Za-z]\(?[A-Za-z0-9]\)?|d[a-z])?[-+*/=<>)]*[,.;:]?$""")
    /** Nothing but a formula, without any words. */
    fun bare(t: String) = t.length in 1..80 && "\\(" !in t && t.split(' ').all { it.isEmpty() || STRONG.containsMatchIn(it) || WEAK.matches(it) } && t.any { it.isDigit() || it in "=+-*/^\\" }
    /** Marks formulas that stand bare in a sentence, so that they are drawn as formulas. */
    fun mark(t: String): String {
        if ("\\(" in t || "\\[" in t || !STRONG.containsMatchIn(t) && " = " !in t) return t
        // Things in braces may hold spaces; they stay in one piece.
        val w = ArrayList<String>(); var d = 0; var b = StringBuilder(); for (c in t) { if (c == '{') d++; if (c == '}') d--; if (c == ' ' && d <= 0) { w.add(b.toString()); b = StringBuilder() } else b.append(c) }; w.add(b.toString())
        fun comma(x: String) = x.endsWith(",") && !x.endsWith("\\,")
        val strong = w.indices.map { n -> STRONG.containsMatchIn(w[n]) || w[n] == "=" && n > 0 && n < w.size - 1 && listOf(w[n - 1], w[n + 1]).all { it.isNotEmpty() && WEAK.matches(it) || STRONG.containsMatchIn(it) } }; val on = BooleanArray(w.size) { strong[it] }
        for (n in w.indices) if (strong[n]) { var k = n - 1; while (k >= 0 && !on[k] && WEAK.matches(w[k]) && w[k] !in setOf("a", "A", "I") && !comma(w[k])) on[k--] = true; k = n + 1; while (k < w.size && !on[k] && WEAK.matches(w[k]) && w[k] !in setOf("a", "A", "I") && !comma(w[k - 1])) on[k++] = true }
        val o = StringBuilder(); var n = 0
        while (n < w.size) { if (n > 0) o.append(' '); if (!on[n]) { o.append(w[n++]); continue }; val s = n; while (n + 1 < w.size && on[n + 1] && !comma(w[n])) n++; val x = w.subList(s, n + 1).joinToString(" "); val end = if (x.endsWith("\\,")) "" else x.takeLastWhile { it in ".,;:" }; o.append("\\(").append(x.dropLast(end.length)).append("\\)").append(end); n++ }
        return o.toString()
    }

    // ---- what was found on a page

    /** One line of a problem as it was read. [box] is top, left, bottom, right in thousandths of the picture. */
    class Row(val box: IntArray, val text: String, val doubt: Map<String, List<String>>, val words: Boolean)
    class Problem(val kind: String, val rows: List<Row>) { val box get() = intArrayOf(rows.minOf { it.box[0] }, rows.minOf { it.box[1] }, rows.maxOf { it.box[2] }, rows.maxOf { it.box[3] }) }
    private val PLACE = Regex("""^\[?\s*(\d+)[ ,]+(\d+)[ ,]+(\d+)[ ,]+(\d+)\s*]?\s*\|\s*(.+)$""")

    private val SIGNS = mapOf('∑' to "\\sum", 'Σ' to "\\Sigma", '∫' to "\\int", '∏' to "\\prod", '∂' to "\\partial", '∇' to "\\nabla", '∞' to "\\infty", '√' to "\\sqrt", '≤' to "\\le", '≥' to "\\ge", '≠' to "\\ne", '≈' to "\\approx", '±' to "\\pm", '×' to "\\times", '·' to "\\cdot", '÷' to "\\div", '→' to "\\to", '∈' to "\\in", 'α' to "\\alpha", 'β' to "\\beta", 'γ' to "\\gamma", 'δ' to "\\delta", 'ε' to "\\epsilon", 'θ' to "\\theta", 'λ' to "\\lambda", 'μ' to "\\mu", 'ν' to "\\nu", 'π' to "\\pi", 'ρ' to "\\rho", 'σ' to "\\sigma", 'τ' to "\\tau", 'φ' to "\\phi", 'ψ' to "\\psi", 'ω' to "\\omega", 'Δ' to "\\Delta", 'Ω' to "\\Omega", 'ℏ' to "\\hbar", '−' to "-")
    /** Signs written as single characters become their commands. */
    fun plainly(t: String) = buildString { for (c in t) { val s = SIGNS[c]; if (s == null) append(c) else { append(s); if (s.length > 1) append(' ') } } }.trim()

    /** A row that holds several lines after all, cut at its line breaks. Those of a matrix stay. */
    private fun cut(r: Row): List<Row> { if (r.words || "\\\\" !in r.text) return listOf(r); val parts = ArrayList<String>(); var deep = 0; var at = 0; var i = 0; val s = r.text
        while (i < s.length) { if (s.startsWith("\\begin", i)) deep++; if (s.startsWith("\\end", i)) deep--; if (deep == 0 && s.startsWith("\\\\", i)) { parts.add(s.substring(at, i)); i += 2; at = i; continue }; i += if (s[i] == '\\') 2 else 1 }
        parts.add(s.substring(at)); val l = parts.map { it.trim(' ', '&') }.filter { it.isNotEmpty() }; if (l.size < 2) return listOf(r); val h = (r.box[2] - r.box[0]) / l.size
        return l.mapIndexed { n, x -> val y = pieces(x).map { it.text }; Row(intArrayOf(r.box[0] + n * h, r.box[1], r.box[0] + (n + 1) * h, r.box[3]), x, r.doubt.filterKeys { it in y }, false) } }

    private val KINDS = listOf("identity", "equation", "expression", "formula", "work", "words", "system")
    private fun known(l: String) = KINDS.firstOrNull { Regex("\\b$it\\b").containsMatchIn(l.lowercase().substringBefore("(")) } ?: ""
    /** "Show that" before an equation asks for a proof, whatever it was called; without any name the look of it decides. */
    private fun guess(k: String, r: List<Row>): String { val said = r.filter { it.words }.joinToString(" ") { it.text }.lowercase(); val f = r.filter { !it.words }
        return if (k != "work" && f.any { "=" in it.text } && Regex("\\b(show that|prove|verify that|derive)\\b").containsMatchIn(said)) "identity" else k.ifEmpty { if (f.isEmpty()) "words" else if (f.size > 2) "work" else if (f.any { "=" in it.text }) "equation" else "expression" } }

    fun problems(t: String): List<Problem> {
        val out = ArrayList<Problem>(); var kind = ""; var rows = ArrayList<Row>()
        fun end() { if (rows.isNotEmpty()) { val all = rows.flatMap(::cut); out.add(Problem(guess(kind, all), all)); kind = "" }; rows = ArrayList() }
        for (l in t.lines().map { it.trim() }) { if (l.startsWith("PROBLEM", true)) { end(); kind = known(l) ; continue }
            if (kind.isEmpty() && rows.isEmpty() && known(l).isNotEmpty() && PLACE.find(l) == null) { kind = known(l); continue }
            val m = PLACE.find(l); if (m != null) { val b = IntArray(4) { m.groupValues[it + 1].toInt().coerceIn(0, 1000) }; if (b[2] <= b[0] || b[3] <= b[1]) continue; val x = m.groupValues[5].trim(); val words = x.startsWith("\"")
                rows.add(Row(b, if (words) x.trim('"').trim() else clean(x), emptyMap(), words)); continue }
            if (l.startsWith("?") && rows.isNotEmpty()) { val p = l.drop(1).split('|').map { clean(it) }.filter { it.isNotEmpty() }; val r = rows.last(); val there = pieces(r.text).map { it.text }
                // Only second thoughts about single symbols count, not new ideas for the whole line.
                if (p.size > 1 && !r.words && p[0] in there && p.drop(1).all { pieces(it).size == 1 }) rows[rows.size - 1] = Row(r.box, r.text, r.doubt + (p[0] to p.drop(1)), r.words) } }
        end()
        // Written lines are wide. When they come out tall and thin, across and down were mixed up.
        val long = out.flatMap { it.rows }.filter { it.text.length >= 8 }; val thin = long.count { (it.box[2] - it.box[0]) * 1.4 > (it.box[3] - it.box[1]) * 1.3 }
        if (thin * 2 <= long.size || long.isEmpty()) return out
        return out.map { p -> Problem(p.kind, p.rows.map { r -> Row(intArrayOf(r.box[1], r.box[0], r.box[3], r.box[2]), r.text, r.doubt, r.words) }) }
    }
}
