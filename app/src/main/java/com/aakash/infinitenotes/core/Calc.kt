package com.aakash.infinitenotes.core

import kotlin.math.*

/** Works out expressions such as a*sin(x)^2 on the tablet, fast enough to redraw a curve while a slider moves. */
class Calc private constructor(private val names: List<String>) {
    fun interface Fn { fun at(v: DoubleArray): Double }
    class Wrong(m: String) : Exception(m)
    private var s = ""; private var i = 0; private val extra = ArrayList<String>()

    companion object {
        /** [names] says which letters have values, in the order those are handed in. */
        fun of(t: String, names: List<String>): Fn { val c = Calc(names); return c.read(t) }
        /** Room for the running letters of sums, behind the named values. */
        const val SPARE = 4
        private val ONE: Map<String, (Double) -> Double> = mapOf("sin" to ::sin, "cos" to ::cos, "tan" to ::tan, "asin" to ::asin, "acos" to ::acos, "atan" to ::atan, "arcsin" to ::asin, "arccos" to ::acos, "arctan" to ::atan, "sinh" to ::sinh, "cosh" to ::cosh, "tanh" to ::tanh,
            "exp" to ::exp, "ln" to { x -> if (x <= 0) Double.NaN else ln(x) }, "log" to { x -> if (x <= 0) Double.NaN else log10(x) }, "log10" to { x -> if (x <= 0) Double.NaN else log10(x) }, "log2" to { x -> if (x <= 0) Double.NaN else log2(x) }, "sqrt" to ::sqrt, "cbrt" to { x -> Math.cbrt(x) }, "abs" to { x -> abs(x) }, "floor" to ::floor, "ceil" to ::ceil, "sign" to { x -> sign(x) },
            "gamma" to ::gamma, "erf" to ::erf, "phi" to { x -> (1 + erf(x / sqrt(2.0))) / 2 }, "sec" to { x -> 1 / cos(x) }, "csc" to { x -> 1 / sin(x) }, "cot" to { x -> 1 / tan(x) }, "step" to { x -> if (x < 0) 0.0 else 1.0 })

        fun gamma(x: Double): Double { if (x < .5) { val q = sin(PI * x); return if (abs(q) < 1e-12) Double.NaN else PI / (q * gamma(1 - x)) }
            val g = doubleArrayOf(.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313, -176.61502916214059, 12.507343278686905, -.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7)
            val z = x - 1; var a = g[0]; for (k in 1..8) a += g[k] / (z + k); val t = z + 7.5; return sqrt(2 * PI) * t.pow(z + .5) * exp(-t) * a }
        fun erf(x: Double): Double { if (abs(x) > 6) return sign(x); if (abs(x) < 2.5) { var t = x; var r = x; for (n in 1..60) { t *= -x * x / n; r += t / (2 * n + 1) }; return 2 / sqrt(PI) * r }
            val z = abs(x); var f = 0.0; for (k in 60 downTo 1) f = k / 2.0 / (z + f); return sign(x) * (1 - exp(-z * z) / sqrt(PI) / (z + f)) }
    }

    private fun read(t: String): Fn { s = t.replace("**", "^").replace('−', '-').replace('·', '*').replace('×', '*').replace('÷', '/').replace("π", "pi"); i = 0; val f = sum(); skip(); if (i < s.length) throw Wrong("left over: ${s.substring(i)}"); return f }
    private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun eat(c: Char): Boolean { skip(); if (i < s.length && s[i] == c) { i++; return true }; return false }
    private fun need(c: Char) { if (!eat(c)) throw Wrong("no $c at $i in $s") }

    private fun sum(): Fn { var a = product(); while (true) { if (eat('+')) { val l = a; val r = product(); a = Fn { l.at(it) + r.at(it) } } else if (eat('-')) { val l = a; val r = product(); a = Fn { l.at(it) - r.at(it) } } else return a } }
    private fun product(): Fn { var a = signed(); while (true) { if (eat('*')) { val l = a; val r = signed(); a = Fn { l.at(it) * r.at(it) } } else if (eat('/')) { val l = a; val r = signed(); a = Fn { l.at(it) / r.at(it) } }
        else { skip(); if (i < s.length && (s[i] == '(' || s[i].isLetterOrDigit())) { val l = a; val r = power(); a = Fn { l.at(it) * r.at(it) } } else return a } } }
    private fun signed(): Fn = if (eat('-')) { val r = signed(); Fn { -r.at(it) } } else { eat('+'); power() }
    private fun power(): Fn { val a = after(); if (!eat('^')) return a; val b = signed()
        return Fn { val x = a.at(it); val y = b.at(it); if (x < 0 && y != Math.rint(y)) { // An odd root of something negative is fine.
            val n = 1 / y; if (abs(n - Math.rint(n)) < 1e-9 && Math.rint(n).toLong() % 2 != 0L) -(-x).pow(y) else Double.NaN } else x.pow(y) } }
    private fun after(): Fn { var a = atom(); while (eat('!')) { val x = a; a = Fn { gamma(x.at(it) + 1) } }; return a }

    private fun atom(): Fn { skip(); if (i >= s.length) throw Wrong("ends too early: $s"); val c = s[i]
        if (c == '(') { i++; val a = sum(); need(')'); return a }
        if (c == '|') { i++; val a = sum(); need('|'); return Fn { abs(a.at(it)) } }
        if (c.isDigit() || c == '.') { val from = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (i < s.length && (s[i] == 'e' || s[i] == 'E') && i + 1 < s.length && (s[i + 1].isDigit() || s[i + 1] in "+-" && i + 2 < s.length && s[i + 2].isDigit())) { i += 2; while (i < s.length && s[i].isDigit()) i++ }
            val v = s.substring(from, i).toDoubleOrNull() ?: throw Wrong("number ${s.substring(from, i)}"); return Fn { v } }
        if (!c.isLetter() && c != '_') throw Wrong("$c in $s")
        val from = i; while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++; val name = s.substring(from, i)
        val spare = extra.lastIndexOf(name); if (spare >= 0) { val at = names.size + spare; return Fn { it[at] } }
        val at = names.indexOf(name); if (at >= 0) return Fn { it[at] }
        if (name == "pi") return Fn { PI }; if (name == "e") return Fn { E }; if (name == "inf") return Fn { Double.POSITIVE_INFINITY }
        val low = name.lowercase(); skip()
        if (i < s.length && s[i] == '(') { i++
            if (low == "sum" || low == "prod") { skip(); val f = i; while (i < s.length && s[i].isLetter()) i++; val k = s.substring(f, i); need(','); val a = sum(); need(','); val b = sum(); need(','); if (extra.size >= SPARE) throw Wrong("too deep"); extra.add(k); val slot = names.size + extra.size - 1; val x = sum(); extra.removeAt(extra.size - 1); need(')'); val add = low == "sum"
                return Fn { v -> val n0 = Math.rint(a.at(v)); val n1 = Math.rint(b.at(v)); if (n1.isNaN() || n1 - n0 > 400) Double.NaN else { var r = if (add) 0.0 else 1.0; var n = n0; while (n <= n1) { v[slot] = n; val y = x.at(v); r = if (add) r + y else r * y; n += 1 }; r } } }
            val args = ArrayList<Fn>(); if (!eat(')')) { do args.add(sum()) while (eat(',')); need(')') }
            if (args.size == 1) { val f = ONE[low] ?: throw Wrong("function $name"); val x = args[0]; return Fn { f(x.at(it)) } }
            if (args.size == 2) { val (x, y) = args; return when (low) { "min" -> Fn { min(x.at(it), y.at(it)) }; "max" -> Fn { max(x.at(it), y.at(it)) }; "pow" -> Fn { x.at(it).pow(y.at(it)) }; "mod" -> Fn { x.at(it).mod(y.at(it)) }; "atan2" -> Fn { atan2(x.at(it), y.at(it)) }; "log" -> Fn { ln(x.at(it)) / ln(y.at(it)) }; else -> throw Wrong("function $name") } }
            if (args.size == 3 && low == "if") { val (q, x, y) = args; return Fn { if (q.at(it) > 0) x.at(it) else y.at(it) } }
            if (args.size == 3 && low == "normal") { val (x, m, d) = args; return Fn { v -> val z = (x.at(v) - m.at(v)) / d.at(v); exp(-z * z / 2) / (d.at(v) * sqrt(2 * PI)) } }
            throw Wrong("function $name") }
        throw Wrong("unknown $name") }
}
