package net.maxeo.casadoc.edit

import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.FileKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NewFileTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun extensions() {
        fun check(kind: NewFile, typed: String, expected: String) = assertEquals(expected, kind.fileName(typed))
        check(NewFile.TEXT, "nota", "nota.txt")
        check(NewFile.TEXT, " nota. ", "nota.txt")
        check(NewFile.TEXT, "versione 2.1", "versione 2.1.txt")
        check(NewFile.TEXT, "foto.jpg", "foto.jpg.txt")
        for (x in listOf("a.txt", "a.json", "a.html", "a.csv", "a.kt", "A.JSON", "a.ts", "a.svg", ".gitignore")) check(NewFile.TEXT, x, x)
        check(NewFile.MARKDOWN, "lista", "lista.md")
        check(NewFile.MARKDOWN, "lista.markdown", "lista.markdown")
        check(NewFile.MARKDOWN, "lista.txt", "lista.txt.md")
        check(NewFile.TABLE, "spese", "spese.csv")
        check(NewFile.TABLE, "spese.tsv", "spese.tsv")
        check(NewFile.TABLE, "spese.txt", "spese.txt.csv")
        check(NewFile.NOTES, "v. 1", "v. 1")
    }

    @Test fun nameAskedFirst() = assertEquals(listOf(NewFile.NOTES, NewFile.TEXT, NewFile.MARKDOWN, NewFile.TABLE, NewFile.PDF), NewFile.entries.filter { it.asksName })

    @Test fun whatCanBeEdited() {
        for (x in listOf("a.txt", "a.md", "a.json", "a.xml", "a.csv", "a.kt", "a.html", "a.svg", "a.ts", "LEGGIMI")) assertTrue(x, TextFiles.canEdit(x, "", FileKind.PAGE))
        for (x in listOf("a.docx", "a.xlsx", "a.epub", "a.db", "a.eml", "a.svgz", "a.emf", "a.mht", "a.stl")) assertFalse(x, TextFiles.canEdit(x, "", FileKind.PAGE))
        // un .txt che dentro è binario
        assertFalse(TextFiles.canEdit("a.txt", "", FileKind.OTHER))
        assertTrue(TextFiles.isTable("a.tsv"))
        assertFalse(TextFiles.isCode("a.md"))
        assertTrue(TextFiles.isCode("a.json"))
    }

    @Test fun takenNamesAreNeverOverwritten() {
        val file = SafeFile.create(temp.root, "nota.txt")
        assertEquals(0L, file.length())
        file.writeText("mio")
        assertEquals("C'è già «nota.txt».", assertThrows(FileProblem::class.java) { SafeFile.create(temp.root, "nota.txt") }.message)
        assertEquals("mio", file.readText())
        temp.newFolder("cartella.txt")
        assertThrows(FileProblem::class.java) { SafeFile.create(temp.root, "cartella.txt") }
        assertThrows(FileProblem::class.java) { SafeFile.create(temp.root, "a/b.txt") }
    }

    @Test fun changedFilesAreNotOverwritten() {
        val file = temp.newFile("a.txt").apply { writeText("prima") }
        val digest = SafeFile.digest("prima".toByteArray())
        assertTrue(SafeFile.replace(file, "dopo".toByteArray(), digest))
        assertEquals("dopo", file.readText())
        // intanto è diventato un altro
        assertFalse(SafeFile.replace(file, "perso".toByteArray(), digest))
        assertEquals("dopo", file.readText())
        assertTrue(SafeFile.replace(file, "voluto".toByteArray(), null))
        assertEquals("voluto", file.readText())
        // o non c'è più
        file.delete()
        assertFalse(SafeFile.replace(file, "x".toByteArray(), SafeFile.digest("voluto".toByteArray())))
        assertFalse(file.exists())
        assertTrue(SafeFile.replace(file, "rifatto".toByteArray(), null))
        assertEquals(listOf("a.txt"), temp.root.list()!!.toList())
        assertThrows(FileProblem::class.java) { SafeFile.replace(File(temp.root, "manca/a.txt"), ByteArray(0), null) }
    }

    @Test fun draftsComeBack() {
        val file = File(temp.root, "draft/draft.txt")
        assertNull(Draft.read(file))
        val targets = listOf(EditTarget.Phone("/storage/a \"b\".csv"), EditTarget.Attachment("d", "i"), EditTarget.LibraryFile("l"), EditTarget.Shared("content://x/1", "/cache/a.txt"),
            EditTarget.Remote("c", "/f", RemoteEntry("/f/a.csv", "a.csv", false, 12, 34, "v1"), "/cache/a.csv"))
        for (t in targets) {
            val text = "riga\r\nàè😀\n\n"
            Draft(t, "a.csv", "text/csv", "123", TextEncoding(Charsets.UTF_16LE, true), ';', true, text).write(file)
            val d = Draft.read(file)!!
            assertEquals(t, d.target)
            assertEquals(text, d.text)
            assertEquals(TextEncoding(Charsets.UTF_16LE, true), d.encoding)
            assertEquals(listOf("a.csv", "text/csv", "123", ';', true), listOf(d.name, d.type, d.digest, d.separator, d.dirty))
        }
        file.writeText("rovinata")
        assertNull(Draft.read(file))
    }
}
