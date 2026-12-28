package net.maxeo.casadoc.smoke

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Col tema chiaro l'ora e le icone di sistema si leggono anche sulle schermate chiare che si aprono sopra una scura, e tornando indietro. */
@RunWith(AndroidJUnit4::class)
class SystemIconsTest : SmokeBase() {
    @Before fun lightTheme() {
        assumeTrue("solo col tema chiaro", app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES)
    }

    /** Aspetta che le icone siano [dark], cioè per uno sfondo chiaro, e tiene la schermata fra i file dell'app. */
    private fun icons(what: String, dark: Boolean) {
        android.os.SystemClock.sleep(700)
        File(app.getExternalFilesDir(null), "icons").apply { mkdirs() }.let { File(it, "$what.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
        screen.wait("$what con le icone ${if (dark) "scure" else "chiare"}", 5) {
            val window = screen.activity?.window ?: return@wait null
            var now = !dark
            screen.instrumentation.runOnMainSync { now = WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars }
            true.takeIf { now == dark }
        }
    }

    private fun model(): AppViewModel {
        lateinit var model: AppViewModel
        val activity = screen.wait("l'app davanti") { screen.activity }
        screen.instrumentation.runOnMainSync { model = ViewModelProvider(activity)[AppViewModel::class.java] }
        return model
    }

    @Test fun saveAsOverTheAdvancedEditor() {
        open(document("jpg", Samples::photo), Samples.GREEN)
        drawn("la foto", Samples.GREEN)
        try {
            screen.press(R.string.common_more)
            screen.press(R.string.retouch_photo)
            screen.press(R.string.photoedit_advanced)
            screen.find(R.string.photoedit_layers)
            icons("editor", dark = false)
            screen.press(R.string.common_save)
            screen.reach(screen.text(R.string.photoedit_finished))
            icons("salva-come", dark = true)
            screen.back()
            screen.gone(screen.text(R.string.photoedit_finished))
            icons("editor-dopo", dark = false)
        } finally {
            model().let { m -> screen.instrumentation.runOnMainSync { m.photoEditor.close() } }
        }
    }

    @Test fun guideOverTheVideoCut() {
        open(document("mp4", Samples::video), Samples.BLUE)
        drawn("il video", Samples.BLUE)
        screen.press(R.string.common_more)
        screen.press(R.string.retouch_video)
        screen.find(R.string.retouch_video_title)
        icons("taglio", dark = false)
        screen.press(R.string.guides_how)
        screen.gone(screen.text(R.string.retouch_video_title))
        icons("guida", dark = true)
        screen.back()
        screen.find(R.string.retouch_video_title)
        icons("taglio-dopo", dark = false)
    }

    @Test fun archiveOverAnEmail() {
        val title = document("eml") { f -> f.also { it.writeText("From: a@example.org\r\nSubject: Prova\r\n\r\nciao\r\n") } }
        open(title)
        screen.wait("il messaggio") { true.takeIf { screen.contains("ciao") } }
        icons("email", dark = false)
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { it.putNextEntry(ZipEntry("$tag.txt")); it.write(1) } }.toByteArray()
        model().let { m -> screen.instrumentation.runOnMainSync { m.openInner("allegato.zip") { it.writeBytes(zip) } } }
        screen.find("$tag.txt")
        icons("archivio", dark = true)
        screen.back()
        screen.gone("$tag.txt")
        icons("email-dopo", dark = false)
    }
}
