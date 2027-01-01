package net.maxeo.casadoc.smoke

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.guides.Guides
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Le guide su «Dal computer» e sul taglio degli audio: arrivano in fondo nella WebView vera, e «Come si fa» le apre. */
@RunWith(AndroidJUnit4::class)
class WebGuidesTest : SmokeBase() {
    private fun launch(): AppViewModel {
        lateinit var model: AppViewModel
        val activity = screen.launch()
        screen.instrumentation.runOnMainSync { model = ViewModelProvider(activity)[AppViewModel::class.java] }
        return model
    }

    /** Tiene la schermata fra i file dell'app, col nome della lingua e del tema. */
    private fun keep(what: String) {
        val c = screen.activity!!.resources.configuration
        val look = if (c.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) "scuro" else "chiaro"
        File(app.getExternalFilesDir(null), "guides").apply { mkdirs() }.let { File(it, "$what-${c.locales[0].language}-$look.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyNewGuideToTheEnd() {
        val model = launch()
        for ((id, steps) in listOf("computer" to 8, "otherphone" to 7, "webphoto" to 6, "webvideo" to 8, "cutaudio" to 8)) {
            screen.instrumentation.runOnMainSync { model.guides.show(Guides.of(id)!!) }
            screen.find(screen.text(R.string.guides_step, 1, steps))
            for (n in 2..steps) {
                screen.press(R.string.guides_next)
                screen.find(screen.text(R.string.guides_step, n, steps))
                if (n == 4) {
                    SystemClock.sleep(1700)
                    keep("$id-$n")
                }
            }
            screen.press(R.string.guides_next)
            screen.find(R.string.guides_replay)
            keep("$id-fine")
            screen.instrumentation.runOnMainSync { model.guides.close() }
        }
    }

    @Test fun howToFromItsScreen() {
        val model = launch()
        screen.instrumentation.runOnMainSync { model.webOpen = true }
        screen.find(R.string.web_about)
        screen.press(R.string.guides_how)
        screen.find(R.string.guide_otherphone)
        keep("come-si-fa")
        screen.press(R.string.guide_webphoto)
        screen.find(screen.text(R.string.guides_step, 1, 6))
        assertEquals("webphoto", model.guides.guide?.id)
        screen.back()
        screen.find(R.string.web_about)
        screen.instrumentation.runOnMainSync { model.webOpen = false }
    }
}
