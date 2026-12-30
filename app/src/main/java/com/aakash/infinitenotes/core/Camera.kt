package com.aakash.infinitenotes.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/** Where the screen is: world position of its top-left corner, and pixels per world unit. */
class Camera(val x: Big, val y: Big, val scale: Double) {

    fun pan(dx: Double, dy: Double) =
        Camera(x.plus(-dx / scale, scale), y.plus(-dy / scale, scale), scale)

    /** Zooms by [factor], keeping whatever is under ([fx], [fy]) in place. */
    fun zoom(fx: Double, fy: Double, factor: Double): Camera {
        val s = (scale * factor).coerceIn(MIN, MAX)
        val fine = maxOf(s, scale)
        return Camera(
            x.plus(fx / scale, fine).plus(-fx / s, s),
            y.plus(fy / scale, fine).plus(-fy / s, s), s)
    }

    companion object {
        // 10^280 in either direction. An atom is 10^10 times smaller than a metre.
        const val MIN = 1e-280
        const val MAX = 1e280
        val HOME = Camera(Big.ZERO, Big.ZERO, 1.0)

        /** A point [t] of the way through a smooth flight from [a] to [b]. */
        fun fly(a: Camera, b: Camera, w: Double, h: Double, t: Double): Camera {
            if (t <= 0) return a
            if (t >= 1) return b
            val s = a.scale.pow(1 - t) * b.scale.pow(t)
            // Pivot on the deeper end, so the journey stays on screen in both directions.
            val zoomIn = b.scale >= a.scale
            val pivot = if (zoomIn) b else a
            val other = if (zoomIn) a else b
            val left = if (zoomIn) 1 - t else t
            val fine = maxOf(pivot.scale, s)
            fun axis(p: Big, o: Big, size: Double): Big {
                val pc = p.plus(size / 2 / pivot.scale, fine)
                val oc = o.plus(size / 2 / other.scale, fine)
                return pc.plus((oc - pc) * left * (other.scale / s), fine).plus(-size / 2 / s, s)
            }
            return Camera(axis(pivot.x, other.x, w), axis(pivot.y, other.y, h), s)
        }

        fun flightMillis(a: Camera, b: Camera): Long =
            (350 + 45 * abs(ln(b.scale / a.scale) / ln(2.0))).coerceAtMost(1800.0).toLong()
    }
}
