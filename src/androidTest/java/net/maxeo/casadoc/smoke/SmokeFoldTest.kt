package net.maxeo.casadoc.smoke

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Un pieghevole chiuso e riaperto con l'app davanti. L'emulatore non ha la cerniera: si cambia la misura dello schermo, che per l'app è la
 * stessa cosa. Gira solo con `-e folded 1080x2092`, la misura da chiuso; quella da aperto è lo schermo com'è.
 */
@RunWith(AndroidJUnit4::class)
class SmokeFoldTest : SmokeBase() {
    @Test fun chiusoERiapertoColDocumentoDavanti() {
        val folded = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("folded")
        assumeTrue("serve -e folded LARGHEZZAxALTEZZA", folded != null)
        val before = screen.shell("wm size").lines().firstOrNull { it.startsWith("Override") }?.substringAfter(": ")
        fun width() = screen.activity?.resources?.configuration?.screenWidthDp ?: 0
        val title = document("pdf", Samples::pdf)
        open(title, Samples.PINK)
        drawn("la pagina", Samples.PINK)
        val open = width()
        try {
            screen.shell("wm size $folded")
            screen.wait("lo schermo piccolo") { true.takeIf { width() in 1 until open } }
            drawn("la pagina da chiuso", Samples.PINK)
            screen.shell("wm size ${before ?: "reset"}")
            screen.wait("lo schermo grande") { true.takeIf { width() == open } }
            drawn("la pagina da riaperto", Samples.PINK)
            screen.press(R.string.common_back)
            screen.reach(title)
        } finally {
            screen.shell("wm size ${before ?: "reset"}")
        }
    }
}
