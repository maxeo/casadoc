package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.files.index.Known.State
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class IndexScanTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder("volume") }

    private fun file(path: String) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText("x")
    }

    private fun walked(photos: Boolean) = ArrayList<String>().also { out -> IndexScan.walk(root, photos, {}) { out += File(it.path).relativeTo(root).invariantSeparatorsPath } }.sorted()

    @Test fun whatIsLookedAt() {
        for (p in listOf("a.txt", "Foto/b.jpg", "Foto/c.pdf", ".nascosta/d.txt", "Documenti/.e.txt", "Android/media/f.txt", "Documenti/Android/g.txt", "Muta/.nomedia", "Muta/h.jpg", "Muta/dentro/i.jpg", "Muta/l.txt",
            ".Casadoc/cestino/1/file/m.txt", "n.zip", "Zeta/o.jpg")) file(p)
        val documents = listOf("Android/media/f.txt", "Documenti/Android/g.txt", "Foto/c.pdf", "Muta/l.txt", "a.txt")
        assertEquals(documents, walked(false))
        assertEquals((documents + "Foto/b.jpg" + "Zeta/o.jpg").sorted(), walked(true))
    }

    @Test fun whatOtherAppsReceive() {
        val media = "Android/media/com.whatsapp/WhatsApp/Media"
        for (p in listOf("$media/WhatsApp Documents/contratto.pdf", "$media/WhatsApp Documents/Private/.nomedia", "$media/WhatsApp Documents/Private/muto.docx", "$media/WhatsApp Documents/Private/muta.jpg",
            "$media/WhatsApp Images/foto.jpg", "$media/.Statuses/stato.jpg", "$media/.Thumbs/nota.txt", "Android/data/com.esempio/files/a.txt", "Android/obb/com.esempio/b.txt")) file(p)
        val documents = listOf("$media/WhatsApp Documents/Private/muto.docx", "$media/WhatsApp Documents/contratto.pdf")
        assertEquals(documents, walked(false))
        assertEquals((documents + "$media/WhatsApp Images/foto.jpg").sorted(), walked(true))
        // le foto di lì in coda, anche se sono le più recenti
        val c = compare(listOf(Found(path("$media/WhatsApp Images/foto.jpg"), 1, 99), Found(path("DCIM/vecchia.jpg"), 1, 1), Found(path("$media/WhatsApp Documents/contratto.pdf"), 1, 5), Found(path("nota.txt"), 1, 9)), emptyMap(), photos = true)
        assertEquals(listOf("nota.txt", "contratto.pdf", "vecchia.jpg", "foto.jpg"), names(c))
    }

    /** I documenti di Casadoc e le sue copie di sicurezza non entrano nemmeno se stanno in una cartella del telefono. */
    @Test fun nothingOfTheLibrary() {
        for (p in listOf("Documents/Casadoc/copia.casadocbackup", "Download/appunti.casadoc", "Download/nota.txt")) file(p)
        assertEquals(listOf("Download/nota.txt"), walked(true))
    }

    private var ids = 0L
    private fun known(size: Long, modified: Long, state: State = State.READ, recognized: Boolean = false) = Known(++ids, size, modified, state, recognized)
    private fun path(p: String) = File(root, p).path
    private fun compare(found: List<Found>, known: Map<String, Known>, photos: Boolean = false, roots: List<File> = listOf(root)) = IndexScan.compare(found, known, roots, photos)
    private fun names(c: Changes) = c.read.map { File(it.path).name }

    @Test fun onlyWhatChanged() {
        val c = compare(listOf(Found(path("uguale.txt"), 1, 1), Found(path("cresciuto.txt"), 2, 1), Found(path("toccato.txt"), 1, 9), Found(path("nuovo.txt"), 5, 5), Found(path("rotto.txt"), 1, 1), Found(path("foto.jpg"), 7, 99)),
            mapOf(path("uguale.txt") to known(1, 1), path("cresciuto.txt") to known(1, 1), path("toccato.txt") to known(1, 1), path("rotto.txt") to known(1, 1, State.FAILED), path("sparito.txt") to known(3, 3)))
        // dai più recenti, e le foto in fondo; quello rotto non si ritenta
        assertEquals(listOf("toccato.txt", "nuovo.txt", "cresciuto.txt", "foto.jpg"), names(c))
        assertEquals(listOf(5L), c.gone)
        assertEquals(6, c.total)
    }

    @Test fun movedAndRenamed() {
        val before = mapOf(path("A/uno.txt") to known(10, 100), path("A/due.txt") to known(20, 200), path("A/tre.txt") to known(30, 300), path("A/quattro.txt") to known(40, 400))
        val c = compare(listOf(Found(path("B/uno.txt"), 10, 100), Found(path("A/secondo.txt"), 20, 200), Found(path("B/altro.txt"), 30, 300), Found(path("B/quattro.txt"), 40, 400), Found(path("C/quattro.txt"), 40, 400)), before)
        assertEquals(mapOf(1L to path("B/uno.txt"), 2L to path("A/secondo.txt")), c.moved)
        // nome e cartella diversi, o due candidati: non si indovina
        assertEquals(setOf(3L, 4L), c.gone.toSet())
        assertEquals(3, c.read.size)
    }

    @Test fun aCardTakenOutKeepsItsText() {
        val away = temp.newFolder("scheda")
        val c = compare(emptyList(), mapOf(File(away, "a.txt").path to known(1, 1), path("b.txt") to known(1, 1)))
        assertEquals(listOf(2L), c.gone)
    }

    @Test fun scansFollowTheChoiceOfPhotos() {
        val found = listOf(Found(path("scansione.pdf"), 1, 1), Found(path("vista.pdf"), 1, 1))
        val before = mapOf(path("scansione.pdf") to known(1, 1, State.SCANNED), path("vista.pdf") to known(1, 1, recognized = true))
        assertEquals(listOf("scansione.pdf"), names(compare(found, before, photos = true)))
        // spenta la scelta, il testo riconosciuto se ne va
        assertEquals(listOf("vista.pdf"), names(compare(found, before, photos = false)))
    }

    @Test fun startedAndNeverFinishedIsReadAgain() =
        assertEquals(listOf("a.txt"), names(compare(listOf(Found(path("a.txt"), 1, 1)), mapOf(path("a.txt") to known(1, 1, State.STARTED)))))
}
