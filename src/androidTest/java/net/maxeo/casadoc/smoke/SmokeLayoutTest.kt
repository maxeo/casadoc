package net.maxeo.casadoc.smoke

import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.StringRes
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
import org.junit.Test
import org.junit.runner.RunWith

/** Quello che serve per usare l'app si vede intero e si può premere: conta a 320 dp coi caratteri grandi, e vale ovunque. */
@RunWith(AndroidJUnit4::class)
class SmokeLayoutTest : SmokeBase() {
    private val flaws = ArrayList<String>()

    private fun check(where: String, @StringRes vararg ids: Int) = ids.forEach { check(where, screen.text(it)) }

    private fun check(where: String, wanted: String) {
        // scorrendo ci si ferma appena spunta: se non va si scorre ancora un poco, di qua e di là, e conta il meglio che si riesce a vedere
        var flaw: String? = null
        for (down in listOf(null, true, true, false, false, false, false)) {
            down?.let(screen::nudge)
            if (down != null && screen.seen(wanted) == null) continue
            flaw = screen.flaw(screen.reach(wanted)) ?: return
        }
        flaws += "$where, «$wanted»: $flaw"
    }

    private fun verdict() {
        flaws.forEach { Log.w("SmokeLayout", it) }
        if (flaws.isNotEmpty()) throw AssertionError("${flaws.joinToString("; ")}. ${screen.report()}")
    }

    @Test fun laPresentazioneIntera() {
        introPending(true)
        screen.launch()
        for (title in listOf(R.string.intro_about_title, R.string.intro_sections_title, R.string.intro_casadoc_title, R.string.intro_permissions_title)) {
            check("presentazione", title, R.string.intro_skip, R.string.intro_next)
            screen.press(R.string.intro_next)
        }
        check("presentazione", R.string.samples_intro_title, R.string.samples_start_without, R.string.samples_download)
        verdict()
    }

    @Test fun leSchedeIntere() {
        val title = document("docx", Samples::docx)
        screen.launch()
        screen.reach(title)
        tabs().values.forEach { check("barra", it) }
        check("Documenti", R.string.library_new_document, R.string.common_settings, R.string.common_new_folder)
        check("Documenti", screen.text(R.string.common_more_for, title))
        go(Section.PHONE)
        check("Telefono", R.string.files_search_phone, R.string.common_settings)
        go(Section.TOOLS)
        check("Strumenti", R.string.common_settings, Tool.SCAN.label, Tool.MERGE.label, Tool.BACKUP.label)
        verdict()
    }

    /** I comandi di un PDF aperto: indietro, condividi, altro e la barra in basso. */
    @Test fun ilLettoreIntero() {
        open(document("pdf", Samples::pdf), Samples.PINK)
        drawn("la pagina", Samples.PINK)
        check("PDF", R.string.common_back, R.string.common_share, R.string.common_more, R.string.common_search, R.string.pdf_pages)
        verdict()
    }

    /** La schermata, da guardare: con `-e shots <nome>` resta in `files/shots`. */
    private fun shot(step: String) {
        val name = InstrumentationRegistry.getArguments().getString("shots") ?: return
        Thread.sleep(700)
        val folder = File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(folder, "$name-$step.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Con due cose scelte la barra in alto si legge e non copre l'elenco; lo stesso in Telefono. */
    @Test fun laBarraDiSelezione() {
        val first = document("docx", Samples::docx)
        val second = document("pdf", " due", Samples::pdf)
        val file = download(Samples.SENTENCE)
        screen.launch()
        screen.reach(first)
        screen.press(first, long = true)
        screen.press(second)
        val two = app.resources.getQuantityString(R.plurals.common_selected_count, 2, 2)
        shot("selection-documents")
        listOf(two, screen.text(R.string.common_delete), second).forEach { check("Documenti, scelta", it) }
        screen.back()
        go(Section.PHONE)
        screen.press(R.string.files_search_phone)
        screen.write(tag)
        screen.enter()
        screen.press(file.name, long = true)
        shot("selection-phone")
        listOf(app.resources.getQuantityString(R.plurals.common_selected_count, 1, 1), screen.text(R.string.common_clear_selection)).forEach { check("Telefono, scelta", it) }
        verdict()
    }

    /** Sotto la pagina di un libro, quanto si è letto resta leggibile accanto a «Ascolta da qui». */
    @Test fun ilLettoreDeiLibri() {
        val book = document("fb2", Samples::book).let { title -> app.library.list().single { it.title == title }.file!! }
        screen.launch()
        screen.instrumentation.runOnMainSync {
            app.books.openShelf()
            app.books.read(book.path, tag)
        }
        screen.wait("il libro") { true.takeIf { screen.contains(Samples.BOOK) } }
        screen.find(R.string.books_listen_from_here)
        shot("book")
        check("libro", R.string.books_listen_from_here)
        val part = screen.text(R.string.books_of_book, "").trim()
        screen.flaw(screen.wait("quanto si è letto") { screen.holding(part) })?.let { flaws += "libro, «$part»: $it" }
        // il libro aperto resta nell'app, e coprirebbe la prova che viene dopo
        screen.instrumentation.runOnMainSync { app.books.leave() }
        verdict()
    }

    @Test fun ilTitoloDiNascondiIDati() {
        val photo = document("jpg", Samples::photo)
        open(photo)
        screen.press(R.string.common_more)
        screen.press(R.string.hide_data)
        screen.find(R.string.common_save)
        shot("hide")
        check("Nascondi i dati", R.string.hide_data, R.string.common_save, R.string.document_undo)
        verdict()
    }

    @Test fun ilTitoloDelCollage() {
        val first = document("jpg", Samples::photo)
        val second = document("jpg", " due", Samples::photo)
        screen.launch()
        screen.reach(first)
        screen.press(first, long = true)
        screen.press(second)
        screen.press(R.string.common_more)
        screen.press(R.string.collage_title)
        screen.find(R.string.common_save)
        shot("collage")
        check("collage", R.string.collage_title, R.string.common_save, R.string.document_undo)
        verdict()
    }
}
