package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Anche le versioni beta» c'è solo con gli avvisi accesi, e mai se l'app viene dal Play Store (si prova installandola con `-i com.android.vending`). */
@RunWith(AndroidJUnit4::class)
class BetaChannelTest : SmokeBase() {
    @Test fun soloFuoriDalPlayStore() {
        val settings = app.settings
        val (on, beta) = settings.updates to settings.updateBeta
        fun set(on: Boolean, beta: Boolean) = screen.instrumentation.runOnMainSync {
            app.updates.beta(beta)
            app.updates.turn(on)
        }
        set(on = true, beta = false)
        try {
            screen.launch()
            screen.press(R.string.common_settings)
            screen.press(R.string.update_title)
            screen.find(R.string.update_check)
            if (app.updates.betas) {
                screen.press(R.string.update_beta)
                screen.wait("le beta accese") { true.takeIf { settings.updateBeta } }
                screen.press(R.string.update_beta)
                screen.wait("le beta spente") { true.takeIf { !settings.updateBeta } }
            } else assertNull(screen.seen(screen.text(R.string.update_beta)))
            File(app.filesDir, "panel-out").apply { mkdirs() }.let { File(it, "beta-${app.updates.betas}.png") }.outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(app.updates.betas, screen.seen(screen.text(R.string.update_beta)) != null)
            screen.press(R.string.update_check)
            screen.wait("gli avvisi spenti") { true.takeIf { !settings.updates } }
            screen.gone(screen.text(R.string.update_beta))
            assertFalse(settings.updateBeta)
        } finally {
            set(on, beta)
        }
    }
}
