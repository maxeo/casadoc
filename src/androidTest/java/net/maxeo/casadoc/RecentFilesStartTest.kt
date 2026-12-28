package net.maxeo.casadoc

import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.concurrent.thread

/**
 * All'avvio la schermata si compone mentre un altro thread segna il file aperto fra i recenti: l'elenco deve esserci già da prima, se no
 * chi compone legge uno stato nato dopo la sua istantanea e l'app si chiude.
 */
@RunWith(AndroidJUnit4::class)
class RecentFilesStartTest {
    @Test fun theListIsThereBeforeAnyScreen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CasadocApp
        // come la composizione: un'istantanea presa prima
        val composing = Snapshot.takeSnapshot()
        try {
            var recents: RecentFiles? = null
            thread { recents = app.recents }.join()
            composing.enter { recents!!.shown(emptyList()) { true } }
        } finally {
            composing.dispose()
        }
    }
}
