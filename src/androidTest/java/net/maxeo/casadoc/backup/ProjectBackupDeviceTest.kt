package net.maxeo.casadoc.backup

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.MadeFiles
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProjects
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.Random
import java.util.concurrent.CancellationException

/** I progetti dell'editor video che vanno in una copia e tornano, sul disco di un telefono, in una cartella a parte. */
@RunWith(AndroidJUnit4::class)
class ProjectBackupDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val top = File(context.filesDir, "project-backup-test")
    private val app = File(top, "app")
    private val file = File(top, "copia.casadocbackup")
    private val film = File(context.getExternalFilesDir(null), "project-backup-test.mp4")
    private val big = ByteArray(3_000_000).also { Random(4).nextBytes(it) }

    private fun library() = Library(File(app, "library").also { it.mkdirs() }, projects = ProjectPlace(app))
    private fun source() = LibraryBackup(library(), BackupContents(true), "prova")
    private fun plan(to: Library = library()) = file.inputStream().buffered().use { to.planRestore(it, "gabbiano", true) }
    private fun tree() = app.walkTopDown().filter { it.isFile && ".temp" !in it.path }.associate { it.relativeTo(app).path to shaOf(it) }

    @Before fun begin() {
        clean()
        app.mkdirs()
        film.writeBytes(big)
    }

    @After fun clean() {
        top.deleteRecursively()
        film.delete()
    }

    private fun fill() {
        val lib = library()
        val document = lib.file(lib.createFile(big.inputStream(), "Mare.mp4", null))!!
        val voice = File(app, "shots/voice/Voce.m4a").apply { parentFile!!.mkdirs(); writeBytes(big.copyOf(400_000)) }
        val made = MadeFiles(lib).make("jpg") { it.writeBytes(big.copyOf(300_000)) }
        val projects = VideoProjects(File(app, "video-projects"))
        for (n in 1..20) projects.create("Montaggio $n", listOf(Clip("a", film, 0, n * 1_000_000L), Clip("b", document, 0, 1_000_000)) + if (n % 4 == 0) listOf(Clip("c", made, 0, 1_000_000, still = true)) else emptyList())
            .let { if (n % 5 == 0) projects.save(it.copy(sounds = listOf(Sound("s", voice, 0, 0, 1_000_000, recorded = true)))) }
    }

    private fun copy() {
        val key = BackupKey.of("gabbiano")
        file.outputStream().buffered().use { source().write(it, key) { _, _ -> } }
        file.inputStream().buffered().use { source().check(it, key) }
    }

    @Test fun emptiedAndBackByteForByte() {
        fill()
        val before = tree()
        val print = source().print()
        assertEquals(print, source().print())
        copy()
        app.deleteRecursively()
        val lib = library()
        val plan = plan(lib)
        assertEquals(listOf(20, 0), plan.projects.run { listOf(added, missing) })
        file.inputStream().buffered().use { lib.restoreBackup(it, "gabbiano", plan) }
        // i documenti riscrivono le cose dell'app (la cartella), tutto il resto è uguale
        fun own(all: Map<String, String>) = all.filterKeys { !it.endsWith("info.json") }
        assertEquals(own(before), own(tree()).filterKeys { it != "library/folders.json" })
        assertEquals(20, VideoProjects(File(app, "video-projects")).list().count { p -> p.files.all { it.isFile } })
        assertEquals(1, File(app, "shots/made").list()!!.size)
        MadeFiles(lib).tidy()
        assertEquals(1, File(app, "shots/made").list()!!.size)
        assertTrue(plan().nothing)
    }

    @Test fun stoppedHalfwayNothingChanges() {
        fill()
        val before = tree()
        var passed = 0L
        assertThrows(CancellationException::class.java) {
            file.outputStream().use { source().write(it, null) { n, _ -> passed += n; if (passed > 2_000_000) throw CancellationException() } }
        }
        assertEquals(before, tree())
        assertThrows(BackupException::class.java) { plan() }
        copy()
        app.deleteRecursively()
        library().createFile("mio".byteInputStream(), "mio.txt", null)
        val mine = tree()
        val plan = plan()
        val meter = Meter(Progress().also { p -> p.cancel() }, 0)
        assertThrows(CancellationException::class.java) { file.inputStream().use { library().restoreBackup(meter.watch(it), "gabbiano", plan) } }
        assertEquals(mine, tree())
        for (at in listOf(100, 1_000_000, file.length().toInt() - 200)) {
            assertThrows(IOException::class.java) { file.inputStream().use { library().restoreBackup(it.readBytes().copyOf(at).inputStream(), "gabbiano", plan) } }
            assertEquals(mine, tree())
        }
    }

    /** Col disco davvero pieno, non solo a detta dell'app. */
    @Test fun fullDiskNothingChanges() {
        fill()
        copy()
        app.deleteRecursively()
        val lib = library()
        val plan = plan(lib)
        val ballast = File(top, "pieno")
        try {
            // restano meno dei 64 MB che l'app lascia sempre liberi
            ballast.outputStream().use { Os.posix_fallocate(it.fd, 0, top.usableSpace - 60L * 1024 * 1024) }
            val e = assertThrows(IOException::class.java) { file.inputStream().buffered().use { lib.restoreBackup(it, "gabbiano", plan) } }
            assertTrue("$e", e is net.maxeo.casadoc.format.StorageException)
            assertEquals(emptyMap<String, String>(), tree())
        } finally {
            ballast.delete()
        }
        file.inputStream().buffered().use { lib.restoreBackup(it, "gabbiano", plan) }
        assertFalse(plan().projects.added > 0)
    }
}
