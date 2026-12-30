package com.aakash.infinitenotes.core

const val PAGE_W = 1000.0
const val A4_H = 1414.0

/** One sheet, [PAGE_W] units wide. [pdf] is the imported file it shows, if any. Never modified. */
class Page(
    val id: String, val h: Double = A4_H, val paper: Int = 0, val tint: Int = -1,
    val pdf: String? = null, val pdfPage: Int = 0,
) {
    fun with(paper: Int = this.paper, tint: Int = this.tint) = Page(id, h, paper, tint, pdf, pdfPage)
}

/** Sheets stacked top to bottom with [gap] units after each one. */
class Stack(val pages: List<Page>, val gap: Double) {
    val tops = DoubleArray(pages.size)
    val height: Double

    init {
        var y = 0.0
        pages.forEachIndexed { i, p -> tops[i] = y; y += p.h + gap }
        height = y
    }

    fun map() = pages.indices.associate { pages[it].id to tops[it] }

    /** The page at height [y]; the gap below a page belongs to that page. */
    fun at(y: Double): Int {
        var lo = 0; var hi = pages.size - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (tops[m] <= y) lo = m else hi = m - 1 }
        return lo
    }

    /** Keeps the camera on the paper: centred when it is narrower than the screen. */
    fun bound(c: Camera, w: Double, h: Double): Camera {
        val s = c.scale
        val x = c.x - Big.ZERO; val y = c.y - Big.ZERO
        val bx = if (PAGE_W * s <= w) -(w / s - PAGE_W) / 2 else x.coerceIn(0.0, PAGE_W - w / s)
        val by = if (height * s <= h) 0.0 else y.coerceIn(0.0, height - h / s)
        return Camera(Big.of(bx), Big.of(by), s)
    }
}
