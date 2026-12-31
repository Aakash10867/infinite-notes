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
) {
    fun with(paper: Int = this.paper, tint: Int = this.tint, h: Double = this.h, mm: Double = this.mm) = Page(id, h, paper, tint, pdf, pdfPage, mm)
    /** One millimetre on A4 against one here: rulings are drawn this much larger. */
    val fine get() = (A4_MM / mm).coerceIn(.25, 2.5)
}

/** A paper size in millimetres, standing up. */
class PaperSize(val name: String, val w: Double, val tall: Double) {
    fun shape(sideways: Boolean) = if (sideways) tall to w else w to tall
    companion object {
        val all = listOf(PaperSize("A4", 210.0, 297.0), PaperSize("Long", 210.0, 466.7), PaperSize("A3", 297.0, 420.0), PaperSize("A5", 148.0, 210.0), PaperSize("B5", 176.0, 250.0),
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
const val DOWN = 0; const val SIDE = 1; const val PAIR = 2; const val ENDLESS = 3

/**
 * Sheets one after another with [gap] units after each: downwards, sideways, or sideways in pairs.
 * [ENDLESS] is downwards without any seams.
 */
class Stack(val pages: List<Page>, val gap: Double, val view: Int = DOWN) {
    val side = view == SIDE || view == PAIR
    val tops = DoubleArray(pages.size)
    val lefts = DoubleArray(pages.size)
    val width: Double
    val height: Double
    /** What is on screen together at 100%. */
    val span = if (view == PAIR) 2 * PAGE_W + gap else PAGE_W

    init {
        if (side) {
            height = pages.maxOf { it.h }
            pages.forEachIndexed { i, p -> lefts[i] = i * (PAGE_W + gap); tops[i] = (height - p.h) / 2 }
            // The last page of an odd number still has room for its neighbour.
            val n = if (view == PAIR) (pages.size + 1) / 2 * 2 else pages.size
            width = n * (PAGE_W + gap) - gap
        } else {
            var y = 0.0
            pages.forEachIndexed { i, p -> tops[i] = y; y += p.h + gap }
            height = y; width = PAGE_W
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

    /** Zoom at which a sheet fills the width, or, sideways, at which all of it can be seen. */
    fun fit(w: Double, h: Double) = if (!side) w / PAGE_W else min(w / span, max(h / height, .5 * w / span))

    /** Where the camera stands when page [n] is in the middle. Only for sideways. */
    fun stop(n: Int, w: Double, s: Double) = lefts[lead(n)] - max(0.0, (w / s - span) / 2)

    /** Keeps the camera on the paper: centred when it is narrower than the screen. */
    fun bound(c: Camera, w: Double, h: Double): Camera {
        val s = c.scale
        val x = c.x - Big.ZERO; val y = c.y - Big.ZERO
        if (side) {
            val m = max(0.0, (w / s - span) / 2)
            val end = max(-m, width + m - w / s)
            return Camera(Big.of(x.coerceIn(-m, end)), Big.of(if (height * s <= h) -(h / s - height) / 2 else y.coerceIn(0.0, height - h / s)), s)
        }
        val bx = if (PAGE_W * s <= w) -(w / s - PAGE_W) / 2 else x.coerceIn(0.0, PAGE_W - w / s)
        val by = if (height * s <= h) 0.0 else y.coerceIn(0.0, height - h / s)
        return Camera(Big.of(bx), Big.of(by), s)
    }
}
