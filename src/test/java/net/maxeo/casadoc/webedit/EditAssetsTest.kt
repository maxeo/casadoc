package net.maxeo.casadoc.webedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** I file delle pagine degli editor: un elenco chiuso, e nessuno che metta in pagina del testo come HTML. */
class EditAssetsTest {
    private val folder = File("src/main/assets/web-access/edit")
    private val files = folder.listFiles().orEmpty().associate { "/edit/${it.name}" to it.readText() }

    @Test fun everyFileIsListed() = assertEquals(files.keys.sorted(), EDIT_ASSETS.keys.sorted())

    @Test fun eachAsksOnlyForWhatIsThere() {
        for ((path, text) in files) for (m in Regex("""from '([^']+)'|import '([^']+)'|(?:src|href)="([^"]+)"""").findAll(text)) {
            val to = m.groupValues.drop(1).first { it.isNotEmpty() }
            val asked = if (to.startsWith("./")) "/edit/${to.drop(2)}" else to
            assertTrue("$path: $to", asked in files || File("src/main/assets/web-access$asked").isFile)
        }
    }

    @Test fun nothingFromOutsideBecomesMarkup() {
        for ((path, text) in files) {
            assertFalse(path, Regex("innerHTML|outerHTML|insertAdjacentHTML|document\\.write|\\beval\\(|new Function|blob:|https?:(?!//www\\.w3\\.org/2000/svg)").containsMatchIn(text))
            if (path.endsWith(".html")) assertFalse(path, Regex("<script(?![^>]* src=)|<style|style=| on\\w+=").containsMatchIn(text))
        }
    }
}
