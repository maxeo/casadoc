package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random
import kotlin.math.abs

class PixelFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val store by lazy { PixelStore(folder.root) }
    private fun points(w: Int, h: Int) = Random(3).let { r -> IntArray(w * h) { i -> (i % w * 7 and 255) or (i / w * 3 and 255 shl 8) or (r.nextInt(256) shl 16) or (if (i % 5 == 0) 90 else 255 shl 24) } }

    @Test fun `una maschera provvisoria c'è finché qualcuno la usa, anche se ne arrivano tante altre`() {
        val first = store.loose(300, 200, IntArray(300 * 200) { it and 255 })
        repeat(500) { store.loose(300, 200, IntArray(300 * 200)) }
        System.gc()
        assertEquals(listOf(0, 1, 2, 3), store.read(first, 0, 0, 0, 4, 1).toList())
    }

    @Test fun `quello che si scrive si rilegge, anche a pezzi e fuori dai bordi`() {
        val (w, h) = 1300 to 700
        val all = points(w, h)
        val ref = store.create(w, h).use { out ->
            // a strisce disuguali, come arrivano
            var y = 0
            for (n in listOf(1, 511, 3, 100, 85)) {
                out.rows(all.copyOfRange(y * w, (y + n) * w), n)
                y += n
            }
            out.finish()
        }
        assertTrue(ref.clear)
        assertArrayEquals(all, store.read(ref, 0, 0, 0, w, h))
        val part = store.read(ref, 0, 500, 690, 30, 20, outside = 7)
        for (y in 0 until 20) for (x in 0 until 30) assertEquals(if (y + 690 < h) all[(y + 690) * w + x + 500] else 7, part[y * 30 + x])
        // rimpicciolita: la media di quattro
        val small = store.read(ref, 1, 0, 0, 650, 350)
        assertEquals(PixelFile.middle(all[0], all[1], all[w], all[w + 1], 4), small[0])
        assertEquals(3, store.file(ref.name).levelCount)
    }

    @Test fun `cambiarne un pezzo lascia stare il resto e il file di prima`() {
        val (w, h) = 1300 to 700
        val all = points(w, h)
        val one = store.create(w, h, all)
        val two = store.patch(one, listOf(1 to 0)) { _, _, pw, _, pixels -> for (i in 0 until 100) pixels[i * pw + 5] = -1 }
        val three = store.patch(two, listOf(2 to 1)) { _, _, _, _, pixels -> pixels.fill(0) }
        assertArrayEquals(all, store.read(one, 0, 0, 0, w, h))
        val now = store.read(three, 0, 0, 0, w, h)
        for (y in 0 until h) for (x in 0 until w) assertEquals(if (x == 517 && y < 100) -1 else if (x >= 1024 && y >= 512) 0 else all[y * w + x], now[y * w + x])
        assertTrue(File(folder.root, three.name).length() < File(folder.root, one.name).length() / 2)
        // anche le copie rimpicciolite cambiano solo lì
        val fresh = store.create(w, h, now)
        for (l in 0..1) assertArrayEquals(store.read(fresh, l, 0, 0, 300, 300), store.read(three, l, 0, 0, 300, 300))
        // si tengono i file a cui il terzo porta ancora
        store.keep(listOf(three.name))
        assertArrayEquals(now, store.read(three, 0, 0, 0, w, h))
        assertFalse(File(folder.root, fresh.name).exists())
        val single = store.single(three, folder.newFolder("altra"))
        assertEquals(1, PixelFile.read(single).files.size)
    }

    @Test fun `una maschera spostata vale come il suo esterno dove non arriva`() {
        val m = Mask(store.create(10, 10, IntArray(100) { 200 }, 1), moved(5, 5), 30)
        val row = store.maskRows(m, 0, 7, 20, 1)
        assertEquals(List(5) { 30 } + List(10) { 200 } + List(5) { 30 }, row.toList())
        val big = store.maskRows(m.copy(place = Affine.scale(2.5).then(moved(5, 5))), 0, 15, 40, 1)
        assertEquals(30, big[2])
        assertEquals(200, big[15])
        assertTrue(abs(big[29] - 200) <= 90 && big[31] == 30)
    }

    @Test fun `un file di punti cambiato dà un errore, mai altro`() {
        val ref = store.create(600, 40, points(600, 40))
        val good = File(folder.root, ref.name).readBytes()
        val at = java.nio.ByteBuffer.wrap(good).getLong(good.size - 12).toInt()
        // tre misure, quanti file (uno, col nome vuoto) e poi i riquadri: file, posizione e grandezza
        fun changed(from: Int, v: Int) = good.copyOf().also { java.nio.ByteBuffer.wrap(it).putInt(at + from, v) }
        val wrong = listOf(changed(12, -1), changed(12, Int.MAX_VALUE), changed(12, 0), changed(18, 1), changed(18, -1), changed(18, Int.MAX_VALUE), changed(22, -1), changed(22, 1), changed(30, -5), changed(30, Int.MAX_VALUE), changed(30, good.size), changed(0, 1 shl 30))
        for ((i, b) in wrong.withIndex()) {
            val f = File(folder.root, "cambiato$i.px").apply { writeBytes(b) }
            org.junit.Assert.assertThrows("$i", java.io.IOException::class.java) { PixelFile.read(f) }
        }
    }

    @Test(expected = java.io.IOException::class) fun `un file di punti finto non si apre`() {
        File(folder.root, "x.px").writeBytes(ByteArray(40) { 0 } + byteArrayOf(0x43, 0x44, 0x50, 0x58))
        store.file("x.px")
    }
}
