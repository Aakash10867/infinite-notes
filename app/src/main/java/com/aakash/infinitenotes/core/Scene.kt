package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Ink too small to see at this zoom: where its marker goes, and what it stands for. */
class Dot(val sx: Float, val sy: Float, val items: List<Item>)

/** All strokes on a page. Exact positions are turned into fast doubles around a nearby reference. */
class Scene {
    val items = ArrayList<Item>()
    private var refX = Big.ZERO
    private var refY = Big.ZERO
    private var camX = 0.0
    private var camY = 0.0
    private var scale = 1.0

    private var at: Map<String, Pair<Double, Double>> = emptyMap()

    /** Where each page starts. Moving a page moves its ink, without touching the ink itself. */
    fun setPages(at: Map<String, Pair<Double, Double>>) { this.at = at; for (i in items) place(i) }

    fun add(i: Item) {
        place(i)
        var at = items.size
        while (at > 0 && items[at - 1].z > i.z) at--
        items.add(at, i)
    }

    fun remove(i: Item) { items.remove(i) }

    /** Works out where an item goes; also for ink that is only being previewed. */
    fun place(i: Item) { val p = at[i.page]; i.rx = i.x - refX + (p?.first ?: 0.0); i.ry = i.y - refY + (p?.second ?: 0.0) }

    fun look(c: Camera) {
        scale = c.scale
        camX = c.x - refX
        camY = c.y - refY
        if (max(abs(camX), abs(camY)) * scale > 1e11) {
            refX = c.x; refY = c.y; camX = 0.0; camY = 0.0
            for (i in items) place(i)
        }
    }

    // Screen mapping for the camera last given to look(): screen = local * k + (ox, oy)
    fun k(i: Item) = scale / i.scale
    fun ox(i: Item) = (i.rx - camX) * scale
    fun oy(i: Item) = (i.ry - camY) * scale

    fun visible(i: Item, w: Float, h: Float, pad: Float = 0f): Boolean {
        val k = k(i); val ox = ox(i); val oy = oy(i)
        return ox + i.right * k > -pad && ox + i.left * k < w + pad &&
            oy + i.bottom * k > -pad && oy + i.top * k < h + pad
    }

    /** Camera showing [which] with a margin, never closer than the ink was written. */
    fun fit(which: List<Item>, w: Double, h: Double): Camera {
        if (which.isEmpty()) return Camera.HOME
        var l = Double.MAX_VALUE; var t = l; var r = -l; var b = -l; var limit = l
        for (i in which) {
            l = min(l, i.rx + i.left / i.scale); r = max(r, i.rx + i.right / i.scale)
            t = min(t, i.ry + i.top / i.scale); b = max(b, i.ry + i.bottom / i.scale)
            limit = min(limit, i.scale)
        }
        val s = min(limit, min(w * 0.84 / (r - l), h * 0.84 / (b - t)))
        return Camera(refX.plus((l + r) / 2 - w / 2 / s, s), refY.plus((t + b) / 2 - h / 2 / s, s), s)
    }

    fun dots(w: Float, h: Float, limit: Float): List<Dot> {
        val cell = limit
        val grid = HashMap<Long, ArrayList<Item>>()
        fun key(cx: Int, cy: Int) = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)
        for (i in items) {
            val k = k(i)
            if (k > 0.125 || max(i.right - i.left, i.bottom - i.top) * k > limit || !visible(i, w, h)) continue
            val sx = ox(i) + (i.left + i.right) / 2 * k
            val sy = oy(i) + (i.top + i.bottom) / 2 * k
            grid.getOrPut(key(floor(sx / cell).toInt(), floor(sy / cell).toInt())) { ArrayList() }.add(i)
        }
        val out = ArrayList<Dot>()
        while (grid.isNotEmpty()) {
            val group = ArrayList<Item>()
            val stack = ArrayDeque<Long>()
            stack.add(grid.keys.first())
            while (stack.isNotEmpty()) {
                val c = stack.removeLast()
                group.addAll(grid.remove(c) ?: continue)
                val cx = (c shr 32).toInt(); val cy = c.toInt()
                for (dx in -1..1) for (dy in -1..1) stack.add(key(cx + dx, cy + dy))
            }
            var l = 1e30; var t = l; var r = -l; var b = -l
            for (i in group) {
                val k = k(i); val ox = ox(i); val oy = oy(i)
                l = min(l, ox + i.left * k); r = max(r, ox + i.right * k)
                t = min(t, oy + i.top * k); b = max(b, oy + i.bottom * k)
            }
            if (max(r - l, b - t) <= limit * 1.3)
                out.add(Dot(((l + r) / 2).toFloat(), ((t + b) / 2).toFloat(), group))
        }
        return out
    }
}
