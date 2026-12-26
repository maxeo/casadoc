package net.maxeo.casadoc.convert

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ConvertGroupsTest {
    private fun groups(vararg names: String) = ConvertGroups.of(names.map(::File)).map { g -> g.map { it.name } }

    @Test fun byKindThenByExtension() {
        assertEquals(listOf(listOf("a.jpg", "c.png"), listOf("b.mp3"), listOf("d.zip")), groups("a.jpg", "b.mp3", "c.png", "d.zip"))
        // dello stesso genere ma senza un formato in comune
        assertEquals(listOf(listOf("a.docx", "c.DOCX"), listOf("b.pdf")), groups("a.docx", "b.pdf", "c.DOCX"))
        assertEquals(1, groups("a.jpg", "b.jpg").size)
    }
}
