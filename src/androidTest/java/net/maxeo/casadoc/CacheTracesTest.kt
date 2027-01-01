package net.maxeo.casadoc

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.convert.media.MatroskaWriter
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.photo.Thumbnails
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Quello che l'app si prepara di un file se ne va con lui: eliminato, chiuso col lucchetto, entrato in cassaforte. Quello degli altri resta. Solo sull'emulatore. */
class CacheTracesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val library get() = app.library
    private val made = ArrayList<String>()
    private val folders = ArrayList<String>()
    private val phone = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Prova miniature")
    private val thumbnails = File(app.cacheDir, "thumbnails")
    private val audio = File(app.cacheDir, "audio")
    private val narrated = File(app.cacheDir, "books-audio")

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, seconds: Int = 15, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }

    @Before fun prepare() {
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish"))
        if (Build.VERSION.SDK_INT >= 30) shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        else shell("pm grant ${app.packageName} android.permission.WRITE_EXTERNAL_STORAGE")
        ask { app.settings.introSeen() }
        app.getSharedPreferences("pages", 0).edit().clear().commit()
        app.filesDir.resolve("shots/pages").deleteRecursively()
        audio.deleteRecursively()
        narrated.deleteRecursively()
        phone.mkdirs()
    }

    @After fun clean() {
        ask {
            app.books.close()
            app.fileAudio.close()
            app.lock.choose(LockScope.OFF, emptySet())
        }
        made.forEach { library.delete(it); library.deleteTrashed(it) }
        folders.forEach(library::deleteFolder)
        phone.deleteRecursively()
        app.getSharedPreferences("pages", 0).edit().clear().commit()
        app.filesDir.resolve("shots/pages").deleteRecursively()
        ask { app.changed() }
    }

    private fun picture(color: Int) = ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
    private fun document(name: String, bytes: ByteArray) = library.createFile(bytes.inputStream(), name, null).also(made::add)
    private fun onPhone(name: String, bytes: ByteArray) = File(phone, name).also { it.writeBytes(bytes) }
    private fun look(f: File) = runBlocking { assertNotNull(Thumbnails.of(app, f, 160)) }
    private fun of(f: File) = Thumbnails.idOf(f).substringBefore('|').let { own -> thumbnails.list().orEmpty().count { it.startsWith(own) } }
    private fun seen(f: File) = runBlocking { Thumbnails.known(app, Thumbnails.idOf(f), 160) }

    /** Chiude col lucchetto una cartella con dentro [id]. */
    private fun lock(id: String) {
        val place = library.createFolder("Prova ${UUID.randomUUID()}", null).also(folders::add)
        library.moveTo(place, listOf(id))
        ask { app.lock.choose(LockScope.FOLDERS, setOf(place)) }
    }

    // ---------------------------------------------------------------- miniature

    @Test fun aPhoneFileDeleted() {
        val (gone, other) = listOf("via.png" to Color.RED, "resta.png" to Color.GREEN).map { (n, c) -> onPhone(n, picture(c)).also(::look) }
        val id = Thumbnails.idOf(gone)
        assertEquals(1, of(gone))
        gone.delete()
        ask { app.files.changed() }
        until("la miniatura via") { of(gone) == 0 }
        assertNull("in memoria", runBlocking { Thumbnails.known(app, id, 160) })
        assertEquals("quella di un altro resta", 1, of(other))
    }

    @Test fun aDocumentDeletedForGood() {
        val (gone, other) = listOf(Color.RED, Color.GREEN).map { document("foto.png", picture(it)) }
        val files = listOf(gone, other).map { library.file(it)!!.also(::look) }
        library.trash(gone)
        ask { app.changed() }
        Thread.sleep(2500)
        assertEquals("nel Cestino resta", 1, of(files[0]))
        library.deleteTrashed(gone)
        ask { app.changed() }
        until("la miniatura via") { of(files[0]) == 0 }
        assertEquals("quella di un altro resta", 1, of(files[1]))
    }

    @Test fun aFolderInTheTrash() {
        val place = library.createFolder("Prova ${UUID.randomUUID()}", null)
        val id = document("foto.png", picture(Color.RED))
        library.moveTo(place, listOf(id))
        val file = library.file(id)!!.also(::look)
        library.deleteFolder(place)
        ask { app.changed() }
        Thread.sleep(2500)
        assertEquals("nel Cestino resta", 1, of(file))
        library.trashed().filter { it.documents != null && it.title.startsWith("Prova ") }.forEach { library.deleteTrashed(it.id) }
        ask { app.changed() }
        until("la miniatura via") { of(file) == 0 }
    }

    @Test fun aFolderThatCloses() {
        val (shut, other) = listOf(Color.RED, Color.GREEN).map { document("foto.png", picture(it)) }
        lock(shut)
        val files = listOf(shut, other).map { library.file(it)!!.also(::look) }
        Thread.sleep(2500)
        assertEquals("aperta la si tiene", 1, of(files[0]))
        ask { app.lock.close() }
        until("la miniatura via") { of(files[0]) == 0 }
        assertNull("in memoria", seen(files[0]))
        assertEquals("quella di un altro resta", 1, of(files[1]))
        // chi la stava ancora facendo non la lascia lì
        look(files[0])
        assertEquals("fatta a cartella chiusa", 0, of(files[0]))
    }

    // ---------------------------------------------------------------- ascolti

    /** Una registrazione come quelle del browser, senza indice. */
    private fun voice(): ByteArray = File(app.cacheDir, "prova-voce.webm").let { f ->
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
        MatroskaWriter(f, true, listOf(MatroskaWriter.Track("A_OPUS", head, rate = 48_000, channels = 2, delay = 6_500_000))).use { w ->
            for (i in 0 until 50) w.write(0, byteArrayOf(-4, i.toByte()), 2, i * 20_000L, true)
            w.finish(1_000_000)
        }
        f.readBytes().also { f.delete() }
    }

    private fun copies() = audio.list().orEmpty().count { it.endsWith(".ogg") }
    private fun listen(f: File) = runBlocking { assertNotNull(SeekableAudio.copy(f, audio)) }

    @Test fun aListeningCopyOfADeletedFile() {
        val sound = onPhone("voce.webm", voice()).also(::listen)
        ask { app.files.changed() }
        Thread.sleep(2500)
        assertEquals("finché c'è il file", 1, copies())
        sound.delete()
        ask { app.files.changed() }
        until("la copia via") { audio.list().orEmpty().isEmpty() }
    }

    @Test fun aListeningCopyInAFolderThatCloses() {
        val id = document("voce.webm", voice())
        lock(id)
        val sound = library.file(id)!!.also(::listen)
        // quello che si sta ascoltando va avanti anche a blocco chiuso
        ask { app.fileAudio.open(sound, "Prova", listOf(sound)) }
        until("pronto") { ask { app.fileAudio.state.value.duration > 0 } }
        ask { app.lock.close() }
        Thread.sleep(2500)
        assertEquals("finché lo si ascolta", 1, copies())
        ask { app.fileAudio.close() }
        until("la copia via") { audio.list().orEmpty().isEmpty() }
    }

    private fun epub(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
            }
            put("META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/b.opf'/></rootfiles></container>".toByteArray())
            put("OPS/b.opf", """<package version="3.0"><metadata><title>Libro</title></metadata><manifest><item id="a" href="uno.xhtml" media-type="application/xhtml+xml" media-overlay="s"/>
                <item id="s" href="uno.smil" media-type="application/smil+xml"/><item id="m" href="voce.webm" media-type="audio/webm"/></manifest><spine><itemref idref="a"/></spine></package>""".toByteArray())
            put("OPS/uno.xhtml", "<html><body><p id='p'>Una frase.</p></body></html>".toByteArray())
            put("OPS/uno.smil", "<smil><body><par><text src='uno.xhtml#p'/><audio src='voce.webm' clipBegin='0s' clipEnd='1s'/></par></body></smil>".toByteArray())
            put("OPS/voce.webm", voice())
        }
    }.toByteArray()

    private fun read(book: File) {
        ask { app.books.read(book.path, "Libro") }
        until("il libro") { ask { app.books.session?.run { info != null && narrated } == true } }
        assertNull(runBlocking { ask { app.books.session!! }.prepareNarration() })
        assertEquals(1, narrated.list().orEmpty().size)
    }

    @Test fun theVoiceInsideABook() {
        val book = onPhone("libro.epub", epub())
        read(book)
        ask { app.books.close() }
        ask { app.files.changed() }
        Thread.sleep(2500)
        assertEquals("finché c'è il libro", 1, narrated.list().orEmpty().size)
        book.delete()
        ask { app.files.changed() }
        until("eliminato") { narrated.list().orEmpty().isEmpty() }

        val id = document("libro.epub", epub())
        lock(id)
        read(library.file(id)!!)
        ask { app.lock.close() }
        Thread.sleep(2500)
        assertEquals("finché è aperto", 1, narrated.list().orEmpty().size)
        ask { app.books.close() }
        until("chiusa la cartella") { narrated.list().orEmpty().isEmpty() }
    }

    // ---------------------------------------------------------------- PDF e collage a metà

    /** Come fa uno spostamento in cassaforte: prima e dopo aver tolto gli originali. */
    private fun moveIn(id: String) {
        val home = File(app.filesDir, "library/documents/$id")
        val files = home.walkTopDown().filter { it.isFile }.toList()
        VaultTraces(app).forget(files)
        home.deleteRecursively()
        VaultTraces(app).forget(files)
        ask { app.changed() }
    }

    private fun words(n: AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { words(n.getChild(it)) }
    private fun told(what: String) = until("l'avviso: $what") { words(instrumentation.uiAutomation.rootInActiveWindow).any { what in it } }

    private fun <T> inApp(block: (AppViewModel) -> T): T = ActivityScenario.launch(MainActivity::class.java).use { s ->
        lateinit var model: AppViewModel
        s.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
        block(model)
    }

    private val pages = app.filesDir.resolve("shots/pages")

    private fun pages(model: AppViewModel, photos: List<File>) {
        ask {
            model.photoPdf.start(PagesGoal.New(NewPlace.Documents(null)), name = "Prova")
            model.photoPdf.add(photos.map(Uri::fromFile))
        }
        until("le pagine") { ask { !model.photoPdf.adding && model.photoPdf.photos.size == photos.size } }
    }

    @Test fun pagesOfAPdfBeingMade() {
        val ids = List(2) { document("foto$it.png", picture(Color.RED + it)) }
        val photos = ids.map { library.file(it)!! } + onPhone("telefono.png", picture(Color.BLUE))
        inApp { model ->
            pages(model, photos)
            val (first, second, third) = ask { model.photoPdf.photos.map { it.file } }
            moveIn(ids[0])
            until("la pagina via") { ask { model.photoPdf.photos.map { it.file } } == listOf(second, third) }
            assertEquals("resta la copia", setOf(second.name, third.name), pages.list().orEmpty().toSet())
            assertTrue(!first.exists())
            told(tr(R.string.vault_title))
            ask { model.photoPdf.close() }
        }
    }

    @Test fun pagesLeftFromBefore() {
        val id = document("foto.png", picture(Color.RED))
        inApp { model -> pages(model, listOf(library.file(id)!!, onPhone("telefono.png", picture(Color.BLUE)))) }
        // una di una versione di prima: non si sa di chi è
        val unknown = File(pages, "${UUID.randomUUID()}.jpg").also { it.writeText("foto") }
        assertEquals(3, pages.list().orEmpty().size)
        moveIn(id)
        assertEquals("resta quella del telefono", 1, pages.list().orEmpty().size)
        assertTrue(!unknown.exists())
        inApp { model ->
            assertEquals(1, ask { model.photoPdf.left })
            ask { model.photoPdf.resume() }
            told(tr(R.string.vault_title))
            assertEquals(1, ask { model.photoPdf.photos.size })
            ask { model.photoPdf.close() }
        }
    }

    /** Quelle di cui non si sa niente se ne andrebbero: lo si dice prima, e si può annullare. Di quelle che si conoscono non si dice niente. */
    @Test fun unknownPhotosAreSaidBefore() {
        val id = document("foto.png", picture(Color.RED))
        val collage = app.filesDir.resolve("collage")
        fun asked(model: AppViewModel): String {
            ask { model.vaultItems.transfers.askMoveIn(setOf(id), emptyList()) }
            told(tr(R.string.vault_items_traces))
            return words(instrumentation.uiAutomation.rootInActiveWindow).first { tr(R.string.vault_items_traces) in it }
        }
        fun cancel(model: AppViewModel) {
            fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = n?.let { x -> if (x.text?.toString() == tr(R.string.common_cancel)) x else (0 until x.childCount).firstNotNullOfOrNull { find(x.getChild(it)) } }
            var at = find(instrumentation.uiAutomation.rootInActiveWindow)
            while (at != null && !at.isClickable) at = at.parent
            at!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            until("annullato") { ask { model.vaultItems.ask == null } }
        }
        try {
            inApp { model ->
                pages(model, listOf(library.file(id)!!, onPhone("telefono.png", picture(Color.BLUE))))
                collage.mkdirs()
                File(collage, "out_a.jpg").writeText("foto")
                assertEquals("una domanda in più", tr(R.string.vault_items_traces), asked(model))
                cancel(model)
                val page = File(pages, "${UUID.randomUUID()}.jpg").also { it.writeText("foto") }
                asked(model).let { said -> assertTrue("il PDF: $said", "PDF" in said) }
                cancel(model)
                assertTrue("annullando resta", page.exists())
                page.delete()
                val photo = File(collage, "${UUID.randomUUID()}.jpg").also { it.writeText("foto") }
                asked(model).let { said -> assertTrue("il collage: $said", "ollage" in said && "PDF" !in said) }
                cancel(model)
                assertTrue("annullando resta", photo.exists())
                assertTrue(library.has(id))
                ask { model.photoPdf.close() }
            }
        } finally {
            collage.deleteRecursively()
        }
    }

    @Test fun copiesForACollage() {
        val ids = List(2) { document("foto$it.txt", "foto $it".toByteArray()) }
        val folder = app.filesDir.resolve("collage").also { it.mkdirs() }
        val copies = listOf("${ids[0]}_a.jpg", "${ids[1]}_b.jpg", "out_c.jpg", "d.jpg").map { File(folder, it) }.onEach { it.writeText("foto") }
        try {
            moveIn(ids[0])
            assertEquals(listOf(copies[1], copies[2]), copies.filter { it.exists() })
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun aPhotoOfAnOpenCollage() {
        val ids = List(3) { document("foto$it.png", picture(Color.RED + it)) }
        inApp { model ->
            ask { model.collage.start(ids.map { Uri.fromFile(library.file(it)!!) }) }
            until("il collage") { ask { model.collage.session?.photos?.size == 3 && !model.collage.busy } }
            moveIn(ids[0])
            until("la foto via") { ask { model.collage.session?.photos?.size == 2 } }
            told("foto0.png")
            moveIn(ids[1])
            until("non bastano più") { ask { model.collage.session == null } }
        }
    }

    // ---------------------------------------------------------------- aggiornamento

    /** Di quelle fatte prima che se ne tenesse il conto si ritrova il file: non si rifanno. */
    @Test fun thumbnailsOfEarlierVersions() {
        val photo = onPhone("prima.png", picture(Color.RED)).also(::look)
        val lost = onPhone("persa.png", picture(Color.BLUE)).also(::look).also { it.delete() }
        val id = document("foto.png", picture(Color.GREEN))
        look(library.file(id)!!)
        until("MediaStore") { inMediaStore(photo) }
        File(app.cacheDir, "thumbnail-owners").delete()
        runBlocking { CacheTraces(app).tidy() }
        assertEquals(listOf(1, 0, 1), listOf(photo, lost, library.file(id)!!).map(::of))
    }

    private fun inMediaStore(file: File): Boolean {
        MediaScannerConnection.scanFile(app, arrayOf(file.path), null, null)
        Thread.sleep(300)
        return app.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf("_id"), "_data = ?", arrayOf(file.path), null)!!.use { it.count > 0 }
    }
}
