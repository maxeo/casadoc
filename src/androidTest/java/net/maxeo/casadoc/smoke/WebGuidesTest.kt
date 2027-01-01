package net.maxeo.casadoc.smoke

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.ui.guides.Guides
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Le guide su «Dal computer» e sul taglio degli audio: arrivano in fondo nella WebView vera, e «Come si fa» le apre; l'informativa dice del computer. */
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

    /** La guida va avanti da sola: si guarda ogni passo mentre passa, finché arriva in fondo. */
    private fun watch(id: String, steps: Int) {
        val start = (1..steps).associateBy { screen.text(R.string.guides_step, it, steps) }
        val seen = sortedSetOf<Int>()
        screen.wait("la fine di $id", 120) {
            val step = start.entries.firstOrNull { it.value !in seen && screen.seen(it.key) != null }?.value
            if (step != null) {
                seen += step
                SystemClock.sleep(900)
                keep("$id-$step")
            }
            screen.seen(screen.text(R.string.guides_replay))
        }
        assertEquals(id, (1..steps).toSet(), seen)
        keep("$id-fine")
    }

    @Test fun everyNewGuideToTheEnd() {
        val model = launch()
        for ((id, steps) in listOf("computer" to 8, "otherphone" to 7, "webphoto" to 6, "webvideo" to 8, "cutaudio" to 8)) {
            screen.instrumentation.runOnMainSync { model.guides.show(Guides.of(id)!!) }
            watch(id, steps)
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

    @Test fun howToWhileCuttingAnAudio() {
        val sound = File(app.cacheDir, "$tag.wav")
        // dieci secondi di silenzio
        sound.writeBytes(ByteBuffer.allocate(44 + 160_000).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + 160_000).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(160_000)
        }.array())
        try {
            val model = launch()
            screen.instrumentation.runOnMainSync { model.soundEditor.open(RetouchTarget(sound, model.itemOf(sound), null, app.cacheDir)) }
            screen.find(R.string.guides_how)
            keep("taglia-audio")
            screen.press(R.string.guides_how)
            screen.find(screen.text(R.string.guides_step, 1, 8))
            assertEquals("cutaudio", model.guides.guide?.id)
            screen.back()
            screen.find(R.string.guides_how)
            screen.instrumentation.runOnMainSync { model.soundEditor.close() }
        } finally {
            sound.delete()
        }
    }

    @Test fun privacyTellsAboutTheComputer() {
        val model = launch()
        screen.instrumentation.runOnMainSync { model.settingsOpen = true }
        screen.press(R.string.settings_privacy)
        val titles = screen.activity!!.resources.openRawResource(R.raw.privacy).bufferedReader().use { it.readLines() }.filter { it.startsWith("## ") }.map { it.drop(3) }
        screen.find(titles.first())
        keep("informativa-1")
        // si scende fino al titolo dopo, guardando tutto il capitolo
        screen.reach(titles[3])
        keep("informativa-2")
        screen.reach(titles[4])
        keep("informativa-3")
        screen.instrumentation.runOnMainSync { model.settingsOpen = false }
    }
}
