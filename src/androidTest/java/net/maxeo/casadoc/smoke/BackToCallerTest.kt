package net.maxeo.casadoc.smoke

import android.content.ComponentName
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Un file aperto da un'altra app, qui le Impostazioni di Android: «indietro» riporta a quella, finché in CasaDoc non si fa altro. */
@RunWith(AndroidJUnit4::class)
class BackToCallerTest : SmokeBase() {
    private val made = ArrayList<File>()
    private val keepOpened = app.settings.keepOpened

    @After fun putBack() {
        screen.instrumentation.runOnMainSync { app.settings.keepOpened(keepOpened) }
        made.forEach { it.delete() }
    }

    @Test fun unPdfConIlTastoELaFreccia() {
        fromOutside(file("pdf", Samples::pdf), "application/pdf")
        drawn("il PDF", Samples.PINK)
        screen.back()
        outside()
        // con l'icona si ritrova l'app, senza quel file
        screen.launch()
        on(net.maxeo.casadoc.Section.DOCUMENTS)
        assertEquals(0, model().inner.size)

        fromOutside(file("pdf", Samples::pdf, "-2"), "application/pdf")
        drawn("il PDF", Samples.PINK)
        screen.press(R.string.common_back)
        outside()
    }

    @Test fun unaFoto() {
        fromOutside(file("jpg", Samples::photo), "image/jpeg")
        drawn("la foto", Samples.GREEN)
        screen.back()
        outside()
    }

    @Test fun piuFotoInsieme() {
        val uris = ArrayList(listOf("-1", "-2").map { indexed(file("jpg", Samples::photo, it)) })
        other()
        app.startActivity(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").setComponent(ComponentName(app.packageName, ShareOptions.OPENER))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        drawn("la prima foto", Samples.GREEN)
        screen.back()
        outside()
    }

    /** Dal file tirato fuori dall'archivio si torna all'archivio, e da quello all'altra app. */
    @Test fun unFileDentroUnArchivio() {
        val zip = file("zip", { target ->
            target.also {
                ZipOutputStream(it.outputStream()).use { out ->
                    out.putNextEntry(ZipEntry("$tag-dentro.txt"))
                    out.write(Samples.SENTENCE.toByteArray())
                }
            }
        })
        fromOutside(zip, "application/zip")
        screen.press("$tag-dentro.txt")
        sentence()
        screen.back()
        screen.find("$tag-dentro.txt")
        screen.wait("il testo chiuso") { true.takeIf { !screen.contains(Samples.SENTENCE) } }
        assertEquals(app.packageName, front())
        screen.back()
        outside()
    }

    @Test fun unLibro() {
        fromOutside(file("fb2", Samples::book), "application/x-fictionbook+xml")
        screen.wait("il libro") { true.takeIf { screen.contains(Samples.BOOK) } }
        screen.back()
        outside()
    }

    /** L'app era già su un documento, e sotto ci resta, anche se intanto la schermata si ricrea. */
    @Test fun sopraUnDocumento() {
        val id = app.library.create("$tag nota")
        app.changed()
        screen.launch()
        val model = model()
        screen.instrumentation.runOnMainSync { model.show(id) }
        screen.find("$tag nota")

        fromOutside(text(), "text/plain")
        sentence()
        val before = screen.activity!!
        screen.instrumentation.runOnMainSync { before.recreate() }
        screen.wait("la schermata rifatta") { screen.activity?.takeIf { it !== before } }
        sentence()
        screen.back()
        outside()
        screen.launch()
        screen.find("$tag nota")
        assertEquals(id, model().session?.id)
    }

    @Test fun dopoUnaRotazione() {
        val before = listOf("accelerometer_rotation", "user_rotation").associateWith { screen.shell("settings get system $it") }
        try {
            screen.shell("settings put system accelerometer_rotation 0")
            screen.shell("settings put system user_rotation 0")
            fromOutside(text(), "text/plain")
            sentence()
            screen.shell("settings put system user_rotation 1")
            screen.wait("lo schermo di traverso") { true.takeIf { screen.picture().let { it.width > it.height } } }
            sentence()
            screen.back()
            outside()
        } finally {
            for ((name, value) in before) screen.shell(if (value == "null") "settings delete system $name" else "settings put system $name $value")
        }
    }

    /** Usciti con Home e rientrati dall'icona, «indietro» resta in CasaDoc; un altro file arrivato da fuori rifà il legame. */
    @Test fun usciteERientri() {
        fromOutside(text(), "text/plain")
        sentence()
        screen.home()
        screen.wait("la schermata iniziale") { true.takeIf { front() != app.packageName } }
        screen.launch()
        sentence()
        stays()

        fromOutside(text("-2"), "text/plain")
        sentence()
        screen.back()
        outside()
    }

    /** Toccando una notifica di CasaDoc. */
    @Test fun daUnaNotifica() {
        fromOutside(text(), "text/plain")
        sentence()
        MainActivity.pending(app).send()
        // l'avviso arriva fra un momento, e non si vede niente che lo dica
        android.os.SystemClock.sleep(1_500)
        stays()
    }

    @Test fun messoInLibreriaRestaQui() {
        screen.instrumentation.runOnMainSync { app.settings.keepOpened(true) }
        fromOutside(text(), "text/plain")
        sentence()
        stays()
    }

    /** Un file del telefono aperto da CasaDoc si chiude come sempre. */
    @Test fun apertoDaQui() {
        val file = text()
        other()
        screen.launch()
        val model = model()
        screen.instrumentation.runOnMainSync { model.openFile(file) }
        sentence()
        stays()
    }

    // ---------------------------------------------------------------- l'altra app

    private fun front(): String? = screen.instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()

    /** L'altra app davanti, da capo. */
    private fun other() {
        screen.shell("am start -W -f 0x10008000 -a android.settings.SETTINGS")
        outside()
    }

    private fun outside() { screen.wait("l'altra app davanti") { true.takeIf { front() == OTHER } } }

    /** «Indietro» chiude quello che si vede e si è ancora in CasaDoc. */
    private fun stays() {
        screen.back()
        screen.wait("che il file si chiuda") { true.takeIf { front() == app.packageName && !screen.contains(Samples.SENTENCE) } }
        // se l'app si facesse da parte lo farebbe subito dopo aver chiuso il file
        android.os.SystemClock.sleep(1_500)
        assertEquals(app.packageName, front())
    }

    private fun indexed(file: File): Uri {
        val found = SynchronousQueue<Uri>()
        MediaScannerConnection.scanFile(app, arrayOf(file.path), null) { _, uri -> found.offer(uri ?: Uri.EMPTY, 5, TimeUnit.SECONDS) }
        return found.poll(20, TimeUnit.SECONDS)!!
    }

    /** L'altra app davanti, e da lì si apre [file] con CasaDoc. */
    private fun fromOutside(file: File, mime: String) {
        val uri = indexed(file)
        other()
        screen.shell("am start -n ${app.packageName}/${MainActivity::class.java.name} -a ${Intent.ACTION_VIEW} -t $mime -d $uri")
    }

    @Suppress("DEPRECATION")
    private fun file(extension: String, make: (File) -> File, more: String = ""): File =
        make(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }, "$tag$more.$extension")).also(made::add)

    private fun text(more: String = "") = download(Samples.SENTENCE, more)

    private fun sentence() { screen.wait("il testo del file") { true.takeIf { screen.contains(Samples.SENTENCE) } } }

    private fun model(): AppViewModel {
        val activity = screen.wait("la schermata") { screen.activity }
        lateinit var model: AppViewModel
        screen.instrumentation.runOnMainSync { model = ViewModelProvider(activity)[AppViewModel::class.java] }
        return model
    }

    private companion object {
        const val OTHER = "com.android.settings"
    }
}
