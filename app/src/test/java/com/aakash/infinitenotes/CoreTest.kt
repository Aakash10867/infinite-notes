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
        assertEquals(2, b.at(b.tops[2] + 10)); assertEquals(1, b.at(b.tops[2] - 10)); assertEquals(5, b.at(1e9)); assertEquals(0, b.at(-5.0))
    }

    @Test fun cameraStaysOnThePaper() {
        val st = Stack(listOf(Page("a"), Page("b")), 40.0)
        val c = st.bound(Camera(Big.of(-900.0), Big.of(99999.0), 2.0), 2000.0, 1200.0)
        assertEquals(0.0, c.x - Big.ZERO, 0.0)
        assertEquals(st.height - 600, c.y - Big.ZERO, 1e-9)
        assertEquals(-500.0, st.bound(Camera(Big.ZERO, Big.ZERO, 1.0), 2000.0, 1200.0).x - Big.ZERO, 1e-9)
    }
}
