package com.aakash.infinitenotes

import android.graphics.Bitmap
import android.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushBehavior.Source
import androidx.ink.brush.BrushBehavior.Target
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushPaint
import androidx.ink.brush.BrushTip
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import com.aakash.infinitenotes.core.*
import kotlin.math.ceil
import kotlin.math.ln

/** Translates between our saved strokes and Google's ink engine, and defines how each pen writes. */
@OptIn(ExperimentalInkCustomBrushApi::class)
@Suppress("RestrictedApi")
object Ink {
    private val families = HashMap<Int, BrushFamily>()

    @Synchronized private fun family(kind: Int): BrushFamily = (kind and PINNED.inv()).let { k -> families.getOrPut(k) { make(k) } }

    fun brush(kind: Int, color: Int, width: Float, detail: Int = 0): Brush {
        var eps = 0.1f
        repeat(detail) { eps /= 4 }
        return Brush.createWithColorIntArgb(family(kind), color, width, eps)
    }

    /** As [from] goes from a to b, the tip's [to] goes from x to y. [lag] softens sudden changes. */
    private fun b(from: Source, a: Float, b: Float, to: Target, x: Float, y: Float, lag: Long = 0) =
        BrushBehavior(source = from, target = to, sourceValueRangeStart = a, sourceValueRangeEnd = b,
            targetModifierRangeStart = x, targetModifierRangeEnd = y, responseTimeMillis = lag)

    private fun make(kind: Int): BrushFamily {
        // A straightened line or tidied shape has the same thickness all along.
        val line = if (kind.exact && kind.line == TAPERED) SOLID else kind.line
        val size = Target.SIZE_MULTIPLIER
        val turn = b(Source.DIRECTION_ABOUT_ZERO_IN_RADIANS, -3.14159f, 3.14159f, Target.ROTATION_OFFSET_IN_RADIANS, -3.14159f, 3.14159f)
        val plain = BrushPaint()
        val paint = if (kind.tip == PENCIL) BrushPaint(textureLayers = listOf(BrushPaint.TextureLayer("grain", 220f, 220f))) else plain
        // Lines that thin out at both ends, over this many widths.
        fun ends(start: Float, end: Float, thin: Float) = if (line != TAPERED) emptyList() else listOf(
            b(Source.DISTANCE_TRAVELED_IN_MULTIPLES_OF_BRUSH_SIZE, 0f, start, size, thin, 1f),
            b(Source.DISTANCE_REMAINING_IN_MULTIPLES_OF_BRUSH_SIZE, 0f, end, size, thin, 1f))
        val press = Source.NORMALIZED_PRESSURE
        val speed = Source.SPEED_IN_MULTIPLES_OF_BRUSH_SIZE_PER_SECOND
        val f = when {
            kind.tip == HIGHLIGHTER -> StockBrushes.highlighter(SelfOverlap.DISCARD)
            kind.tip == ROUND_HIGHLIGHTER -> BrushFamily(tip = BrushTip(), paint = BrushPaint(selfOverlap = SelfOverlap.DISCARD))
            line == DASHED -> BrushFamily(tip = BrushTip(scaleX = 4f, scaleY = 1f, particleGapDistanceScale = 6.5f, behaviors = listOf(turn)), paint = paint)
            line == DOTTED -> BrushFamily(tip = BrushTip(particleGapDistanceScale = 2.1f), paint = paint)
            kind.tip == FOUNTAIN -> BrushFamily(tip = BrushTip(behaviors = listOf(
                b(press, .05f, .95f, size, .5f, 1.7f, 40), b(speed, 80f, 800f, size, 1.15f, .6f, 60)) + ends(2f, 3f, .5f)), paint = plain)
            // A flat nib held at 45 degrees: thick one way, thin the other.
            kind.tip == CALLIGRAPHY -> BrushFamily(tip = BrushTip(scaleX = 1.55f, scaleY = .4f, cornerRounding = .1f, rotationDegrees = -45f, behaviors = listOf(
                b(press, .05f, .95f, size, .75f, 1.25f, 40))), paint = plain)
            kind.tip == PENCIL -> BrushFamily(tip = BrushTip(behaviors = listOf(
                b(press, 0f, .8f, Target.OPACITY_MULTIPLIER, .3f, 1f, 30), b(press, .05f, .95f, size, .85f, 1.2f, 40),
                // Laid on its side it shades instead of writing.
                b(Source.TILT_IN_RADIANS, .85f, 1.25f, size, 1f, 5f, 60), b(Source.TILT_IN_RADIANS, .85f, 1.25f, Target.OPACITY_MULTIPLIER, 1f, .5f, 60))), paint = paint)
            kind.tip == BRUSH -> BrushFamily(tip = BrushTip(behaviors = listOf(
                b(press, .03f, .9f, size, .45f, 1.7f, 50)) + ends(2.5f, 1f, .3f)), paint = BrushPaint(textureLayers = listOf(BrushPaint.TextureLayer("bristle", 160f, 160f))))
            line == SOLID -> StockBrushes.marker()
            // Starts firm and thins as the hand speeds up.
            else -> BrushFamily(tip = BrushTip(behaviors = listOf(b(press, .05f, .95f, size, .7f, 1.4f, 40), b(speed, 60f, 700f, size, 1.2f, .68f, 90))), paint = plain)
        }
        return if (kind.exact) f.copy(inputModel = BrushFamily.EXPERIMENTAL_NAIVE_MODEL) else f
    }

    /** Paper grain: mostly solid, with flecks of paper showing through. [least] is how faint a fleck gets. */
    private val grain by lazy { flecks(.12f, .22f, 2.6f) }
    private val bristle by lazy { flecks(.72f, .0f, 3.6f) }
    private fun flecks(least: Float, from: Float, rise: Float): Bitmap {
        val n = 256; val r = java.util.Random(7)
        val a = FloatArray(n * n) { r.nextFloat() }
        fun at(x: Int, y: Int) = a[(y and 255) * n + (x and 255)]
        return Bitmap.createBitmap(IntArray(n * n) { i ->
            val x = i % n; val y = i / n
            val soft = (at(x, y) * 2 + at(x + 1, y) + at(x, y + 1) + at(x - 1, y) + at(x, y - 1)) / 6
            Color.argb((((soft - from) * rise).coerceIn(least, 1f) * 255).toInt(), 255, 255, 255)
        }, n, n, Bitmap.Config.ARGB_8888)
    }
    val textures = TextureBitmapStore { when (it) { "grain" -> grain; "bristle" -> bristle; else -> null } }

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
        if (i.pictured) { Photo.of(i); i.detail = 9; return }
        if (i.typed) { i.mesh = Type.lay(i); i.detail = 9; return }
        if (i.table) { Extras.laid(i); i.detail = 9; return }
        if (i.sticky) { Extras.memo(i).items.forEach { shape(it) }; i.detail = 9; return }
        if (i.taped) { i.detail = 9; return }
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
