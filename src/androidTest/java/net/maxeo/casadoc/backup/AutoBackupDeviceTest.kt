package net.maxeo.casadoc.backup

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.backup.auto.AutoCopyMade
import net.maxeo.casadoc.backup.auto.AutoProblem
import net.maxeo.casadoc.backup.auto.AutoState
import net.maxeo.casadoc.backup.auto.DownloadsShelf
import net.maxeo.casadoc.backup.auto.Presence
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.Step
import net.maxeo.casadoc.video.ProjectPlace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Le copie automatiche fatte dal lavoro programmato vero, con la chiave nel Keystore vero. Scrive nella cartella dell'app, non fra i file di chi la usa. */
@RunWith(AndroidJUnit4::class)
class AutoBackupDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val auto get() = app.autoBackups
    private val folder = File(app.getExternalFilesDir(null), "auto-backup-test")
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val made = ArrayList<String>()

    private fun <T> main(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private fun note(text: String) {
        made += app.library.createFile(text.byteInputStream(), "Nota di prova.txt", null)
    }

    private fun until(what: String, seconds: Int = 60, test: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!main(test)) {
            check(System.nanoTime() < end) { "non è successo: $what, ${main { auto.state }}" }
            Thread.sleep(100)
        }
    }

    private fun pending(): JobInfo? = jobs.getPendingJob(JOB)

    /** Fa partire il lavoro come se le condizioni ci fossero tutte, e aspetta che cambi qualcosa. */
    private fun runJob() {
        val before = main { auto.state }
        shell("cmd jobscheduler run -f ${app.packageName} $JOB")
        until("lavoro finito") { !auto.running && auto.state.run { checked != before.checked || failures != before.failures } }
    }

    private fun turnOn(place: SavePlace, password: String?) {
        main { auto.choose { AutoState(place = place, keep = 2, self = it.self) } }
        assertTrue(runBlocking { auto.protect(password) })
    }

    @Before fun begin() {
        main { auto.turnOff() }
        folder.deleteRecursively()
        note("prima")
    }

    @After fun clean() {
        main { auto.turnOff() }
        main { auto.choose { AutoState(self = it.self) } }
        folder.deleteRecursively()
        for (id in made) app.library.delete(id)
    }

    private fun restored(file: File, password: String): List<String> {
        val home = File(app.cacheDir, "auto-backup-restored").also { it.deleteRecursively() }
        try {
            // i progetti che l'app ha già sono nella copia: serve un posto anche per loro
            val to = Library(File(home, "library").also { it.mkdirs() }, projects = ProjectPlace(home))
            val plan = file.inputStream().use { to.planRestore(it, password, true) }
            file.inputStream().use { to.restoreBackup(it, password, plan) }
            return to.list().mapNotNull { d -> to.file(d.id)?.takeIf { it.name.startsWith("Nota di prova") }?.readText() }.sorted()
        } finally {
            home.deleteRecursively()
        }
    }

    @Test fun theJobMakesACopyThatThePasswordOpens() {
        turnOn(SavePlace.Phone(folder), "gabbiano è blu")
        val job = pending()!!
        assertTrue(job.isRequireCharging && job.isRequireBatteryNotLow && job.isPersisted)
        assertNull(job.requiredNetwork)
        runJob()
        assertNull(auto.state.problem)
        val file = folder.listFiles()!!.single()
        assertTrue(file.name.endsWith(Backups.EXTENSION))
        assertEquals(listOf("prima"), restored(file, "gabbiano è blu"))
        // la password non sta da nessuna parte fra le cose dell'app
        assertFalse("gabbiano" in File(app.filesDir, "backup/auto.json").readText())
        until("il prossimo in programma") { pending() != null }
        assertTrue(pending()!!.minLatencyMillis > 6 * 24 * 60 * 60 * 1000L)

        // niente di nuovo
        val made = auto.state.made
        runJob()
        assertEquals(made, auto.state.made)
        assertEquals(1, folder.list()!!.size)

        // tre copie nuove, e ne restano due
        repeat(3) {
            note("nota $it")
            runJob()
        }
        assertEquals(auto.state.copies.map { it.name }.toSet(), folder.list()!!.toSet())
        assertEquals(2, folder.list()!!.size)
        assertEquals(listOf("nota 0", "nota 1", "nota 2", "prima"), restored(File(auto.state.copies.last().id), "gabbiano è blu"))
    }

    @Test fun aLostPlaceIsSaidAndThenRecovers() {
        val blocked = File(folder, "occupato")
        folder.mkdirs()
        blocked.writeText("un file, dove doveva esserci una cartella")
        turnOn(SavePlace.Phone(blocked), null)
        runJob()
        assertEquals(AutoProblem.PLACE, auto.state.problem)
        assertEquals(1, auto.state.failures)
        // si riprova dopo qualche ora, non fra una settimana
        until("il nuovo tentativo in programma") { pending() != null }
        assertTrue(pending()!!.minLatencyMillis < 7 * 60 * 60 * 1000L)
        blocked.delete()
        runJob()
        assertNull(auto.state.problem)
        assertEquals(1, blocked.list()!!.size)
    }

    @Test fun aRemovedConnectionIsSaid() {
        turnOn(SavePlace.Remote("tolto", listOf(Step("", "NAS"))), null)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, @Suppress("DEPRECATION") pending()!!.networkType)
        runJob()
        assertEquals(AutoProblem.ACCOUNT, auto.state.problem)
    }

    @Test fun withoutTheKeystoreKeyItStops() {
        turnOn(SavePlace.Phone(folder), "gabbiano")
        java.security.KeyStore.getInstance("AndroidKeyStore").run {
            load(null)
            deleteEntry("backup")
        }
        runJob()
        assertEquals(AutoProblem.KEY, auto.state.problem)
        assertTrue(folder.list().isNullOrEmpty())
        Thread.sleep(500)
        assertNull(pending())
        assertTrue(runBlocking { auto.protect("un'altra password") })
        runJob()
        assertEquals(listOf("prima"), restored(folder.listFiles()!!.single(), "un'altra password"))
    }

    @Test fun stoppedByAndroidLeavesNothing() {
        // con una copia già fatta la prossima tocca fra una settimana: quella fermata non riparte da sola mentre si guarda
        turnOn(SavePlace.Phone(folder), "gabbiano")
        runJob()
        val good = folder.listFiles()!!.single()
        val before = auto.state
        // abbastanza da non finire prima di essere fermata
        val piece = ByteArray(1 shl 20) { (it * 7).toByte() }
        made += app.library.createFile(java.io.SequenceInputStream(java.util.Collections.enumeration(List(300) { piece.inputStream() })), "Grande.bin", null)
        until("in programma") { pending() != null }
        shell("cmd jobscheduler run -f ${app.packageName} $JOB")
        until("cominciata") { folder.listFiles().orEmpty().any { it != good && it.length() > 0 } }
        shell("cmd jobscheduler stop ${app.packageName} $JOB")
        until("fermata") { !auto.running }
        assertEquals(listOf(good.name), folder.list()!!.toList())
        assertEquals(before, auto.state)
        assertEquals(listOf("prima"), restored(good, "gabbiano"))
        until("di nuovo in programma") { pending() != null }
    }

    @Test fun downloadsWithoutFileAccess() {
        val part = "casadoc-prova-${System.nanoTime()}.part"
        val shelf = DownloadsShelf(app, part)
        val name = "Prova CasaDoc ${System.nanoTime()}.casadocbackup"
        val source = LibraryBackup(app.library, BackupContents(false), "prova")
        fun keep() = shelf.keep(name, source.size(), Meter(Progress(), 0), { out -> source.write(out, null) { _, _ -> } }) { source.check(it, null) }.let { AutoCopyMade("d", it.id, it.name, it.size, it.head, "") }
        val copies = ArrayList<AutoCopyMade>()
        try {
            copies += keep()
            copies += keep()
            assertEquals(name, copies[0].name)
            assertTrue(copies[1].name != name && copies[1].name.endsWith(Backups.EXTENSION))
            for (c in copies) assertEquals(Presence.OURS, shelf.look(c))
            assertEquals(Presence.OTHER, shelf.look(copies[0].copy(head = copies[1].head)))
            // una copia lasciata a metà, col nome provvisorio
            val left = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, part)
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = app.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, left)!!
            shelf.clean()
            assertEquals(0, app.contentResolver.delete(uri, null, null))
            for (c in copies) assertEquals(Presence.OURS, shelf.look(c))
        } finally {
            for (c in copies) shelf.remove(c)
        }
        for (c in copies) assertEquals(Presence.GONE, shelf.look(c))
    }

    private companion object {
        const val JOB = 72
    }
}
