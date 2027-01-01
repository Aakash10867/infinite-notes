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
    val dp get() = dp(tip, size)
    val ink get() = if (clear) (color and 0xFFFFFF) or ((opacity * 255 / 100) shl 24) else color
    fun text() = listOf(tip, color, size, line, if (straight) 1 else 0, opacity, if (fit) 1 else 0).joinToString(",")
    fun take(o: Pen) { color = o.color; size = o.size; line = o.line; straight = o.straight; opacity = o.opacity; fit = o.fit }
    companion object {
        /** Fitted to Samsung's own lines at 10 and at 50. */
        fun dp(tip: Int, size: Int) = when (tip) {
            HIGHLIGHTER, ROUND_HIGHLIGHTER -> .6f + size * .3f; CALLIGRAPHY -> 1.75f + size * .085f; BRUSH -> 3.2f + size * .11f
            PEN -> .12f + size * .13f; FOUNTAIN -> .3f + size * .062f; else -> .3f + size * .11f
        }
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

    /** Which colour button on the strip was used last; two of them may hold the same colour. */
    var slotAt = prefs.getInt("slotAt", 0)

    var styleColor = prefs.getInt("styleColor", 0xFFFF7D1B.toInt())
    var styleSize = prefs.getInt("styleSize", 6)
    var textColor = prefs.getInt("textColor", 0xFF252525.toInt())
    /** Letter height in page units; a page is 1000 wide. */
    var textSize = prefs.getInt("textSize", 24)
    var lassoBox = prefs.getBoolean("lassoBox", false)
    var lassoPartly = prefs.getBoolean("lassoPartly", true)

    var tapeColor = prefs.getInt("tapeColor", 0xFFFF7D8A.toInt())
    var tapePattern = prefs.getInt("tapePattern", 6)
    var tapeSize = prefs.getInt("tapeSize", 50)
    var tapeStraight = prefs.getBoolean("tapeStraight", false)
    var tapeFit = prefs.getBoolean("tapeFit", false)
    var eraseTapeOnly = prefs.getBoolean("tonly", false)
    var eraserSize = prefs.getInt("ew", 1)
    var eraseWhole = prefs.getBoolean("whole", false)
    var eraseHighlighterOnly = prefs.getBoolean("honly", false)
    var fixShapes = prefs.getBoolean("fix", false)

    /** Help while writing: a line to write along, words set on it, letters evened out. */
    var helpGuide = prefs.getBoolean("helpGuide", false)
    var helpAlign = prefs.getBoolean("helpAlign", false)
    var helpShape = prefs.getBoolean("helpShape", false)
    val help get() = helpGuide || helpAlign || helpShape
    /** S Pen to text. */
    var toText = prefs.getBoolean("toText", false)
    var tongue = prefs.getString("tongue", null) ?: "en-US"

    fun used(color: Int) { recent.remove(color); recent.add(0, color); while (recent.size > 8) recent.removeAt(8) }

    fun save() = prefs.edit().putString("pens", pens.joinToString(";") { it.text() }).putString("highs", highs.joinToString(";") { it.text() })
        .putString("favourites", favourites.joinToString(";") { it.text() }).putInt("penAt", penAt).putInt("highAt", highAt)
        .putString("slots", slots.joinToString(",")).putString("penSizes", penSizes.joinToString(",")).putString("highSizes", highSizes.joinToString(","))
        .putBoolean("helpGuide", helpGuide).putBoolean("helpAlign", helpAlign).putBoolean("helpShape", helpShape).putBoolean("toText", toText).putString("tongue", tongue)
        .putString("recent", recent.joinToString(",")).putInt("laserStyle", laserStyle).putBoolean("laserRainbow", laserRainbow).putInt("laserColor", laserColor)
        .putInt("ew", eraserSize).putBoolean("whole", eraseWhole).putBoolean("honly", eraseHighlighterOnly).putBoolean("tonly", eraseTapeOnly).putInt("tapeColor", tapeColor).putInt("tapePattern", tapePattern).putInt("tapeSize", tapeSize).putBoolean("tapeStraight", tapeStraight).putBoolean("tapeFit", tapeFit).putBoolean("fix", fixShapes).putInt("slotAt", slotAt).putInt("styleColor", styleColor).putInt("styleSize", styleSize)
        .putInt("textColor", textColor).putInt("textSize", textSize).putBoolean("lassoBox", lassoBox).putBoolean("lassoPartly", lassoPartly).apply()
}
