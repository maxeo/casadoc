package net.maxeo.casadoc.smoke

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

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
        val colored = screen.share(Samples.PINK)
        screen.doubleTap(name)
        // ingrandita prende più schermo di prima
        screen.wait("la pagina ancora lì, ingrandita") { true.takeIf { (height() ?: 0) > whole && screen.share(Samples.PINK) > SEEN } }
        screen.doubleTap(name)
        // aperto un pieghevole la pagina è più alta dello schermo, e tornando può essere scorsa di poco: allora parla quanto rosa si vede
        screen.wait("di nuovo intera") { true.takeIf { height()?.let { it <= whole } == true || abs(screen.share(Samples.PINK) - colored) < .03f } }
    }
}
