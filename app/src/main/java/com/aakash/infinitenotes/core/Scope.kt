package com.aakash.infinitenotes.core

/** What is to be practised: the whole course, or some sessions, without the topics and smaller topics in [off]. */
class Scope(val all: Boolean, val ses: Set<Int> = emptySet(), val off: Set<String> = emptySet()) {
    /** A topic with its smaller topics, in the order of the notes. */
    class Entry(val ses: Int, val topic: String, val parts: List<String>)
    fun has(n: Int) = all || n in ses
    fun has(n: Int, topic: String) = has(n) && key(n, topic) !in off
    fun has(n: Int, topic: String, part: String) = has(n, topic) && (part.isEmpty() || key(n, topic, part) !in off)
    fun full(n: Int) = has(n) && off.none { it.startsWith("$n\t") }

    /** Switches whole sessions. [known] are all there are. Turning one on brings back all of its topics. */
    fun pick(known: Set<Int>, n: Collection<Int>, on: Boolean): Scope { val had = if (all) known else ses; val to = if (on) had + n else had - n.toSet(); return tidy(known, to, off.filter { k -> k.substringBefore('\t').toInt() !in n }.toSet()) }
    /** Switches one topic, or with [part] a smaller one. In a session that was off, only this one is on afterwards. */
    fun flip(known: Set<Int>, list: List<Entry>, n: Int, topic: String, part: String = ""): Scope { val mine = list.filter { it.ses == n }; val had = if (all) known else ses
        if (n !in had) { val o = mine.filter { it.topic != topic }.map { key(n, it.topic) } + if (part.isEmpty()) emptyList() else mine.filter { it.topic == topic }.flatMap { t -> t.parts.filter { it != part }.map { key(n, topic, it) } }; return tidy(known, had + n, off + o) }
        val parts = mine.find { it.topic == topic }?.parts ?: emptyList(); val k = key(n, topic); val now = HashSet(off)
        if (part.isEmpty()) { if (k in now) { now -= k; parts.forEach { now -= key(n, topic, it) } } else now += k }
        else { val p = key(n, topic, part); if (k in now) { now -= k; parts.forEach { if (it == part) now -= p else now += key(n, topic, it) } } else if (!now.remove(p)) now += p
            if (parts.isNotEmpty() && parts.all { key(n, topic, it) in now }) { parts.forEach { now -= key(n, topic, it) }; now += k } }
        // A session without any topic is off.
        return if (mine.isNotEmpty() && mine.all { key(n, it.topic) in now }) pick(known, listOf(n), false) else tidy(known, had, now) }
    private fun tidy(known: Set<Int>, s: Set<Int>, o: Set<String>) = if (o.isEmpty() && s.containsAll(known)) ALL else Scope(false, s, o)

    /** A few words for it. */
    fun name(list: List<Entry>): String { if (all) return "Whole course"; val on = list.filter { has(it.ses, it.topic) }; val cut = on.any { !full(it.ses) }; val num = ses.filter { it < Book.LOOSE }; val loose = ses.count { it >= Book.LOOSE }
        if (ses.isEmpty()) return "Nothing chosen"; if (cut && on.size <= 2) return on.joinToString(", ") { it.topic }
        return listOfNotNull(if (num.isEmpty()) null else (if (num.size == 1) "Session " else "Sessions ") + Book.ranges(num).replace("-", "–"), if (loose == 0) null else "$loose without a number", if (cut) "${on.size} topics" else null).joinToString("  ·  ") }
    fun pack() = if (all) "all" else ses.joinToString(",") + "\n" + off.joinToString("\n")
    companion object { val ALL = Scope(true); fun key(n: Int, topic: String, part: String = "") = "$n\t$topic" + if (part.isEmpty()) "" else "\t$part"
        fun of(t: String?): Scope = if (t == null || t == "all" || t.isBlank()) ALL else t.split('\n').let { l -> Scope(false, l[0].split(',').mapNotNull { it.toIntOrNull() }.toSet(), l.drop(1).filter { it.count { c -> c == '\t' } in 1..2 }.toSet()) }
        fun only(vararg n: Int) = Scope(false, n.toSet()) }
}
