package net.maxeo.casadoc.smoke

import android.graphics.Rect
import android.media.MediaScannerConnection
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.VaultTraces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit

/** Ritrovare quello che si è appena aperto, scrivere una nota e muoversi in «Telefono». */
@RunWith(AndroidJUnit4::class)
class NavigationTest : SmokeBase() {
    private fun model() = AppViewModel::class.java.let { ViewModelProvider(screen.activity!!)[it] }

    private fun top(wanted: String) = Rect().also(screen.find(wanted)::getBoundsInScreen).top

    /** Un file del telefono, chiuso, sta in cima a Documenti: si riapre con un tocco, e si toglie. */
    @Test fun apertoDiRecente() {
        val file = download(Samples.SENTENCE)
        screen.launch()
        val model = model()
        screen.instrumentation.runOnMainSync { model.openFile(file) }
        screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        screen.back()
        screen.find(R.string.library_recent)
        screen.press(file.name)
        screen.wait("il file riaperto") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        screen.back()
        screen.press(R.string.files_see_all)
        screen.press(screen.text(R.string.common_more_for, file.name))
        screen.press(R.string.library_recent_remove)
        screen.gone(file.name)
        assertTrue(file.exists())
    }

    /** Eliminato altrove, non resta nemmeno il nome, e non si vede nessun errore. */
    @Test fun sparitoDalTelefono() {
        val file = download(Samples.SENTENCE)
        screen.launch()
        val model = model()
        screen.instrumentation.runOnMainSync { model.openFile(file) }
        screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        screen.back()
        screen.find(file.name)
        file.delete()
        // senza essere usciti dall'app: ce se ne accorge toccandolo
        screen.press(file.name)
        screen.find(screen.text(R.string.common_named_file_gone, file.name))
        screen.gone(file.name)
    }

    /** Mandato da un'altra app: si ricorda solo se il permesso di rileggerlo dura, e se quel file va in Cassaforte se ne va anche il nome. */
    @Test fun diUnAltraApp() {
        val (once, lasting) = listOf("-una", "-dura").map { download(Samples.SENTENCE, it) }
        screen.launch()
        fun send(file: File, more: String) {
            val found = SynchronousQueue<Uri>()
            MediaScannerConnection.scanFile(app, arrayOf(file.path), null) { _, uri -> found.offer(uri ?: Uri.EMPTY, 5, TimeUnit.SECONDS) }
            val uri = found.poll(20, TimeUnit.SECONDS)
            screen.shell("am start -n ${app.packageName}/${MainActivity::class.java.name} -a android.intent.action.VIEW -t text/plain -d $uri --grant-read-uri-permission $more")
            screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } }
            screen.back()
            // si torna a chi l'aveva mandato, qui la schermata iniziale: CasaDoc si ritrova dall'icona
            screen.wait("l'app messa da parte") { true.takeIf { screen.activity == null } }
            screen.launch()
            on(Section.DOCUMENTS)
        }
        send(once, "")
        send(lasting, "--grant-persistable-uri-permission")
        screen.find(lasting.name)
        assertEquals(null, screen.seen(once.name))
        screen.press(lasting.name)
        screen.wait("il file riaperto") { true.takeIf { screen.contains(Samples.SENTENCE) } }
        screen.back()
        screen.find(lasting.name)
        VaultTraces(app).forget(listOf(lasting))
        screen.gone(lasting.name)
        assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
    }

    /** Chi apre una nota nuova e torna indietro senza scrivere niente non ne trova una vuota. */
    @Test fun unaNotaVuota() {
        val before = app.library.list().map { it.id }.toSet()
        screen.launch()
        screen.press(R.string.library_new_document)
        screen.press(R.string.edit_note)
        screen.find(R.string.edit_title_optional)
        screen.wait("la nota nata") { true.takeIf { app.library.list().size == before.size + 1 } }
        screen.press(R.string.document_back)
        on(Section.DOCUMENTS)
        screen.wait("che la nota vuota se ne vada") { true.takeIf { app.library.list().map { it.id }.toSet() == before } }
    }

    /** I file da scrivere come sono stanno sotto «Altri tipi di file». */
    @Test fun gliAltriTipi() {
        screen.launch()
        screen.press(R.string.library_new_document)
        screen.find(R.string.edit_note)
        assertEquals(null, screen.seen(screen.text(R.string.edit_markdown)))
        screen.press(R.string.edit_other_kinds)
        for (x in listOf(R.string.edit_text_file, R.string.edit_markdown, R.string.edit_table)) screen.reach(screen.text(x))
        screen.back()
    }

    @Test fun ilTelefonoInOrdine() {
        screen.launch()
        go(Section.PHONE)
        assertTrue(top(screen.text(R.string.files_search_phone)) < top(screen.text(R.string.files_internal_storage)))
        screen.reach(screen.text(R.string.files_documents_folder))
        screen.reach(screen.text(R.string.common_trash))
        screen.press(R.string.files_search_phone)
        screen.find(R.string.files_search_name)
    }

    /** Aggiunto a Documenti: «Mostra» porta lì. */
    @Test fun mostraInDocumenti() {
        val file = download(Samples.SENTENCE)
        screen.launch()
        go(Section.PHONE)
        val model = model()
        screen.instrumentation.runOnMainSync { model.addFiles(listOf(file)) }
        screen.press(R.string.common_show)
        on(Section.DOCUMENTS)
        screen.wait("il documento scelto") { true.takeIf { model.revealing == null && model.inner.isEmpty() } }
        screen.find(file.name)
    }
}
