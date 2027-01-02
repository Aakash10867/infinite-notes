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
/** Typed text. Its points are its two corners and, third, its line height; its width is the letter size. */
const val TEXT = 7
/** A picture. Its points are its corners, clockwise from the top left; its text says which file, and which part of it. */
const val IMAGE = 8
/** A strip of tape that covers what is under it. Its text names its pattern; empty for a plain colour. */
const val TAPE = 9
/** A sticky note. On the page it is a small icon, whose corners are its points; its text holds all that is on it, see [Memo]. */
const val STICKY = 10
/** A table: its text is a [Grid], its width the size of its letters, its points its corners. */
const val TABLE = 11

const val TAPERED = 0
const val SOLID = 1
const val DASHED = 2
const val DOTTED = 3

fun kindOf(tip: Int, line: Int = TAPERED, exact: Boolean = false) = tip or (line shl 4) or (if (exact) 64 else 0)
val Int.tip get() = this and 15
val Int.line get() = (this shr 4) and 3
/** Straightened lines and tidied shapes: drawn through their points as they are, with sharp corners. */
val Int.exact get() = this and 64 != 0
/** Locked in place: nothing on the page can select, move, erase or recolour it. */
const val PINNED = 128
val Int.pinned get() = this and PINNED != 0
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
    val text: String? = null,
    val born: Long = 0,          // when it was written, by the clock; stays the same however it is changed later
) {
    val typed get() = kind.tip == TEXT
    val pictured get() = kind.tip == IMAGE
    val taped get() = kind.tip == TAPE
    val sticky get() = kind.tip == STICKY
    val table get() = kind.tip == TABLE
    /** Fills its box, and always stands upright. */
    val block get() = typed || sticky || table
    /** Drawn below all writing, and above it. */
    val under get() = pictured || table
    val over get() = taped || sticky
    /** Written or drawn, as opposed to typed text and pictures. */
    val inked get() = kind.tip < TEXT
    private val edge = if (kind.tip == TAPE) width / 2 else if (kind.tip >= TEXT) 0f else width
    val left = (pts.x.minOrNull() ?: 0f) - edge
    val top = (pts.y.minOrNull() ?: 0f) - edge
    val right = (pts.x.maxOrNull() ?: 0f) + edge
    val bottom = (pts.y.maxOrNull() ?: 0f) + edge

    /** The same thing with some of it changed, as a new item: nothing on a page is ever edited in place. */
    fun with(x: Big = this.x, y: Big = this.y, scale: Double = this.scale, z: Double = this.z, kind: Int = this.kind, color: Int = this.color,
             width: Float = this.width, pts: Points = this.pts, page: String? = this.page, text: String? = this.text) =
        Item(java.util.UUID.randomUUID().toString(), x, y, scale, z, kind, color, width, pts, page, text, born)

    /** Who made it, if it was somebody else. */
    @JvmField var by: String? = null
    /** In a shared book only its maker can change it. */
    @JvmField var held = false
    /** Nothing on the page can select, move, erase or recolour it. */
    val fixed get() = kind.pinned || held || veiled
    /** Put out of sight with the eye, for now. */
    val veiled get() = if (by == null) eye == HERS else eye == MINE
    companion object { /** Whose writing is shown in the note that is open. */ @JvmStatic @Volatile var eye = BOTH; const val BOTH = 0; const val MINE = 1; const val HERS = 2 }

    // Position relative to the scene's current reference point; see Scene.
    @JvmField var rx = 0.0
    @JvmField var ry = 0.0

    /** Renderable shape and its level of detail, owned by the view. */
    @JvmField var mesh: Any? = null
    @JvmField var detail = -1
}
