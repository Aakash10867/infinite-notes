package com.aakash.infinitenotes

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import com.aakash.infinitenotes.core.*
import kotlin.math.ceil
import kotlin.math.ln

/** Translates between our saved strokes and Google's ink engine. */
object Ink {
    private val pen by lazy { StockBrushes.pressurePen() }
    private val highlighter by lazy { StockBrushes.highlighter() }

    fun brush(kind: Int, color: Int, width: Float, detail: Int = 0): Brush {
        var eps = 0.1f
        repeat(detail) { eps /= 4 }
        return Brush.createWithColorIntArgb(if (kind == HIGHLIGHTER) highlighter else pen, color, width, eps)
    }

    /** Curves are re-cut finer as you zoom into them, so edges never look faceted. */
    fun detailFor(k: Double) = if (k <= 2.5) 0 else ceil(ln(k / 2.5) / ln(4.0)).toInt().coerceIn(1, 3)

    fun points(b: StrokeInputBatch): Points {
        val n = b.size
        val p = Points(FloatArray(n), FloatArray(n), IntArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
        val s = StrokeInput()
        for (i in 0 until n) {
            b.populate(i, s)
            p.x[i] = s.x; p.y[i] = s.y; p.t[i] = s.elapsedTimeMillis.toInt()
            p.pressure[i] = if (s.hasPressure) s.pressure else -1f
            p.tilt[i] = if (s.hasTilt) s.tiltRadians else -1f
            p.orient[i] = if (s.hasOrientation) s.orientationRadians else -1f
        }
        return p
    }

    fun shape(i: Item, detail: Int = 0) {
        val p = i.pts
        val old = i.mesh as? Stroke
        val brush = brush(i.kind, i.color, i.width, detail)
        i.mesh = if (old != null) old.copy(brush) else {
            val b = MutableStrokeInputBatch()
            for (n in 0 until p.size) {
                // The engine rejects an exact repeat of the previous sample.
                if (n > 0 && p.t[n] == p.t[n - 1] && p.x[n] == p.x[n - 1] && p.y[n] == p.y[n - 1]) continue
                b.add(InputToolType.STYLUS, p.x[n], p.y[n], p.t[n].toLong(),
                    pressure = if (p.pressure[n] < 0) StrokeInput.NO_PRESSURE else p.pressure[n],
                    tiltRadians = if (p.tilt[n] < 0) StrokeInput.NO_TILT else p.tilt[n],
                    orientationRadians = if (p.orient[n] < 0) StrokeInput.NO_ORIENTATION else p.orient[n])
            }
            Stroke(brush, b)
        }
        i.detail = detail
    }
}
