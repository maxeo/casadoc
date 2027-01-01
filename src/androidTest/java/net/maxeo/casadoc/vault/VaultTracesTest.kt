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
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
import net.maxeo.casadoc.edit.Draft
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.TextEncoding
import net.maxeo.casadoc.edit.office.OfficeDraft
import net.maxeo.casadoc.format.DialogueVersion
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.ArchiveThumbnails
import net.maxeo.casadoc.web.DocumentShelf
import net.maxeo.casadoc.web.Edits
import net.maxeo.casadoc.web.Passage
import net.maxeo.casadoc.web.digest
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
    private val folders = ArrayList<String>()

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
        folders.forEach { app.library.deleteFolder(it) }
        app.shareFolder().deleteRecursively()
    }

    /** Salvando dal browser la versione di prima va nel Cestino: entra in cassaforte il documento, e lì in chiaro non ne resta niente. */
    @Test fun olderVersionsInTheTrash() {
        val shelf = DocumentShelf(app.library, { null }, {})
        fun edit(at: String, text: String) = Edits.save(shelf, at, JsonObject("digest" to JsonText(digest(shelf.read(at, 1 shl 20))), "text" to JsonText(text)), HashSet(), Passage { true })
        fun old() = app.library.trashed().map { it.id }.toSet()
        val before = old()
        val table = file("prova tabella.csv", "a,b\n1,2\n".toByteArray()).let { app.library.idOf(it)!! }
        val note = app.library.create("Prova appunti").also(made::add).also { app.library.saveText(it, "prima") }
        val item = app.library.addAttachment(note, "allegato di prima".byteInputStream(), "prova.txt", null)
        val other = file("prova altra.txt", "prima".toByteArray()).let { app.library.idOf(it)!! }
        try {
            edit("docs:i/$table", "a,b\n1,3\n")
            edit("docs:i/$table", "a,b\n1,4\n")
            val ofTable = old() - before
            assertEquals(2, ofTable.size)
            edit("docs:i/$note", "dopo")
            edit("docs:a/$note/$item", "allegato di dopo")
            val ofNote = old() - before - ofTable
            assertEquals(2, ofNote.size)
            edit("docs:i/$other", "dopo")
            val ofOther = old() - before - ofTable - ofNote
            // una rimessa fra i documenti è di chi l'ha voluta
            val back = ofTable.first().also(made::add)
            app.library.restore(back)
            forget(app.library.home(table))
            assertEquals(before + ofNote + ofOther, old())
            assertTrue(app.library.has(back))
            forget(app.library.home(note))
            assertEquals("quella di un altro resta", before + ofOther, old())
        } finally {
            (old() - before).forEach(app.library::deleteTrashed)
        }
    }

    @Test fun lastListened() {
        val saved = app.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        val sounds = List(2) { file("suono$it.ogg", byteArrayOf(1, it.toByte())) }
        val kept = Listened(ListeningSource.FILE, sounds[0].path, "Titolo", "", sounds[0].path, 5.0, 9.0).encoded()
        saved.edit().putString("listened", kept).commit()
        try {
            forget(sounds[1].parentFile!!.parentFile!!)
            assertEquals("quella di un altro resta", kept, saved.getString("listened", null))
            // da quando lo si è ascoltato ha cambiato nome
            app.library.rename(app.library.idOf(sounds[0])!!, "altro nome")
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

    private fun picture(name: String, color: Int) = file(name, ByteArrayOutputStream().also { Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray())

    /** Le miniature sono del documento, non del nome che aveva: restavano in chiaro quelle fatte prima di cambiarlo. */
    @Test fun picturesOfAnotherName() = runBlocking {
        val folder = File(app.cacheDir, "thumbnails")
        fun names() = folder.list().orEmpty().toSet()
        val stays = ArrayList<String>()
        suspend fun look(f: File) = assertNotNull(Thumbnails.of(app, f, 160))
        val other = picture("altra.png", Color.GREEN).also { look(it) }
        val before = names()
        suspend fun case(what: String, steps: suspend (String) -> File) {
            val id = app.library.idOf(picture("foto.png", Color.RED).also { look(it) })!!
            val home = steps(id)
            assertTrue(what, (names() - before).isNotEmpty())
            forget(home)
            (names() - before).let { if (it.isNotEmpty()) stays += "$what: ${it.size}" }
            (names() - before).forEach { File(folder, it).delete() }
        }
        val library = app.library
        case("come prima") { library.home(it) }
        case("rinominato") { library.rename(it, "nuovo"); library.home(it) }
        case("rinominato e rivisto") { library.rename(it, "nuovo"); look(library.file(it)!!); library.rename(it, "ancora"); library.home(it) }
        case("spostato in una cartella") { id -> library.moveTo(library.createFolder("Prova ${UUID.randomUUID()}", null).also(folders::add), listOf(id)); library.home(id) }
        case("tornato dal cestino") { id ->
            library.trash(id)
            look(File(library.trash, "$id/file/foto.png"))
            library.restore(id)
            library.home(id)
        }
        case("finito dal cestino") { library.trash(it); File(library.trash, it) }
        assertEquals(emptyList<String>(), stays)
        assertTrue("quella di un altro resta", before == names() && Thumbnails.known(app, Thumbnails.idOf(other), 160) != null)
    }

    /** Quelle lasciate dalle versioni di prima non dicono di che documento sono: se ne vanno una volta, e le nuove restano. */
    @Test fun picturesOfEarlierVersions() = runBlocking {
        val folder = File(app.cacheDir, "thumbnails").also { it.mkdirs() }
        val old = listOf("0".repeat(32), "0".repeat(32) + "_" + "1".repeat(32), "0".repeat(32) + "_" + "1".repeat(32) + ".tried").map { File(folder, it) }.onEach { it.writeText("vecchia") }
        val photo = picture("nuova.png", Color.BLUE)
        assertNotNull(Thumbnails.of(app, photo, 160))
        val new = folder.list().orEmpty().toSet() - old.map { it.name }.toSet()
        repeat(2) { Thumbnails.tidy(app) }
        assertEquals(emptyList<String>(), old.filter { it.exists() }.map { it.name })
        assertEquals("le nuove restano", new, folder.list().orEmpty().toSet())
    }

    private fun wav(pitch: Int) = ByteBuffer.allocate(44 + 16_000).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()).putInt(36 + 16_000).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16_000).putShort(2).putShort(16)
        put("data".toByteArray()).putInt(16_000)
        repeat(8000) { putShort(((it * pitch) % 20_000 - 10_000).toShort()) }
    }.array()

    /** L'onda di un audio è sua come le miniature di una foto: anche quella di quando aveva un altro nome, e quella che si sta leggendo. */
    @Test fun wavesOfSounds() {
        val maps = app.soundDesk.maps
        val folder = File(app.cacheDir, "sound-maps")
        fun names() = folder.list().orEmpty().toSet()
        // quelle lasciate da altre prove
        maps.tidy()
        val other = file("altro.wav", wav(7)).also { f -> maps.of(f) {} }
        val before = names()
        val id = app.library.idOf(file("voce.wav", wav(11)).also { f -> maps.of(f) {} })!!
        app.library.rename(id, "nuovo")
        val now = app.library.file(id)!!
        maps.of(now) {}
        assertTrue((names() - before).isNotEmpty())
        forget(app.library.home(id))
        assertEquals("in cassaforte", before, names())
        assertNull(maps.known(now))

        val read = file("letta adesso.wav", wav(13))
        var once = true
        maps.of(read) { if (once) VaultTraces(app).forget(listOf(read)).also { once = false } }
        assertEquals("mentre si leggeva", false, once)
        assertEquals("mentre si leggeva", before, names())
        assertNull(maps.known(read))

        val gone = file("eliminato.wav", wav(17)).also { f -> maps.of(f) {} }
        assertNotNull(maps.known(gone))
        app.library.delete(app.library.idOf(gone)!!)
        ask { app.changed() }
        until("eliminato") { names() == before && maps.known(gone) == null }

        val place = app.library.createFolder("Prova ${UUID.randomUUID()}", null).also(folders::add)
        val inside = file("chiuso.wav", wav(19))
        app.library.moveTo(place, listOf(app.library.idOf(inside)!!))
        try {
            ask { app.lock.choose(LockScope.FOLDERS, setOf(place)) }
            maps.of(inside) {}
            assertNotNull("aperta la si tiene", maps.known(inside))
            ask { app.lock.close() }
            until("chiusa") { names() == before && maps.known(inside) == null }
            assertNotNull("quella di un altro resta", maps.known(other))
        } finally {
            ask { app.lock.choose(LockScope.OFF, emptySet()) }
        }
    }

    /** Lo scaffale ricorda titolo, autore e copertina di un libro col percorso che aveva quando lo ha letto. */
    @Test fun booksOfAnotherName() {
        val folder = File(app.cacheDir, "books")
        val kept = File(app.cacheDir, "books-prova").also { it.deleteRecursively() }
        if (folder.exists()) assertTrue(folder.renameTo(kept))
        try {
            val books = List(2) { file("libro$it.m4b", byteArrayOf(1, 2, it.toByte())) }
            val shelf = File(folder, "shelf.json")
            fun cover(key: String) = File(folder, "covers/$key.jpg").also { it.parentFile!!.mkdirs() }.also { it.writeText("copertina") }
            val covers = listOf("chiave0", "chiave1", "nessuno").map(::cover)
            shelf.writeText(books.withIndex().joinToString(",", "[", "]") { (i, f) -> """{"p":"${f.path}","s":3,"m":1,"k":"chiave$i","t":"Titolo $i","a":"Autore $i","u":true,"c":true,"d":"${app.library.idOf(f)}"}""" })
            covers.forEach { it.setLastModified(shelf.lastModified() - 60_000) }
            // questa la sta scrivendo un giro non ancora finito
            val fresh = cover("appena")
            fresh.setLastModified(shelf.lastModified() + 60_000)
            val id = app.library.idOf(books[1])!!
            app.library.rename(id, "altro nome")
            forget(app.library.home(id))
            val left = shelf.readText()
            assertTrue(left, "Titolo 0" in left && "Titolo 1" !in left)
            assertEquals(listOf("appena.jpg", "chiave0.jpg"), File(folder, "covers").list().orEmpty().sorted())
        } finally {
            folder.deleteRecursively()
            if (kept.exists()) kept.renameTo(folder)
        }
    }

    /** Una bozza ha dentro il testo del file, sul telefono e per chi guarda da un browser; finché lo spostamento non è riuscito resta. */
    @Test fun unsavedDrafts() {
        val folder = File(app.filesDir, "draft").also { it.deleteRecursively() }
        val (moved, other) = List(2) { app.library.idOf(file("bozza$it.txt", "prima".toByteArray()))!! }
        fun text(at: String, target: EditTarget) = File(folder, at).also { Draft(target, "bozza.txt", "", "x", TextEncoding(Charsets.UTF_8, false), null, true, "mai salvata").write(it) }
        fun office(at: String, target: EditTarget) = File(folder, at).also { it.mkdirs() }.also { OfficeDraft(target, "bozza.docx", "x", emptyList(), 0, 0, null).write(File(it, "draft.json")) }
        val photo = File(folder, "screen/pages/foto.jpg").also { it.parentFile!!.mkdirs() }.also { it.writeText("foto") }
        try {
            val first = listOf(text("draft.txt", EditTarget.LibraryFile(moved)), office("screen/office", EditTarget.Attachment(moved, "uno")))
            val second = listOf(text("screen/draft.txt", EditTarget.LibraryFile(other)), office("office", EditTarget.Phone(app.library.file(other)!!.path)))
            VaultTraces(app).forget(listOf(app.library.file(moved)!!))
            assertTrue("l'originale c'è ancora", (first + second + photo).all { it.exists() })
            forget(app.library.home(moved))
            assertEquals(emptyList<File>(), (first + photo).filter { it.exists() })
            assertTrue("quelle di un altro restano", second.all { it.exists() })
            forget(app.library.home(other))
            assertEquals(emptyList<File>(), second.filter { it.exists() })
        } finally {
            folder.deleteRecursively()
        }
    }

    /** Un file arrivato da un'altra app è passato di qui col nome che aveva: la copia si riconosce anche dal contenuto. */
    @Test fun copiesOfAnotherName() {
        app.shareFolder().deleteRecursively()
        val x = file("lettera.txt", "in chiaro".toByteArray())
        val copy = File(app.sharing(null), "arrivata.txt").also { it.writeText("in chiaro") }
        val other = File(app.sharing(null), "un'altra.txt").also { it.writeText("in chiarO") }
        forget(x.parentFile!!.parentFile!!)
        assertTrue("è rimasta la copia", !copy.exists())
        assertTrue("quella di un altro resta", other.isFile)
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
