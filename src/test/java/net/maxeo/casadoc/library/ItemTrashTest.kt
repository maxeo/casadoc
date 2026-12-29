package net.maxeo.casadoc.library

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.library.Library.Collection.ATTACHMENTS
import net.maxeo.casadoc.library.Library.Collection.AUDIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.OffsetDateTime

/** Registrazioni e allegati eliminati da un casadoc: il file non si perde mai, nemmeno fermandosi a metà. */
class ItemTrashTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-21T10:00:00+01:00")
    private var count = 0

    /** L'app che muore: non passa da nessun catch di Exception. */
    private class Killed : Error()

    private fun library(root: File) = Library(root, { time.also { time = time.plusSeconds(1) } })

    private class Made(val root: File, val library: Library, val document: String)

    private fun made(): Made {
        val root = temp.newFolder("library${count++}")
        val library = library(root)
        val id = library.create("Visita di prova", library.createFolder("Salute", null))
        for ((i, name) in listOf("Prima", "Seconda", "Terza").withIndex())
            library.addAudio(id, File(root, "rec$i.ogg").apply { writeBytes(Samples.OGG + i.toByte()) }, "a$i", name, "2026-12-21T10:00:00+01:00", 3.0)
        library.addAttachment(id, "uno".byteInputStream(), "uno.txt", null)
        library.addAttachment(id, "due".byteInputStream(), "due.txt", null)
        return Made(root, library, id)
    }

    private fun Library.audio(id: String) = open(id).let { d -> d.manifest.audio.map { it.title to d.file(it.file).readBytes().last().toInt() } }
    private fun Library.attached(id: String) = open(id).let { d -> d.manifest.attachments.map { it.title to d.file(it.file).readText() } }
    private val whole = listOf("Prima" to 0, "Seconda" to 1, "Terza" to 2)

    @Test fun deletedAndBackInItsPlace() {
        val x = made()
        val before = x.library.open(x.document).manifest.audio[1].raw
        x.library.trashItem(x.document, AUDIO, "a1")
        assertEquals(whole - whole[1], x.library.audio(x.document))
        val t = x.library.trashed().single()
        assertEquals(listOf("Seconda.ogg", "CasaDoc/Salute/Visita di prova", "Visita di prova", true, Samples.OGG.size + 1L), listOf(t.title, t.from, t.document, t.file, t.size))
        // il nuovo titolo del documento si vede anche nel cestino
        x.library.rename(x.document, "Altro titolo")
        assertEquals("CasaDoc/Salute/Altro titolo", x.library.trashed().single().from)
        // riaprendo l'app non cambia niente
        val again = library(x.root)
        assertEquals("Altro titolo", again.restore(t.id))
        assertEquals(whole, again.audio(x.document))
        assertEquals(Json.compact(before), Json.compact(again.open(x.document).manifest.audio[1].raw))
        assertEquals(emptyList<TrashedEntry>(), again.trashed())
        assertEquals(1, again.list().size)
        assertEquals(emptyList<String>(), File(x.root, ".temp").list()!!.toList())
    }

    /** Chi ricorda qualcosa di un file sa dove è finito: col nome nuovo, nel cestino e di nuovo al suo posto. */
    @Test fun whoRemembersIsTold() {
        val x = made()
        val told = ArrayList<Pair<File, File>>()
        val library = Library(x.root, { time }, moved = { from, to -> assertTrue(to.isFile && !from.exists()); told += from to to })
        val own = library.open(x.document).let { d -> d.file(d.manifest.audio[1].file) }
        library.trashItem(x.document, AUDIO, "a1")
        val item = library.trashed().single().id
        val binned = library.file(item) ?: told.single().second
        assertEquals(listOf(own to binned), told)
        library.restore(item)
        assertEquals(listOf(own to binned, binned to own), told)
        told.clear()
        val id = library.createFile("voce".byteInputStream(), "prima.mp3", null)
        val before = library.file(id)!!
        library.rename(id, "dopo")
        assertEquals(listOf(before to library.file(id)!!), told)
    }

    @Test fun severalTogetherAndForever() {
        val x = made()
        val items = x.library.open(x.document).manifest.attachments.map { it.id }
        items.forEach { x.library.trashItem(x.document, ATTACHMENTS, it) }
        assertEquals(emptyList<Pair<String, String>>(), x.library.attached(x.document))
        x.library.trashed().forEach { x.library.restore(it.id) }
        assertEquals(setOf("uno" to "uno", "due" to "due"), x.library.attached(x.document).toSet())
        x.library.trashItem(x.document, ATTACHMENTS, items[0])
        x.library.deleteTrashed(x.library.trashed().single().id)
        assertEquals(emptyList<TrashedEntry>(), x.library.trashed())
        assertEquals(listOf("due" to "due"), x.library.attached(x.document))
        x.library.trashItem(x.document, AUDIO, "a0")
        time = time.plusDays(31)
        x.library.tidyTrash(30)
        assertEquals(emptyList<TrashedEntry>(), x.library.trashed())
    }

    @Test fun withoutItsDocumentItBecomesAFile() {
        val x = made()
        val folder = x.library.folderOf(x.document)
        x.library.trashItem(x.document, AUDIO, "a1")
        x.library.createFile("altro".byteInputStream(), "Seconda.ogg", folder)
        assertEquals(listOf(folder), x.library.placeOf(x.library.trashed().single().id))
        x.library.delete(x.document)
        val t = x.library.trashed().single()
        assertEquals("CasaDoc/Salute/Visita di prova", t.from)
        assertEquals(listOf(folder), x.library.placeOf(t.id))
        assertNull(x.library.restore(t.id))
        // il nome era già usato
        val file = x.library.file(t.id)!!
        assertEquals("Seconda (2).ogg" to folder, file.name to x.library.folderOf(t.id))
        assertArrayEquals(Samples.OGG + 1, file.readBytes())
        // ormai è un file come gli altri
        x.library.trash(t.id)
        assertNull(x.library.trashed().single().document)
        x.library.restore(t.id)
        assertEquals(2, x.library.list().size)
    }

    /** Il documento è nel cestino anche lui: rimettendo prima lui, la registrazione ci torna. */
    @Test fun documentInTheTrashToo() {
        val x = made()
        x.library.trashItem(x.document, AUDIO, "a1")
        x.library.trash(x.document)
        val item = x.library.trashed().single { it.document != null }.id
        x.library.restore(x.document)
        assertEquals("Visita di prova", x.library.restore(item))
        assertEquals(whole, x.library.audio(x.document))
    }

    @Test fun takenIdAndName() {
        val x = made()
        x.library.trashItem(x.document, AUDIO, "a1")
        val other = File(x.root, "other.ogg").apply { writeBytes(Samples.OGG + 9) }
        x.library.addAudio(x.document, other, "a1", "Nuova", "2026-12-21T11:00:00+01:00", 1.0)
        assertEquals("Visita di prova", x.library.restore(x.library.trashed().single().id))
        assertEquals(listOf("Prima" to 0, "Seconda" to 1, "Terza" to 2, "Nuova" to 9), x.library.audio(x.document))
    }

    /** L'app muore prima di ogni passo: alla riapertura il file è nel documento o nel cestino, una volta sola, e si può sempre riavere. */
    @Test fun killedAtEveryStep() {
        fun stop(at: Int): () -> Unit {
            var left = at
            return { if (left-- == 0) throw Killed() }
        }
        for (taken in listOf(false, true)) for (restoring in listOf(false, true)) for (at in 0..3) {
            val x = made()
            if (restoring) {
                x.library.trashItem(x.document, AUDIO, "a1")
                if (taken) x.library.addAudio(x.document, File(x.root, "other.ogg").apply { writeBytes(Samples.OGG + 9) }, "a1", "Nuova", "2026-12-21T11:00:00+01:00", 1.0)
            }
            val step = stop(at)
            val killed = runCatching { if (restoring) x.library.restore(x.library.trashed().single().id, step) else x.library.trashItem(x.document, AUDIO, "a1", step) }.exceptionOrNull()
            assertEquals("$restoring $at", at < 3, killed is Killed)

            val again = library(x.root)
            val name = "$taken $restoring $at"
            val expected = if (restoring && taken) whole + ("Nuova" to 9) else whole
            val there = again.audio(x.document)
            val binned = again.trashed()
            assertEquals(name, 1, binned.size + there.count { it == whole[1] })
            assertEquals(name, expected - whole[1], there - whole[1])
            // nessun file che nessuno cita
            assertEquals(name, there.size, File(again.open(x.document).folder, "audio").list()!!.size)
            binned.forEach {
                assertEquals(name, "Seconda.ogg", it.title)
                assertEquals(name, "Visita di prova", again.restore(it.id))
            }
            assertEquals(name, expected, again.audio(x.document))
            assertEquals(name, emptyList<TrashedEntry>(), again.trashed())
        }
    }

    /** Un passo che non riesce, senza morire: tutto com'era. */
    @Test fun failedAtEveryStep() {
        for (at in 0..2) {
            val x = made()
            var left = at
            assertThrows(IOException::class.java) { x.library.trashItem(x.document, AUDIO, "a1") { if (left-- == 0) throw IOException("finto") } }
            assertEquals("$at", whole, x.library.audio(x.document))
            assertEquals("$at", emptyList<TrashedEntry>(), x.library.trashed())
            x.library.trashItem(x.document, AUDIO, "a1")
            left = at
            val id = x.library.trashed().single().id
            runCatching { x.library.restore(id) { if (left-- == 0) throw IOException("finto") } }
            // se era già tornata resta solo da togliere la voce vuota, e ci pensa la riapertura
            val again = if (at == 2) library(x.root) else x.library
            val back = again.audio(x.document) == whole
            assertEquals("$at", at == 2, back)
            assertEquals("$at", if (back) 0 else 1, again.trashed().size)
            if (!back) again.restore(id)
            assertEquals("$at", whole, again.audio(x.document))
        }
    }

    /** Una voce scritta da altri non esce dal casadoc. */
    @Test fun strangeOrigins() {
        fun origin(document: String, file: String) = ItemOrigin.of(JsonObject("document" to JsonText(document), "title" to JsonText("x"), "list" to JsonText("allegati"), "at" to JsonNumber(0L),
            "entry" to JsonObject("id" to JsonText("a"), "file" to JsonText(file), "titolo" to JsonText("x"))))
        assertTrue(origin("abc-1", "attachments/a.txt") != null)
        for ((d, f) in listOf("../abc" to "attachments/a.txt", "abc" to "attachments/../../x", "abc" to "info.json", "abc" to "audio/a.ogg")) assertNull(origin(d, f))
    }

    /** Un allegato il cui file manca già non lascia una voce vuota. */
    @Test fun missingFile() {
        val x = made()
        val d = x.library.open(x.document)
        assertTrue(d.file(d.manifest.audio[1].file).delete())
        x.library.trashItem(x.document, AUDIO, "a1")
        assertEquals(emptyList<TrashedEntry>(), x.library.trashed())
        assertFalse(x.library.open(x.document).manifest.audio.any { it.id == "a1" })
    }
}
