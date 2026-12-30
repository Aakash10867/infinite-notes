package com.aakash.infinitenotes

import android.content.Context
import com.aakash.infinitenotes.core.*

/** One pen or highlighter with its own colour, thickness and habits. */
class Pen(val tip: Int, var color: Int, var size: Int, var line: Int = TAPERED, var straight: Boolean = false, var opacity: Int = 100, var fit: Boolean = false) {
    /** Only the ballpoint and the pencil offer line types. */
    val lined get() = tip == PEN || tip == PENCIL
    val clear get() = tip.high || tip == PENCIL
    val kind get() = kindOf(tip, if (lined) line else TAPERED)
    /** Thickness in dp for the number on the slider, 1 to 100. */
    val dp get() = when (tip) {     // measured from Samsung's lines at 10
        HIGHLIGHTER, ROUND_HIGHLIGHTER -> .6f + size * .3f; CALLIGRAPHY -> .4f + size * .24f; BRUSH -> .6f + size * .42f
        PEN -> .3f + size * .115f; FOUNTAIN -> .25f + size * .1f; else -> .3f + size * .11f
    }
    val ink get() = if (clear) (color and 0xFFFFFF) or ((opacity * 255 / 100) shl 24) else color
    fun text() = listOf(tip, color, size, line, if (straight) 1 else 0, opacity, if (fit) 1 else 0).joinToString(",")
    fun take(o: Pen) { color = o.color; size = o.size; line = o.line; straight = o.straight; opacity = o.opacity; fit = o.fit }
    companion object {
        fun of(s: String): Pen { val n = s.split(",").map { it.toInt() }; return Pen(n[0], n[1], n[2], n[3], n[4] == 1, n[5], n[6] == 1) }
    }
}

/** Every pen as you last left it, and the shortcuts on the tool strip. */
class Tools(c: Context) {
    private val prefs = c.getSharedPreferences("tools", Context.MODE_PRIVATE)
    private fun ints(key: String, or: String) = (prefs.getString(key, null) ?: or).split(",").filter { it.isNotEmpty() }.map { it.toInt() }
    private fun pens(key: String, or: List<Pen>) = prefs.getString(key, null)?.split(";")?.filter { it.isNotEmpty() }?.map(Pen::of) ?: or

    val pens = pens("pens", listOf(Pen(FOUNTAIN, 0xFF252525.toInt(), 6), Pen(CALLIGRAPHY, 0xFF252525.toInt(), 10), Pen(PEN, 0xFF252525.toInt(), 6),
        Pen(PENCIL, 0xFF404040.toInt(), 10, opacity = 65), Pen(BRUSH, 0xFF1547FF.toInt(), 14)))
    val highs = pens("highs", listOf(Pen(HIGHLIGHTER, 0xFF9FFF67.toInt(), 50, opacity = 45), Pen(ROUND_HIGHLIGHTER, 0xFFF7EB00.toInt(), 40, opacity = 45)))
    var penAt = prefs.getInt("penAt", 2)
    var highAt = prefs.getInt("highAt", 0)
    val pen get() = pens[penAt]
    val high get() = highs[highAt]

    /** The five colours on the strip, shared by pens and highlighters. */
    val slots = ints("slots", "${0xFF252525.toInt()},${0xFFFE1212.toInt()},${0xFF0028B8.toInt()},${0xFF33FFE4.toInt()},${0xFFF7EB00.toInt()}").toIntArray()
    val penSizes = ints("penSizes", "6,14").toIntArray()
    val highSizes = ints("highSizes", "40,80").toIntArray()
    val recent = ints("recent", "").toMutableList()
    val favourites = pens("favourites", emptyList()).toMutableList()

    var laserStyle = prefs.getInt("laserStyle", LASER_LINE)
    var laserRainbow = prefs.getBoolean("laserRainbow", false)
    var laserColor = prefs.getInt("laserColor", 0xFFFE1212.toInt())

    var eraserSize = prefs.getInt("ew", 1)
    var eraseWhole = prefs.getBoolean("whole", false)
    var eraseHighlighterOnly = prefs.getBoolean("honly", false)
    var fixShapes = prefs.getBoolean("fix", false)

    fun used(color: Int) { recent.remove(color); recent.add(0, color); while (recent.size > 8) recent.removeAt(8) }

    fun save() = prefs.edit().putString("pens", pens.joinToString(";") { it.text() }).putString("highs", highs.joinToString(";") { it.text() })
        .putString("favourites", favourites.joinToString(";") { it.text() }).putInt("penAt", penAt).putInt("highAt", highAt)
        .putString("slots", slots.joinToString(",")).putString("penSizes", penSizes.joinToString(",")).putString("highSizes", highSizes.joinToString(","))
        .putString("recent", recent.joinToString(",")).putInt("laserStyle", laserStyle).putBoolean("laserRainbow", laserRainbow).putInt("laserColor", laserColor)
        .putInt("ew", eraserSize).putBoolean("whole", eraseWhole).putBoolean("honly", eraseHighlighterOnly).putBoolean("fix", fixShapes).apply()
}
