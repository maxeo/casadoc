package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.photo.PcImages
import net.maxeo.casadoc.photo.decode.Pixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Impronte e gruppi, su foto inventate: le copie si ritrovano, foto diverse non finiscono mai insieme. */
class SimilarPhotosTest {
    private fun jpeg(p: Pixels) = PcImages.read(PcImages.write(p, "jpg"))!!
    private fun print(p: Pixels, taken: Long = 0, lossless: Boolean = false) = PhotoPrint.of(p, taken, lossless)
    private fun half(p: Pixels) = jpeg(Scenes.resized(p, p.width / 2 + 1, p.height / 2 + 1))
    private fun photo(name: String, print: PhotoPrint, size: Long = print.pixels) = SimilarPhoto(FileEntry(File(path(name)), false, size, 1), print)
    private fun path(name: String): String = File("/foto", name).path
    private fun names(g: SimilarGroup) = g.photos.map { it.entry.name }

    @Test fun copiesAreFound() {
        for (seed in 1..12) {
            val p = Scenes.place(seed)
            val a = print(p, 1000)
            for ((what, b) in listOf("ricompressa" to jpeg(p), "a due terzi" to jpeg(Scenes.resized(p, 533, 400)), "a metà" to half(p), "schiarita" to jpeg(Scenes.brighter(p, 1.08f, 10f)))) {
                assertNotNull("$seed $what", Likeness.copy(a, print(b)))
                assertTrue("$seed $what: troppo lontana per l'indice", java.lang.Long.bitCount(a.hash xor print(b).hash) <= Likeness.COPY_BITS)
            }
        }
    }

    @Test fun exifRotationDoesNotMatter() {
        val p = Scenes.place(3)
        val straight = print(p)
        // come sta nel file per ogni orientamento, e poi raddrizzata
        val inverse = mapOf(2 to 2, 3 to 3, 4 to 4, 5 to 5, 6 to 8, 7 to 7, 8 to 6)
        for ((exif, back) in inverse) {
            val stored = p.oriented(back)
            assertNotNull("orientamento $exif", Likeness.copy(straight, print(jpeg(stored).oriented(exif))))
            if (exif in 3..4) assertNull("$exif non raddrizzata", Likeness.copy(straight, print(stored)))
        }
    }

    @Test fun differentPhotosStayApart() {
        val places = (1..50).map { print(Scenes.place(it, palette = it % 4), 1000L * it) }
        val copies = places.indices.map { print(half(Scenes.place(it + 1, palette = (it + 1) % 4))) }
        val pages = (1..30).map { print(Scenes.page(it), 1000L * it) }
        val smallPages = (1..30).map { print(half(Scenes.page(it))) }
        val chats = (1..30).map { print(Scenes.chat(it), lossless = true) }
        val smallChats = (1..30).map { print(half(Scenes.chat(it))) }
        val skies = (1..12).map { print(Scenes.sky(it), 1000L * it) }
        var pairs = 0
        val wrong = ArrayList<String>()
        fun check(what: String, some: List<PhotoPrint>, others: List<PhotoPrint>) {
            for (i in some.indices) for (j in others.indices) if (i != j) {
                pairs++
                // le serie si cercano solo fra scatti con la data
                if (Likeness.copy(some[i], others[j]) != null || others[j].taken != 0L && Likeness.shot(some[i], others[j])) wrong += "$what ${i + 1} e ${j + 1}"
            }
        }
        check("stessi colori", places, places)
        check("stessi colori, in piccolo", places, copies)
        check("pagine", pages, pages)
        check("pagine in piccolo", pages.map { PhotoPrint(it.width, it.height, 0, it.sharpness, it.graphic, false, it.luma, it.chroma) }, smallPages)
        check("schermate", chats, chats)
        check("schermate in piccolo", chats, smallChats)
        check("cielo", skies, skies)
        println("Foto diverse: $pairs coppie, ${wrong.size} sbagliate")
        assertEquals(emptyList<String>(), wrong)
        assertTrue(pairs > 7_000)
        // nemmeno due schermate uguali tranne un particolare, che hanno le stesse misure
        assertNull(Likeness.copy(chats[0], chats[0]))
        assertTrue(skies.all { it.plain })
    }

    @Test fun burstsNeedTimeAndLooks() {
        val a = print(Scenes.place(5), 10_000)
        assertTrue(Likeness.shot(a, print(jpeg(Scenes.place(5, dx = 0.02, dy = 0.01)), 11_000)))
        val near = photo("a.jpg", a)
        val moved = print(Scenes.place(5, dx = 0.03, dy = 0.02), 12_000)
        val found = SimilarPhotos.of(listOf(near, photo("b.jpg", moved), photo("altra.jpg", print(Scenes.place(6, palette = 5), 13_000))))
        assertEquals(listOf(setOf("a.jpg", "b.jpg")), found.groups(SimilarKind.SHOTS).map { names(it).toSet() })
        // la stessa inquadratura un'ora dopo, o senza data di scatto, è un'altra foto
        for (taken in listOf(3_600_000L, 0L)) {
            val late = PhotoPrint(moved.width, moved.height, taken, moved.sharpness, false, false, moved.luma, moved.chroma)
            assertTrue(SimilarPhotos.of(listOf(near, photo("b.jpg", late))).groups(SimilarKind.SHOTS).isEmpty())
        }
    }

    @Test fun blurredPhotos() {
        for (seed in 1..12) {
            val p = Scenes.place(seed)
            assertFalse("$seed", print(p).blurred)
            assertFalse("$seed in piccolo", print(half(p)).blurred)
            assertTrue("$seed sfocata", print(jpeg(Scenes.blurred(p, 15))).blurred)
            assertTrue("$seed mossa", print(jpeg(Scenes.blurred(p, 25, 1))).blurred)
        }
        for (seed in 1..10) {
            assertFalse("pagina $seed", print(Scenes.page(seed)).blurred)
            assertFalse("schermata $seed", print(Scenes.chat(seed)).blurred)
            // un cielo non ha niente di netto, ma non è venuto male
            assertFalse("cielo $seed", print(Scenes.sky(seed)).blurred)
        }
    }

    @Test fun whatToKeep() {
        val p = Scenes.place(7)
        val original = photo("originale.jpg", print(p, 5000), 900)
        val copies = SimilarPhotos.of(listOf(photo("piccola.jpg", print(half(p))), photo("senza data.jpg", print(jpeg(p)), 2000), original)).groups(SimilarKind.COPIES).single()
        assertEquals(listOf("originale.jpg", "senza data.jpg", "piccola.jpg"), names(copies))
        assertEquals(2000 + print(half(p)).pixels, copies.waste)
        // fra gli scatti vince il più nitido, e la copia di uno scatto sta nel gruppo della serie
        val shots = SimilarPhotos.of(listOf(photo("mossa.jpg", print(Scenes.blurred(p, 7), 6000)), original, photo("piccola.jpg", print(half(p)))))
        assertEquals("originale.jpg", names(shots.groups(SimilarKind.SHOTS).single()).first())
        assertEquals(3, shots.groups(SimilarKind.SHOTS).single().photos.size)
        assertTrue(shots.groups(SimilarKind.COPIES).isEmpty())
    }

    @Test fun neverAllOfAGroupUnnoticed() {
        val p = Scenes.place(8)
        val all = SimilarPhotos.of(listOf(photo("a.jpg", print(p)), photo("b.jpg", print(half(p)))))
        assertEquals(0, all.wiped(setOf(path("b.jpg"))))
        assertEquals(1, all.wiped(all.entries(SimilarKind.COPIES).map { it.path }.toSet()))
        // eliminata una, l'altra non si vede più nell'elenco ma eliminandola si avvisa ancora, anche se intanto arrivano altri gruppi
        val left = all.keeping { it.name != "b.jpg" }
        assertTrue(left.groups(SimilarKind.COPIES).isEmpty())
        assertEquals(1, left.wiped(setOf(path("a.jpg"))))
        assertEquals(1, SimilarPhotos(emptyList(), emptyList()).after(left).wiped(setOf(path("a.jpg"))))
    }

    @Test fun manyPhotosGroupQuickly() {
        val base = (1..100).map { print(Scenes.place(it, w = 200, h = 150)) }
        val r = java.util.Random(1)
        // diecimila diverse: ogni impronta mescola i riquadri di quelle inventate
        val photos = (0 until 10_000).map { i ->
            val luma = ByteArray(1024)
            for (b in 0 until 16) base[r.nextInt(100)].luma.let { from -> for (y in 0 until 8) System.arraycopy(from, (b / 4 * 8 + y) * 32 + b % 4 * 8, luma, (b / 4 * 8 + y) * 32 + b % 4 * 8, 8) }
            photo("$i.jpg", PhotoPrint(800, 600, i * 5000L + 1, 1f, false, false, luma, base[r.nextInt(100)].chroma))
        }
        val start = System.nanoTime()
        val found = SimilarPhotos.of(photos)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("Diecimila foto raggruppate in $ms ms, ${found.groups(SimilarKind.COPIES).size + found.groups(SimilarKind.SHOTS).size} gruppi")
        assertTrue("$ms ms", ms < 10_000)
        assertTrue(found.groups(SimilarKind.COPIES).isEmpty() && found.groups(SimilarKind.SHOTS).isEmpty())
    }

    @Test fun indexFindsEverythingWithinReach() {
        val r = java.util.Random(2)
        val index = HashIndex<Int>()
        val hashes = List(500) { r.nextLong() }
        hashes.forEachIndexed { i, h -> index.add(h, i) }
        for (i in hashes.indices) {
            var h = hashes[i]
            repeat(Likeness.COPY_BITS) { h = h xor (1L shl r.nextInt(64)) }
            assertEquals(1, ArrayList<Int>().also { index.near(h, it::add) }.count { it == i })
        }
    }

    @Test fun exifDates() {
        assertEquals(1_500L, PhotoReader.time("1970:01:01 00:00:01", "5") )
        assertEquals(0L, PhotoReader.time("    :  :     :  :  ", null))
        assertEquals(0L, PhotoReader.time(null, null))
    }
}
