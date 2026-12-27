package net.maxeo.casadoc.backup

import net.maxeo.casadoc.backup.auto.AutoCopy
import net.maxeo.casadoc.backup.auto.AutoException
import net.maxeo.casadoc.backup.auto.AutoProblem
import net.maxeo.casadoc.backup.auto.AutoStore
import net.maxeo.casadoc.backup.auto.FolderShelf
import net.maxeo.casadoc.backup.auto.KeptKey
import net.maxeo.casadoc.backup.auto.RemoteShelf
import net.maxeo.casadoc.cloud.FolderStore
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteSecrets
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.Step
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.VaultKit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Una copia automatica dall'inizio alla fine, in una cartella e in un collegamento finto. */
class AutoCopyTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone by lazy { File(temp.root, "phone/Copie") }
    private val cloud by lazy { temp.newFolder("cloud") }
    private val stage by lazy { File(temp.root, "stage") }
    private val library by lazy { Library(temp.newFolder("library")) }
    private val store by lazy { AutoStore(File(temp.root, "auto.json")) }
    private var trouble = FolderStore.Trouble()
    private var phoneKey: SecretKey? = SecretKeySpec(ByteArray(32) { 5 }, "AES")
    private val keys = KeptKey(RemoteSecrets { phoneKey })
    private val cleanups = ArrayList<Exception>()
    private var clock = 1_000L
    private val onPhone by lazy { SavePlace.Phone(phone) }
    private val onCloud = SavePlace.Remote("nas", listOf(Step("", "NAS")))

    private val engine by lazy {
        AutoCopy(store, keys, { clock++ }, { cleanups += it }) { place, part, use ->
            when (place) {
                is SavePlace.Phone -> use(FolderShelf(place.folder, part, null))
                else -> FolderStore(cloud, setOf(RemoteFeature.MOVE)) { trouble }.use { use(RemoteShelf(it, "", part, stage)) }
            }
        }
    }

    private val source get() = LibraryBackup(library, BackupContents(false), "prova")
    private fun run(progress: Progress = Progress()) = engine.run(source, "Copia.casadocbackup", progress)
    private fun note(text: String) = library.createFile(text.byteInputStream(), "Nota.txt", null)
    private fun names(folder: File) = folder.list().orEmpty().sorted()

    @Before fun begin() {
        store.update { it.copy(on = true, open = true, place = onPhone, keep = 2) }
        note("prima")
    }

    private fun restored(file: File, password: String?) = Library(temp.newFolder()).let { to ->
        val plan = file.inputStream().use { to.planRestore(it, password, true) }
        file.inputStream().use { to.restoreBackup(it, password, plan) }
        to.list().map { to.file(it.id)!!.readText() }.sorted()
    }

    // ---------------------------------------------------------------- la chiave

    @Test fun thePasswordAloneOpensACopyMadeWithTheKeptKey() {
        val closed = keys.close(BackupKey.of("gabbiano è blu"))
        assertFalse("gabbiano" in closed)
        store.update { it.copy(open = false, key = closed) }
        val file = File(phone, run()!!)
        assertEquals(listOf("prima"), restored(file, "gabbiano è blu"))
        val wrong = assertThrows(BackupException::class.java) { restored(file, "sbagliata") }
        assertEquals(BackupProblem.WRONG_PASSWORD, wrong.problem)
        // la stessa chiave, ma mai gli stessi numeri usati una volta sola
        note("seconda")
        val other = File(phone, run()!!)
        assertNotEquals(file.readBytes().copyOf(64).toList(), other.readBytes().copyOf(64).toList())
        assertEquals(listOf("prima", "seconda"), restored(other, "gabbiano è blu"))
    }

    @Test fun withoutTheKeyItStopsInsteadOfWritingInTheOpen() {
        store.update { it.copy(open = false, key = keys.close(BackupKey.of("gabbiano"))) }
        for (lost in listOf(null, SecretKeySpec(ByteArray(32) { 9 }, "AES"))) {
            phoneKey = lost
            assertEquals(AutoProblem.KEY, assertThrows(AutoException::class.java) { run() }.problem)
        }
        assertEquals(emptyList<String>(), names(phone))
    }

    @Test fun theKeyComesBackWhole() {
        val key = BackupKey.of("gabbiano")
        val back = keys.open(keys.close(key))!!
        assertEquals(key.pack().toList(), back.pack().toList())
        assertNull(BackupKey.unpack(ByteArray(10)))
    }

    // ---------------------------------------------------------------- niente di cambiato

    @Test fun nothingChangedNothingWritten() {
        for (place in listOf(onPhone, onCloud)) {
            store.update { it.copy(place = place) }
            assertNotNull(run())
            val before = store.read()
            assertNull(run())
            val after = store.read()
            assertEquals(before.made, after.made)
            assertTrue(after.checked > before.checked)
            assertEquals(before.copies, after.copies)
        }
        assertEquals(1, names(phone).size)
        assertEquals(1, names(cloud).size)
    }

    /** La cassaforte entra da sola, chiusa o aperta, e conta solo se ci è cambiato qualcosa. */
    @Test fun theVaultGoesInByItself() {
        val kit = VaultKit(temp.newFolder("kit"))
        kit.library.createFile("prima".byteInputStream(), "Nota.txt", null)
        fun run() = engine.run(LibraryBackup(kit.library, BackupContents(false), "prova"), "Copia.casadocbackup", Progress())
        assertNotNull(run())
        val code = RecoveryCode.create()
        kit.create(code = code).close()
        assertNotNull("è nata", run())
        assertNull(run())
        kit.open().use { v ->
            assertNull("solo aperta", run())
            v.store.add(listOf(SealedSource("file/segreto.txt", "zafferano".toByteArray(), 1)))
            assertNotNull("cambiata, da aperta", run())
            assertNull(run())
            v.store.trash(v.store.items().single().id, 5)
        }
        val name = run()
        assertNotNull("cambiata, da chiusa", name)
        assertNull(run())
        val to = VaultKit(temp.newFolder("altro"))
        File(phone, name!!).let { f ->
            assertFalse("zafferano" in f.readBytes().toString(Charsets.ISO_8859_1))
            val plan = f.inputStream().use { to.library.planRestore(it, null, true) }
            f.inputStream().use { to.library.restoreBackup(it, null, plan) }
        }
        to.folder.open(code).use { assertEquals(1, it.store.items().size) }
        // le chiavi rovinate: la copia non riesce, e quelle di prima restano tutte
        val before = names(phone)
        for (k in listOf("keys", "keys.copy")) File(kit.folder.root, k).writeText("x")
        val state = store.read()
        val refused = assertThrows(BackupException::class.java) { run() }
        assertEquals(BackupProblem.VAULT, refused.problem)
        assertEquals(AutoProblem.VAULT, AutoCopy.problemOf(refused))
        assertEquals(before, names(phone))
        assertEquals("non conta come riuscita", state, store.read())
    }

    @Test fun aCopyThatIsNoLongerThereIsMadeAgain() {
        File(phone, run()!!).delete()
        assertNotNull(run())
        assertEquals(1, store.read().copies.size)
        // stesso nome e stessa misura, ma non è più lei
        val file = phone.listFiles()!!.single()
        file.writeBytes(ByteArray(file.length().toInt()))
        assertEquals("Copia (2).casadocbackup", run())
        assertTrue(file.exists())
    }

    @Test fun aNewPasswordOrPlaceNeedsANewCopy() {
        run()
        store.update { it.copy(open = false, key = keys.close(BackupKey.of("gabbiano"))) }
        assertNotNull(run())
        store.update { it.copy(place = onCloud) }
        assertNotNull(run())
    }

    // ---------------------------------------------------------------- quali togliere

    @Test fun onlyItsOwnOldCopiesGo() {
        for (place in listOf(onPhone, onCloud)) {
            store.update { it.copy(place = place) }
            val folder = if (place == onPhone) phone else cloud
            folder.mkdirs()
            // una fatta a mano, e un file qualunque
            File(folder, "Copia.casadocbackup").writeText("a mano")
            File(folder, "lista.txt").writeText("x")
            repeat(4) {
                note("$place $it")
                run()
            }
            assertEquals(4, names(folder).size)
            assertEquals("a mano", File(folder, "Copia.casadocbackup").readText())
            val own = store.read().copies.filter { it.place == place.encode() }
            assertEquals(2, own.size)
            assertEquals(own.map { it.name }.toSet() + setOf("Copia.casadocbackup", "lista.txt"), names(folder).toSet())
        }
        assertEquals(emptyList<Exception>(), cleanups)
    }

    @Test fun aReplacedOrRenamedCopyIsNotTouched() {
        run()
        val first = phone.listFiles()!!.single()
        first.renameTo(File(phone, "Tienila.casadocbackup"))
        note("due")
        run()
        val second = File(phone, store.read().copies.last().name)
        second.writeText("adesso è altro")
        repeat(3) {
            note("ancora $it")
            run()
        }
        assertTrue(File(phone, "Tienila.casadocbackup").exists())
        assertEquals("adesso è altro", second.readText())
        assertEquals(2, store.read().copies.size)
    }

    @Test fun oldCopiesStayIfTheNewOneFails() {
        store.update { it.copy(place = onCloud, keep = 1) }
        run()
        val before = names(cloud)
        note("nuova")
        for (t in listOf(FolderStore.Trouble(drop = 100), FolderStore.Trouble(problem = RemoteProblem.FULL))) {
            trouble = t
            assertThrows(RemoteException::class.java) { run() }
        }
        trouble = FolderStore.Trouble()
        assertEquals(before, names(cloud))
        assertFalse(stage.exists())
        assertNotNull(run())
        assertEquals(1, names(cloud).size)
    }

    // ---------------------------------------------------------------- interrotta

    @Test fun stoppedHalfwayLeavesNothing() {
        note("x".repeat(3_000_000))
        for (place in listOf(onPhone, onCloud)) for (after in listOf(1, 20, 60)) {
            store.update { it.copy(place = place) }
            val before = store.read()
            lateinit var progress: Progress
            var steps = 0
            progress = Progress { _, _, _ -> if (++steps == after) progress.cancel() }
            assertThrows(CancellationException::class.java) { progress.interruptible { run(progress) } }
            assertEquals(before, store.read())
            assertEquals(emptyList<String>(), names(phone) + names(cloud))
            assertFalse(stage.exists())
        }
        assertNotNull(run())
    }

    @Test fun whatAKilledAppLeftIsTidied() {
        val part = "casadoc-${store.read().self}.part"
        for (folder in listOf(phone, cloud)) {
            folder.mkdirs()
            File(folder, part).writeText("pezzo")
            // il pezzo di un altro telefono, che sta scrivendo adesso
            File(folder, "casadoc-altro.part").writeText("suo")
            File(folder, "Copia.casadocbackup.part").writeText("suo")
        }
        run()
        store.update { it.copy(place = onCloud) }
        run()
        for (folder in listOf(phone, cloud)) assertEquals(setOf("Copia.casadocbackup", "casadoc-altro.part", "Copia.casadocbackup.part"), names(folder).toSet())
    }

    // ---------------------------------------------------------------- posto sparito

    @Test fun aMissingPlaceIsSaid() {
        val file = temp.newFile("pieno")
        store.update { it.copy(place = SavePlace.Phone(File(file, "dentro"))) }
        assertEquals(AutoProblem.PLACE, assertThrows(AutoException::class.java) { run() }.problem)
        store.update { it.copy(place = null) }
        assertEquals(AutoProblem.PLACE, assertThrows(AutoException::class.java) { run() }.problem)
        assertEquals(AutoProblem.OFFLINE, AutoCopy.problemOf(RemoteException(RemoteProblem.OFFLINE, "x")))
        assertEquals(AutoProblem.PLACE, AutoCopy.problemOf(java.io.FileNotFoundException("EACCES")))
        assertEquals(AutoProblem.FULL, AutoCopy.problemOf(java.io.IOException("write failed: ENOSPC (No space left on device)")))
    }

    @Test fun aSuccessClearsTheFailures() {
        store.update { it.failed(AutoProblem.OFFLINE, 1).failed(AutoProblem.OFFLINE, 2) }
        run()
        store.read().run {
            assertNull(problem)
            assertEquals(0, failures)
        }
    }
}
