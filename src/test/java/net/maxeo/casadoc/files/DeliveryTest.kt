package net.maxeo.casadoc.files

import net.maxeo.casadoc.backup.BackupPlace
import net.maxeo.casadoc.cloud.FolderStore
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.ui.files.Delivery
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

/** La strada unica per salvare nel posto scelto: sul telefono, in un collegamento finto, in Download; e la copia di sicurezza. */
class DeliveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone by lazy { temp.newFolder("phone") }
    private val cloud by lazy { temp.newFolder("cloud") }
    private val work by lazy { temp.newFolder("work") }
    private val downloads by lazy { temp.newFolder("downloads") }
    private var free = Long.MAX_VALUE
    private var trouble = FolderStore.Trouble()
    private val scanned = ArrayList<File>()

    private val outside = object : Delivery.Outside {
        override fun volumeOf(folder: File) = phone

        override fun <T> remote(account: String, block: (RemoteStore) -> T): T {
            assertEquals("conto", account)
            return FolderStore(cloud, setOf(RemoteFeature.MOVE)) { trouble }.use(block)
        }

        override fun downloads(file: File, progress: Progress): String {
            file.copyRecursively(File(downloads, file.name))
            return "Download/${file.name}"
        }

        override fun scan(files: Collection<File>) {
            scanned += files
        }
    }

    private val delivery by lazy { Delivery(FileOperations({ phone }, freeSpace = { free }), work, outside) }
    private val folder by lazy { File(phone, "Documenti").also { it.mkdirs() } }
    private val remote = SavePlace.Remote("conto", listOf(Step("", "Cloud")))

    private fun text(name: String) = { f: File -> f.writeText(name) }

    /** Nella cartella scelta solo quello che si aspetta, e nessuna copia provvisoria da nessuna parte. */
    private fun assertClean(where: File, vararg names: String) {
        assertEquals(names.toSet(), where.list().orEmpty().toSet())
        assertEquals(emptyList<String>(), work.list().orEmpty().toList())
        assertEquals(emptyList<String>(), File(phone, "${Trash.FOLDER}/temp").list().orEmpty().toList())
    }

    // ---------------------------------------------------------------- sul telefono

    @Test fun onThePhoneATakenNameIsLeftAlone() {
        File(folder, "nota.txt").writeText("prima")
        val d = delivery.deliver("nota.txt", 5, SavePlace.Phone(folder), Progress(), write = text("dopo"))
        assertEquals("prima", File(folder, "nota.txt").readText())
        assertEquals("dopo", d.file!!.readText())
        assertEquals(folder, d.file!!.parentFile)
        assertTrue(d.file in scanned)
        assertClean(folder, "nota.txt", d.file!!.name)
    }

    @Test fun onThePhoneWithoutSpaceNothingIsWritten() {
        free = 1000
        assertThrows(FileProblem::class.java) { delivery.deliver("grande.bin", 5_000_000, SavePlace.Phone(folder), Progress()) { throw AssertionError("scritto senza spazio") } }
        assertClean(folder)
    }

    @Test fun onThePhoneCancellingLeavesNothingHalfWritten() {
        val progress = Progress()
        assertThrows(CancellationException::class.java) {
            delivery.deliver("lungo.txt", 10, SavePlace.Phone(folder), progress) { f ->
                f.writeText("metà")
                progress.cancel()
                progress.step(4, 10, "lungo.txt")
            }
        }
        assertClean(folder)
    }

    @Test fun aWholeFolderArrivesOnThePhone() {
        val extracted = File(temp.newFolder("estratti"), "Archivio").apply { File(this, "a/b.txt").apply { parentFile!!.mkdirs(); writeText("b") } }
        val d = delivery.deliverFile(extracted, SavePlace.Phone(folder), Progress())
        assertEquals("b", File(d.file, "a/b.txt").readText())
        assertTrue(File(extracted, "a/b.txt").exists())
        assertClean(folder, "Archivio")
    }

    // ---------------------------------------------------------------- in un collegamento

    @Test fun inAConnectionATakenNameIsKeptAndTheNewOneTakesAnother() {
        File(cloud, "nota.txt").writeText("prima")
        delivery.deliver("nota.txt", 4, remote, Progress(), write = text("dopo"))
        assertEquals("prima", File(cloud, "nota.txt").readText())
        val other = cloud.listFiles()!!.single { it.name != "nota.txt" }
        assertEquals("dopo", other.readText())
        assertClean(cloud, "nota.txt", other.name)
    }

    @Test fun inAConnectionInsideAFolder() {
        File(cloud, "Lavoro").mkdirs()
        delivery.deliverFile(File(temp.newFolder("da"), "conto.pdf").apply { writeText("pdf") }, SavePlace.Remote("conto", listOf(Step("", "Cloud"), Step("/Lavoro", "Lavoro"))), Progress())
        assertEquals("pdf", File(cloud, "Lavoro/conto.pdf").readText())
        assertClean(work)
    }

    @Test fun whenTheConnectionDropsNothingIsLeftOnEitherSide() {
        trouble = FolderStore.Trouble(drop = 3)
        assertThrows(FileProblem::class.java) { delivery.deliver("nota.txt", 10, remote, Progress(), write = text("abbastanza lungo")) }
        assertClean(cloud)
    }

    @Test fun whenTheConnectionDoesNotAnswerTheAudioGoesToDownloads() {
        trouble = FolderStore.Trouble(problem = RemoteProblem.OFFLINE)
        val source = File(temp.newFolder("audio"), "lettura.m4a").apply { writeText("voce") }
        val d = delivery.deliverFile(source, remote, Progress(), "Capitolo.m4a", rescue = true)
        assertTrue(d.rescued)
        assertEquals("voce", File(downloads, "Capitolo.m4a").readText())
        assertClean(cloud)
        // senza [rescue] si dice che non è andata
        assertThrows(FileProblem::class.java) { delivery.deliverFile(source, remote, Progress(), "Capitolo.m4a") }
    }

    @Test fun cancellingAnUploadIsNotAFailureAndLeavesNothing() {
        val progress = Progress()
        trouble = FolderStore.Trouble(slow = 50)
        val thread = Thread {
            Thread.sleep(20)
            progress.cancel()
        }
        thread.start()
        assertThrows(CancellationException::class.java) { delivery.deliver("nota.txt", 4, remote, progress, rescue = true, write = text("dati")) }
        thread.join()
        assertClean(cloud)
        assertEquals(emptyList<String>(), downloads.list().orEmpty().toList())
    }

    @Test fun withoutFilesAccessItGoesToDownloads() {
        val d = delivery.deliver("nota.txt", 4, SavePlace.Downloads, Progress(), write = text("dati"))
        assertEquals("Download/nota.txt", d.shown)
        assertEquals("dati", File(downloads, "nota.txt").readText())
        assertClean(work)
    }

    @Test fun badNamesAreRefusedBeforeWriting() {
        assertThrows(FileProblem::class.java) { delivery.deliver("a/b.txt", 1, remote, Progress()) { throw AssertionError("scritto") } }
        assertClean(cloud)
    }

    // ---------------------------------------------------------------- copia di sicurezza

    private fun backup(to: SavePlace, verify: (ByteArray) -> Unit = {}) = BackupPlace.keepIn(to, null, delivery, work, Progress(), "Copia.casadoc-backup", 4,
        { it.write("dati".toByteArray()) }) { verify(it.readBytes()) }

    @Test fun aBackupOnThePhone() {
        assertEquals("Copia.casadoc-backup", backup(SavePlace.Phone(folder)) { assertEquals("dati", String(it)) })
        assertEquals("dati", File(folder, "Copia.casadoc-backup").readText())
        assertClean(folder, "Copia.casadoc-backup")
    }

    @Test fun aBackupInAConnectionIsMadeAndCheckedOnThePhoneFirst() {
        var checked = false
        backup(remote) {
            // quando si rilegge non è ancora partito niente
            assertFalse(File(cloud, "Copia.casadoc-backup").exists())
            checked = true
        }
        assertTrue(checked)
        assertEquals("dati", File(cloud, "Copia.casadoc-backup").readText())
        assertClean(cloud, "Copia.casadoc-backup")
    }

    @Test fun aBackupThatDoesNotCheckOutNeverLeaves() {
        assertThrows(IllegalStateException::class.java) { backup(remote) { throw IllegalStateException("rovinata") } }
        assertClean(cloud)
    }
}
