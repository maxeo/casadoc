package net.maxeo.casadoc.web

import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/** I limiti di chi guarda da un altro dispositivo, sui file che arrivano già scelti. */
class VisibleTest {
    @get:Rule val temporary = TemporaryFolder()
    private val phone by lazy { temporary.newFolder("memoria") }
    private val visible by lazy { Visible({ listOf(phone) }, listOf(File(phone, "Android/media/net.maxeo.casadoc"))) }

    private fun file(path: String, bytes: ByteArray = "ciao".toByteArray()) = File(phone, path).also { it.parentFile!!.mkdirs(); it.writeBytes(bytes) }
    private fun refused(block: () -> Unit) = runCatching(block).exceptionOrNull() is FileProblem

    // una copia vera, riconosciuta dai primi byte
    private fun backup(path: String) = file(path, net.maxeo.casadoc.backup.BackupHeader.create(null).bytes)

    @Test fun onlyWhatThePageShows() {
        val free = file("Foto/gita.jpg")
        for (f in listOf(free, free.parentFile!!, phone)) assertTrue("$f", visible.reaches(f) && visible.shown(f))
        for (path in listOf(".nascosta/x.txt", "Foto/.x", "Android/data/altra/x.txt", "Android/obb/altra/x", "Android/media/net.maxeo.casadoc/x", "Documenti/Casadoc/copia.casadocbackup")) {
            val f = file(path)
            assertFalse(path, visible.reaches(f))
            assertFalse(path, visible.shown(f))
        }
        assertFalse(visible.reaches(File(phone, "../fuori.txt")))
        assertFalse(visible.reaches(File(phone, "non-c-e.txt")))
    }

    @Test fun backupsAreNeverTouched() {
        val disguised = backup("Foto/vacanze.jpg")
        file("Musica/brano.mp3")
        assertTrue(refused { visible.open(disguised) })
        assertTrue("da sola", refused { visible.free(listOf(disguised)) })
        assertTrue("dentro una cartella", refused { visible.free(listOf(disguised.parentFile!!)) })
        assertTrue("fra le altre cose", refused { visible.free(listOf(File(phone, "Musica"), disguised.parentFile!!)) })
        assertTrue("una memoria intera", refused { visible.free(listOf(phone)) })
        assertFalse(refused { visible.free(listOf(File(phone, "Musica"))) })
        for (name in listOf("x.casadocbackup", ".x", "a/b", "")) assertTrue(name, refused { visible.named(name) })
    }

    /** Uno ZIP fatto da lontano non porta fuori quello che è nascosto. */
    @Test fun archivesLeaveOutWhatIsHidden() {
        file("Foto/gita.jpg")
        file("Foto/.segreti/uno.txt")
        file("Foto/.due.txt")
        val zip = File(temporary.root, "a.zip")
        Archives.create(listOf(File(phone, "Foto")), zip, ArchiveFormat.ZIP, null, Progress()) { visible.shown(it) }
        assertEquals(listOf("Foto/", "Foto/gita.jpg"), ZipFile(zip).use { z -> z.entries().asSequence().map { it.name }.toList().sorted() })
    }
}
