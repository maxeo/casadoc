package net.maxeo.casadoc

import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.audio.SpeechExport
import net.maxeo.casadoc.audio.SpeechReader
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

    /** Lo stesso per la voce e per chi la salva in un file: hanno stati che le schermate leggono. */
    @Test fun theVoiceIsThereBeforeAnyScreen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CasadocApp
        val composing = Snapshot.takeSnapshot()
        try {
            // come le copie di sicurezza, che leggono i segnalibri da un altro thread
            var speech: SpeechReader? = null
            var export: SpeechExport? = null
            thread { speech = app.speech; export = app.speechExport }.join()
            composing.enter {
                speech!!.paragraphs
                export!!.outcome
            }
        } finally {
            composing.dispose()
        }
    }
}
