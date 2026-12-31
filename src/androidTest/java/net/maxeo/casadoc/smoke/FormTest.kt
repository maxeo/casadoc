package net.maxeo.casadoc.smoke

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.pdmodel.PDDocument
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.l10n.Formats
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Un modulo si compila in basso, un campo dopo l'altro fino alla firma, senza finestre che coprono il foglio. */
@RunWith(AndroidJUnit4::class)
class FormTest : SmokeBase() {
    private lateinit var original: File

    /** Apre il modulo come lo apre «Compila e firma» quando lo si è scelto. */
    private fun fill() {
        val title = document("pdf", Samples::form)
        original = app.library.file(app.library.list().single { it.title == title }.id)!!
        val activity = screen.launch()
        screen.instrumentation.runOnMainSync { ViewModelProvider(activity)[AppViewModel::class.java].toolViewer = Tool.FILL to original }
    }

    private fun next() {
        // dove si scrive la tastiera arriva dopo un po', e sposta il pulsante mentre lo si tocca
        val end = SystemClock.elapsedRealtime() + 4000
        while (screen.seen(screen.text(R.string.pdf_make_check)) == null && !keyboard() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50)
        screen.press(R.string.pdf_field_next)
    }

    private fun keyboard() = screen.activity?.window?.decorView?.let { ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) } == true

    /** Con la X o, dove c'è poco posto e non si vede, tornando indietro: la prima volta può chiudersi solo la tastiera. */
    private fun shut() {
        val close = screen.text(R.string.pdf_fields_close)
        if (keyboard()) {
            screen.back()
            screen.wait("la tastiera chiusa") { true.takeIf { !keyboard() } }
        }
        if (screen.seen(close) != null) screen.press(close) else screen.back()
    }

    @Test fun finoAllaFirma() {
        fill()
        val before = original.readBytes()
        val kept = app.library.list().map { it.id }.toSet()
        screen.find(Samples.NAME)
        screen.write("Anna Prova ")
        next()
        screen.find(Samples.START)
        screen.press(R.string.pdf_today)
        next()
        screen.find(Samples.NOTES)
        screen.write("Prima riga\nseconda riga")
        next()
        screen.find(Samples.AGREE)
        screen.press(R.string.pdf_make_check)
        next()
        // il campo di sola lettura non c'è; di quello senza scritta accanto non si dice il nome interno
        screen.find(screen.text(R.string.pdf_field_of, 5, 6))
        screen.press(R.string.pdf_field_previous)
        screen.find(Samples.AGREE)
        next()
        screen.find(screen.text(R.string.pdf_field_of, 5, 6))
        next()
        screen.find(Samples.SIGNER)
        screen.press(R.string.pdf_sign_with_finger)
        screen.find(R.string.document_signature_box)
        screen.nudge(down = true)
        screen.press(R.string.common_done)
        screen.find(R.string.pdf_sign_again)
        // manca il campo senza nome
        screen.find(R.string.pdf_fields_missing)
        screen.press(R.string.common_save)
        screen.find(R.string.pdf_save_form_text)
        File(app.filesDir, "panel-out").apply { mkdirs() }.let { File(it, "modulo-salva.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
        screen.press(R.string.pdf_save_form_open)
        val copy = screen.wait("la copia firmata") { app.library.list().firstOrNull { it.id !in kept && it.title.contains(tag) } }
        PDDocument.load(app.library.file(copy.id)!!).use { pdf ->
            val fields = pdf.documentCatalog.getAcroForm(null).fields.associate { it.partialName to it.valueAsString }
            assertEquals(mapOf("fld_name" to "Anna Prova", "fld_start" to Formats.numericDate(LocalDate.now()), "fld_notes" to "Prima riga\nseconda riga", "fld_ok" to "Yes", "fld_code" to "", "fld_x" to "", "fld_sign" to ""), fields.mapValues { it.value.replace("\r\n", "\n").replace('\r', '\n') })
        }
        assertArrayEquals(before, original.readBytes())
        // la copia si apre da sé: la firma si riprende da com'era. Il modulo si cerca a pagina già aperta
        screen.find(screen.text(R.string.pdf_signature))
        SystemClock.sleep(3000)
        screen.press(R.string.pdf_signature)
        screen.find(R.string.document_signature_box)
        screen.press(R.string.common_done)
        screen.find(R.string.pdf_sign_again)
        File(app.filesDir, "panel-out").let { File(it, "modulo-firma.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Girando il telefono, e chiudendo e riaprendo il riquadro, quello che si è scritto resta. */
    @Test fun girandoResta() {
        val before = listOf("accelerometer_rotation", "user_rotation").associateWith { screen.shell("settings get system $it") }
        fun wide() = screen.activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE
        fill()
        screen.find(Samples.NAME)
        next()
        screen.find(Samples.START)
        screen.write("domani")
        val start = wide()
        try {
            screen.shell("settings put system accelerometer_rotation 0")
            val now = before.getValue("user_rotation").toIntOrNull() ?: 0
            for (turned in listOf(true, false)) {
                screen.shell("settings put system user_rotation ${if (turned) 1 - now % 2 else now}")
                screen.wait("lo schermo girato") { true.takeIf { screen.activity != null && wide() == (start != turned) } }
                screen.wait("quello che si è scritto") { true.takeIf { screen.contains("domani") } }
                screen.find(Samples.START)
            }
        } finally {
            before.forEach { (key, value) -> screen.shell("settings put system $key $value") }
        }
        shut()
        screen.press(R.string.pdf_write)
        screen.find(Samples.NAME)
        next()
        screen.wait("quello che si è scritto") { true.takeIf { screen.contains("domani") } }
    }
}
