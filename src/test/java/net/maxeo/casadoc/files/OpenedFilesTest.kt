package net.maxeo.casadoc.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OpenedFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val store by lazy { File(temp.root, "opened.json") }
    private fun phone(name: String) = OpenedFile.OnPhone("/storage/emulated/0/$name")

    @Test fun theLastOneFirstAndOnlyOnce() {
        val list = OpenedFiles(store)
        for (x in listOf(phone("a"), OpenedFile.InLibrary("b"), OpenedFile.Shared("content://x/1", "c.pdf"), phone("a"))) list.add(x)
        val expected = listOf(phone("a"), OpenedFile.Shared("content://x/1", "c.pdf"), OpenedFile.InLibrary("b"))
        assertEquals(expected, list.all())
        assertEquals("riletto dal disco", expected, OpenedFiles(store).all())
        // lo stesso indirizzo con un nome nuovo è lo stesso file
        list.add(OpenedFile.Shared("content://x/1", "d.pdf"))
        assertEquals(3, list.all().size)
    }

    @Test fun theOldestLeaves() {
        val list = OpenedFiles(store)
        repeat(OpenedFiles.MAX) { assertTrue(list.add(phone("$it")).isEmpty()) }
        assertEquals(listOf(phone("0")), list.add(phone("nuovo")))
        assertEquals(OpenedFiles.MAX, OpenedFiles(store).all().size)
    }

    @Test fun removingLeavesNothingBehind() {
        val list = OpenedFiles(store)
        list.add(phone("segreto"))
        list.add(phone("altro"))
        assertEquals(listOf(phone("segreto")), list.remove { it == phone("segreto") })
        assertFalse(store.readText().contains("segreto"))
        list.remove { true }
        assertTrue(temp.root.list()!!.isEmpty())
    }

    @Test fun brokenFilesAreEmptyLists() {
        for (text in listOf("", "boh", "{}", "[1, {\"altro\": \"x\"}]")) {
            store.writeText(text)
            assertEquals(text, emptyList<OpenedFile>(), OpenedFiles(store).all())
        }
        store.writeText("[{\"path\": \"/a\"}, {\"nuovo\": 1}, {\"document\": \"b\"}]")
        assertEquals(listOf(OpenedFile.OnPhone("/a"), OpenedFile.InLibrary("b")), OpenedFiles(store).all())
    }
}
