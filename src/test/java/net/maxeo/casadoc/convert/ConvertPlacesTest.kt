package net.maxeo.casadoc.convert

import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.LibraryFolder
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ConvertPlacesTest {
    private val cache = File("/data/user/0/app/cache")

    @Test fun soloAperto() {
        assertTrue(ConvertRun.passing(cache, File(cache, "shared/1/a.docx")))
        assertFalse(ConvertRun.passing(cache, File("/storage/emulated/0/Download/a.docx")))
        assertFalse(ConvertRun.passing(cache, File("/data/user/0/app/cache2/a.docx")))
    }

    @Test fun postoInDocumenti() {
        val tree = FolderTree(listOf(LibraryFolder("a", "Ricette", null), LibraryFolder("b", "Dolci", "a")))
        assertEquals("Documenti", tree.path(null, "Documenti"))
        assertEquals("Documenti/Ricette/Dolci", tree.path("b", "Documenti"))
        // di una cartella che non si vede, perché bloccata, non si dice il nome
        assertEquals("Documenti", tree.path("c", "Documenti"))
        assertEquals("CasaDoc/Ricette", tree.path("a"))
    }
}
