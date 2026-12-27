package net.maxeo.casadoc.smoke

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
}
