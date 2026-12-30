package com.aakash.infinitenotes.core

/** Pen samples in the pixels of the screen they were written on. */
class Points(
    val x: FloatArray, val y: FloatArray, val t: IntArray,
    val pressure: FloatArray, val tilt: FloatArray, val orient: FloatArray,
) {
    val size get() = x.size
}

const val PEN = 0
const val HIGHLIGHTER = 1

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
