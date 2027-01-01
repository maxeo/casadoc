package net.maxeo.casadoc.web

import android.Manifest
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.VaultTraces
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.audio.RecordingState
import net.maxeo.casadoc.edit.Draft
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.TextEncoding
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Place
import net.maxeo.casadoc.ui.soundedit.SoundTake
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.web.screen.ScreenBar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipFile

/** Quello che il telefono ha avviato o lasciato a metà, e i suoi posti chiusi: chi lo guarda da un browser non lo comanda, non lo vede e non lo butta. */
@RunWith(AndroidJUnit4::class)
class ScreenReachTest : ScreenKit() {
    private val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Prova da lontano")
    private val files get() = ViewModelProvider(screens.shown!!.owner)[FilesViewModel::class.java]

    @After fun clean() {
        folder.deleteRecursively()
    }

    /** Un minuto di silenzio. */
    private fun silence(name: String) = File(folder.also { it.mkdirs() }, name).also { f ->
        val bytes = 8_000 * 60
        f.writeBytes(ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(8_000).putShort(1).putShort(8)
            put("data".toByteArray()).putInt(bytes)
            while (hasRemaining()) put(-128)
        }.array())
    }

    private fun text(name: String, what: String = "ciao") = File(folder.also { it.mkdirs() }, name).also { it.writeText(what) }

    /** Nel cestino da lontano, dicendo di sì se lo chiede. */
    private fun trash(f: File) = ask {
        files.remove(listOf(f))
        files.removal?.confirmed?.invoke()
        files.dismissRemoval()
    }

    // ---------------------------------------------------------------- avviato dal telefono

    @Test fun theRecorderIsNotCommanded() {
        @Suppress("UNCHECKED_CAST")
        val state = app.recordings.javaClass.getDeclaredField("_state").also { it.isAccessible = true }.get(app.recordings) as MutableStateFlow<RecordingState?>
        open()
        try {
            ask { state.value = RecordingState(null, "Colloquio riservato", android.os.SystemClock.elapsedRealtime(), 0, false) }
            Thread.sleep(1500)
            val said = ask { said() }
            assertFalse("il titolo: $said", said.any { "Colloquio riservato" in it })
            for (id in listOf(R.string.audio_recording_pause, R.string.audio_recording_stop)) assertFalse("si comanda: $said", text(id) in said)
        } finally {
            ask { state.value = null }
        }
    }

    @Test fun anOperationOfThePhoneIsNotStopped() {
        open()
        val end = CountDownLatch(1)
        ask { app.files.start(UiText.plain("Copio Referto segreto.pdf")) { end.await(); null } }
        try {
            Thread.sleep(1500)
            val said = ask { said() }
            assertFalse("che cosa fa: $said", said.any { "Referto segreto" in it })
            assertFalse("si ferma: $said", text(R.string.common_cancel) in said)
        } finally {
            end.countDown()
        }
        until("finita") { app.files.state.value == null }
        // l'avviso, con il suo «Annulla», è per chi l'ha chiesta
        ask { app.files.say(Notice(UiText.plain("Spostato Referto segreto.pdf"), undo = {})) }
        Thread.sleep(1000)
        assertFalse(ask { said() }.any { "Referto segreto" in it })
        // e le sue le vede e le ferma
        ask { files.jobs.say(UiText.plain("Avviso suo")) }
        until("il suo avviso") { said().any { "Avviso suo" in it } }
    }

    @Test fun listeningStaysAsItIs() {
        val (mine, theirs) = silence("Ascolto del telefono.wav") to silence("Ascolto da lontano.wav")
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java)).use {
            ask {
                app.fileAudio.open(mine, "Ascolto del telefono", listOf(mine))
                app.fileAudio.toggle()
            }
            until("suona") { app.fileAudio.state.value.playing }
            open()
            ask { model.openFile(theirs, offer = false) }
            until("aperto là") { said().any { "Ascolto da lontano" in it } }
            Thread.sleep(1500)
            assertEquals("il telefono ascolta ancora il suo", mine, ask { app.fileAudio.state.value.file })
            assertTrue(ask { app.fileAudio.state.value.playing })
            // là non parte: l'altoparlante è del telefono
            press(text(R.string.audio_play))
            Thread.sleep(1500)
            assertEquals(mine, ask { app.fileAudio.state.value.file })
            assertTrue("non si ferma", ask { app.fileAudio.state.value.playing })
            back()
            Thread.sleep(1000)
            assertTrue("nemmeno chiudendo", ask { app.fileAudio.state.value.run { playing && file == mine } })
            // una registrazione di un documento, e si chiude un documento da lontano
            ask {
                app.fileAudio.close()
                app.player.load("prova", mine, "Registrazione", "", 60.0)
                app.player.play()
            }
            until("suona la registrazione") { app.player.state.value.playing }
            val id = note("Aperta da lontano")
            ask { model.openEntry(id) }
            until("il documento") { model.session?.id == id }
            Thread.sleep(800)
            back()
            until("chiuso") { model.session == null }
            Thread.sleep(500)
            assertTrue("suona ancora", ask { app.player.state.value.run { playing && key == "prova" } })
            ask { app.player.stop() }
        }
    }

    /** Con la schermata del telefono davanti, e qualcosa che ci suona. */
    private fun whileThePhonePlays(block: () -> Unit) {
        val mine = silence("Ascolto del telefono.wav")
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java)).use {
            ask {
                app.fileAudio.open(mine, "Ascolto del telefono", listOf(mine))
                app.fileAudio.toggle()
            }
            try {
                until("suona") { app.fileAudio.state.value.playing }
                block()
            } finally {
                ask { app.fileAudio.close() }
            }
        }
    }

    /** Si tocca [play], ma non parte: lo dice, e al posto suo non c'è [pause]. */
    private fun staysSilent(play: Int, pause: Int) {
        press(text(play))
        isSilent(pause)
    }

    /** Anche quello che partirebbe da solo. */
    private fun isSilent(pause: Int) {
        until("dice perché") { text(R.string.screen_sound_taken) in said() }
        Thread.sleep(1500)
        val said = ask { said() }
        assertFalse("parte: $said", text(pause) in said)
    }

    /** Quando il telefono ha finito si suona. L'avviso di prima può coprire il pulsante: si aspetta che se ne vada. */
    private fun playsNow(play: Int, pause: Int) {
        until("l'avviso se ne va") { text(R.string.screen_sound_taken) !in said() }
        press(text(play))
        until("suona là") { text(pause) in said() }
    }

    private fun editSound(f: File) {
        ask { model.soundEditor.open(RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())) }
        until("l'editor audio") { model.soundEditor.session != null }
    }

    @Test fun theSoundEditorAsksThePhone() {
        val theirs = silence("Taglio da lontano.wav")
        whileThePhonePlays {
            open()
            editSound(theirs)
            staysSilent(R.string.audio_play, R.string.audio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            ask { app.fileAudio.pause() }
            playsNow(R.string.audio_play, R.string.audio_pause)
        }
    }

    @Test fun theVideoEditorAsksThePhone() {
        val photo = Samples.photo(File(folder.also { it.mkdirs() }, "prova.jpg"))
        val video = app.montageDesk.projects.create("prova da lontano", listOf(Clip("a", photo, 0, 30_000_000, still = true)))
        try {
            whileThePhonePlays {
                open()
                ask { model.videoEditor.listOpen = true; model.studio.open = video.id }
                until("l'editor video") { model.videoEditor.session != null }
                staysSilent(R.string.common_play, R.string.studio_pause)
                assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
                ask { app.fileAudio.pause() }
                playsNow(R.string.common_play, R.string.studio_pause)
            }
        } finally {
            app.montageDesk.projects.delete(video.id)
        }
    }

    /** Un video da guardare parte da solo. */
    @Test fun aVideoAsksThePhone() {
        val video = Samples.video(File(folder.also { it.mkdirs() }, "prova.mp4"))
        whileThePhonePlays {
            open()
            ask { model.openFile(video, offer = false) }
            isSilent(R.string.audio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            staysSilent(R.string.common_play, R.string.audio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            ask { app.fileAudio.pause() }
            playsNow(R.string.common_play, R.string.audio_pause)
        }
    }

    @Test fun aReadyVideoAsksThePhone() {
        val photo = Samples.photo(File(folder.also { it.mkdirs() }, "prova.jpg"))
        whileThePhonePlays {
            open()
            ask { model.ready.start(listOf(Uri.fromFile(photo))) }
            until("il video pronto", 60) { model.ready.session?.project != null }
            isSilent(R.string.studio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            ask { app.fileAudio.pause() }
            playsNow(R.string.common_play, R.string.studio_pause)
        }
    }

    @Test fun aMontageInADocumentAsksThePhone() {
        val photo = Samples.photo(File(folder.also { it.mkdirs() }, "prova.jpg"))
        val project = VideoProject(VideoProjects.newId(), "Montaggio da lontano", listOf(Clip("a", photo, 0, 30_000_000, still = true)))
        val id = app.library.createVideo(project, project.name, null, take = false, Progress()) { _, _ -> }.also { documents += it }
        whileThePhonePlays {
            open()
            ask { model.openEntry(id) }
            until("il documento") { model.session?.id == id }
            staysSilent(R.string.common_play, R.string.audio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            ask { app.fileAudio.pause() }
            playsNow(R.string.common_play, R.string.audio_pause)
        }
    }

    @Test fun theVideoTrimAsksThePhone() {
        val video = Samples.video(File(folder.also { it.mkdirs() }, "prova.mp4"))
        whileThePhonePlays {
            open()
            ask { model.retouching.open(RetouchTarget(video, model.itemOf(video), null, Environment.getExternalStorageDirectory()), FileKind.VIDEO) }
            until("il taglio") { model.retouching.video != null }
            staysSilent(R.string.retouch_play_kept, R.string.audio_pause)
            assertTrue("il telefono si ferma", ask { app.fileAudio.state.value.playing })
            ask { app.fileAudio.pause() }
            playsNow(R.string.retouch_play_kept, R.string.audio_pause)
        }
    }

    /** L'editor audio del telefono sta registrando: l'altoparlante rientrerebbe nel microfono. */
    @Test fun aTakeOfTheSoundEditorIsNotCovered() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        val theirs = silence("Taglio da lontano.wav")
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java)).use { phone ->
            var take: SoundTake? = null
            phone.onActivity { take = SoundTake(Reserved(it), app, {}, {}) }
            try {
                until("registra") { take!!.phase == SoundTake.Phase.RECORDING }
                open()
                editSound(theirs)
                staysSilent(R.string.audio_play, R.string.audio_pause)
                // lo stesso per un audio solo da ascoltare
                ask {
                    model.sound.fileAudio.open(theirs, "Taglio da lontano", listOf(theirs))
                    model.sound.fileAudio.toggle()
                }
                Thread.sleep(1500)
                assertFalse("si ascolta", ask { model.sound.fileAudio.state.value.playing })
                assertEquals(SoundTake.Phase.RECORDING, ask { take!!.phase })
            } finally {
                ask { take!!.cancel() }
            }
            // il microfono si chiude poco dopo
            Thread.sleep(1500)
            playsNow(R.string.audio_play, R.string.audio_pause)
        }
    }

    /** Lo scaffale e il libro aperti sul telefono non si aprono anche là, e viceversa. */
    @Test fun theBookOfThePhoneIsItsOwn() {
        ask { app.books.openShelf() }
        try {
            open()
            Thread.sleep(800)
            assertFalse("${ask { said() }}", ask { text(R.string.books_title) in said() })
        } finally {
            ask { app.books.leave() }
        }
    }

    // ---------------------------------------------------------------- lasciato a metà

    @Test fun draftsOfThePhoneStay() {
        val edited = text("aperto sul telefono.txt", "prima")
        val draft = File(app.filesDir, "draft/draft.txt")
        Draft(EditTarget.Phone(edited.path), edited.name, "text/plain", "x", TextEncoding(Charsets.UTF_8, false), ';', true, "una frase mai salvata").write(draft)
        val collage = File(app.filesDir, "collage/foto.jpg").also { it.parentFile!!.mkdirs(); it.writeText("foto") }
        val page = File(app.filesDir, "shots/pages/pagina.jpg").also { it.parentFile!!.mkdirs(); it.writeText("pagina") }
        val blank = note("Nota appena nata")
        app.getSharedPreferences("library", 0).edit().putString("newborn", "$blank\nNota appena nata").commit()
        try {
            open()
            Thread.sleep(2000)
            assertNull("non si riapre là", ask { model.editing.session })
            assertEquals("una frase mai salvata", Draft.read(draft)?.text)
            assertTrue("le foto del collage", collage.exists())
            assertTrue("le pagine", page.exists())
            assertTrue("la nota", app.library.exists(blank))
        } finally {
            app.getSharedPreferences("library", 0).edit().remove("newborn").commit()
            listOf(draft, collage, page).forEach { it.delete() }
        }
    }

    /** Quello che aveva aperto in modifica gli torna solo se il file è ancora quello: entrato in cassaforte, o cambiato, no. */
    @Test fun aFileThatIsGoneDoesNotComeBack() {
        fun there(name: String) = app.library.createFile("prima".byteInputStream(), name, null).also { documents += it }
        fun session() = ask { model.editing.session }
        fun left() = File(app.filesDir, "draft").walkTopDown().filter { it.isFile && "mai salvata" in it.readText() }.toList()
        fun write(id: String, name: String) {
            open()
            ask { model.editing.open(EditTarget.LibraryFile(id), name) }
            until("aperto") { model.editing.session?.live != null }
            ask { model.editing.session!!.live!!.received("una frase mai salvata", 0, 0, 0) }
            until("la bozza") { left().isNotEmpty() }
        }
        fun leave() {
            screens.stop(guest)
            until("chiuso") { screens.shown == null }
        }
        fun into(id: String) {
            val files = app.library.home(id).walkTopDown().filter { it.isFile }.toList()
            app.library.home(id).deleteRecursively()
            VaultTraces(app).forget(files)
            ask { }
        }
        val secret = there("Da nascondere.txt")
        write(secret, "Da nascondere.txt")
        leave()
        open()
        until("torna, se c'è ancora") { model.editing.session?.raw() == "una frase mai salvata" }
        leave()
        into(secret)
        assertEquals("il testo sul disco", emptyList<File>(), left())
        open()
        Thread.sleep(2000)
        assertNull("torna dalla cassaforte", session())
        // cambiato, e nessuno ha avvisato
        val changed = there("Cambiata.txt")
        write(changed, "Cambiata.txt")
        leave()
        app.library.file(changed)!!.writeText("dopo")
        open()
        Thread.sleep(2000)
        assertNull("torna un file cambiato", session())
        // un Word aperto, anche senza cambi
        val page = app.library.createFile(Samples.docx(File(app.cacheDir, "Da nascondere.docx")).inputStream(), "Da nascondere.docx", null).also { documents += it }
        ask { model.office.open(EditTarget.LibraryFile(page), "Da nascondere.docx") }
        until("il Word aperto") { model.office.session != null }
        Thread.sleep(1000)
        leave()
        open()
        until("il Word torna") { model.office.session != null }
        leave()
        into(page)
        open()
        Thread.sleep(2000)
        assertNull("il Word torna dalla cassaforte", ask { model.office.session })
    }

    /** Il foglio di una nota nuova prende il fuoco quando è pronto, molto dopo l'ultimo tocco: la pagina di chi guarda lo deve sapere da sola. */
    @Test fun aNewNoteIsWrittenAtOnce() {
        open()
        news.clear()
        ask { model.create(NewFile.NOTES, "Nota da lontano") }
        until("la pagina sa che si scrive") { news.any { (it["editing"] as? JsonBool)?.value == true } }
        documents += ask { model.session!!.id }
        type("Perché così è già più 😀")
        until("il testo") { model.session?.editor?.text == "Perché così è già più 😀" }
    }

    // ---------------------------------------------------------------- i posti chiusi

    @Test fun backupsAndHiddenFilesAreNotThere() {
        text("normale.txt")
        text(".nascosto.txt")
        // l'inizio di una copia vera, con un altro nome
        val backup = File(folder, "vacanze.jpg").also { it.writeBytes(byteArrayOf(0x89.toByte(), 'C'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 13, 10, 26, 10) + ByteArray(200)) }
        val named = text("copia.casadocbackup")
        app.getSharedPreferences("files", 0).edit().putBoolean("hidden", true).commit()
        try {
            open()
            ask { files.go(Place.Folder(folder)) }
            until("la cartella") { files.entries?.isNotEmpty() == true }
            // come nella pagina: di una copia con un altro nome si vede il nome, e poi non se ne fa niente
            assertEquals(listOf("normale.txt", "vacanze.jpg"), ask { files.entries!!.map { it.name }.sorted() })
            fun idle() { Thread.sleep(700); until("finito") { app.files.state.value == null } }
            trash(backup); idle()
            trash(named); idle()
            assertTrue("si butta", backup.exists() && named.exists())
            ask { files.compress(listOf(backup, named), "fuori.zip", ArchiveFormat.ZIP, net.maxeo.casadoc.archive.CompressionLevel.NORMAL, null) }; idle()
            ask { files.compress(listOf(folder), "fuori2.zip", ArchiveFormat.ZIP, net.maxeo.casadoc.archive.CompressionLevel.NORMAL, null) }; idle()
            val out = folder.parentFile!!.walkTopDown().filter { it.name.startsWith("fuori") }.toList()
            val inside = out.flatMap { f -> runCatching { ZipFile(f).use { z -> z.entries().asSequence().map { it.name }.toList() } }.getOrDefault(emptyList()) }
            out.forEach { it.delete() }
            assertFalse("$inside", inside.any { "vacanze" in it || "casadocbackup" in it || ".nascosto" in it })
            ask { model.openFile(backup, offer = false) }
            Thread.sleep(1000)
            assertTrue("si apre", ask { model.inner.none { it.file == backup } })
        } finally {
            app.getSharedPreferences("files", 0).edit().remove("hidden").commit()
        }
    }

    @Test fun networkPlacesAreNotThere() {
        open()
        press(text(Section.PHONE.label))
        Thread.sleep(1200)
        assertFalse(ask { text(R.string.cloud_add) in said() })
        ask { files.go(Place.Connect(null)) }
        Thread.sleep(800)
        assertFalse("si aggiunge un collegamento", ask { files.place is Place.Connect })
        ask { files.go(Place.Remote("x", emptyList())) }
        Thread.sleep(800)
        assertFalse(ask { files.place is Place.Remote })
    }

    // ---------------------------------------------------------------- uno schermo che non nasce

    /** Un pezzo che non nasce (qui, uno stato salvato che non si legge) non lascia niente di acceso, e dopo si riapre. */
    @Test fun aHalfMadeScreenLeavesNothing() {
        fun displays() = app.getSystemService(DisplayManager::class.java).displays.count { it.name == "CasaDoc" }
        open()
        assertEquals(1, displays())
        screens.stop(guest)
        until("spento") { displays() == 0 }
        val threads = Thread.getAllStackTraces().keys.size
        repeat(5) {
            val left = screens.javaClass.getDeclaredField("left").also { f -> f.isAccessible = true }
            start()
            screens.stop(guest)
            ask { spoil((left.get(screens) as Pair<*, *>).second as Bundle) }
            assertEquals(503, (runCatching { start() }.exceptionOrNull() as HttpProblem).status)
            assertFalse(ScreenBar.on)
            assertNull(ScreenBar.display)
        }
        Thread.sleep(1000)
        assertEquals("schermi rimasti accesi", 0, displays())
        val now = Thread.getAllStackTraces().keys.size
        assertTrue("fili $threads, poi $now", now < threads + 5)
        open()
    }

    private fun spoil(b: Bundle) {
        for (k in b.keySet()) @Suppress("DEPRECATION") (b.get(k) as? Bundle)?.let(::spoil)
        b.putInt("collage", 1)
    }
}
