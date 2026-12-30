package net.maxeo.casadoc.smoke

import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Test
import org.junit.runner.RunWith

/** Un PDF ingrandito col doppio tocco resta al suo posto, coi riquadri sopra la pagina. */
@RunWith(AndroidJUnit4::class)
class PdfZoomTest : SmokeBase() {
    @Test fun doppioTocco() {
        val title = document("pdf", Samples::pdf)
        open(title, Samples.PINK)
        // nel visore il nome è senza estensione
        val name = screen.text(R.string.pdf_page_named, 1, title.removeSuffix(".pdf"))
        fun height() = screen.seen(name)?.let { node -> Rect().also(node::getBoundsInScreen).height() }
        drawn("la pagina", Samples.PINK)
        val whole = screen.wait("la pagina") { height() }
        // il margine bianco del foglio, a sinistra: ingrandendo esce dallo schermo
        fun margin() = screen.seen(name)?.let { node -> Rect().also(node::getBoundsInScreen) }?.let { r -> screen.picture().getPixel(r.left + 8, r.centerY()) == Color.WHITE } == true
        screen.doubleTap(name)
        // ingrandita prende più schermo di prima
        screen.wait("la pagina ancora lì, ingrandita") { true.takeIf { (height() ?: 0) > whole && screen.share(Samples.PINK) > SEEN && !margin() } }
        screen.doubleTap(name)
        // aperto un pieghevole la pagina è più alta dello schermo, e tornando può essere scorsa di poco: allora parla il margine
        screen.wait("di nuovo intera") { true.takeIf { height()?.let { it <= whole } == true || margin() } }
    }
}
