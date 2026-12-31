package net.maxeo.casadoc.smoke

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** In una pagina di un PDF una parola si sceglie tenendo premuto, si allunga con le maniglie e si copia. Le schermate restano in `files/panel-out`. */
@RunWith(AndroidJUnit4::class)
class PdfSelectTest : SmokeBase() {
    private fun box(node: () -> android.view.accessibility.AccessibilityNodeInfo) = Rect().also { node().getBoundsInScreen(it) }
    private fun shot(name: String) = File(app.filesDir, "panel-out").apply { mkdirs() }.let { File(it, "$name.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun copied(): String {
        screen.press(R.string.common_copy)
        screen.gone(screen.text(R.string.pdf_selection_end))
        var text = ""
        screen.instrumentation.runOnMainSync { text = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString() }
        return text
    }

    private fun select(down: Boolean) {
        val before = app.settings.pdfDown
        screen.instrumentation.runOnMainSync { app.settings.pdfDown(down) }
        try {
            val title = document("pdf", if (down) " a" else " b") { Samples.words(it, listOf("Faro bianco sul mare", "Seconda pagina")) }
            screen.launch()
            screen.reach(title)
            screen.press(title)
            val name = screen.text(R.string.pdf_page_named, 1, title.removeSuffix(".pdf"))
            val page = box { screen.find(name) }
            // la scritta comincia a 40 punti da sinistra e sta a 200 dall'alto, su un foglio di 595 × 842. Di lato la pagina è al centro del visore
            val scale = minOf(page.width() / 595f, page.height() / 842f)
            val left = page.exactCenterX() - 595 * scale / 2
            val top = page.exactCenterY() - 842 * scale / 2
            val (x, y) = (left + 60 * scale).toInt() to (top + 194 * scale).toInt()
            screen.shell("input swipe $x $y $x $y 900")
            screen.find(R.string.pdf_selection_end)
            shot(if (down) "pdf-parola" else "pdf-parola-lato")
            assertEquals("Faro", copied())

            screen.shell("input swipe $x $y $x $y 900")
            val end = box { screen.find(R.string.pdf_selection_end) }
            screen.shell("input swipe ${end.centerX() + 12} ${end.top + 24} ${(left + 560 * scale).toInt()} ${end.top + 24} 900")
            screen.wait("la maniglia in fondo alla riga") { true.takeIf { box { screen.find(R.string.pdf_selection_end) }.centerX() > end.centerX() + 60 } }
            shot(if (down) "pdf-riga" else "pdf-riga-lato")
            assertEquals("Faro bianco sul mare", copied())

            // un tocco altrove la toglie
            screen.shell("input swipe $x $y $x $y 900")
            screen.find(R.string.pdf_selection_end)
            screen.shell("input tap ${page.centerX()} ${(top + 500 * scale).toInt()}")
            screen.gone(screen.text(R.string.pdf_selection_end))
            assertNull(screen.seen(screen.text(R.string.files_select_all)))

            // la voce parte da dove si è scelto: scorrendo, dalla seconda pagina, che comincia sotto la prima
            // l'avviso copre la seconda pagina, e la farebbe sembrare più in basso
            screen.gone(screen.text(R.string.audio_text_copied))
            var from = 0
            var line = y
            if (down) {
                screen.shell("input tap ${page.centerX()} ${(top + 500 * scale).toInt()}")
                screen.gone(screen.text(R.string.pdf_pages))
                from = 1
                line = box { screen.find(screen.text(R.string.pdf_page_named, 2, title.removeSuffix(".pdf"))) }.top + (194 * scale).toInt()
            }
            screen.shell("input swipe $x $line $x $line 900")
            val menu = box { screen.find(R.string.common_copy) }
            assertTrue("accanto al testo: $menu, $line", kotlin.math.abs(menu.centerY() - line) < 130 * app.resources.displayMetrics.density)
            screen.press(R.string.viewer_read_aloud)
            screen.gone(screen.text(R.string.pdf_selection_end))
            val speech = app.speech
            screen.wait("la voce sulla pagina ${from + 1}") {
                true.takeIf { speech.state.value.title.startsWith(title.removeSuffix(".pdf")) && speech.started && speech.paragraphs?.getOrNull(speech.paragraph)?.page == from }
            }
            // i comandi della voce arrivano un attimo dopo
            Thread.sleep(2500)
            shot(if (down) "pdf-voce" else "pdf-voce-lato")
        } finally {
            screen.instrumentation.runOnMainSync { app.settings.pdfDown(before) }
        }
    }

    @Test fun scorrendo() = select(true)
    @Test fun sfogliando() = select(false)
}
