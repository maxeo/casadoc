package net.maxeo.casadoc.smoke

import android.view.accessibility.AccessibilityEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** «Condividi» su una cartella di un archivio coi file oltre quelli che si mostrano dice che può mancare qualcosa, come «Estrai». */
@RunWith(AndroidJUnit4::class)
class ArchiveShareTest : SmokeBase() {
    @Test fun unaCartellaDiUnElencoTagliatoAvvisa() {
        val title = document("zip") { file ->
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                fun add(name: String) { zip.putNextEntry(ZipEntry(name)); zip.closeEntry() }
                add("dentro/primo.txt")
                // uno in più di quanti se ne mostrano
                for (i in 0 until 300_000) add("$i")
            }
            file
        }
        val said = CopyOnWriteArrayList<String>()
        screen.instrumentation.uiAutomation.setOnAccessibilityEventListener { e ->
            if (e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) said += e.text.joinToString()
        }
        try {
            open(title)
            screen.wait("l'avviso dell'elenco tagliato", 180) { screen.seen(screen.text(R.string.archive_truncated)) }
            screen.press("dentro", long = true)
            screen.press(R.string.common_share)
            val wanted = screen.text(R.string.archive_shared_partly)
            screen.wait("«$wanted»") { true.takeIf { said.any { wanted in it } } }
            screen.back()
        } finally {
            screen.instrumentation.uiAutomation.setOnAccessibilityEventListener(null)
        }
    }
}
