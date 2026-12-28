package net.maxeo.casadoc.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.VaultTraces
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.audio.Mark
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.audio.SpokenPages
import net.maxeo.casadoc.format.DialogueVersion
import net.maxeo.casadoc.ui.ArchiveThumbnails
import net.maxeo.casadoc.widget.Listened
import net.maxeo.casadoc.widget.ListeningSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quello che l'app ricorda di un documento se ne va quando entra in cassaforte, e quello degli altri resta. Non serve una cassaforte. */
class VaultTracesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val made = ArrayList<String>()

    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 30_000
        while (!ask(done)) {
            assertTrue("non arriva: $what", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(50)
        }
    }

    private fun file(name: String, bytes: ByteArray) = app.library.createFile(bytes.inputStream(), name, null).also(made::add).let { app.library.file(it)!! }

    /** Come fa uno spostamento: prima e dopo aver tolto gli originali. */
    private fun forget(home: File) {
        val files = home.walkTopDown().filter { it.isFile }.toList()
        VaultTraces(app).forget(files)
        home.deleteRecursively()
        VaultTraces(app).forget(files)
        // quello che si è lasciato al thread principale
        ask { }
    }

    @After fun clean() {
        ask { app.speech.stop() }
        made.forEach { app.library.delete(it) }
        app.shareFolder().deleteRecursively()
    }

    @Test fun lastListened() {
        val saved = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        val sounds = List(2) { file("suono$it.ogg", byteArrayOf(1, it.toByte())) }
        val kept = Listened(ListeningSource.FILE, sounds[0].path, "Titolo", "", sounds[0].path, 5.0, 9.0).encoded()
        saved.edit().putString("listened", kept).commit()
        try {
            forget(sounds[1].parentFile!!.parentFile!!)
            assertEquals("quella di un altro resta", kept, saved.getString("listened", null))
            forget(sounds[0].parentFile!!.parentFile!!)
            assertNull(saved.getString("listened", null))
        } finally {
            saved.edit().remove("listened").commit()
        }
    }

    private fun zip(color: Int) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("dentro/foto.png"))
            Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 90, z)
        }
    }.toByteArray()

    @Test fun picturesInsideArchives() = runBlocking {
        val folder = File(app.cacheDir, "thumbnails")
        fun names() = folder.list().orEmpty().toSet()
        val before = names()
        val scope = CoroutineScope(Dispatchers.Main)
        suspend fun look(f: File) = Archives.open(f).use { a ->
            val e = a.files().single()
            withContext(Dispatchers.Main) { assertNotNull(ArchiveThumbnails(app, a, f, scope).of(e, listOf(e))) }
        }
        val archives = listOf(Color.RED, Color.BLUE).map { file("archivio.zip", zip(it)) }
        look(archives[0])
        val other = names() - before
        assertEquals(1, other.size)
        look(archives[1])
        assertEquals(2, (names() - before).size)
        forget(archives[1].parentFile!!.parentFile!!)
        assertEquals("resta solo quella dell'altro archivio", other, names() - before)
        scope.cancel()
    }

    @Test fun wholeDocumentsReadyToShare() {
        app.shareFolder().deleteRecursively()
        val notes = List(2) { i -> app.library.create("Quaderno $i").also(made::add).also { app.library.saveText(it, "testo $i") } }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: AppViewModel
            scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
            fun shared() = app.shareFolder().walkTopDown().filter { it.isFile }.map { it.name }.sorted().toList()
            for (id in notes) for (o in ShareOptions.of(app.library, app.library.open(id), DialogueVersion.CLEAN)) {
                val n = shared().size
                ask { model.share(o) }
                until("la copia") { shared().size == n + 1 && model.work == null }
                SystemClock.sleep(500)
            }
            assertEquals(listOf("Quaderno 0.casadoc", "Quaderno 0.md", "Quaderno 1.casadoc", "Quaderno 1.md"), shared())
            forget(app.library.home(notes[1]))
            assertEquals(listOf("Quaderno 0.casadoc", "Quaderno 0.md"), shared())
            // la finestra di Android per scegliere l'app
            instrumentation.uiAutomation.executeShellCommand("input keyevent 4").close()
        }
    }

    /** Quello che si è aperto da dentro un archivio resta fra i file di passaggio finché l'app è viva: col suo documento se ne va prima. */
    @Test fun openedFromInside() {
        app.shareFolder().deleteRecursively()
        val archives = List(2) { file("archivio$it.zip", zip(Color.RED + it)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: AppViewModel
            scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
            fun open(from: File, name: String): File {
                ask { model.openInner(name, from = from) { it.writeText("in chiaro") } }
                until(name) { model.inner.lastOrNull()?.file?.name == name }
                return ask { model.inner.last().file }
            }
            val other = open(archives[0], "altro.txt")
            val inside = open(archives[1], "dentro.zip")
            val deeper = open(inside, "in fondo.txt")
            assertTrue(other.isFile && inside.isFile && deeper.isFile)
            ask { model.inner.clear() }
            forget(archives[1].parentFile!!.parentFile!!)
            assertEquals("restano solo quelli dell'altro archivio", listOf(other), app.shareFolder().walk().filter { it.isFile }.toList())
        }
    }

    @Test fun readingAloud() {
        val pdfs = List(2) { file("testo$it.pdf", "%PDF-1.4 ${UUID.randomUUID()}".toByteArray()) }
        val before = ask { app.bookmarks.lines().toSet() }
        fun read(i: Int) {
            ask { app.speech.load(SpokenPages(listOf("Prima frase, la numero $i di ${pdfs[i].path}. Seconda frase."), pdfs[i]), "Titolo", start = Mark(Place(0, 5))) }
            until("il segnalibro") { app.speech.state.value.key != null }
        }
        read(0)
        val other = ask { app.bookmarks.lines().toSet() } - before
        assertEquals(1, other.size)
        read(1)
        assertEquals(2, (ask { app.bookmarks.lines().toSet() } - before).size)
        forget(pdfs[1].parentFile!!.parentFile!!)
        assertEquals("resta solo quello dell'altro", other, ask { app.bookmarks.lines().toSet() } - before)
        assertNull("la voce si è fermata", ask { app.speech.document })
        // e chi legge un altro file continua
        read(0)
        VaultTraces(app).forget(listOf(File(app.library.home("un-altro"), "file/b.pdf")))
        ask { }
        assertNotNull(ask { app.speech.document })
        ask { app.speech.forget(setOf(pdfs[0].path)) }
    }
}
