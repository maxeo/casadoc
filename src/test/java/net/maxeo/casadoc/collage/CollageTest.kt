package net.maxeo.casadoc.collage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class CollageTest {
    private val counts = Collage.LEAST..Collage.MOST
    private val sizes = listOf(3840 to 3840, 3072 to 3840, 3840 to 3072, 300 to 300, 641 to 799)

    private fun overlap(a: Cell, b: Cell) = a.left < b.left + b.width && b.left < a.left + a.width && a.top < b.top + b.height && b.top < a.top + a.height

    @Test fun everyCountHasLayoutsThatFillTheWholePicture() {
        for (n in counts) {
            val layouts = Collage.layouts(n)
            assertTrue("$n", layouts.size >= 4)
            assertEquals("$n: due schemi uguali", layouts.size, layouts.map { it.toSet() }.toSet().size)
            for (slots in layouts) {
                assertEquals("$n $slots", n, slots.size)
                assertEquals("$n $slots: non coprono tutto", 1.0, slots.sumOf { (it.right - it.left) * (it.bottom - it.top) }, 1e-9)
                assertTrue(slots.all { it.left >= 0 && it.top >= 0 && it.right <= 1 && it.bottom <= 1 && it.right > it.left && it.bottom > it.top })
                for ((w, h) in sizes) {
                    val cells = Collage.cells(slots, w, h, 0)
                    assertEquals(w.toLong() * h, cells.sumOf { it.width.toLong() * it.height })
                    for (i in cells.indices) for (j in i + 1 until cells.size) assertTrue("$n $slots $w×$h", !overlap(cells[i], cells[j]))
                }
            }
        }
    }

    @Test fun spacesAndBordersAreExactAtEverySize() {
        for (n in counts) for (slots in Collage.layouts(n)) for ((w, h) in sizes) for (amount in listOf(0.005f, 0.015f, 0.033f, Collage.GAP)) {
            val gap = Collage.gap(amount, w, h)
            val cells = Collage.cells(slots, w, h, gap)
            val where = "$n $slots $w×$h spazio $gap"
            assertEquals(where, gap, cells.minOf { it.left })
            assertEquals(where, gap, cells.minOf { it.top })
            assertEquals(where, w - gap, cells.maxOf { it.left + it.width })
            assertEquals(where, h - gap, cells.maxOf { it.top + it.height })
            for (c in cells) {
                // a destra e sotto c'è il bordo, o un vicino a [gap] punti esatti
                val right = c.left + c.width
                val bottom = c.top + c.height
                if (right != w - gap) assertTrue(where, cells.any { it.left == right + gap && it.top < bottom && c.top < it.top + it.height })
                if (bottom != h - gap) assertTrue(where, cells.any { it.top == bottom + gap && it.left < right && c.left < it.left + it.width })
                for (other in cells) if (other !== c) assertTrue(where, !overlap(c.copy(width = c.width + gap, height = c.height + gap), other))
            }
        }
    }

    @Test fun cornersNeverExceedHalfACell() {
        val cell = Cell(0, 0, 40, 200)
        assertEquals(0, Collage.radius(0f, 1000, 1000, cell))
        assertEquals(20, Collage.radius(1f, 1000, 1000, cell))
        assertEquals(60, Collage.radius(0.5f, 1000, 1000, Cell(0, 0, 500, 500)))
    }

    @Test fun theMaskRoundsOnlyTheCorners() {
        val (w, h, r) = Triple(100, 60, 20)
        val m = Collage.mask(w, h, r)
        fun at(x: Int, y: Int) = m[y * w + x]
        for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1)) assertEquals(0, at(x, y))
        for ((x, y) in listOf(w / 2 to 0, 0 to h / 2, w - 1 to h / 2, w / 2 to h - 1, w / 2 to h / 2, r to r)) assertEquals(255, at(x, y))
        for (y in 0 until h) for (x in 0 until w) assertEquals(at(x, y), at(w - 1 - x, h - 1 - y))
        assertTrue(Collage.mask(5, 5, 0).all { it == 255 })
    }

    @Test fun aPhotoFillsItsCellAtEveryZoomAndPosition() {
        val cell = Cell(0, 0, 1000, 500)
        for ((w, h) in listOf(8160 to 6120, 6120 to 8160, 300 to 300, 10000 to 200)) for (zoom in listOf(1f, 1.7f, Framing.MOST)) for (x in listOf(-1f, 0f, 1f)) for (y in listOf(-1f, 0.3f, 1f)) {
            val seen = Collage.view(w, h, cell, Framing(zoom, x, y))
            assertTrue(seen.left >= -1e-6 && seen.top >= -1e-6 && seen.right <= w + 1e-6 && seen.bottom <= h + 1e-6)
            assertEquals(2.0, seen.width / seen.height, 1e-6)
        }
        val whole = Collage.view(2000, 1000, cell, Framing())
        assertEquals(2000.0, whole.width, 1e-6)
    }

    @Test fun draggingMovesThePhotoWithTheFinger() {
        val cell = Cell(0, 0, 500, 500)
        val start = Framing()
        // larga il doppio: si può spostare solo di lato
        val moved = Collage.dragged(2000, 1000, cell, start, 100.0, 80.0)
        assertEquals(0f, moved.y)
        val before = Collage.view(2000, 1000, cell, start)
        val after = Collage.view(2000, 1000, cell, moved)
        assertEquals(before.left - 200, after.left, 1e-4)
        assertEquals(-1f, Collage.dragged(2000, 1000, cell, start, 1e6, 0.0).x)
        assertEquals(Framing.MOST, Framing().zoomed(100f).zoom)
        assertEquals(1f, Framing().zoomed(0.1f).zoom)
    }

    @Test fun eachPhotoIsReadOnlyAsBigAsItsCellNeeds() {
        for (n in counts) for (slots in Collage.layouts(n)) for (shape in CollageShape.entries) for (zoom in listOf(1f, Framing.MOST)) {
            val (w, h) = shape.size(Collage.SIDE)
            var all = 0L
            for (cell in Collage.cells(slots, w, h, 30)) {
                val p = Collage.piece(8160, 6120, cell, Framing(zoom, 0.4f, -1f))
                assertTrue(p.width <= cell.width * 1.2 + 2 && p.height <= cell.height * 1.2 + 2)
                assertTrue(p.offsetX >= 0 && p.offsetY >= 0 && p.offsetX + cell.width <= p.width && p.offsetY + cell.height <= p.height)
                assertTrue(p.source.left >= 0 && p.source.top >= 0 && p.source.right <= 8160 + 1e-6 && p.source.bottom <= 6120 + 1e-6)
                // dal riquadro si torna alla parte di foto che si vede
                val seen = Collage.view(8160, 6120, cell, Framing(zoom, 0.4f, -1f))
                val scale = p.width / p.source.width
                assertTrue(abs(p.source.left + p.offsetX / scale - seen.left) <= 1.5 / scale)
                all += p.width.toLong() * p.height
            }
            assertTrue("$n: troppi punti", all <= w.toLong() * h * 1.45)
        }
    }

    @Test fun sampleKeepsAtLeastTheWantedPoints() {
        assertEquals(1, Collage.sample(1000.0, 1000))
        assertEquals(2, Collage.sample(2000.0, 1000))
        assertEquals(4, Collage.sample(8160.0, 2000))
        for (wanted in 1..400 step 7) assertTrue(8160.0 / Collage.sample(8160.0, wanted) >= wanted)
    }

    @Test fun shapesKeepTheLongSide() {
        assertEquals(3840 to 3840, CollageShape.SQUARE.size(3840))
        assertEquals(3072 to 3840, CollageShape.PORTRAIT.size(3840))
        assertEquals(3840 to 3072, CollageShape.LANDSCAPE.size(3840))
    }

    @Test fun choicesAreKeptAsTheyAre() {
        val look = CollageLook(2, CollageShape.PORTRAIT, 0.04f, 0.5f, 0xf1e7d6, listOf(Framing(), Framing(2.5f, -0.5f, 1f), Framing(1.2f, 0.1f, 0f)))
        assertEquals(look, CollageLook.decode(look.encoded(), 3))
        assertNull(CollageLook.decode(look.encoded(), 4))
        assertNull(CollageLook.decode("{", 3))
    }

    @Test fun aGestureIsOneStepAndUndoGoesBack() {
        val first = CollageLook(framings = List(2) { Framing() })
        var h = CollageHistory(first)
        assertTrue(!h.canUndo && !h.canRedo)
        for (i in 1..20) h = h.live(first.copy(corners = i / 20f))
        h = h.settle()
        val second = h.now.copy(color = 0)
        h = h.step(second).undo()
        assertEquals(1f, h.now.corners)
        h = h.undo()
        assertEquals(first, h.now)
        assertTrue(!h.canUndo && h.canRedo)
        assertEquals(second, h.redo().redo().now)
        // un passo nuovo butta quelli ripristinabili
        assertTrue(!h.step(first.copy(layout = 1)).canRedo)
        // un gesto che torna dov'era non è un passo
        assertTrue(!CollageHistory(first).live(second).live(first).settle().canUndo)
    }

    @Test fun theCellsOfALookFollowItsGap() {
        val look = CollageLook(gap = Collage.GAP, framings = List(4) { Framing() })
        assertEquals((Collage.GAP * 1000).roundToInt(), look.cells(1000, 1000).minOf { it.left })
    }
}
