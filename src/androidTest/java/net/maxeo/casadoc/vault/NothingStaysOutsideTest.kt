package net.maxeo.casadoc.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.books.BookPlace
import net.maxeo.casadoc.books.Bookmark
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.convert.media.MatroskaWriter
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.trashItem
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.photoedit.LayerFiles
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.ui.ArchiveThumbnails
import net.maxeo.casadoc.widget.Listened
import net.maxeo.casadoc.widget.ListeningSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Con una Cassaforte vera, creata e aperta: di un documento che ci entra non resta niente in chiaro, qualunque cosa gli sia successa prima. */
class NothingStaysOutsideTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val library get() = app.library
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel
    private val work by lazy { File(app.cacheDir, "prova-${UUID.randomUUID()}").also { it.mkdirs() } }
    private val stays = ArrayList<String>()

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, seconds: Int = 60, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        app.settings.introSeen()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity {
            model = ViewModelProvider(it)[AppViewModel::class.java]
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        shell("locksettings set-pin $PIN")
        var done: Result<Boolean>? = null
        scenario.onActivity { a -> app.scope.launch { done = runCatching { app.vault.create(a, "Prova", VaultLevel.RECOMMENDED, null, null) } } }
        for (i in 0 until 15) {
            Thread.sleep(2000)
            if (done != null) break
            shell("input text $PIN")
            shell("input keyevent 66")
        }
        assertTrue("creata", done?.getOrThrow() == true)
    }

    @After fun clean() {
        if (!::scenario.isInitialized) return
        ask {
            model.photoEditor.close()
            app.vault.close()
        }
        shell("locksettings clear --old $PIN")
        File(app.filesDir, "vault").deleteRecursively()
        ask { app.vault.reload() }
        clearPhoneKeys()
        scenario.close()
        library.list().forEach { library.delete(it.id) }
        work.deleteRecursively()
    }

    /** Lo sposta come fa chi usa l'app, e aspetta che sia dentro. */
    private fun moveIn(id: String) {
        ask { app.changed() }
        until("l'elenco") { model.documents?.any { it.id == id } == true }
        ask { model.vaultItems.transfers.askMoveIn(setOf(id), emptyList()) }
        val asked = ask { model.vaultItems.ask as VaultAsk.MoveIn }
        ask {
            model.vaultItems.ask = null
            model.vaultItems.transfers.moveIn(asked)
        }
        until("lo spostamento", 120) { library.summaryOf(id) == null && model.work == null }
        assertTrue("è dentro", ask { app.vault.open!!.store.items().isNotEmpty() })
    }

    private fun picture(color: Int) = ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
    private fun file(name: String, bytes: ByteArray) = library.createFile(bytes.inputStream(), name, null)
    private fun zip(vararg inside: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in inside) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
            }
        }
    }.toByteArray()

    private val thumbnails = File(app.cacheDir, "thumbnails")
    private fun thumbnails() = thumbnails.list().orEmpty().toSet()

    /** Quello che [steps] fa ricordare del documento che dà se ne va con lui; le miniature di un altro restano. */
    private fun pictures(what: String, steps: () -> String) {
        val before = thumbnails()
        val id = steps()
        moveIn(id)
        // una che si stava ancora facendo arriverebbe adesso; quelle dei documenti rimasti le rifà l'elenco dell'app
        Thread.sleep(1500)
        val present = library.list().mapNotNull { d -> library.file(d.id)?.let { Thumbnails.idOf(it).substringBefore('|') } }
        val left = (thumbnails() - before).filter { name -> present.none(name::startsWith) }
        if (left.isNotEmpty()) stays += "$what: ${left.size} miniature"
        if (!thumbnails().containsAll(before)) stays += "$what: via anche quelle di altri"
    }

    private fun look(f: File) = runBlocking { assertNotNull(Thumbnails.of(app, f, 160)) }

    @Test fun afterANameOrTheTrash() {
        look(library.file(file("altra.png", picture(Color.GREEN)))!!)
        fun photo() = file("foto.png", picture(Color.RED)).also { look(library.file(it)!!) }
        pictures("rinominato") { photo().also { library.rename(it, "nuovo") } }
        pictures("tornato dal cestino") { photo().also { library.trash(it); look(File(library.trash, "$it/file/foto.png")); library.restore(it) } }

        // la copia per l'ascolto
        val sound = File(work, "voce.webm")
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
        MatroskaWriter(sound, true, listOf(MatroskaWriter.Track("A_OPUS", head, rate = 48_000, channels = 2, delay = 6_500_000))).use { w ->
            for (i in 0 until 50) w.write(0, byteArrayOf(-4, i.toByte()), 2, i * 20_000L, true)
            w.finish(1_000_000)
        }
        val voice = file("voce.webm", sound.readBytes())
        val folder = File(app.cacheDir, "audio")
        runBlocking { assertNotNull(SeekableAudio.copy(library.file(voice)!!, folder)) }
        val saved = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        saved.edit().putString("listened", Listened(ListeningSource.FILE, "k", WORD, "", library.file(voice)!!.path, 5.0, 9.0).encoded()).commit()
        // e lo scaffale, che la ricorda come un libro
        val books = File(app.cacheDir, "books").also { it.deleteRecursively() }
        val cover = File(books, "covers/chiave.jpg").also { it.parentFile!!.mkdirs() }.also { it.writeText("copertina") }
        File(books, "shelf.json").writeText("""[{"p":"${library.file(voice)!!.path}","s":3,"m":1,"k":"chiave","t":"$WORD","a":"","u":true,"c":true,"d":"$voice"}]""")
        // la copia arrivata da un'altra app
        val copy = File(app.sharing(null), "arrivata.webm").also { it.writeBytes(sound.readBytes()) }
        library.rename(voice, "altro nome")
        moveIn(voice)
        if (folder.list().orEmpty().isNotEmpty()) stays += "la copia per l'ascolto"
        if (saved.getString("listened", null) != null) stays += "l'ultimo ascolto"
        if (cover.exists() || WORD in File(books, "shelf.json").readText()) stays += "lo scaffale"
        if (copy.exists()) stays += "la copia arrivata"
        assertEquals(emptyList<String>(), stays)
    }

    /** Il punto e i segnalibri seguono l'audiolibro che cambia nome, e se ne vanno con lui. */
    @Test fun aRenamedAudiobook() {
        val store = app.bookStore
        val record = File(app.filesDir, "books.txt")
        val id = file("libro.m4b", ByteArray(5000) { 3 })
        val key = Books.audioKey(listOf(library.file(id)!!))
        store.change(key) { it.copy(place = BookPlace(2, 0.5), progress = 0.4, opened = 1, chapterTitle = "$WORD capitolo", bookmarks = listOf(Bookmark(BookPlace(1), "$WORD segnalibro"))) }
        library.rename(id, "nuovo")
        val kept = store[Books.audioKey(listOf(library.file(id)!!))]
        if (kept?.place != BookPlace(2, 0.5) || kept.bookmarks.size != 1) stays += "rinominando si perde il punto"
        moveIn(id)
        if (WORD in record.readText()) stays += "capitolo e segnalibri"
        store.remove(key)
        assertEquals(emptyList<String>(), stays)
    }

    /** Un file coi livelli riscritto dall'editor non lascia il testo che si era letto prima. */
    @Test fun aRewrittenPsd() {
        val source = File(work, "livelli.ora").also {
            it.writeBytes(zip("stack.xml" to """<image w="300" h="200"><stack><layer name="a" src="data/a.png"/><layer name="b" src="data/b.png"/></stack></image>""".toByteArray(),
                "data/a.png" to picture(Color.RED), "data/b.png" to picture(Color.BLUE)))
        }
        val pixels = PixelStore(File(work, "punti").also { it.mkdirs() })
        val psd = File(work, "foto.psd")
        PhotoFiles.write(LayerFiles.open(source, pixels).project, pixels, SaveChoice(SaveFormat.PSD), psd, work, null, Progress())
        pixels.close()
        val id = file("foto.psd", psd.readBytes())
        fun now() = OcrStore.key(library.file(id)!!)
        fun page() = PageText(WORD, FloatArray(WORD.length * 4))
        val before = now()
        app.ocr.write(before, 0, page())
        assertEquals(1, app.ocr.read(before).size)
        val f = library.file(id)!!
        ask { model.photoEditor.open(RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())) }
        until("l'editor") { model.photoEditor.session != null && model.work == null }
        ask {
            val s = model.photoEditor.session!!
            assertNotNull("si riscrive lui", s.info.target)
            s.step(s.project.copy(layers = s.project.layers.map { it.copy(name = it.name + " cambiato") }))
            model.photoEditor.save(leave = true)
        }
        until("il salvataggio") { model.photoEditor.session == null && !model.photoEditor.saving && app.files.state.value == null }
        assertNotEquals("è un altro contenuto", before, now())
        app.ocr.write(now(), 0, page())
        val after = now()
        moveIn(id)
        for ((what, key) in listOf("il testo di prima" to before, "il testo di adesso" to after)) if (File(app.cacheDir, "ocr/$key").exists()) stays += what
        assertEquals(emptyList<String>(), stays)
    }

    /** Un allegato eliminato e ripristinato come file non è più del suo casadoc: nemmeno le miniature di quando lo era. */
    @Test fun anAttachmentThatBecameAFile() {
        val scope = CoroutineScope(Dispatchers.Main)
        pictures("allegato diventato un file") {
            val note = library.create("Quaderno")
            library.addAttachment(note, zip("dentro/foto.png" to picture(Color.RED)).inputStream(), "archivio.zip", null)
            val item = library.open(note).manifest.attachments.single()
            val f = library.fileIn(note, item.file)
            runBlocking {
                Archives.open(f).use { a ->
                    val e = a.files().single()
                    withContext(Dispatchers.Main) { assertNotNull(ArchiveThumbnails(app, a, f, scope).of(e, listOf(e))) }
                }
            }
            library.trashItem(note, Library.Collection.ATTACHMENTS, item.id)
            library.delete(note)
            library.trashed().first { it.document == "Quaderno" }.id.also {
                library.restore(it)
                assertNotNull("è un file", library.file(it))
            }
        }
        scope.cancel()
        assertEquals(emptyList<String>(), stays)
    }

    private companion object {
        const val PIN = "1234"
        const val WORD = "PAROLASEGRETA"
    }
}
