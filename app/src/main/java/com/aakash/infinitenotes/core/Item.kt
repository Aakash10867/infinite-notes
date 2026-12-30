package com.aakash.infinitenotes.core

/** Pen samples in the pixels of the screen they were written on. */
class Points(
    val x: FloatArray, val y: FloatArray, val t: IntArray,
    val pressure: FloatArray, val tilt: FloatArray, val orient: FloatArray,
) {
    val size get() = x.size
}

// What wrote a stroke. The kind saved with it is the tip, plus the line type, plus whether it is an exact shape.
const val PEN = 0                  // ballpoint
const val HIGHLIGHTER = 1          // flat tip
const val FOUNTAIN = 2
const val CALLIGRAPHY = 3
const val PENCIL = 4
const val BRUSH = 5
const val ROUND_HIGHLIGHTER = 6

const val TAPERED = 0
const val SOLID = 1
const val DASHED = 2
const val DOTTED = 3

fun kindOf(tip: Int, line: Int = TAPERED, exact: Boolean = false) = tip or (line shl 4) or (if (exact) 64 else 0)
val Int.tip get() = this and 15
val Int.line get() = (this shr 4) and 3
/** Straightened lines and tidied shapes: drawn through their points as they are, with sharp corners. */
val Int.exact get() = this and 64 != 0
val Int.high get() = tip == HIGHLIGHTER || tip == ROUND_HIGHLIGHTER

/** One stroke. Never modified: erasing part of it replaces it with new pieces. */
class Item(
    val id: String,
    val x: Big, val y: Big,      // world position of the screen corner when it was written
    val scale: Double,           // zoom it was written at
    val z: Double,               // drawing order
    val kind: Int, val color: Int, val width: Float,
    val pts: Points,
    val page: String? = null,    // on a paged note, positions count from this page's corner
) {
    val left = (pts.x.minOrNull() ?: 0f) - width
    val top = (pts.y.minOrNull() ?: 0f) - width
    val right = (pts.x.maxOrNull() ?: 0f) + width
    val bottom = (pts.y.maxOrNull() ?: 0f) + width

    // Position relative to the scene's current reference point; see Scene.
    @JvmField var rx = 0.0
    @JvmField var ry = 0.0

    /** Renderable shape and its level of detail, owned by the view. */
    @JvmField var mesh: Any? = null
    @JvmField var detail = -1
}
