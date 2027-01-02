package com.aakash.infinitenotes

import com.aakash.infinitenotes.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class CoreTest {
    private fun line(vararg xy: Float) = Points(
        FloatArray(xy.size / 2) { xy[it * 2] }, FloatArray(xy.size / 2) { xy[it * 2 + 1] },
        IntArray(xy.size / 2) { it * 5 }, FloatArray(xy.size / 2) { .5f }, FloatArray(xy.size / 2), FloatArray(xy.size / 2))
    private fun item(c: Camera, p: Points, z: Double = 0.0) = Item("$z", c.x, c.y, c.scale, z, PEN, 0, 4f, p)

    @Test fun voicesAreMatchedAcrossParts() {
        fun say(who: String, from: Long, n: Int) = Talk.Say(who, (0 until n).map { Talk.Word(if (it == n - 1) "end." else "w$it", from + it * 400, from + it * 400 + 300) })
        // The professor is "a" in the first part and "x" in the second; a student speaks right across the seam.
        val one = Talk.Piece(0, 120_000, listOf(say("a", 0, 150), say("b", 62_000, 10), say("a", 70_000, 75), say("c", 101_000, 47)))
        val two = Talk.Piece(100_000, 220_000, listOf(say("y", 101_000, 60), say("x", 130_000, 150), say("z", 192_000, 8)))
        val all = Talk.join(listOf(two, one)); assertEquals(listOf(0, 1, 0, 2, 0, 3), all.map { it.who }.fold(ArrayList<Int>()) { l, w -> if (l.lastOrNull() != w) l.add(w); l })
        val w = all.flatMap { it.words }.map { it.at }; assertEquals(w.sorted(), w); assertEquals("nothing twice", w.size, w.distinct().size)
        assertEquals(Talk.pack(one.says), Talk.pack(Talk.unpack(Talk.pack(one.says)))); assertEquals("1:02:09", Talk.clock(3729_000))
        assertNull(Talk.next(0, 700_000, true)); assertEquals(0L to 720_000L, Talk.next(0, 730_000, true)); assertEquals(700_000L to 745_000L, Talk.next(720_000, 745_000, false)); assertEquals(0L to 745_000L, Talk.next(0, 745_000, false)); assertNull(Talk.next(745_000, 745_000, false))
    }

    @Test fun soundIsCutAtItsFrames() {
        val o = java.io.ByteArrayOutputStream(); val sizes = listOf(100, 255, 8, 700, 2040); for (n in sizes) { o.write(Adts.header(n)); o.write(ByteArray(n)) }; val all = o.toByteArray()
        val got = ArrayList<Int>(); Adts.scan(all.inputStream(), all.size.toLong()) { _, at, len -> got.add(len - 7); assertEquals(0xFF.toByte(), all[at.toInt()]) }; assertEquals(sizes, got)
        got.clear(); Adts.scan(all.copyOf(all.size - 5).inputStream(), all.size - 5L) { _, _, len -> got.add(len - 7) }; assertEquals("a torn last frame", sizes.dropLast(1), got)
    }

    @Test fun writingIsSortedIntoLines() {
        // "Hello!" underlined, then "My Name is" beside it with "Aakash!" just below, as on his page.
        val m = ArrayList<Rows.Mark>(); fun word(x: Float, y: Float, n: Int, h: Float = 30f) { for (k in 0 until n) m.add(Rows.Mark(x + k * 20, y + (k % 3) * 2, x + k * 20 + 16, y + h + if (k == 1) 12 else 0)) }
        word(80f, 310f, 5); m.add(Rows.Mark(180f, 343f, 183f, 346f)); m.add(Rows.Mark(70f, 353f, 205f, 359f)); word(230f, 300f, 2); word(282f, 303f, 4); word(370f, 305f, 1); word(280f, 340f, 6)
        val rows = Rows.of(m); assertEquals(2, rows.size); assertEquals(listOf(0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12, 13), rows[0]); assertEquals((14..19).toList(), rows[1])
        assertEquals(emptyList<List<Int>>(), Rows.of(emptyList()))
    }

    @Test fun searchForgivesSmallMistakes() {
        val w = Words.of("My Name is Aakash!"); assertEquals(listOf("my", "name", "is", "aakash"), w)
        assertTrue(Words.all("hello! my name is ¦ hello my names akash", w)); assertFalse(Words.all("hello bro", w)); assertFalse(Words.has("hell", "help")); assertTrue(Words.has("covariancc matrix", "covariance"))
        assertEquals(listOf(1, 2), Words.lines(listOf("this is it", "Hello! My Name is", "Aakash!"), w)); assertEquals(listOf(0), Words.lines(listOf("so my name is Aakash", "Aakash!"), w))
    }

    @Test fun modelsAreTriedInOrder() {
        val have = listOf("gemini-3-flash-preview", "gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite-preview", "gemini-3.1-flash-lite", "gemini-4-helium", "gemini-4-live", "gemma-4-31b-it", "gemini-3.1-flash-image")
        assertEquals(listOf("gemini-4-helium", "gemini-3.5-flash", "gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b-it"), Ladder.order(have, true))
        assertEquals("gemini-3.5-flash-lite", Ladder.order(have, false).first())
        assertEquals(500, Ladder.limits("gemini-3.1-flash-lite").second); assertEquals(20, Ladder.limits("gemini-4-helium").second)
        // 07:30 UTC on 1 January is still the day before in California.
        assertEquals("2026-365", Ladder.day(1798788600000L)); assertEquals(60, Ladder.rest(429, "PerMinute")); assertTrue(Ladder.rest(429, "GenerateRequestsPerDay") > 3600)
    }

    @Test fun bigRoundTrips() {
        for (d in listOf(1.0, -3.75, 1e-250, 7e200, 0.1, -1e-300)) {
            assertEquals(d, Big.of(d) - Big.ZERO, 0.0)
            assertEquals(d, Big.parse(Big.of(d).toString()) - Big.ZERO, 0.0)
        }
        assertEquals(3.5, Big.of(11.5).modPow2(3), 0.0)
        assertEquals(4.5, Big.of(-11.5).modPow2(3), 0.0)
    }

    /** Write a stroke, dive 10^250 deep, write another, come all the way back: nothing moved. */
    @Test fun deepZoomStaysExact() {
        val s = Scene()
        var c = Camera.HOME.pan(-1234.5, 777.0)
        val top = item(c, line(800f, 500f, 900f, 520f), 0.0)
        s.add(top)
        var n = 0
        while (c.scale < 1e250) { c = c.zoom(800.0 + n % 7, 500.0 - n % 5, 3.7); n++ }
        val deep = item(c, line(100f, 100f, 400f, 300f), 1.0)
        s.add(deep)
        s.look(c)
        assertEquals(0.0, s.ox(deep), 1e-6)
        val moved = c.pan(37.0, -12.0)
        s.look(moved)
        assertEquals(37.0, s.ox(deep), 0.01)
        assertEquals(-12.0, s.oy(deep), 0.01)
        while (c.scale > 1.0) { c = c.zoom(700.0, 400.0, 1 / 2.9) }
        s.look(c)
        val dots = s.dots(1e7f, 1e7f, 16f)
        assertEquals(1, dots.size)
        assertSame(deep, dots[0].items[0])
        // Tapping the dot lands on the deep stroke.
        val back = s.fit(dots[0].items, 2000.0, 1200.0)
        s.look(back)
        assertTrue(s.visible(deep, 2000f, 1200f))
        assertEquals(1000.0, s.ox(deep) + 250 * s.k(deep), 1.0)
        assertEquals(600.0, s.oy(deep) + 200 * s.k(deep), 1.0)
    }

    @Test fun flightReachesBothEnds() {
        val a = Camera.HOME
        var b = a; repeat(60) { b = b.zoom(900.0, 300.0, 5.0) }
        for ((p, q) in listOf(a to b, b to a)) {
            val near0 = Camera.fly(p, q, 2000.0, 1200.0, 1e-9)
            val near1 = Camera.fly(p, q, 2000.0, 1200.0, 1 - 1e-9)
            assertTrue(abs((near0.x - p.x) * p.scale) < 1)
            assertTrue(abs((near1.x - q.x) * q.scale) < 1)
            // The deep place is on screen for the whole flight.
            for (i in 1..99) {
                val m = Camera.fly(p, q, 2000.0, 1200.0, i / 100.0)
                val sx = (b.x - m.x) * m.scale
                assertTrue("$sx", sx > -2000 && sx < 2000)
            }
        }
    }

    @Test fun ordinaryWritingGetsNoDots() {
        val s = Scene()
        s.add(item(Camera.HOME, line(10f, 10f, 11f, 11f)))        // a full stop
        s.look(Camera.HOME)
        assertEquals(0, s.dots(2000f, 1200f, 16f).size)
        s.look(Camera.HOME.zoom(0.0, 0.0, 0.01))
        assertEquals(1, s.dots(2000f, 1200f, 16f).size)
    }

    @Test fun eraserCutsOnlyWhatItTouches() {
        val p = line(0f, 0f, 100f, 0f)
        assertNull(Eraser.cut(p, 50f, 50f, 60f, 50f, 10f))
        val two = Eraser.cut(p, 50f, -30f, 50f, 30f, 10f)!!
        assertEquals(2, two.size)
        assertEquals(40f, two[0].x.last(), 3f)
        assertEquals(60f, two[1].x.first(), 3f)
        assertEquals(100f, two[1].x.last(), 0f)
        assertEquals(0, Eraser.cut(p, 0f, 0f, 100f, 0f, 10f)!!.size)
        assertTrue(Eraser.hits(p, 50f, -500f, 50f, 500f, 1f))     // a fast swipe between samples
    }

    @Test fun orderIsKeptWhenInkReturns() {
        val s = Scene()
        val i = (0..3).map { item(Camera.HOME, line(0f, 0f, 1f, 1f), it.toDouble()) }
        i.forEach(s::add); s.remove(i[1]); s.add(i[1])
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0), s.items.map { it.z })
    }

    /** Adding a page in the middle carries the ink below it along, and nothing else moves. */
    @Test fun insertingAPageShiftsLaterInk() {
        val pages = (0..4).map { Page("p$it") }
        val a = Stack(pages, 40.0)
        val s = Scene().apply { setPages(a.map()) }
        val on = { p: String, z: Double -> Item("i$z", Big.of(100.0), Big.of(200.0), 1.0, z, PEN, 0, 4f, line(0f, 0f, 5f, 5f), p) }
        val early = on("p1", 0.0); val late = on("p3", 1.0)
        s.add(early); s.add(late); s.look(Camera.HOME)
        val e = s.oy(early); val l = s.oy(late)
        val b = Stack(pages.toMutableList().apply { add(2, Page("new")) }, 40.0)
        s.setPages(b.map())
        assertEquals(e, s.oy(early), 1e-9)
        assertEquals(l + A4_H + 40, s.oy(late), 1e-9)
        assertEquals(2, b.at(0.0, b.tops[2] + 10)); assertEquals(1, b.at(0.0, b.tops[2] - 10)); assertEquals(5, b.at(0.0, 1e9)); assertEquals(0, b.at(0.0, -5.0))
    }

    @Test fun cameraStaysOnThePaper() {
        val st = Stack(listOf(Page("a"), Page("b")), 40.0)
        val c = st.bound(Camera(Big.of(-900.0), Big.of(99999.0), 2.0), 2000.0, 1200.0)
        assertEquals(0.0, c.x - Big.ZERO, 0.0)
        assertEquals(st.height - 600, c.y - Big.ZERO, 1e-9)
        assertEquals(-500.0, st.bound(Camera(Big.ZERO, Big.ZERO, 1.0), 2000.0, 1200.0).x - Big.ZERO, 1e-9)
    }
}

class ShapesTest {
    private val r = java.util.Random(4)
    private fun shake(amount: Double, n: Int = 90, f: (Double) -> Pair<Double, Double>): Pair<FloatArray, FloatArray> {
        var ox = 0.0; var oy = 0.0
        val p = (0..n).map { i -> ox = ox * .9 + r.nextGaussian() * amount * .4; oy = oy * .9 + r.nextGaussian() * amount * .4; val (x, y) = f(i / n.toDouble()); (x + ox).toFloat() to (y + oy).toFloat() }
        return FloatArray(p.size) { p[it].first } to FloatArray(p.size) { p[it].second }
    }
    private fun poly(vararg c: Pair<Double, Double>): (Double) -> Pair<Double, Double> = { t ->
        val k = (t * (c.size - 1)).coerceAtMost(c.size - 1 - 1e-9); val i = k.toInt(); val f = k - i
        c[i].first + (c[i + 1].first - c[i].first) * f to c[i].second + (c[i + 1].second - c[i].second) * f }
    private fun find(p: Pair<FloatArray, FloatArray>, held: Boolean = true) = com.aakash.infinitenotes.core.Shapes.find(p.first, p.second, p.first.size, held, 2f)

    @org.junit.Test fun shapesAreRecognised() {
        for (round in 1..40) for (held in listOf(true, false)) {
            val circle = find(shake(3.0) { t -> 400 + 150 * Math.cos(t * 6.35) to 400 + 150 * Math.sin(t * 6.35) }, held)
            org.junit.Assert.assertEquals("circle $round $held", "ELLIPSE", circle?.kind.toString())
            val oval = find(shake(3.0) { t -> 400 + 200 * Math.cos(t * 6.3) to 400 + 90 * Math.sin(t * 6.3) }, held)
            org.junit.Assert.assertEquals("oval $round $held", "ELLIPSE", oval?.kind.toString())
            val box = find(shake(3.0, f = poly(100.0 to 100.0, 400.0 to 108.0, 396.0 to 300.0, 104.0 to 297.0, 100.0 to 103.0)), held)
            org.junit.Assert.assertEquals("box $round $held", "POLYGON", box?.kind.toString())
            org.junit.Assert.assertEquals("a true rectangle has 2 different x at its sides", 2, box!!.x.toList().let { x -> listOf(x.min(), x.max()) }.distinct().size)
            org.junit.Assert.assertTrue("top is level", box.y.count { Math.abs(it - box.y.min()) < .5f } > 10)
            val tri = find(shake(3.0, f = poly(250.0 to 100.0, 400.0 to 350.0, 100.0 to 345.0, 250.0 to 102.0)), held)
            org.junit.Assert.assertEquals("triangle $round $held", "POLYGON", tri?.kind.toString())
            val line = find(shake(1.5, f = poly(100.0 to 100.0, 500.0 to 110.0)), held)
            org.junit.Assert.assertEquals("line $round $held", "LINE", line?.kind.toString())
            org.junit.Assert.assertEquals(line!!.y.first(), line.y.last(), .01f)
        }
        val arc = find(shake(2.0) { t -> 400 + 200 * Math.cos(t * 2.4) to 400 + 200 * Math.sin(t * 2.4) })
        org.junit.Assert.assertEquals("ARC", arc?.kind.toString())
        val corner = find(shake(2.0, f = poly(100.0 to 100.0, 100.0 to 400.0, 420.0 to 400.0)))
        org.junit.Assert.assertEquals("PATH", corner?.kind.toString())
    }

    @org.junit.Test fun handwritingIsLeftAlone() {
        // A small round letter, a wave and a spring, without holding the pen.
        org.junit.Assert.assertNull(find(shake(.5) { t -> 100 + 14 * Math.cos(t * 6.3) to 100 + 14 * Math.sin(t * 6.3) }, false))
        org.junit.Assert.assertNull(find(shake(1.0) { t -> 100 + 300 * t to 100 + 40 * Math.sin(t * 20) }, false))
        org.junit.Assert.assertNull(find(shake(1.0) { t -> 100 + 200 * t + 40 * Math.cos(t * 30) to 100 + 40 * Math.sin(t * 30) }))
    }

    @org.junit.Test fun kindsKeepTheirMeaning() {
        val k = com.aakash.infinitenotes.core.kindOf(com.aakash.infinitenotes.core.PENCIL, com.aakash.infinitenotes.core.DOTTED, true)
        org.junit.Assert.assertEquals(listOf(4, 3), listOf(with(com.aakash.infinitenotes.core.Shapes) { k and 15 }, (k shr 4) and 3))
    }

    @org.junit.Test fun highlighterCoversTheWords() {
        val words = listOf(floatArrayOf(10f, 90f, 60f, 130f), floatArrayOf(70f, 95f, 120f, 128f), floatArrayOf(10f, 170f, 60f, 210f))
        val c = com.aakash.infinitenotes.core.Shapes.cover(0f, 130f, 105f, 115f, words, 2f)!!
        org.junit.Assert.assertEquals(110f, c.first, .1f); org.junit.Assert.assertEquals(50f, c.second, .1f)
    }
}

class LassoTest {
    private fun ink(x: Double, y: Double, scale: Double, vararg p: Pair<Float, Float>) = com.aakash.infinitenotes.core.Item("i", com.aakash.infinitenotes.core.Big.of(x), com.aakash.infinitenotes.core.Big.of(y), scale, 1.0, 0, 0, 2f,
        com.aakash.infinitenotes.core.Points(FloatArray(p.size) { p[it].first }, FloatArray(p.size) { p[it].second }, IntArray(p.size) { it }, FloatArray(p.size) { .5f }, FloatArray(p.size) { -1f }, FloatArray(p.size) { -1f }))
    private fun big(d: Double) = com.aakash.infinitenotes.core.Big.of(d)
    private fun at(i: com.aakash.infinitenotes.core.Item, n: Int) = (i.x.minus(big(0.0)) + i.pts.x[n] / i.scale) to (i.y.minus(big(0.0)) + i.pts.y[n] / i.scale)

    @org.junit.Test fun loopCatchesWhatItSurrounds() {
        val loop = com.aakash.infinitenotes.core.Lasso.Loop(floatArrayOf(0f, 100f, 100f, 0f), floatArrayOf(0f, 0f, 100f, 100f))
        fun c(partly: Boolean, vararg p: Pair<Float, Float>) = com.aakash.infinitenotes.core.Lasso.catches(loop, ink(0.0, 0.0, 1.0, *p), 1.0, 0.0, 0.0, partly)
        org.junit.Assert.assertTrue(c(true, 50f to 50f, 150f to 50f)); org.junit.Assert.assertFalse(c(false, 50f to 50f, 150f to 50f))
        org.junit.Assert.assertTrue(c(false, 20f to 20f, 80f to 60f)); org.junit.Assert.assertFalse(c(true, 120f to 20f, 180f to 60f))
    }

    @org.junit.Test fun resizeAndTurnLandWhereExpected() {
        val i = ink(10.0, 20.0, 2.0, 0f to 0f, 40f to 0f)                      // from (10,20) to (30,20)
        val m = com.aakash.infinitenotes.core.Lasso.Move(big(10.0), big(20.0), big(100.0), big(200.0), 3.0, Math.PI / 2).apply(i)
        val (ax, ay) = at(m, 0); val (bx, by) = at(m, 1)
        org.junit.Assert.assertEquals(100.0, ax, 1e-3); org.junit.Assert.assertEquals(200.0, ay, 1e-3)
        org.junit.Assert.assertEquals(100.0, bx, 1e-3); org.junit.Assert.assertEquals(260.0, by, 1e-3)
    }

    /** Resizing a mind map must carry the tiny writing inside it along, still perfectly in shape. */
    @org.junit.Test fun deepInkKeepsItsShape() {
        val deep = 1e30
        val x = big(0.123).plus(5 / deep, deep)
        fun one(d: Double) = com.aakash.infinitenotes.core.Item("d", x.plus(d / deep, deep), x, deep, 1.0, 0, 0, 2f, ink(0.0, 0.0, 1.0, 0f to 0f, 9f to 9f).pts)
        val m = com.aakash.infinitenotes.core.Lasso.Move(big(0.0), big(0.0), big(7.0), big(3.0), 1.7, .4)
        val a = m.apply(one(0.0)); val b = m.apply(one(300.0))
        val gap = Math.hypot(b.x.minus(a.x), b.y.minus(a.y)) * a.scale
        org.junit.Assert.assertEquals(300.0, gap, .01)
    }

    @org.junit.Test fun longPagesAreCutBetweenLines() {
        val lines = (0 until 60).map { 30.0 + it * 60 to 75.0 + it * 60 }; val cuts = com.aakash.infinitenotes.core.Cuts.of(3615.0, 1414.0, lines)
        org.junit.Assert.assertEquals(3, cuts.size)
        for (c in cuts) org.junit.Assert.assertTrue("cut at $c", lines.none { it.first < c && it.second > c })
        for (n in 1 until cuts.size) org.junit.Assert.assertTrue(cuts[n] - cuts[n - 1] in 1000.0..1414.0)
        org.junit.Assert.assertEquals(listOf(0.0, 1414.0), com.aakash.infinitenotes.core.Cuts.of(2000.0, 1414.0, listOf(10.0 to 1990.0)))
        org.junit.Assert.assertEquals(1, com.aakash.infinitenotes.core.Cuts.sheet(cuts, cuts[1] + 5))
    }

    /** Sideways, going from far down a long page to its neighbour must not move the camera up or down. */
    @org.junit.Test fun longPageBesideShortOnes() {
        val pages = listOf(com.aakash.infinitenotes.core.Page("a"), com.aakash.infinitenotes.core.Page("b", 20000.0), com.aakash.infinitenotes.core.Page("c"))
        val w = 2500.0; val h = 1500.0; val flat = com.aakash.infinitenotes.core.Stack(pages, 20.0, com.aakash.infinitenotes.core.SIDE); val s = flat.fit(w, h)
        val y = 9000.0; val hung = com.aakash.infinitenotes.core.Stack(pages, 20.0, com.aakash.infinitenotes.core.SIDE, mapOf("a" to y - flat.rest(0, 0.0, h, s), "c" to y - flat.rest(2, 0.0, h, s)))
        for (n in 0..2) { val c = hung.bound(com.aakash.infinitenotes.core.Camera(big(hung.stop(n, w, s)), big(y), s), w, h); org.junit.Assert.assertEquals(y, c.y.minus(big(0.0)), 1e-6) }
        val end = hung.bound(com.aakash.infinitenotes.core.Camera(big(hung.stop(1, w, s)), big(1e9), s), w, h); org.junit.Assert.assertEquals(20000 - h / s, end.y.minus(big(0.0)), 1e-6)
    }

    // ---- lecture notes

    private fun rows(t: String) = com.aakash.infinitenotes.core.Lesson.unpack(t.trimIndent())

    @org.junit.Test fun lessonLinesSurvive() {
        val t = "0:03 | # Risk\n0:20 | ## Kinds\n1:05 | - A point\n1:06 | -- More\n1:10 | ! Beta: how much\n1:20 | $ \\sigma^2\n1:30 | ? Why => Because\n1:40 | > On the exam\n1:50 | ~ Read chapter 3\n2:00 | [flow Rates | Up -> Down : slowly | Down -> Out]\n2:10 | [graph G | x: Risk | y: Return | Line: 0,2 3,6 | point M: 1,2]\n2:20 | [photo the table]\n1:02:30 | [photo 3 the board]"
        val l = com.aakash.infinitenotes.core.Lesson.unpack(t); org.junit.Assert.assertEquals(com.aakash.infinitenotes.core.Lesson.Kind.entries.size, l.size); org.junit.Assert.assertEquals(t, com.aakash.infinitenotes.core.Lesson.pack(l)); org.junit.Assert.assertTrue(l[11].gap); org.junit.Assert.assertEquals(3, l[12].photo); org.junit.Assert.assertEquals(3750_000L, l[12].at)
        // What cannot be drawn is left out, and slips in the form are forgiven.
        org.junit.Assert.assertEquals(0, rows("1:00 | [graph D | x: a | y: b | Shape: centred below zero]\nhello\n1:00 | [flow Nothing]").size)
        org.junit.Assert.assertEquals("04:02 without a mark", 1, rows("04:02 | Just words").size)
    }

    @org.junit.Test fun lessonGoesOnAndIsRewritten() {
        val L = com.aakash.infinitenotes.core.Lesson; val a = rows((1..20).joinToString("\n") { "0:${it + 10} | - Point $it" })
        org.junit.Assert.assertEquals(22, L.go(a, "NEXT\n3:10 | - New\n9:59 | - Late", 180_000, 360_000)!!.also { org.junit.Assert.assertEquals(360_000L, it.last().at) }.size)
        org.junit.Assert.assertEquals(a, L.go(a, "NONE", 0, 1)); org.junit.Assert.assertNull(L.go(a, "Sorry, I can't", 0, 1))
        val b = L.go(a, "FROM 19\n0:29 | - Better", 180_000, 360_000)!!; org.junit.Assert.assertEquals(19, b.size); org.junit.Assert.assertEquals("Better", b.last().text)
        org.junit.Assert.assertEquals("never further back than ten", 11, L.go(a, "FROM 2\n0:29 | - Short", 180_000, 360_000)!!.size)
    }

    @org.junit.Test fun photosAreNeverLost() {
        val L = com.aakash.infinitenotes.core.Lesson; val a = rows("1:00 | - One\n1:10 | [photo the table of returns]\n1:20 | - Two")
        val b = L.photo(a, 1, 95_000); org.junit.Assert.assertEquals(1, b[1].photo); org.junit.Assert.assertEquals("the table of returns", b[1].text)
        val c = L.photo(b, 2, 100_000); org.junit.Assert.assertEquals(2, c.last().photo)
        org.junit.Assert.assertEquals("a rewrite that forgot them", listOf(1, 2), L.settle(rows("1:00 | - One and two"), c, setOf(1, 2)).mapNotNull { it.photo.takeIf { n -> n > 0 } })
        val d = L.settle(c + rows("1:45 | [photo 2 a chart]\n1:46 | [photo 9 nothing]"), c, setOf(1, 2)); org.junit.Assert.assertEquals(1, d.count { it.photo == 2 }); org.junit.Assert.assertEquals("a chart", d.first { it.photo == 2 }.text); org.junit.Assert.assertTrue(d.none { it.photo == 9 })
    }

    @org.junit.Test fun flowsAndGraphsFit() {
        val m = { t: String, s: Float -> t.length * s * .5f }; val A = com.aakash.infinitenotes.core.Art
        fun check(t: String, most: Float) { val f = com.aakash.infinitenotes.core.Flow.of(t)!!; val a = A.flow(f, most, 16f, m); org.junit.Assert.assertTrue("$t is ${a.w}", a.w <= most * 1.25f); org.junit.Assert.assertTrue(a.lines.all { l -> l.x.all { it in -1f..a.w + 1 } && l.y.all { it in -1f..a.h + 1 } })
            val boxes = a.lines.filter { it.fill }; org.junit.Assert.assertEquals(f.names.size, boxes.size)
            for (i in boxes) for (j in boxes) if (i !== j) org.junit.Assert.assertTrue("boxes lie over each other in $t", !(i.x.min() < j.x.max() && i.x.max() > j.x.min() && i.y.min() < j.y.max() && i.y.max() > j.y.min())) }
        for (w in listOf(340f, 900f)) { check("T | A -> B : how | B -> C", w); check("T | Rates rise -> Bond prices fall : inversely | Rates rise -> Loans cost more | Loans cost more -> Less spending | Bond prices fall -> Less spending | Less spending -> Rates rise", w); check("T | A -> B -> C -> D -> E | A -> E", w); check("T | A -> B | C -> D | E -> D", w) }
        org.junit.Assert.assertEquals(5, com.aakash.infinitenotes.core.Flow.of("T | A -> B -> C -> D -> E | A -> E")!!.names.size)
        val g = A.plot(com.aakash.infinitenotes.core.Plot.of("F | x: Risk | y: Return | Efficient frontier: 0,2 1,4 3,6 6,7 | Capital line: 0,1 6,9 | point Market: 3,6")!!, 400f, 16f, m); org.junit.Assert.assertTrue(g.words.all { it.x >= -1 && it.x + m(it.text, it.size) <= 401 }); org.junit.Assert.assertTrue(g.lines.all { l -> l.x.all { it in -1f..401f } && l.y.all { it in -1f..g.h + 1 } })
    }

    @org.junit.Test fun longLecturesAreCut() { val l = (0..90).map { it * 60_000L }; val p = com.aakash.infinitenotes.core.Lesson.parts(l, 30 * 60_000L) { it }; org.junit.Assert.assertEquals(3, p.size); org.junit.Assert.assertEquals(l, p.flatten()); org.junit.Assert.assertEquals(1, com.aakash.infinitenotes.core.Lesson.parts(listOf(5L), 100L) { it }.size) }

    // ---- checking, translating, asking

    @org.junit.Test fun correctionsAreRead() { val A = com.aakash.infinitenotes.core.Answers
        val f = A.fixes("B1 | recieve => receive | spelling\n- [P3] | the datas shows => the data show | grammar\nB2 | same => same\nAll good otherwise"); org.junit.Assert.assertEquals(listOf("B1", "P3"), f.map { it.where }); org.junit.Assert.assertEquals("the data show", f[1].right)
        org.junit.Assert.assertEquals("I receive it, irecieve", A.mend("I recieve it, irecieve", "recieve", "receive")); org.junit.Assert.assertEquals("The bond", A.mend("Teh bond", "teh", "The")); org.junit.Assert.assertNull(A.mend("fine", "wrong", "right"))
        org.junit.Assert.assertEquals("cost $5", A.mend("cost 5$", "5$", "$5"))
    }
    @org.junit.Test fun translatedPiecesKeepTheirNumbers() { val p = com.aakash.infinitenotes.core.Answers.pieces("1 | एक\n2 | दो\nऔर\n4 | चार | पाँच"); org.junit.Assert.assertEquals(setOf(1, 2, 4), p.keys); org.junit.Assert.assertEquals("दो\nऔर", p[2]); org.junit.Assert.assertEquals("चार | पाँच", p[4]) }
    @org.junit.Test fun sourcesAreFound() { val A = com.aakash.infinitenotes.core.Answers; val t = "Beta is risk [p3, p12]. He said so [L2 1:02:30] and [N4 p7]."
        val s = A.TAG.findAll(t).flatMap { A.sources(it.value) }.toList(); org.junit.Assert.assertEquals(listOf(3, 12, 0, 7), s.map { it.page }); org.junit.Assert.assertEquals(2, s[2].lecture); org.junit.Assert.assertEquals(3750_000L, s[2].at); org.junit.Assert.assertEquals(4, s[3].note)
        org.junit.Assert.assertEquals("Beta is risk. He said so and.", A.untag(t)); org.junit.Assert.assertFalse(A.TAG.containsMatchIn("[flow A] x[2]"))
        org.junit.Assert.assertEquals(listOf(2, 0), A.best(listOf("beta and risk", "the weather", "beta beta measures market risk premium", "nothing"), A.terms("What is the risk premium of beta?"), 5))
    }
    @org.junit.Test fun looseLines() { val l = com.aakash.infinitenotes.core.Lesson.loose("# Bonds\n- fall when rates rise [p2]\n= A plain sentence\n[p3] says more\n$ x^2"); org.junit.Assert.assertEquals(listOf("TOPIC", "POINT", "TEXT", "POINT", "MATHS"), l.map { it.kind.name }) }

    @org.junit.Test fun copiesAreNotTranslations() { val A = com.aakash.infinitenotes.core.Answers; val from = "The professor recognized her on the novice slope by how she recovered her balance."
        org.junit.Assert.assertFalse(A.into(from, "Hindi", from)); org.junit.Assert.assertTrue(A.into("प्रोफेसर ने उन्हें संतुलन (balance) वापस पाने के तरीके से पहचाना।", "Hindi", from)); org.junit.Assert.assertTrue(A.into("यील्ड \\(\\frac{abcdefgh}{ijklmnop}\\) है", "Hindi", from))
        org.junit.Assert.assertFalse(A.into(from, "French", from)); org.junit.Assert.assertTrue(A.into("Le professeur l'a reconnue sur la piste des débutants à sa façon de retrouver son équilibre.", "French", from)); org.junit.Assert.assertTrue(A.into(from, "English", from)); org.junit.Assert.assertTrue(A.into("42", "Tamil", "42"))
    }

    // ---- handwriting

    /** Zigzags that stand on a line, like m and n. */
    private fun word(x: Float, y: Float, n: Int, tall: Float, tilt: Float) = List(n) { k -> val a = x + k * tall * 1.1f
        com.aakash.infinitenotes.core.Hand.Path(FloatArray(21) { a + it * tall * .04f }, FloatArray(21) { q -> y + (a + q * tall * .04f - x) * tilt - tall * (1 - kotlin.math.abs((q % 10) - 5) / 5f).let { u -> if (q == 20) 0f else u } }) }

    @org.junit.Test fun handwritingIsStraightened() { val H = com.aakash.infinitenotes.core.Hand
        val p = word(100f, 205f, 5, 22f, .08f) + word(260f, 222f, 4, 22f, .02f) + word(110f, 262f, 6, 22f, -.06f) + word(300f, 250f, 3, 22f, .05f)
        val l = H.lines(p); org.junit.Assert.assertEquals(2, l.size); org.junit.Assert.assertEquals(listOf(2, 2), l.map { it.words.size })
        val t = H.tidy(p, 40f to 40f, 900f, false); val feet = t.map { it.b }
        for (k in 0 until 9) org.junit.Assert.assertEquals(199f, feet[k], 3f); for (k in 9 until 18) org.junit.Assert.assertEquals(239f, feet[k], 25f)
        org.junit.Assert.assertEquals("a common left edge", t[0].l.toDouble(), t[9].l.toDouble(), 2.5); org.junit.Assert.assertEquals(p.size, t.size)
        // Tidying twice changes nothing more.
        val again = H.tidy(t, 40f to 40f, 900f, false); for (k in p.indices) { org.junit.Assert.assertEquals(t[k].b, again[k].b, 2f); org.junit.Assert.assertEquals(t[k].l, again[k].l, 4f) }
    }
    @org.junit.Test fun newWordsJoinTheirLine() { val H = com.aakash.infinitenotes.core.Hand
        val (_, a) = H.settle(word(100f, 200f, 5, 22f, .05f), null, null, true, false)!!; val w = word(270f, 212f, 4, 22f, .06f); org.junit.Assert.assertTrue(H.follows(a, w)); org.junit.Assert.assertFalse(H.follows(a, word(100f, 250f, 4, 22f, 0f)))
        val (t, b) = H.settle(w, a, null, true, false)!!; for (k in t) org.junit.Assert.assertEquals(a.foot, k.b, 3f); org.junit.Assert.assertEquals(a.foot, b.foot, .01f); org.junit.Assert.assertTrue(b.r > a.r)
    }

    // ---- formulas

    @org.junit.Test fun formulasAreCutIntoSymbols() { val T = com.aakash.infinitenotes.core.Tex; val eq = { a: Any, b: Any -> org.junit.Assert.assertEquals(a, b) }
        eq("\\frac{1}{2}m v^{2}", T.clean("\\frac12 m v^2").replace("} m", "}m")); eq("\\sum_{i=1}^{n}x_{i}", T.clean("$\\sum\\limits_{i=1}^n x_i$").replace(" ", ""))
        eq("x^{\\frac{1}{2}}", T.clean("x^\\frac12")); eq("\\sqrt[3]{x}", T.clean("\\sqrt[3]x")); for (t in listOf("\\frac{a}{b}", "x^{2}+\\sin x", "\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}", "\\left(x+1\\right)^{2}")) eq(t, T.clean(T.clean(t)))
        eq(listOf("\\int", "0", "\\infty", "x", "2", "d", "x", "=", "12.5"), T.pieces(T.clean("\\int_0^\\infty x^2 \\, dx = 12.5")).map { it.text })
        eq(listOf("a", "b", "c", "d"), T.pieces("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}").map { it.text }); eq(listOf("x", "2"), T.pieces("\\left(x\\right)^{2}").map { it.text })
        eq("{\\textcolor{0,0,9}{x}}\\mathrel{\\textcolor{0,0,9}{=}}2", T.paint("x=2") { if (it < 2) "0,0,9" else null })
    }
    @org.junit.Test fun symbolsAreChanged() { val T = com.aakash.infinitenotes.core.Tex; val E = { t: String, n: Int, a: Boolean -> com.aakash.infinitenotes.core.Tex.Edit(t, n, a) }; val eq = { a: Any, b: Any -> org.junit.Assert.assertEquals(a, b) }
        eq("\\sum_{0}^{n}x", T.put(E("\\int_{0}^{n}x", 0, false), "\\sum").tex); org.junit.Assert.assertTrue("\\sum" in T.alike("\\int")); eq("\\prod", T.alike("\\int", listOf("\\prod"))[0])
        eq("\\alpha x", T.put(E("ax", 0, false), "\\alpha").tex); eq("x+\\pi", T.put(T.put(E("x", 0, true), "+"), "\\pi").tex); eq("12", T.put(T.put(E("", -1, true), "1"), "2").tex)
        val f = T.over(E("a+b", 0, false)); eq("\\frac{a}{\\square}+b", f.tex); eq("\\square", f.piece!!.text); eq("\\frac{a}{c}+b", T.put(f, "c").tex); eq("a+b", T.drop(f).tex)
        val p = T.power(E("x+1", 0, false)); eq("x^{\\square}+1", p.tex); eq("x^{2}+1", T.put(p, "2").tex); eq("x+1", T.drop(p).tex); eq("x^{\\square}+1", T.drop(E("x^{2}+1", 1, false)).tex); eq("+1", T.drop(E("x^{2}+1", 0, false)).tex)
        eq("\\sqrt{x}", T.root(E("x", 0, false)).tex); eq("\\alpha x", T.drop(E("\\alpha+x", 1, false)).tex); eq(listOf("E", "m", "c"), T.letters("E=mc^{2}")); eq(listOf("v_{0}", "g", "t"), T.letters("v_{0}+gt"))
    }
    @org.junit.Test fun problemsAreRead() { val p = com.aakash.infinitenotes.core.Tex.problems("PROBLEM equation\n100 50 160 400 | x^2 = \\int y\n? \\int | \\sum | S\n? x^2 = \\int y | x^3 = y\nPROBLEM: word\n[300, 40, 380, 900] | \"A ball falls 5 m\"\n9 9 1 1 | x")
        org.junit.Assert.assertEquals(listOf("equation", "words"), p.map { it.kind }); org.junit.Assert.assertEquals(listOf("\\sum", "S"), p[0].rows[0].doubt["\\int"]); org.junit.Assert.assertTrue(p[1].rows.single().words); org.junit.Assert.assertEquals(900, p[1].box[3]) }
    @org.junit.Test fun bareFormulasAreMarked() { val m = { t: String -> com.aakash.infinitenotes.core.Tex.mark(t) }; val eq = { a: Any, b: Any -> org.junit.Assert.assertEquals(a, b) }
        eq("Let \\(u = x^{2}\\) and \\(dv = e^{x} dx,\\) so".replace(",\\)", "\\),"), m("Let u = x^{2} and dv = e^{x} dx, so")); eq("The price is 5 and a day later 6", m("The price is 5 and a day later 6")); eq("with \\(u = x\\) and \\(dv = e^{x}\\, dx\\) here", m("with u = x and dv = e^{x}\\, dx here")); eq("Known: \\(x^2\\)", m("Known: \\(x^2\\)")); eq("Use \\(\\frac{a b}{c}\\).", m("Use \\frac{a b}{c}.")) }
    @org.junit.Test fun linesInOneAreCut() { val p = com.aakash.infinitenotes.core.Tex.problems("PROBLEM work\n0 0 300 500 | x^2=4 \\\\ x=2\n300 0 400 500 | \\begin{pmatrix} 1 \\\\ 2 \\end{pmatrix}")[0].rows
        org.junit.Assert.assertEquals(3, p.size); org.junit.Assert.assertEquals("x=2", p[1].text); org.junit.Assert.assertEquals(150, p[1].box[0]); org.junit.Assert.assertEquals("\\sum", com.aakash.infinitenotes.core.Tex.plainly("∑")) }
    @org.junit.Test fun swappedPlacesAreTurned() { val T = com.aakash.infinitenotes.core.Tex
        org.junit.Assert.assertEquals(listOf(100, 50, 140, 700), T.problems("PROBLEM words\n50 100 700 140 | \"A ball is dropped from 20 m\"")[0].box.toList())
        org.junit.Assert.assertEquals(listOf(100, 50, 140, 700), T.problems("PROBLEM words\n100 50 140 700 | \"A ball is dropped from 20 m\"")[0].box.toList()) }
    @org.junit.Test fun kindsAreUnderstood() { val k = { t: String -> com.aakash.infinitenotes.core.Tex.problems(t).map { it.kind } }
        org.junit.Assert.assertEquals(listOf("formula", "identity", "expression"), k("PROBLEM\nformula\n1 1 50 400 | F=ma\nPROBLEM\n60 1 90 400 | \"Show that\"\n100 1 150 400 | a=b\nPROBLEM\n200 1 250 400 | \\int x dx")) }

    // ---- graphs

    @org.junit.Test fun expressionsAreWorkedOut() { val C = com.aakash.infinitenotes.core.Calc; val f = { t: String -> C.of(t, listOf("x", "a")).at(doubleArrayOf(2.0, 3.0, 0.0, 0.0, 0.0, 0.0)) }; val eq = { a: Double, t: String -> org.junit.Assert.assertEquals(a, f(t), 1e-9) }
        eq(7.0, "1+2*a"); eq(-4.0, "-x^2"); eq(512.0, "2^a^x"); eq(12.0, "2x a"); eq(0.25, "x^-2"); eq(1.0, "sin(pi/2)"); eq(10.0, "sum(k,1,4,k)"); eq(24.0, "4!"); eq(5.0, "|x-7|"); eq(-2.0, "(-8)^(1/3)"); eq(2.0, "log(100)"); eq(0.975002104851780, "phi(1.96)"); eq(1500.0, "1.5e3"); eq(5.0, "x+a"); eq(0.3989422804014327, "normal(0,0,1)")
        var bad = 0; for (t in listOf("2+", "foo(2)", "q", "(1", "2 $ 3")) try { f(t) } catch (e: Exception) { bad++ }; org.junit.Assert.assertEquals(5, bad) }
    @org.junit.Test fun graphsAreRead() { val G = com.aakash.infinitenotes.core.Graph; val g = G.of("TITLE: Parabola\nX: x | -4 | 4\nSLIDER: a = 1 | -3 | 3 | how steep\nCURVE: y | a*x^2 - 4\nCURVE: line | x\nIMPLICIT: circle | x^2+y^2=4\nCURVE: broken | foo(x)\nPOINT: P | 1 | a")!!
        org.junit.Assert.assertEquals(3, g.curves.size); val m = g.marks(-4.0, 4.0, -6.0, 6.0); org.junit.Assert.assertEquals(2, m.count { it.what == "zero" && Math.abs(Math.abs(it.x) - 2) < 1e-6 }); org.junit.Assert.assertTrue(m.any { it.what == "lowest" && Math.abs(it.y + 4) < 1e-4 }); org.junit.Assert.assertEquals(2, m.count { it.what == "crossing" })
        g.sliders[0].now = 2.0; org.junit.Assert.assertEquals(-2.0, g.y(g.curves[0], 1.0), 1e-9); org.junit.Assert.assertTrue(g.trace(g.curves[2], -4.0, 4.0, -4.0, 4.0).all { Math.abs(Math.hypot(it[0], it[1]) - 2) < .02 })
        val t = G.of("X: x | -4 | 4\nCURVE: t | tan(x)")!!; val (a, b) = t.tall(-4.0, 4.0); org.junit.Assert.assertTrue("$a $b", b - a < 60); org.junit.Assert.assertEquals(3, t.trace(t.curves[0], -4.0, 4.0, a, b).size); org.junit.Assert.assertEquals(listOf(-4.0, -2.0, 0.0, 2.0, 4.0), G.ticks(-4.0, 4.0, 5)); org.junit.Assert.assertEquals("0.33", G.say(1 / 3.0, 20.0)); org.junit.Assert.assertTrue(G.of("NONE: no") == null) }

    // ---- AI notes of a subject

    private val B = com.aakash.infinitenotes.core.Book
    @org.junit.Test fun pagesAreReadInBatches() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        val m = B.leaves("```\n=== 12\nkind: Slide\nsession: Session 3\ntitle: UPI: the rails\nfigure: 180,90,720,910 | Flow of a payment\nfigure: 1,2,3,4 | dot\ntext:\nA | B\n1 | 2\n=== 13 ===\nkind: empty\ntext:\n=== 14\nJust words\n```"); eq(listOf(12, 13, 14), m.keys.toList()); eq(mapOf(40 to "title: a"), B.leaves("=== 1\ntitle: a", listOf(40))); eq(setOf(13), B.leaves("=== 13\na\n=== 1\nb", listOf(12, 13)).keys)
        val l = B.leaf(m.getValue(12)); eq("slide", l.kind); eq(3, l.session); eq("UPI: the rails", l.title); eq(1, l.figs.size); eq(90, l.figs[0].l); eq(720, l.figs[0].b); eq("A | B\n1 | 2", l.text); eq("empty", B.leaf(m.getValue(13)).kind); eq("Just words", B.leaf(m.getValue(14)).text) }
    @org.junit.Test fun pagesFindTheirSession() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        eq("1-3, 7, 9-10", B.ranges(listOf(3, 1, 2, 7, 10, 9))); eq(setOf(1, 2, 3, 7), B.numbers("pages 1–3 and 7"))
        val s = B.sorted("SESSION 3 | Digital payments | pages 3-4 | L2\n**SESSION 4 | Crypto | L1, L3**\nOTHER | pages 1-2\nnonsense"); eq(listOf(3, 4, 0), s.map { it.n }); eq(setOf(2), s[0].talks); eq(setOf(1, 3), s[1].talks); eq("Crypto", s[1].title); eq(emptySet<Int>(), s[1].pages)
        eq(listOf(0, 0, 3, 3, 3, 9, 3), B.settle(listOf(null, null, null, null, null, 9, null), listOf("o", "o", "a", "a", "a", "b", "a"), s.take(1) + com.aakash.infinitenotes.core.Book.Session(0, "", setOf(1, 2), emptySet()) + com.aakash.infinitenotes.core.Book.Session(3, "", setOf(7), emptySet()))) }
    @org.junit.Test fun linesKnowTheirSources() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        val r = B.rows("# Payments {p12}\n- UPI moves money in seconds {p12, L1 14:10}\n-- Because both banks are online {+}\n$ \\frac{a}{b}=c {p3}\n[flow Pay | A -> B : how] {p4}\n[photo 2 The chart] {p5}\n\n- No source")
        eq(7, r.size); eq("UPI moves money in seconds", r[1].line.text); eq(listOf(com.aakash.infinitenotes.core.Book.Src(12), com.aakash.infinitenotes.core.Book.Src(talk = 1, at = 850_000)), r[1].from); org.junit.Assert.assertTrue(r[2].from.single().own); eq("\\frac{a}{b}=c", r[3].line.text); eq(listOf(com.aakash.infinitenotes.core.Book.Src(3)), r[3].from); eq("Pay | A -> B : how", r[4].line.text); eq(2, r[5].line.photo); eq("The chart", r[5].line.text); eq(0, r[6].from.size)
        val again = B.rows(B.pack(r)); eq(r.map { it.line.text to it.from }, again.map { it.line.text to it.from }); eq(r.map { it.line.kind }, again.map { it.line.kind })
        eq("x_{12} and y {not a source}", B.row("- x_{12} and y {not a source}")!!.line.text) }
    @org.junit.Test fun picturesAreCutWhereThePageIsEmpty() { val dark = { x: Int, y: Int -> if (x in 300..700 && y in 200..600) 200 else 0 }
        fun near(a: Int, b: Int) = org.junit.Assert.assertTrue("$a near $b", Math.abs(a - b) <= 12)
        for (f in listOf(com.aakash.infinitenotes.core.Book.Fig(320, 230, 690, 585, ""), com.aakash.infinitenotes.core.Book.Fig(270, 180, 730, 640, ""))) { val s = B.snap(f, 1000, 1000, dark = dark); near(s.l, 300); near(s.t, 200); near(s.r, 701); near(s.b, 601) } }
    @org.junit.Test fun labelsStayWithTheirPicture() { val P = com.aakash.infinitenotes.core.Book
        // A chart, its years 20 below, a legend 15 above, and a paragraph 30 further up that is not part of it.
        val dark = { x: Int, y: Int -> if (x in 300..700 && (y in 400..700 || y in 720..745 || y in 360..385 || y in 200..330)) 200 else 0 }
        val s = P.snap(com.aakash.infinitenotes.core.Book.Fig(310, 395, 690, 702, ""), 1000, 1000, dark = dark); org.junit.Assert.assertTrue("top ${s.t}", s.t in 350..361); org.junit.Assert.assertTrue("foot ${s.b}", s.b in 745..756) }
    @org.junit.Test fun aNumberNeedsProof() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        val s = B.sorted("SESSION ? | Digital lending | pages 3-9 | unsure\nGUEST 10 | pages 20\nGUEST ? | A banker's view | L4\nSESSION 5 | L2, L3"); eq(listOf(-1, 10, -1, 5), s.map { it.n }); eq(listOf(false, true, true, false), s.map { it.guest }); eq(true, s[0].doubt); eq("Digital lending", s[0].title); eq("", s[1].title); eq(setOf(4), s[2].talks); eq(setOf(2, 3), s[3].talks)
        for ((n, t) in listOf(7 to "AoFS L7", 12 to "Session-12 slides", 3 to "lec_03", 4 to "FinTech Lecture 4 final", null to "PPT_final_v2", null to "Sessions 3-4", null to "DOC-20270101-WA0003", null to "Chapter 5", null to "HSL 20", 5 to "S5", null to "slides2")) eq("$t ${n}", "$t ${B.numbered(t)}") }
    @org.junit.Test fun theOutlineGivesAPlan() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        B.plan("TEST | Quiz | 20% |  |  | MCQ, after session 4\nTEST | Viva | 10% |  | 20 minutes | after the 6th session").tests.let { eq(listOf(1 to 4, 1 to 6), it.map { x -> x.from to x.to }); eq("20%", it[0].weight) }
        val p = B.plan("SESSION 1 | Introduction\nGUEST 10 | Guest session\nTEST Quiz 1 | 15% | sessions 1-10 | MCQ | 30 minutes\nTEST | End term | 40% | all sessions | 120 min | closed book"); eq(listOf(1, 10), p.sessions.map { it.n }); eq(true, p.sessions[1].guest)
        eq(2, p.tests.size); eq("End term", p.tests[1].name); eq(120, p.tests[1].minutes); eq(mapOf(1001 to 5), B.matched("1001 = 5\n1002 = ?")) }
    private val Z = com.aakash.infinitenotes.core.Quiz
    @org.junit.Test fun questionsAreRead() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }; var n = 0
        val l = Z.read("=== 1\nsession: 3\ntopic: Fees\ntype: mcq\nlevel: 2\nq: What does a shop pay?\nIt sells for Rs 10 lakh.\na: Rs 15,000\nx: Rs 1,500\nx: Nothing\nx: Rs 1,50,000\nwhy: 1.5% of 10 lakh\nfrom: p7, L1 14:10\n=== 2\ntype: sum\nq: \\(2 \\neq 3\\) Fee?\na: 15000\nwhy: w\n=== 3\ntype: mcq\nq: broken\na: x", { "q${n++}" })
        eq(2, l.size); eq("What does a shop pay?\nIt sells for Rs 10 lakh.", l[0].q); eq(3, l[0].wrong.size); eq(2, l[0].from.size); val (c, r) = l[0].choices(); eq("Rs 15,000", c[r]); val again = Z.one(l[0].id, l[0].pack())!!; eq(l[0].q, again.q); eq(l[0].choices(), again.choices()); eq("\\(2 \\neq 3\\) Fee?", Z.one("k", l[1].pack())!!.q)
        eq(true, Z.agrees(l[0], "${'A' + r}) because")); eq(false, Z.agrees(l[0], "${'A' + (r + 1) % 4}")); eq(false, Z.agrees(l[0], "BAD two are right")); eq(true, Z.agrees(l[1], "1.5% x 10 lakh = 15,000")); eq(mapOf(1 to "B", 2 to "15000"), Z.checked("1: B\n**2: 15000**")) }
    @org.junit.Test fun answersAreMarked() { val eq = { a: Any?, b: Any? -> org.junit.Assert.assertEquals(a, b) }
        eq(150000.0, Z.number("Rs 1,50,000")); eq(30000.0, Z.number("3 \\times 10^{4}")); eq(1e6, Z.number("10 lakh")); eq(-2.5, Z.number("−2.5%")); eq(true, Z.same("0.67", "0.6667")); eq(true, Z.same("15000", "Rs 15,000")); eq(false, Z.same("0.6", "0.6667")); eq(false, Z.same("abc", "4")); eq(true, Z.same("0.125", "12.5%"))
        val m = Z.mark("SCORE: 3/5\nGOT: names the run\nMISSING: says why bonds fall\nMISSING: example\nWRONG: none\nTIP: give one number", 5)!!; eq(.6, m.score); eq(2, m.miss.size); eq(0, m.wrong.size); eq("give one number", m.tip)
        eq(null, Z.level(emptyList())); eq(com.aakash.infinitenotes.core.Quiz.Tone.FAIR, Z.tone(Z.level(listOf(1.0)))); eq(com.aakash.infinitenotes.core.Quiz.Tone.GOOD, Z.tone(Z.level(listOf(0.0, 1.0, 1.0, 1.0)))); eq(com.aakash.infinitenotes.core.Quiz.Tone.WEAK, Z.tone(Z.level(listOf(1.0, 0.0, 0.0)))); eq("Fees and who earns", Z.topic("Fees", listOf("Rails", "Fees and who earns"))) }

    @Test fun answersOfTheCheckAreFound() = assertEquals(mapOf(1 to "B", 2 to "15000", 3 to "BAD two", 4 to "C"), Quiz.checked("1: B\n**2:** 15000\n3. BAD two\n4 - C"))
    @Test fun aTitleFromThePlanBringsItsNumber() { val l = com.aakash.infinitenotes.core.Book.plan("SESSION 3 | Instant payments and their rails\nSESSION 4 | Digital currencies: crypto, stablecoins, CBDC\nSESSION 5 | Lending\nSESSION 6 | Lending").sessions
        fun m(t: String) = com.aakash.infinitenotes.core.Book.meant(t, l)?.n
        assertEquals(4, m("Digital currencies: crypto, stablecoins, CBDC")); assertEquals(3, m("Instant payments and rails")); assertEquals(null, m("Digital lending")); assertEquals(null, m("Lending")); assertEquals(null, m("Payments")) }
    @Test fun aPlanIsReadInOtherShapesToo() { for (t in listOf("SESSION | 1 | Why banks exist\nGUEST | 2 | A banker", "1 | Why banks exist\nGUEST 2 | A banker", "**SESSION 1**: Why banks exist\nGUEST 2: A banker", "| SESSION 1 | Why banks exist |\n| GUEST 2 | A banker |", "1. Why banks exist\nGUEST 2 - A banker")) { val p = com.aakash.infinitenotes.core.Book.plan(t).sessions; assertEquals(t, listOf("1 Why banks exist false", "2 A banker true"), p.map { "${it.n} ${it.title} ${it.guest}" }) } }
    @Test fun sourcesSurviveMovedPages() {
        val l = com.aakash.infinitenotes.core.Book.rows("# Fees {p12}\n- A shop pays {p12, L1 1:05}\n- Own {+}"); val t = com.aakash.infinitenotes.core.Book.pack(l) + com.aakash.infinitenotes.core.Book.where(l) { if (it.page > 0) "aa" else "bb" }
        val s = com.aakash.infinitenotes.core.Book.sourced("$t\n- Later {p3}") { "now${it.page}" }
        assertEquals(listOf(listOf("p:aa"), listOf("p:aa", "s:bb:65000"), emptyList(), listOf("p:now3")), s.map { it.second }); assertEquals(4, com.aakash.infinitenotes.core.Book.rows("$t\n- Later {p3}").size)
        val a = Quiz.one("x", "session: 1\ntopic: Fees\ntype: mcq\nq: Who?\na: A\nx: B\nx: C\nwhy: so\nfrom: p1")!!.at(1001, "Costs", listOf("p:aa", "s:bb:5")); val b = Quiz.one("x", a.pack())!!; assertEquals(a.links, b.links); assertEquals(1001, b.ses); assertEquals("Costs", b.topic)
    }

    @Test fun examPapersAreRead() { val E = com.aakash.infinitenotes.core.Exam; val t = "TITLE: End term\n**TIME:** 120 minutes\nTOTAL: 20\nRULES: Open book\n=== 1\nsession: 4\ntopic: Fees\ntype: write\nlevel: 3\nmarks: 10\nq: Look at the data.\nMonth | Sales | Fee\nMay | 10 | 1.5%\n(a) Find the fee (4 marks)\n(b) Judge it (6 marks)\na: It is 0.15.\nSo it is low.\np: 4 | the fee is 0.15\np: 6 | a judgement\nfrom: p3"
        val h = E.head(t); assertEquals("End term 120 20 Open book", "${h.title} ${h.minutes} ${h.total} ${h.rules}"); val a = Quiz.read(t) { "x" }.single(); assertEquals(10, a.marks); assertEquals(2, a.points.size); assertEquals(4.0 to "the fee is 0.15", E.point(a.points[0]).let { it.first!! to it.second })
        val back = Quiz.one("x", a.pack())!!; assertEquals(a.q, back.q); assertEquals(a.right, back.right)
        val b = E.blocks(a.q); assertEquals(3, b.size); assertEquals(listOf(listOf("Month", "Sales", "Fee"), listOf("May", "10", "1.5%")), b[1]); assertTrue((b[2] as String).startsWith("(a)")); assertEquals(1, E.blocks("P(A|B) is small\nand fine").size)
        assertEquals(listOf(listOf("A", "B"), listOf("1", "2")), E.blocks("|A|B|\n|---|---|\n|1|2|")[0]) }
    @Test fun assignmentsAreRead() { val r = com.aakash.infinitenotes.core.Exam.review("SCORE: 20/25\n**PART:** Framing | 4/5 | clear\nPART: Data | 3.5/5 | no source\nGOOD: a real case\nFIX: weak link | \"AI will help\" | say how\nFIX: no costs | add them\nWRONG: fee is 3% | it is 2%\nMISSING: none\nTIP: add costs")!!
        assertEquals(7.5, r.got, 1e-9); assertEquals(10.0, r.of, 1e-9); assertEquals("AI will help", r.fixes[0].where); assertEquals("add them", r.fixes[1].how); assertTrue(r.missing.isEmpty()); assertEquals("it is 2%", r.wrong[0].second); assertNull(com.aakash.infinitenotes.core.Exam.review("nothing")) }
    @Test fun officeFilesAreRead() { fun zip(vararg f: Pair<String, String>) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> for ((n, t) in f) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray().inputStream()
        val E = com.aakash.infinitenotes.core.Exam
        assertEquals("Hello & more\nA | B\nend", E.office(zip("word/document.xml" to "<w:body><w:p><w:r><w:t>Hello &amp; </w:t></w:r><w:r><w:t>more</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:t>A</w:t></w:p></w:tc><w:tc><w:p><w:t>B</w:t></w:p></w:tc></w:tr></w:tbl><w:p><w:t>end</w:t></w:p></w:body>")))
        assertEquals("SHEET Data\nA1: Name | B1: 3 (=1+2)", E.office(zip("xl/workbook.xml" to "<sheet name=\"Data\" sheetId=\"1\"/>", "xl/sharedStrings.xml" to "<sst><si><t>Name</t></si></sst>", "xl/worksheets/sheet1.xml" to "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\"><f>1+2</f><v>3</v></c><c r=\"C1\"/></row>"))); assertEquals(null, E.office(zip("a" to "b"))) }

    @Test fun theScopeIsChosen() { val S = com.aakash.infinitenotes.core.Scope.ALL; val k = (1..20).toSet(); val l = listOf(com.aakash.infinitenotes.core.Scope.Entry(11, "Fees", listOf("Cards", "Instant")), com.aakash.infinitenotes.core.Scope.Entry(11, "Banks", emptyList()), com.aakash.infinitenotes.core.Scope.Entry(12, "Coins", emptyList()))
        val half = S.pick(k, (1..10).toList(), false); assertEquals("Sessions 11–20", half.name(l)); assertTrue(half.has(11, "Fees", "Cards")); assertFalse(half.has(3))
        val a = half.flip(k, l, 11, "Fees", "Cards"); assertFalse(a.has(11, "Fees", "Cards")); assertTrue(a.has(11, "Fees", "Instant")); assertFalse(a.full(11)); val b = a.flip(k, l, 11, "Fees", "Instant"); assertFalse(b.has(11, "Fees")); assertTrue(b.has(11, "Banks")); val c = b.flip(k, l, 11, "Banks"); assertFalse(c.has(11)); assertTrue(c.has(12))
        val d = c.flip(k, l, 11, "Fees", "Cards"); assertTrue(d.has(11, "Fees", "Cards")); assertFalse(d.has(11, "Banks")); assertFalse(d.has(11, "Fees", "Instant")); val e = com.aakash.infinitenotes.core.Scope.of(d.pack()); assertEquals(d.ses, e.ses); assertEquals(d.off, e.off); assertTrue(half.pick(k, (1..10).toList(), true).all); assertTrue(com.aakash.infinitenotes.core.Scope.of(null).all)
        assertEquals("Fees", com.aakash.infinitenotes.core.Scope.only(11).flip(k, l, 11, "Banks").name(l)) }
    @Test fun cardsComeBack() { val F = com.aakash.infinitenotes.core.Fsrs; val day = F.DAY; var c = F.next(com.aakash.infinitenotes.core.Fsrs.State(), 3, 0); assertEquals(3 * day, c.due); val gaps = ArrayList<Long>(); var t = c.due; repeat(4) { c = F.next(c, 3, t); gaps.add((c.due - t) / day); t = c.due }
        assertTrue("$gaps", gaps.zipWithNext().all { (a, b) -> b > a } && gaps[0] in 7..14); val x = F.next(c, 1, t); assertEquals(600_000L, x.due - t); assertEquals(1, x.lapses); assertTrue(x.s < c.s / 3); assertTrue(F.next(c, 2, t).s < F.next(c, 3, t).s && F.next(c, 3, t).s < F.next(c, 4, t).s); assertEquals(.9, F.known(5.0, 5.0), 1e-9)
        assertEquals("10 min", F.wait(600_000)); assertEquals("3 d", F.wait(3 * day)); assertEquals("2 mo", F.wait(60 * day)) }
    @Test fun whatIsCoveredIsFound() { val R = com.aakash.infinitenotes.core.Recall; val l = listOf("Merchant fee on cards: 1.5% to 2%", "\\[a^2+b^2\\]", "The mean is \\(\\mu\\) of all"); val v = R.veils("1: 1.5% to 2% | nothing like it\n2: *\n3: mean | \\mu\n9: x", l)
        assertEquals("1.5% to 2%", l[0].substring(v.getValue(0)[0])); assertEquals(1, v.getValue(0).size); assertEquals(l[1].indices, v.getValue(1)[0]); assertEquals(listOf("mean", "\\(\\mu\\)"), v.getValue(2).map { l[2].substring(it) }); assertEquals(3, v.size)
        assertEquals("the shop | always", R.spots("**SPOT:** 3 | Fees | the customer | the shop | always\nSPOT: x")[0].right); val c = R.cards("=== 1\nsession: 3\ntopic: Fees\nfront: Who?\nback: A\nB\nfrom: p7\n=== 2\nfront: x")[0]; assertEquals("A\nB", c.back); assertEquals(7, c.from[0].page) }
    @Test fun strongEvidenceWeighsMore() { assertTrue(Quiz.weighed(listOf(1.0 to 1.0, 0.0 to 3.0))!! < Quiz.weighed(listOf(1.0 to 1.0, 0.0 to .4))!!); assertEquals(null, Quiz.weighed(emptyList())) }

    @Test fun aLessonIsCut() { val S = com.aakash.infinitenotes.core.Show; val l = S.read("# Fees\nA: Who pays? [warmly]\nPAUSE\n**B:** The shop pays.\n# Runs\nIt breaks."); assertEquals(3, l.size); assertEquals("Who pays?", l[0].text); assertTrue(l[0].quiet); assertEquals(1, l[1].who); assertEquals("Runs", l[2].topic)
        assertEquals(listOf(0..1, 2..2), S.pieces(l, 25).map { it.first..it.last }); assertEquals(0, S.at(l, 0..1, .1)); assertEquals(1, S.at(l, 0..1, .9)) }
    @Test fun theTreeIsLaid() { val leaf = (1..3).map { com.aakash.infinitenotes.core.Branch("l$it", "x", 2) }; val a = com.aakash.infinitenotes.core.Branch("a", "a", 1, leaf); val b = com.aakash.infinitenotes.core.Branch("b", "b", 1); val r = com.aakash.infinitenotes.core.Branch("r", "r", 0, listOf(a, b)); r.open = true; a.open = true
        val h = r.lay(0f, 0f, 20f, 10f) { 50f to 30f }; assertEquals(150.0, h.toDouble(), 1e-3); assertEquals(leaf[1].y.toDouble(), a.y.toDouble(), 1e-3); assertEquals(70.0, a.x.toDouble(), 1e-3); val all = r.all(); assertEquals(6, all.size); for (p in all) for (q in all) if (p !== q && p.x == q.x) assertTrue(kotlin.math.abs(p.y - q.y) >= 40f - .01f)
        assertEquals("they pay", com.aakash.infinitenotes.core.Bond.read("LINK: 3 | Fees => 7 | Loans | they pay\nLINK: x")[0].why) }

    @Test fun chapterNumbers() { val b = com.aakash.infinitenotes.core.Book; assertEquals(listOf(3, 6, 7, 0, 14, 49, 0, 0), listOf("CHAPTER 3", "VI", "Chapter Seven", "-", "XIV.", "XLIX", "CHAPTER -", "Mix").map { b.figure(it) })
        assertEquals("6 | Pig and Pepper", b.begins("CHAPTER VI.\nPig and Pepper\n\nFor a minute")); assertEquals("1 | Down", b.begins("12\nCHAPTER I. Down\nAlice")); assertEquals("", b.begins("Chapter and verse were given\nx")) }
    @Test fun chaptersAreFound() { val (c, o) = com.aakash.infinitenotes.core.Book.chapters("CHAPTER - | Introduction | page 5\n**CHAPTER 2** | Chapter 2: The rule | of three | page 23-40\nOTHER | pages 1-4, 190\nCHAPTER 1 | Where | page 9"); assertEquals(listOf(0, 1, 2), c.map { it.n }); assertEquals("The rule | of three", c[2].title); assertEquals(23, c[2].from); assertEquals(setOf(1, 2, 3, 4, 190), o)
        val l = com.aakash.infinitenotes.core.Book.leaf("kind: reading\nchapter: 3 | Rules\ntitle: x\ntext:\n- a"); assertEquals("3 | Rules", l.chapter); assertEquals("- a", l.text); assertEquals("empty", com.aakash.infinitenotes.core.Book.leaf("kind: unread\ntext:").kind); assertTrue(com.aakash.infinitenotes.core.Ladder.midnight(0) in 1..90_000_000) }

    @Test fun printedHeadings() { val b = com.aakash.infinitenotes.core.Book; fun p(vararg l: Pair<String, Float>) = l.mapIndexed { k, (t, h) -> com.aakash.infinitenotes.core.Book.Print(t, k * .05f, h) }
        val s = .012f; val big = .024f; val text = Array(12) { "ordinary words on a line of the page" to s }
        val c = b.headings(listOf(1 to p("Contents" to big, "Chapter One: Puns" to s, "Chapter Two: Brains" to s, "Chapter Three: Webs" to s), 5 to p("Chapter One (PRACTICAL)" to big, "Redefinitions & Puns (Warm up" to big, "to Word-Play)" to big, *text),
            6 to p(*text, "Chapter 3 tells you more about it, and how" to s, *text), 9 to p("Chapter Two (THEORY): How To" to big, "Use Your Brain" to big, *text), 12 to p("Chapter Six (THEORY)" to s), 13 to p(*text),
            20 to p("Summary" to big, "some words" to s, "some words" to s, "some words" to s, "CHAPTER Thirteen (PRACTICAL)" to s), 21 to p("Honing" to big, *text), 30 to p("Chapter Fifteen: Case Study" to big, *text)))
        assertEquals(listOf("1 Redefinitions & Puns (Warm up to Word-Play) 5", "2 How To Use Your Brain 9", "6 Theory 12", "13 Honing 21", "15 Case Study 30"), c.map { "${it.n} ${it.title} ${it.from}" })
        fun ch(n: Int, f: Int) = com.aakash.infinitenotes.core.Book.Chapter(n, "t$n", f)
        assertEquals(listOf(0, 1, 2, 4), b.straight(listOf(ch(0, 2), ch(1, 7), ch(3, 8), ch(2, 12), ch(4, 21)), emptyList()).map { it.n }); assertEquals(listOf(0, 1, 2, 3, 0), b.straight(listOf(ch(0, 2), ch(3, 8), ch(0, 15), ch(0, 40)), listOf(ch(1, 7), ch(2, 12), ch(3, 20))).map { it.n }) }

    @Test fun stickyNotesKeepEverything() { val p = com.aakash.infinitenotes.core.Points(floatArrayOf(1f, 2.5f), floatArrayOf(3f, 4f), intArrayOf(0, 7), floatArrayOf(.5f, .6f), floatArrayOf(-1f, -1f), floatArrayOf(-1f, .1f))
        val i = com.aakash.infinitenotes.core.Item("a", com.aakash.infinitenotes.core.Big.of(12.5), com.aakash.infinitenotes.core.Big.of(3.0), 1.7, 4.0, 7, -5, 2f, p, null, "one\ttwo\nthree \\n", 99L)
        val m = com.aakash.infinitenotes.core.Memo.of(com.aakash.infinitenotes.core.Memo(2, 500f, 400f, listOf(i, i.with(text = null))).text()); assertEquals(2, m.tint); assertEquals(400f, m.h); assertEquals(2, m.items.size); val o = m.items[0]; assertEquals(i.text, o.text); assertEquals(1.7, o.scale, 0.0); assertEquals(12.5, o.x - com.aakash.infinitenotes.core.Big.ZERO, 1e-9); assertEquals(7, o.pts.t[1]); assertEquals(2.5f, o.pts.x[1]); assertEquals(99L, o.born); assertEquals(null, m.items[1].text); assertEquals(0, com.aakash.infinitenotes.core.Memo.of("").items.size) }
    @Test fun tablesGrowAndShrink() { val g = com.aakash.infinitenotes.core.Grid.new(2, 3, 900f, 78f).say(1, 2, "a\nb\tc"); val q = com.aakash.infinitenotes.core.Grid.of(g.with(look = g.look.copy(head = true, edge = 4, fill = -7, strike = true, align = 2)).text()); assertEquals("a\nb\tc", q.cells[1][2]); assertTrue(q.look.head && q.look.strike && !q.look.bold); assertEquals(-7, q.look.fill); assertEquals(4, q.look.edge); assertEquals(2, q.look.align)
        val w = q.addColumn(1, 900f); assertEquals(4, w.cols.size); assertEquals(900f, w.wide, .1f); assertEquals("a\nb\tc", w.cells[1][3]); val r = w.addRow(1).dropColumn(0); assertEquals(3, r.rows.size); assertEquals("a\nb\tc", r.cells[2][2]); assertEquals(1, r.dropRow(0).dropRow(0).cells.size); assertEquals(450f, g.fit(450f).wide, .1f) }
    @Test fun aWordIsPickedWhole() { fun m(l: Float, t: Float, r: Float, b: Float) = com.aakash.infinitenotes.core.Rows.Mark(l, t, r, b)
        val l = listOf(m(0f, 0f, 20f, 30f), m(24f, 5f, 44f, 30f), m(48f, 5f, 60f, 30f), m(30f, -6f, 33f, -3f), m(90f, 0f, 120f, 30f), m(0f, 60f, 30f, 90f)); assertEquals(setOf(0, 1, 2, 3), com.aakash.infinitenotes.core.Near.word(1, l)); assertEquals(setOf(4), com.aakash.infinitenotes.core.Near.word(4, l)); for (h in 0..2) assertEquals(setOf(0, 1, 2), com.aakash.infinitenotes.core.Near.word(h, listOf(m(0f, 0f, 0f, 60f), m(0f, 30f, 29f, 30f), m(29f, 0f, 29f, 60f)))) }

    private fun ink(n: Int, kind: Int = PEN, text: String? = null) = Item("item-0001", Big.of(-123.25), Big.of(4567.125), 2.5, 7.000001, kind, 0xFF112233.toInt(), 3.5f,
        Points(FloatArray(n) { 100f + it * 1.37f }, FloatArray(n) { 900f - it * .61f }, IntArray(n) { it * 4 }, FloatArray(n) { if (it == 3) -1f else .5f + it % 7 * .01f }, FloatArray(n) { -1f }, FloatArray(n) { .3f }), "page-1", text, 1234567890123)

    /** Things arrive on another device as they were sent, strokes to a tiny fraction of a pixel, boxes exactly. */
    @Test fun wire() {
        val a = ink(400); val w = Wire.pack(a); val b = Wire.open(a.id, a.page, w)!!
        assertTrue("small: ${w.size}", w.size < 400 * 10); assertEquals(a.x.toString(), b.x.toString()); assertEquals(a.y.toString(), b.y.toString()); assertEquals(a.scale, b.scale, 0.0); assertEquals(a.z, b.z, 0.0); assertTrue(a.kind == b.kind && a.color == b.color && a.width == b.width && a.born == b.born && b.text == null)
        for (n in 0 until 400) { assertEquals(a.pts.x[n], b.pts.x[n], .005f); assertEquals(a.pts.y[n], b.pts.y[n], .005f); assertTrue(a.pts.t[n] == b.pts.t[n]); assertEquals(a.pts.pressure[n], b.pts.pressure[n], .001f); assertEquals(a.pts.tilt[n], b.pts.tilt[n], .002f); assertEquals(a.pts.orient[n], b.pts.orient[n], .002f) }
        val t = ink(3, TEXT, "नमस्ते \\(x^2\\)\n" + "long ".repeat(20000)); val u = Wire.open("t", null, Wire.pack(t))!!; assertEquals(t.text, u.text); for (n in 0..2) assertTrue(t.pts.x[n] == u.pts.x[n])
        assertNull(Wire.open("x", null, ByteArray(40) { it.toByte() })); assertNull(Wire.open("x", null, w.copyOf(w.size / 2)))
    }

    @Test fun pageNumbers() {
        val one = Order.assign(listOf("a", "b", "c", "d"), emptyMap()); assertTrue(listOf("a", "b", "c", "d") == one.entries.sortedBy { it.value }.map { it.key })
        fun changed(ids: List<String>): Int { val n = Order.assign(ids, one); assertEquals(ids, n.entries.sortedBy { it.value }.map { it.key }); return ids.count { one[it] != n[it] } }
        assertTrue("only the new one", changed(listOf("a", "x", "b", "c", "d")) == 1); assertTrue("only the moved one", changed(listOf("d", "a", "b", "c")) == 1); assertTrue("none", changed(listOf("a", "c")) == 0); changed(listOf("d", "c", "b", "a")); changed(listOf("x", "y", "a", "z", "d", "w"))
        // Always into the same gap, until there is no room.
        var l = listOf("a", "b"); var m = Order.assign(l, emptyMap()); for (n in 0 until 200) { l = listOf("a", "n$n") + l.drop(1); m = Order.assign(l, m); assertEquals(l, m.entries.sortedBy { it.value }.map { it.key }) }
    }

    @Test fun undoBesideOthers() {
        fun p(id: String, tint: Int = -1) = Page(id, tint = tint)
        fun ids(l: List<Page>) = l.joinToString("") { it.id }
        val a = p("a"); val b = p("b"); val c = p("c"); val x = p("x"); val y = p("y")
        // He added x; she added y meanwhile. Undo takes only x away, redo puts it back.
        val now = listOf(a, x, b, y, c); val undone = Order.rebase(now, listOf(a, x, b, c), listOf(a, b, c)); assertEquals("abyc", ids(undone)); assertEquals("axbyc", ids(Order.rebase(undone, listOf(a, b, c), listOf(a, x, b, c))))
        assertEquals("she wrote on it", "axbyc", ids(Order.rebase(now, listOf(a, x, b, c), listOf(a, b, c)) { it == "x" }))
        // A page she removed doesn't come back by his undoing something else.
        assertEquals("ac", ids(Order.rebase(listOf(a, x, c), listOf(a, x, b, c), listOf(a, b, c))))
        // He moved c to the front.
        assertEquals("abyc", ids(Order.rebase(listOf(c, a, b, y), listOf(c, a, b), listOf(a, b, c))))
        // Her colour stays when he takes back something else, his own goes.
        val red = p("b", 5); assertEquals(5, Order.rebase(listOf(a, x, red), listOf(a, x, b), listOf(a, b))[1].tint); assertEquals(-1, Order.rebase(listOf(a, red), listOf(a, red), listOf(a, b))[1].tint)
    }

    /** The file that is sent: a whole PDF with an invitation and further files behind its end. */
    @Test fun invitationInAPdf() {
        fun f(b: ByteArray) = java.io.File.createTempFile("pack", ".pdf").apply { writeBytes(b); deleteOnExit() }
        fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        val pdf = ("%PDF-1.4\n" + "words ".repeat(50000) + "\nstartxref\n1234\n%%EOF\n").toByteArray(); val two = ByteArray(70000) { (it * 7).toByte() }; val three = ByteArray(0)
        val to = f(ByteArray(0)); val token = "ab".repeat(24); Pack.write(to, f(pdf), sha(pdf), listOf(Pack.Source(sha(two), f(two), false), Pack.Source(sha(three), f(three), true)), token, "हमारी किताब\nx", "Asha", "https://x/y")
        assertTrue(to.readText(Charsets.ISO_8859_1).startsWith("%PDF-1.4") && to.readText(Charsets.ISO_8859_1).endsWith("startxref\n1234\n%%EOF\n"))
        val i = Pack.read(to)!!; assertEquals(token, i.invite); assertEquals("हमारी किताब x", i.title); assertEquals("Asha", i.name); assertEquals(sha(pdf), i.sha); assertEquals(2, i.parts.size)
        val out = HashMap<String, java.io.File>(); Pack.unpack(to, i) { s, _ -> f(ByteArray(0)).also { out[s] = it } }; for (b in listOf(pdf, two, three)) assertTrue(out.getValue(sha(b)).readBytes().contentEquals(b))
        // Only what is wanted; a note without a PDF of its own; an ordinary PDF; damage.
        out.clear(); Pack.unpack(to, i) { s, _ -> if (s == sha(two)) f(ByteArray(0)).also { out[s] = it } else null }; assertTrue(out.size == 1 && out.getValue(sha(two)).readBytes().contentEquals(two))
        val own = f(ByteArray(0)); Pack.write(own, f(pdf), null, emptyList(), token, "", "", ""); assertNull(Pack.read(own)!!.sha); Pack.unpack(own, Pack.read(own)!!) { _, _ -> error("nothing in it") }
        assertNull(Pack.read(f(pdf))); assertNull(Pack.read(f(ByteArray(3)))); assertNull(Pack.read(f(to.readBytes().let { it.copyOfRange(10, it.size) })))
        val bad = to.readBytes(); bad[500] = 'X'.code.toByte(); val b = f(bad); assertTrue(runCatching { Pack.unpack(b, Pack.read(b)!!) { _, _ -> f(ByteArray(0)) } }.isFailure)
    }

    /** A line that is watched while it grows. */
    @Test fun growingLine() {
        val n = 300; val x = FloatArray(n) { 100 + it * 3.3f }; val y = FloatArray(n) { 900 - it * 1.7f }; val t = IntArray(n) { it * 4 }; val p = FloatArray(n) { if (it < 5) -1f else .5f }; val q = FloatArray(n) { .6f }
        val a = Piece.pack(x, y, t, p, q, 0, 200); val b = Piece.pack(x, y, t, p, q, 200, n); assertTrue("small: ${a.size}", a.size < 200 * 9)
        val one = Piece.open(a)!!; val two = Piece.open(b)!!; assertEquals(200, one.size); assertEquals(100, two.size); for (k in 0 until n) { val o = if (k < 200) one else two; val i = if (k < 200) k else k - 200; assertEquals(x[k], o.x[i], .02f); assertEquals(y[k], o.y[i], .02f); assertEquals(t[k], o.t[i]); assertEquals(p[k], o.pressure[i], .002f) }
        assertNull(Piece.open(a.copyOf(a.size - 1).also { it[it.size - 1] = -1 })); assertEquals(0, Piece.open(ByteArray(0))!!.size)
        // Pieces come every 75 ms, one of them late. The line never stands still for long, never jumps, and ends where it should.
        val play = Play(); var at = 0.0; var still = 0; var most = 0.0; var now = 0L
        while (!play.done && now < 5000) { if (now % 75 < 15 && now !in 300..480) play.grew(minOf(1200, now.toInt())); if (now >= 1300) { play.grew(1200); play.end() }; val h = play.at(now); if (now > 200) { most = maxOf(most, h - at); if (h == at) still++ }; at = h; now += 15 }
        assertTrue("in the end: $now", play.done && now < 1700); assertEquals(1200.0, at, .01); assertTrue("jump $most", most < 45); assertTrue("still $still", still < 13)
    }
    /** Strokes made while one was away are counted as words. */
    @Test fun newMarksTogether() {
        fun m(id: String, page: Int, x: Double, y: Double, born: Long) = Batch.Companion.Mark(id, page, x, y, x + 20, y + 30, born)
        val l = (0..5).map { m("a$it", 2, 100.0 + it * 25, 300.0, 1000L + it * 500) } + (0..3).map { m("b$it", 0, 100.0 + it * 25, 50.0, 90_000L + it * 500) } + m("c", 2, 120.0, 900.0, 4000) + m("d", 2, 110.0, 310.0, 9_000_000)
        val g = Batch.of(l, 40.0); assertEquals(listOf(4, 6, 1, 1), g.map { it.ids.size }); assertEquals(listOf(0, 2, 2, 2), g.map { it.page }); assertEquals(0, Batch.of(emptyList(), 40.0).size)
    }
}
