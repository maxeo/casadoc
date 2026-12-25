package net.maxeo.casadoc.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Copia e spostamento fra due «memorie» che sono due cartelle temporanee. */
class FileOperationsTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone by lazy { temp.newFolder("phone") }
    private val card by lazy { temp.newFolder("card") }
    private var free = Long.MAX_VALUE

    private fun volumeOf(f: File) = if (f.startsWith(card)) card else phone

    // fra le due memorie il cambio di nome non riesce, come fra due dischi veri
    private val operations by lazy { FileOperations(::volumeOf, { a, b -> volumeOf(a) == volumeOf(b) && Renames.rename(a, b) }, { free }) }

    private fun file(root: File, path: String, text: String = path) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private val never: (Conflict) -> Answer? = { throw AssertionError("chiesto di ${it.source}") }

    private fun transfer(sources: List<File>, folder: File, move: Boolean = false, progress: Progress = Progress(), ask: (Conflict) -> Answer? = never) =
        operations.transfer(sources, folder, move, progress, ask)

    private fun tree(root: File) = root.walkTopDown().filter { it.isFile && Trash.FOLDER !in it.path }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }

    private fun assertNoLeftovers() {
        for (v in listOf(phone, card)) assertEquals(emptyList<String>(), File(v, "${Trash.FOLDER}/temp").list().orEmpty().toList())
    }

    private fun link(at: File, to: File) = try {
        at.parentFile!!.mkdirs()
        Files.createSymbolicLink(at.toPath(), to.toPath())
    } catch (e: IOException) {
        assumeTrue("Windows qui non lascia fare collegamenti simbolici", false)
        null
    }

    @Test fun copiesFilesAndFoldersWithTheirDates() {
        val a = file(phone, "A/uno.txt")
        file(phone, "A/sotto/due.txt")
        File(phone, "A/vuota").mkdirs()
        a.setLastModified(1_600_000_000_000)
        val o = transfer(listOf(File(phone, "A")), card)
        assertEquals(1, o.done)
        assertEquals(tree(File(phone, "A")), tree(File(card, "A")))
        assertTrue(File(card, "A/vuota").isDirectory)
        assertEquals(1_600_000_000_000, File(card, "A/uno.txt").lastModified())
        assertEquals(setOf(File(card, "A")), o.changed.toSet())
        assertNoLeftovers()
    }

    @Test fun movesInsideAVolumeAndAcross() {
        file(phone, "a.txt")
        file(phone, "B/b.txt")
        val into = File(phone, "C").apply { mkdirs() }
        free = 0   // sulla stessa memoria lo spazio non conta
        assertEquals(2, transfer(listOf(File(phone, "a.txt"), File(phone, "B")), into, move = true).done)
        assertEquals(mapOf("C/a.txt" to "a.txt", "C/B/b.txt" to "B/b.txt"), tree(phone))
        free = Long.MAX_VALUE
        val o = transfer(listOf(into), card, move = true)
        assertEquals(1, o.done)
        assertEquals(emptyMap<String, String>(), tree(phone))
        assertFalse(into.exists())
        assertEquals("a.txt", File(card, "C/a.txt").readText())
        assertTrue(into in o.changed)
        assertNoLeftovers()
    }

    @Test fun neverIntoItself() {
        file(phone, "A/B/x.txt")
        for (move in listOf(false, true)) for (to in listOf("A", "A/B"))
            assertThrows(FileProblem::class.java) { transfer(listOf(File(phone, "A")), File(phone, to), move) }
        // «AB» non è dentro «A»
        File(phone, "AB").mkdirs()
        assertEquals(1, transfer(listOf(File(phone, "A")), File(phone, "AB")).done)
        assertEquals(setOf("A/B/x.txt", "AB/A/B/x.txt"), tree(phone).keys)
    }

    @Test fun copyInPlaceMakesASecondOneAndMoveInPlaceDoesNothing() {
        file(phone, "foto.jpg")
        file(phone, "dati.tar.gz")
        File(phone, "D").mkdirs()
        repeat(2) { transfer(listOf(File(phone, "foto.jpg"), File(phone, "dati.tar.gz"), File(phone, "D")), phone) }
        assertEquals(setOf("foto.jpg", "foto (2).jpg", "foto (3).jpg", "dati.tar.gz", "dati (2).tar.gz", "dati (3).tar.gz"), tree(phone).keys)
        assertTrue(File(phone, "D (3)").isDirectory)
        assertThrows(FileProblem::class.java) { transfer(listOf(File(phone, "foto.jpg")), phone, move = true) }
    }

    @Test fun sameNameAsksAndTheAnswerCanHoldForAll() {
        for (n in listOf("a", "b", "c", "d")) {
            file(phone, "$n.txt", "nuovo $n")
            file(card, "$n.txt", "vecchio $n")
        }
        val sources = listOf("a", "b", "c", "d").map { File(phone, "$it.txt") }
        val asked = ArrayList<String>()
        val o = transfer(sources, card, move = true) {
            asked += it.source.name
            when (it.source.name) {
                "a.txt" -> Answer(Choice.SKIP, false)
                "b.txt" -> Answer(Choice.REPLACE, false)
                else -> Answer(Choice.KEEP_BOTH, true)
            }
        }
        assertEquals(listOf("a.txt", "b.txt", "c.txt"), asked)
        assertEquals(3, o.done)
        assertEquals(1, o.skipped)
        assertEquals(mapOf("a.txt" to "nuovo a"), tree(phone))
        assertEquals(mapOf("a.txt" to "vecchio a", "b.txt" to "nuovo b", "c.txt" to "vecchio c", "c (2).txt" to "nuovo c", "d.txt" to "vecchio d", "d (2).txt" to "nuovo d"), tree(card))
        assertNoLeftovers()
    }

    @Test fun foldersMergeAndASkippedFileStaysWhereItWas() {
        file(phone, "F/uno.txt", "nuovo")
        file(phone, "F/due.txt", "nuovo")
        file(card, "F/uno.txt", "vecchio")
        file(card, "F/altro.txt", "vecchio")
        val o = transfer(listOf(File(phone, "F")), card, move = true) { Answer(if (it.folders) Choice.REPLACE else Choice.SKIP, false) }
        assertEquals(0, o.done)
        assertEquals(1, o.skipped)
        assertEquals(mapOf("F/uno.txt" to "nuovo"), tree(phone))
        assertEquals(mapOf("F/uno.txt" to "vecchio", "F/due.txt" to "nuovo", "F/altro.txt" to "vecchio"), tree(card))
        transfer(listOf(File(phone, "F")), card, move = true) { Answer(Choice.REPLACE, true) }
        assertEquals("nuovo", File(card, "F/uno.txt").readText())
        assertFalse(File(phone, "F").exists())
    }

    @Test fun aFileNeverReplacesAFolder() {
        file(phone, "x", "file")
        file(card, "x/dentro.txt")
        var asked = 0
        transfer(listOf(File(phone, "x")), card, move = true) {
            asked++
            assertFalse(it.canReplace)
            Answer(Choice.REPLACE, true)
        }
        assertEquals(1, asked)
        assertEquals(mapOf("x/dentro.txt" to "x/dentro.txt", "x (2)" to "file"), tree(card))
    }

    @Test fun cancellingLeavesNothingHalfDone() {
        file(phone, "grande.bin", "x".repeat(2_000_000))
        file(phone, "D/a.bin", "y".repeat(1_000_000))
        file(phone, "D/b.bin", "z".repeat(1_000_000))
        val before = tree(phone)
        for (move in listOf(false, true)) for (name in listOf("grande.bin", "D")) {
            lateinit var progress: Progress
            progress = Progress { done, _, _ -> if (done > 700_000) progress.cancel() }
            val o = transfer(listOf(File(phone, name)), card, move, progress)
            assertTrue(o.cancelled)
            assertEquals(0, o.done)
            assertEquals(emptyMap<String, String>(), tree(card))
            assertEquals(before, tree(phone))
            assertNoLeftovers()
        }
    }

    @Test fun cancellingTheQuestionStops() {
        file(phone, "a.txt", "nuovo")
        file(phone, "b.txt")
        file(card, "a.txt", "vecchio")
        assertTrue(transfer(listOf(File(phone, "a.txt"), File(phone, "b.txt")), card, move = true) { null }.cancelled)
        assertEquals(mapOf("a.txt" to "vecchio"), tree(card))
        assertEquals(2, tree(phone).size)
    }

    @Test fun anErrorHalfwayKeepsTheOriginalAndTheOldFile() {
        file(phone, "a.txt", "nuovo")
        file(phone, "b.txt")
        file(card, "a.txt", "vecchio")
        // la copia riesce ma il file non prende il suo nome
        val broken = FileOperations(::volumeOf, { a, b -> b.name != "a.txt" && volumeOf(a) == volumeOf(b) && Renames.rename(a, b) }, { free })
        val o = broken.transfer(listOf(File(phone, "a.txt"), File(phone, "b.txt")), card, true, Progress()) { Answer(Choice.REPLACE, true) }
        assertEquals(listOf("a.txt"), o.failures.map { it.name })
        assertEquals(1, o.done)
        assertEquals(mapOf("a.txt" to "nuovo"), tree(phone))
        assertEquals(mapOf("a.txt" to "vecchio", "b.txt" to "b.txt"), tree(card))
        assertNoLeftovers()
    }

    @Test fun aFileThatGrowsWhileMovingIsNotDeleted() {
        val f = file(phone, "D/a.txt", "x".repeat(600_000))
        var touched = false
        val progress = Progress { done, _, _ ->
            if (done > 0 && !touched) {
                touched = true
                file(phone, "D/arrivato.txt")
            }
        }
        val o = transfer(listOf(f.parentFile!!), card, move = true, progress)
        // o la copia lo ha preso, o è fallita: comunque non si perde
        assertTrue(File(phone, "D/arrivato.txt").exists() || File(card, "D/arrivato.txt").exists())
        if (o.failures.isNotEmpty()) assertTrue(f.exists())
    }

    @Test fun spaceIsCheckedFirst() {
        file(phone, "a.bin", "x".repeat(5000))
        free = FileOperations.RESERVE + 4999
        for (move in listOf(false, true)) assertEquals(FileOperations.NO_SPACE.toString(), assertThrows(FileProblem::class.java) { transfer(listOf(File(phone, "a.bin")), card, move) }.message)
        assertEquals(emptyMap<String, String>(), tree(card))
        free++
        assertEquals(1, transfer(listOf(File(phone, "a.bin")), card).done)
    }

    @Test fun missingFilesAreReportedAndTheOthersGoOn() {
        file(phone, "b.txt")
        val o = transfer(listOf(File(phone, "sparito.txt"), File(phone, "b.txt")), card)
        assertEquals(listOf("sparito.txt"), o.failures.map { it.name })
        assertEquals(setOf("b.txt"), tree(card).keys)
    }

    @Test fun childrenOfAChosenFolderAreNotDoneTwice() {
        file(phone, "A/x.txt")
        val o = transfer(listOf(File(phone, "A/x.txt"), File(phone, "A")), card, move = true)
        assertEquals(1, o.done)
        assertEquals(setOf("A/x.txt"), tree(card).keys)
    }

    @Test fun linksAreCopiedAsLinksAndNeverFollowedWhenDeleting() {
        val outside = file(temp.newFolder("outside"), "prezioso.txt")
        file(phone, "A/x.txt")
        link(File(phone, "A/link"), outside.parentFile!!)
        assertEquals(1, transfer(listOf(File(phone, "A")), card, move = true).done)
        assertTrue(File(card, "A/link").isLink())
        assertFalse(File(phone, "A").exists())
        assertTrue(outside.exists())
        FileTree.delete(File(card, "A"))
        assertFalse(File(card, "A").exists())
        assertTrue(outside.exists())
    }

    @Test fun aNewFileTakesItsNameOnlyWhenFinished() {
        file(phone, "a.zip", "vecchio")
        assertThrows(IOException::class.java) {
            operations.create(phone, "a.zip", false) {
                it.writeText("mezzo")
                throw IOException()
            }
        }
        assertEquals(mapOf("a.zip" to "vecchio"), tree(phone))
        assertEquals("a (2).zip", operations.create(phone, "a.zip", false) { it.writeText("nuovo") }.name)
        val folder = operations.create(phone, "estratti", true) { File(it, "dentro.txt").writeText("x") }
        assertEquals("x", File(folder, "dentro.txt").readText())
        assertNoLeftovers()
    }

    @Test fun renamesAndMakesFolders() {
        val a = file(phone, "a.txt")
        file(phone, "b.txt")
        assertThrows(FileProblem::class.java) { operations.rename(a, "b.txt") }
        for (bad in listOf("", "..", "a/b", "a:b", "fine.", "x".repeat(256))) assertThrows(bad, FileProblem::class.java) { operations.rename(a, bad) }
        // cambiano solo le maiuscole: su una memoria che non le distingue è lo stesso file
        val upper = operations.rename(a, "A.txt")
        assertTrue("A.txt" in phone.list()!!)
        assertEquals("a.txt", upper.readText())
        assertTrue(operations.newFolder(phone, "Nuova").isDirectory)
        assertThrows(FileProblem::class.java) { operations.newFolder(phone, "Nuova") }
    }

    @Test fun aFileThatArrivesAfterTheCheckIsNotDeleted() {
        file(phone, "Foto/uno.jpg")
        val cambiata = file(phone, "Foto/due.jpg", "prima")
        // il cambio di nome della copia finita è l'ultima cosa prima di cancellare l'originale
        val late = FileOperations(::volumeOf, { a, b ->
            if (volumeOf(a) != volumeOf(b)) false
            else {
                file(phone, "Foto/nuova.jpg")
                cambiata.writeText("dopo, più lunga")
                Renames.rename(a, b)
            }
        }, { free })
        val o = late.transfer(listOf(File(phone, "Foto")), card, true, Progress(), never)
        assertEquals(1, o.failures.size)
        assertEquals(mapOf("Foto/nuova.jpg" to "Foto/nuova.jpg", "Foto/due.jpg" to "dopo, più lunga"), tree(phone))
        assertEquals(mapOf("Foto/uno.jpg" to "Foto/uno.jpg", "Foto/due.jpg" to "prima"), tree(card))
    }

    @Test fun cleaningTouchesOnlyItsOwnLeftovers() {
        val mine = file(card, "${Trash.FOLDER}/temp/${java.util.UUID.randomUUID()}/a.txt")
        val other = file(card, "${Trash.FOLDER}/temp/documento.txt")
        FileOperations.clean(card)
        assertFalse(mine.exists())
        assertTrue(other.exists())
    }

    @Test fun twoAtOnceNeverTakeTheSameName() {
        val from = (1..40).map { file(phone, "da/$it/x.txt", "$it") }
        val folder = File(phone, "a").apply { mkdirs() }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        from.map { f -> pool.submit { transfer(listOf(f), folder, move = true) { Answer(Choice.KEEP_BOTH, false) } } }.forEach { it.get() }
        pool.shutdown()
        assertEquals((1..40).map { "$it" }.toSet(), folder.listFiles()!!.map { it.readText() }.toSet())
    }
}
