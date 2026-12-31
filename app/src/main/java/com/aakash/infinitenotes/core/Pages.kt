package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

const val PAGE_W = 1000.0
const val A4_H = 1414.0
const val A4_MM = 210.0

/**
 * One sheet, [PAGE_W] units wide whatever its real size. [mm] is how wide it is on paper, which decides how
 * fine its ruling is. [pdf] is the imported file it shows, if any. Never modified.
 */
class Page(
    val id: String, val h: Double = A4_H, val paper: Int = 0, val tint: Int = -1,
    val pdf: String? = null, val pdfPage: Int = 0, val mm: Double = A4_MM,
    /** [GROWS] or [ENDED] on an infinite page, otherwise 0. Only the last page of a note grows. */
    val grow: Int = 0,
) {
    fun with(paper: Int = this.paper, tint: Int = this.tint, h: Double = this.h, mm: Double = this.mm, grow: Int = this.grow) = Page(id, h, paper, tint, pdf, pdfPage, mm, grow)
    /** One millimetre on A4 against one here: rulings are drawn this much larger. */
    val fine get() = (A4_MM / mm).coerceIn(.25, 2.5)
}

/** A paper size in millimetres, standing up. */
class PaperSize(val name: String, val w: Double, val tall: Double) {
    fun shape(sideways: Boolean) = if (sideways) tall to w else w to tall
    companion object {
        val all = listOf(PaperSize("A4", 210.0, 297.0), PaperSize("Long", 210.0, 466.7), PaperSize("A3", 297.0, 420.0), PaperSize("A5", 148.0, 210.0), PaperSize("B4", 250.0, 353.0), PaperSize("B5", 176.0, 250.0),
            PaperSize("Letter", 215.9, 279.4), PaperSize("Legal", 215.9, 355.6), PaperSize("Square", 210.0, 210.0), PaperSize("Slide 16:9", 190.5, 338.7))
        /** Height in page units of a sheet this many millimetres wide and tall. */
        fun height(w: Double, h: Double) = if (abs(h / w - 297.0 / 210) < 1e-3) A4_H else PAGE_W * h / w
        /** Which size a page has, and whether it lies on its side; null for any other. */
        fun of(p: Page): Pair<PaperSize, Boolean>? {
            for (side in booleanArrayOf(false, true)) for (s in all) { val (w, h) = s.shape(side); if (abs(w - p.mm) < .6 && abs(height(w, h) - p.h) < p.h * .04) return s to side }
            return null
        }
    }
}

/** How the sheets follow each other. */
const val DOWN = 0; const val SIDE = 1; const val PAIR = 2
/** Only in notes from 2.5.3: sheets without seams. They become one growing page when opened. */
const val ENDLESS = 3

/** [Page.grow]: an infinite page gets longer as you write; once ended it is a page like any other. */
const val GROWS = 1; const val ENDED = 2
/** Sideways, pages taller than this scroll on their own instead of being shown whole. */
const val TALL = 2300.0

/**
 * Sheets one after another with [gap] units after each: downwards, sideways, or sideways in pairs.
 * Sideways, [shifts] says how far down a page (or pair) hangs, so that a long page can be scrolled
 * while its neighbours stay in view beside it.
 */
class Stack(val pages: List<Page>, val gap: Double, val view: Int = DOWN, private val shifts: Map<String, Double> = emptyMap()) {
    val side = view == SIDE || view == PAIR
    val tops = DoubleArray(pages.size)
    val lefts = DoubleArray(pages.size)
    val width: Double
    val height: Double
    /** What is on screen together at 100%. */
    val span = if (view == PAIR) 2 * PAGE_W + gap else PAGE_W
    /** The last page is infinite: it has no end, and nothing can be pulled up after it. */
    val open = pages.last().grow == GROWS
    /** Some page is too long to be shown whole beside the others. */
    val uneven = side && pages.any { it.h > TALL }

    init {
        if (side) {
            height = pages.filter { it.h <= TALL }.maxOfOrNull { it.h } ?: A4_H
            pages.forEachIndexed { i, p -> lefts[i] = i * (PAGE_W + gap); tops[i] = shift(i) + if (p.h > TALL) 0.0 else (height - p.h) / 2 }
            // The last page of an odd number still has room for its neighbour.
            val n = if (view == PAIR) (pages.size + 1) / 2 * 2 else pages.size
            width = n * (PAGE_W + gap) - gap
        } else {
            var y = 0.0
            pages.forEachIndexed { i, p -> tops[i] = y; y += p.h + gap }
            height = if (open) y - gap else y; width = PAGE_W
        }
    }

    fun map() = pages.indices.associate { pages[it].id to (lefts[it] to tops[it]) }

    /** The page at a point; the gap after a page belongs to that page. */
    fun at(x: Double, y: Double): Int {
        val starts = if (side) lefts else tops; val v = if (side) x else y
        var lo = 0; var hi = pages.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (starts[m] <= v) lo = m else hi = m - 1 }
        return lo
    }
    fun among(x0: Double, y0: Double, x1: Double, y1: Double) = at(x0, y0)..at(x1, y1)
    /** The first page of the pair that [n] belongs to. */
    fun lead(n: Int) = if (view == PAIR) n / 2 * 2 else n

    /** How far down the page or pair of [n] hangs. */
    fun shift(n: Int) = shifts[pages[lead(n)].id] ?: 0.0
    /** How tall the page or pair of [n] is, sideways. */
    fun extent(n: Int): Double { val a = lead(n); var h = height; for (i in a until minOf(pages.size, a + if (view == PAIR) 2 else 1)) if (pages[i].h > h) h = pages[i].h; return h }

    /** Zoom at which a sheet fills the width, or, sideways, at which all of it can be seen. */
    fun fit(w: Double, h: Double) = if (!side) w / PAGE_W else min(w / span, max(h / height, .5 * w / span))

    /** Where the camera stands when page [n] is in the middle. Only for sideways. */
    fun stop(n: Int, w: Double, s: Double) = lefts[lead(n)] - max(0.0, (w / s - span) / 2)

    /** Where the camera rests vertically on the page or pair of [n], measured from its shift, if it wants to be at [y]. */
    fun rest(n: Int, y: Double, h: Double, s: Double): Double { val e = extent(n); return if (e * s <= h) -(h / s - e) / 2 else y.coerceIn(0.0, e - h / s) }

    /** Keeps the camera on the paper: centred when it is narrower than the screen. */
    fun bound(c: Camera, w: Double, h: Double): Camera {
        val s = c.scale
        val x = c.x - Big.ZERO; val y = c.y - Big.ZERO
        if (side) {
            val m = max(0.0, (w / s - span) / 2)
            val bx = x.coerceIn(-m, max(-m, width + m - w / s))
            if (!uneven || s <= fit(w, h) * 1.03) { val n = at(bx + w / s / 2, y); val d = shift(n); return Camera(Big.of(bx), Big.of(d + rest(n, y - d, h, s)), s) }
            // Enlarged, everything on screen can be reached.
            val seen = among(bx, y, bx + w / s, y); val lo = seen.minOf { shift(it) }; val hi = seen.maxOf { shift(it) + extent(it) }
            return Camera(Big.of(bx), Big.of(if ((hi - lo) * s <= h) lo - (h / s - (hi - lo)) / 2 else y.coerceIn(lo, hi - h / s)), s)
        }
        val bx = if (PAGE_W * s <= w) -(w / s - PAGE_W) / 2 else x.coerceIn(0.0, PAGE_W - w / s)
        val by = if (height * s <= h) 0.0 else y.coerceIn(0.0, height - h / s)
        return Camera(Big.of(bx), Big.of(by), s)
    }
}

/** Cutting a long page into sheets. */
object Cuts {
    /**
     * Where each sheet of height [h] starts on a page written on down to [end]. A cut goes between lines of
     * writing if there is such a place in the lower part of the sheet. [spans] are the top and bottom of everything written.
     */
    fun of(end: Double, h: Double, spans: List<Pair<Double, Double>>): List<Double> {
        val all = arrayListOf(0.0)
        while (end > all.last() + h) {
            val from = all.last(); var y = from + h
            while (y > from + h * .6 && spans.any { it.first < y && it.second > y }) y -= 6
            all.add(if (y > from + h * .6) y else from + h)
        }
        return all
    }
    /** Which sheet something belongs to that starts at [top]. */
    fun sheet(cuts: List<Double>, top: Double) = cuts.indexOfLast { it <= top + 1 }.coerceAtLeast(0)
}

/** How far down something on a page reaches. */
val Item.foot get() = (y - Big.ZERO) + bottom / scale
val Item.head get() = (y - Big.ZERO) + top / scale
