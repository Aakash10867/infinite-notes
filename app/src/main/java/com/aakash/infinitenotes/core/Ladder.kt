package com.aakash.infinitenotes.core

import java.util.Calendar
import java.util.TimeZone

/** Which Gemini model to ask, best first, and how often each may be asked for free. */
object Ladder {
    // Tried with a free key on 31 Dec 2026. The strong ones answer about 20 times a day, the quick ones 500.
    private val strong = listOf("gemini-4-helium", "gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash", "gemini-3-flash")
    private val quick = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
    private val spare = listOf("gemma-4-31b", "gemma-4-26b")

    /** Models to try, in order. Hard work starts at the strongest; everyday work keeps those for later. */
    fun order(have: List<String>, hard: Boolean, pictures: Boolean = false): List<String> =
        // The spare ones take minutes over pictures and mostly fail.
        (if (hard) strong + quick + (if (pictures) emptyList() else spare) else quick + strong.reversed() + if (pictures) emptyList() else spare).mapNotNull { find(have, it) }.distinct()

    /** The name in use today: the plain one, or a preview of it. "flash" never finds "flash-lite". */
    private fun find(have: List<String>, name: String): String? =
        have.find { it == name } ?: have.find { it.startsWith("$name-") && (name.startsWith("gemma") || it.startsWith("$name-preview")) }

    /** Models that speak, the best first. The large ones are not free. */
    fun voices(have: List<String>): List<String> = have.filter { "tts" in it && "pro" !in it }.sortedWith(compareByDescending<String> { Regex("gemini-(\\d+(?:\\.\\d+)?)").find(it)?.groupValues?.get(1)?.toDouble() ?: 0.0 }.thenBy { "lite" in it })

    /** Requests a minute, and a day. */
    fun limits(id: String): Pair<Int, Int> = when { "transcribe" in id -> 20 to 300; "tts" in id -> 3 to 10; id.startsWith("gemma") -> 30 to 14_400; "lite" in id -> 15 to 500; else -> 5 to 20 }

    /** Google starts a new day at midnight in California. */
    fun day(now: Long): String { val c = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply { timeInMillis = now }; return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}" }

    /** When that new day starts. */
    fun midnight(now: Long): Long = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 2); set(Calendar.SECOND, 0) }.timeInMillis

    /** What went wrong, from the answer's number and text, and for how many seconds to leave that model alone. */
    fun rest(code: Int, text: String): Int = when {
        code == 429 && ("PerDay" in text || "\"limit: 0" in text || "limit: 0" in text) -> 6 * 3600
        code == 429 -> 60
        code == 404 -> 24 * 3600
        else -> 20
    }
}
