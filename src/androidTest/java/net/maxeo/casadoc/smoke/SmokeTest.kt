package net.maxeo.casadoc.smoke

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MediaViewer
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.settings.SettingsPage
import net.maxeo.casadoc.ui.settings.homeGroups
import net.maxeo.casadoc.video.Clip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** I percorsi principali, uno per prova, su qualunque schermo e in qualunque lingua. La matrice è in tools/device-tests. */
@RunWith(AndroidJUnit4::class)
class SmokeTest : SmokeBase() {
    /** Da app nuova: le cinque pagine della presentazione si sfogliano, si finisce fra i documenti, e non torna più. */
    @Test fun primoAvvio() {
        introPending(true)
        screen.launch()
        for (title in listOf(R.string.intro_about_title, R.string.intro_sections_title, R.string.intro_casadoc_title, R.string.intro_permissions_title)) {
            screen.reach(screen.text(title))
            screen.press(R.string.intro_next)
        }
        screen.reach(screen.text(R.string.samples_intro_title))
        screen.press(R.string.samples_start_without)
        on(Section.DOCUMENTS)
        assertFalse(app.settings.introPending)
        screen.close()
        screen.launch()
        on(Section.DOCUMENTS)
    }

    /** Ogni scheda mostra il suo contenuto, non solo il nome nella barra. */
    @Test fun leQuattroSchede() {
        val title = document("docx", Samples::docx)
        screen.launch()
        for (section in listOf(Section.PHONE, Section.APPS, Section.TOOLS, Section.DOCUMENTS)) {
            go(section)
            screen.reach(when (section) {
                Section.PHONE -> screen.text(R.string.files_categories)
                Section.APPS -> screen.text(R.string.app_name)
                Section.TOOLS -> screen.text(Tool.SCAN.label)
                Section.DOCUMENTS -> title
            })
        }
    }

    @Test fun unPdf() {
        val title = document("pdf", Samples::pdf)
        open(title, Samples.PINK)
        drawn("la pagina", Samples.PINK)
        screen.press(R.string.common_back)
        screen.reach(title)
    }

    /** Il numero in alto, e la pagina che si apre con «Modifica», sono quelli della pagina che si guarda: in cima la prima, in fondo l'ultima, e quella scelta fra le pagine. */
    @Test fun laPaginaCheSiGuarda() {
        fun position(n: Int) = screen.text(R.string.common_position, n, Samples.WIDE)
        fun edits(n: Int) {
            screen.press(R.string.common_edit)
            screen.find(screen.text(R.string.audio_page_of, n, Samples.WIDE))
            screen.press(R.string.pdf_leave_editing)
        }
        open(document("pdf", Samples::widePdf), Samples.PINK)
        screen.find(position(1))
        edits(1)
        screen.wait("l'ultima pagina, scorrendo") { screen.seen(position(Samples.WIDE)) ?: null.also { screen.nudge(down = true) } }
        edits(Samples.WIDE)
        // vicino al fondo non può arrivare in cima allo schermo: resta comunque quella scelta
        screen.press(R.string.pdf_pages)
        screen.press("${Samples.WIDE - 1}")
        screen.find(position(Samples.WIDE - 1))
        edits(Samples.WIDE - 1)
    }

    @Test fun unDocumentoOffice() {
        val title = document("docx", Samples::docx)
        open(title)
        screen.wait("il testo del docx") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        screen.back()
        screen.reach(title)
    }

    @Test fun unaFoto() {
        open(document("jpg", Samples::photo), Samples.GREEN)
        drawn("la foto", Samples.GREEN)
    }

    /** Una foto semplice si salva dall'editor avanzato come JPG, coi formati a livelli chiusi sotto; poi vale il formato scelto a mano. */
    @Test fun laFotoDallEditorAvanzato() {
        val prefs = app.getSharedPreferences("export", 0)
        val before = prefs.all
        prefs.edit().clear().commit()
        fun chosen(format: String) = generateSequence(screen.find(format)) { it.parent }.take(3).any { it.isSelected || it.isCheckable && it.isChecked }
        fun save() {
            screen.press(R.string.common_save)
            screen.reach(screen.text(R.string.photoedit_finished))
        }
        try {
            open(document("jpg", Samples::photo), Samples.GREEN)
            drawn("la foto", Samples.GREEN)
            screen.press(R.string.common_more)
            screen.press(R.string.retouch_photo)
            screen.press(R.string.photoedit_advanced)
            screen.find(R.string.photoedit_layers)
            save()
            assertTrue("si parte da un altro formato", chosen("JPG"))
            assertNull(screen.seen("PSD"))
            screen.press("PNG")
            // salvata: l'editor resta aperto, e la volta dopo si riparte dalla scelta fatta
            screen.press(R.string.common_save)
            screen.gone(screen.text(R.string.photoedit_finished))
            screen.find(R.string.photoedit_layers)
            save()
            assertTrue("non si ricorda la scelta", chosen("PNG"))
        } finally {
            // la foto lasciata nell'editor si riaprirebbe nella prova dopo
            screen.activity?.let { a -> screen.instrumentation.runOnMainSync { ViewModelProvider(a)[AppViewModel::class.java].photoEditor.close() } }
            prefs.edit().clear().apply { for ((k, v) in before) when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } }.commit()
        }
    }

    /** «Stampa» apre la finestra di Android; di una foto che sul disco non c'è in chiaro, come quelle della cassaforte, la voce manca. */
    @Test fun laStampaDiUnaFoto() {
        val photo = Samples.photo(java.io.File(app.cacheDir, "$tag.jpg"))
        val bytes = photo.readBytes()
        photo.delete()
        open(document("jpg", Samples::photo), Samples.GREEN)
        drawn("la foto", Samples.GREEN)
        screen.press(R.string.common_more)
        screen.press(R.string.common_print)
        screen.wait("la finestra di stampa") { true.takeIf { screen.instrumentation.uiAutomation.rootInActiveWindow?.packageName?.contains("printspooler") == true } }
        screen.back()
        val activity = screen.wait("l'app davanti") { screen.activity }
        screen.instrumentation.runOnMainSync {
            activity.setContent {
                CasadocTheme {
                    MediaViewer(listOf(ManifestItem("x", "x.jpg", tag, JsonObject())), mapOf("x" to FileKind.PHOTO), "x", { BytesContent("x.jpg", bytes) }, { listOf(MenuAction(Icons.Info, "voce") { }) }, { }) { }
                }
            }
        }
        drawn("la foto senza file", Samples.GREEN)
        screen.press(R.string.common_more)
        screen.find("voce")
        assertNull(screen.seen(screen.text(R.string.common_print)))
    }

    /** Un disegno svg si apre nel visore delle pagine, ma si stampa anche lui. */
    @Test fun laStampaDiUnDisegno() {
        open(document("svg") { f -> f.also { it.writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 200"><rect width="300" height="200" fill="#00a046"/></svg>""") } }, Samples.GREEN)
        drawn("il disegno", Samples.GREEN)
        screen.press(R.string.common_more)
        screen.press(R.string.common_print)
        screen.wait("la finestra di stampa") { true.takeIf { screen.instrumentation.uiAutomation.rootInActiveWindow?.packageName?.contains("printspooler") == true } }
        screen.back()
        screen.wait("l'app davanti") { screen.activity }
    }

    @Test fun unVideo() {
        open(document("mp4", Samples::video), Samples.BLUE)
        drawn("il video", Samples.BLUE)
    }

    /** Il pezzo scelto si divide dalla barra senza lasciarlo: resta scelto, ed è la parte prima del taglio. Annulla lo rimette intero. */
    @Test fun ilPezzoSceltoSiDivide() {
        val file = File(app.cacheDir, "$tag.mp4").also(Samples::video)
        val activity = screen.launch()
        lateinit var model: AppViewModel
        screen.instrumentation.runOnMainSync { model = ViewModelProvider(activity)[AppViewModel::class.java] }
        val project = model.studio.projects.create(tag, listOf(Clip("uno", file, 0, 3_000_000), Clip("due", file, 0, 3_000_000)))
        try {
            screen.instrumentation.runOnMainSync { model.studio.open = project.id }
            val session = screen.wait("l'editor video") { model.videoEditor.session }
            fun lengths() = session.project.clips.map { it.length }
            fun at(position: Long, clip: Int) = screen.instrumentation.runOnMainSync {
                session.clear()
                session.selected = clip
                session.position = position
            }
            // sul taglio fra i due non si può
            at(3_000_000, 1)
            screen.press(R.string.studio_split)
            screen.find(R.string.studio_split_inside)
            assertEquals(project.clips, session.project.clips)
            assertEquals(1, session.selected)
            at(4_000_000, 1)
            screen.press(R.string.studio_split)
            screen.wait("il pezzo diviso") { true.takeIf { lengths() == listOf(3_000_000L, 1_000_000L, 2_000_000L) } }
            assertEquals(1, session.selected)
            // l'indicatore è su un altro pezzo: si divide quello, e quello scelto resta scelto
            at(1_000_000, 1)
            screen.press(R.string.studio_split)
            screen.wait("l'altro pezzo diviso") { true.takeIf { lengths() == listOf(1_000_000L, 2_000_000L, 1_000_000L, 2_000_000L) } }
            assertEquals("due", session.project.clips[session.selected].id)
            screen.press(R.string.document_undo)
            screen.press(R.string.document_undo)
            screen.wait("il montaggio com'era") { true.takeIf { session.project.clips == project.clips } }
        } finally {
            screen.instrumentation.runOnMainSync { model.videoEditor.close() }
            screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            model.studio.projects.delete(project.id)
            file.delete()
        }
    }

    /** Una nota nuova: il nome, il testo nell'editor, e la si ritrova nell'elenco e sul disco. */
    @Test fun unaNota() {
        screen.launch()
        screen.press(R.string.library_new_document)
        screen.press(R.string.edit_casadoc)
        screen.write(tag)
        screen.press(R.string.common_create)
        screen.paste("castagne e mirtilli")
        screen.press(R.string.common_done)
        screen.wait("il testo nella pagina") { true.takeIf { screen.contains("castagne e mirtilli") } }
        screen.press(R.string.document_back)
        screen.reach(tag)
        val id = app.library.list().single { it.title == tag }.id
        assertTrue(app.library.searchable(id), app.library.searchable(id).contains("castagne e mirtilli"))
    }

    /** Un file del telefono si trova per nome e si apre. */
    @Test fun cercaUnFile() {
        val file = download(Samples.SENTENCE)
        screen.launch()
        go(Section.PHONE)
        screen.press(R.string.files_search_phone)
        screen.write(tag)
        screen.enter()
        screen.press(file.name)
        screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
    }

    /** Apre [file] come fa un'altra app: con un indirizzo di Android, che [MainActivity] riceve. */
    private fun arrives(file: File) {
        val found = SynchronousQueue<Uri>()
        MediaScannerConnection.scanFile(app, arrayOf(file.path), null) { _, uri -> found.offer(uri ?: Uri.EMPTY, 5, TimeUnit.SECONDS) }
        val uri = found.poll(20, TimeUnit.SECONDS)
        screen.shell("am start -n ${app.packageName}/${MainActivity::class.java.name} -a ${Intent.ACTION_VIEW} -t text/plain -d $uri")
    }

    /** Un file aperto da un'altra app si vede, anche se nel lettore c'era un libro: quello stava sopra e lo copriva. */
    @Test fun unFileSopraUnLibro() {
        val book = document("fb2", Samples::book).let { title -> app.library.list().single { it.title == title }.file!! }
        screen.launch()
        screen.instrumentation.runOnMainSync {
            app.books.openShelf()
            app.books.read(book.path, tag)
        }
        screen.wait("il libro") { true.takeIf { screen.contains(Samples.BOOK) } }
        arrives(download(Samples.SENTENCE))
        screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        assertNull(app.books.session)
        assertFalse(app.books.shelfOpen)
    }

    /** Lo stesso con la pagina delle copie aperta. */
    @Test fun unFileSopraLeCopie() {
        screen.launch()
        screen.press(R.string.common_settings)
        screen.press(R.string.backup_title)
        arrives(download(Samples.SENTENCE))
        screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
    }

    /** L'interruttore delle copie automatiche è acceso solo quando lo sono: mentre si impostano no, e chi esce a metà lo legge. */
    @Test fun leCopieAutomaticheAMeta() {
        assumeFalse("qui le copie automatiche sono già accese", app.autoBackups.state.on)
        fun switched() = generateSequence(screen.reach(screen.text(R.string.backup_auto_title))) { it.parent }.take(3).any { it.isCheckable && it.isChecked }
        screen.launch()
        screen.press(R.string.common_settings)
        screen.press(R.string.backup_title)
        screen.press(R.string.backup_auto_title)
        screen.find(R.string.backup_auto_every)
        assertFalse("l'interruttore è già acceso", switched())
        screen.back()
        screen.find(R.string.backup_auto_not_on)
        assertFalse(app.autoBackups.state.on)
        screen.press(R.string.backup_title)
        assertFalse(switched())
        try {
            screen.instrumentation.runOnMainSync { runBlocking { app.autoBackups.protect(null) } }
            screen.wait("l'interruttore acceso") { true.takeIf { switched() } }
        } finally {
            screen.instrumentation.runOnMainSync { app.autoBackups.turnOff() }
        }
    }

    /** Strumenti ha tutte le sue voci, si apre una di quelle in fondo e tornando indietro si è di nuovo lì. */
    @Test fun gliStrumenti() {
        screen.launch()
        go(Section.TOOLS)
        for (tool in listOf(Tool.SCAN, Tool.CONVERT, Tool.MERGE, Tool.EDITOR, Tool.BOOKS, Tool.BACKUP)) screen.reach(screen.text(tool.label))
        screen.press(Tool.CLEAN.label)
        on(Section.PHONE)
        screen.press(R.string.common_back)
        on(Section.TOOLS)
    }

    /** Ogni voce della prima pagina si raggiunge, e una pagina si apre e si chiude. */
    @Test fun leImpostazioni() {
        screen.launch()
        screen.press(R.string.common_settings)
        for (item in homeGroups(app.settings.developer).flatMap { it.items }) screen.reach(screen.text(item.title))
        screen.press(SettingsPage.PDF.title)
        for (s in SettingsPage.PDF.settings) screen.reach(screen.text(s.title))
        screen.press(R.string.common_back)
        screen.press(R.string.common_back)
        on(Section.DOCUMENTS)
    }

    /** Un documento eliminato va nel cestino, e da lì torna dov'era. */
    @Test fun ilCestino() {
        val title = document("pdf", Samples::pdf)
        val id = app.library.list().single { it.title == title }.id
        screen.launch()
        screen.press(screen.text(R.string.common_more_for, title))
        screen.press(R.string.common_delete)
        // la conferma, che dalle impostazioni si può togliere
        if (app.settings.confirmTrash) screen.press(R.string.common_delete)
        screen.wait("il documento nel cestino") { true.takeIf { !app.library.has(id) } }
        go(Section.TOOLS)
        screen.press(Tool.TRASH.label)
        screen.press("$tag.pdf")
        screen.press(R.string.files_restore)
        screen.wait("il documento di nuovo in Documenti") { true.takeIf { app.library.has(id) } }
        go(Section.DOCUMENTS)
        screen.reach(title)
    }

    /** Girando il telefono resta aperto quello che si guardava, ridisegnato. */
    @Test fun dopoLaRotazione() {
        val before = listOf("accelerometer_rotation", "user_rotation").associateWith { screen.shell("settings get system $it") }
        fun wide() = screen.activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE
        open(document("pdf", Samples::pdf), Samples.PINK)
        drawn("la pagina", Samples.PINK)
        val start = wide()
        try {
            screen.shell("settings put system accelerometer_rotation 0")
            val now = before.getValue("user_rotation").toIntOrNull() ?: 0
            for (turned in listOf(true, false)) {
                screen.shell("settings put system user_rotation ${if (turned) 1 - now % 2 else now}")
                screen.wait("lo schermo girato") { true.takeIf { screen.activity != null && wide() == (start != turned) } }
                assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, screen.activity!!.requestedOrientation)
                drawn("la pagina girata", Samples.PINK)
            }
        } finally {
            before.forEach { (key, value) -> screen.shell("settings put system $key $value") }
        }
    }

    /**
     * Android butta la schermata in secondo piano, come con «Non conservare attività» o quando gli serve memoria: al ritorno c'è lo stesso
     * documento, dallo stato salvato. È quello che resta anche dopo la morte del processo, che da qui dentro non si può uccidere: quella
     * vera la prova tools/device-tests.
     */
    @Test fun dopoLaChiusuraDiAndroid() {
        open(document("pdf", Samples::pdf), Samples.PINK)
        drawn("la pagina", Samples.PINK)
        val old = screen.activity!!
        screen.home()
        screen.wait("la schermata buttata") {
            screen.instrumentation.runOnMainSync { if (old.lifecycle.currentState == Lifecycle.State.CREATED) old.releaseInstance() }
            true.takeIf { old.isDestroyed }
        }
        assertNotSame(old, screen.launch())
        drawn("la pagina ritrovata", Samples.PINK)
    }
}
