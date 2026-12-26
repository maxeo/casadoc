package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Una voce di cui il servizio non dice la misura (un documento Google) non pesa «0 byte»; un file vuoto sì. */
class UnknownSizeTest {
    private fun entry(name: String, size: Long, folder: Boolean = false) = FileEntry(File("/remote/c/$name"), folder, size, 0)

    private val empty = entry("vuoto.txt", 0)
    private val google = entry("Documento", FileEntry.UNKNOWN)
    private val big = entry("grande.pdf", 5000)

    @Test fun anEmptyFileSaysZeroAndAnUnknownOneSaysNothing() {
        assertEquals(0L, shownSize(empty))
        assertNull(shownSize(google))
        assertEquals(5000L, shownSize(big))
        // una cartella non misurata non dice niente
        assertNull(shownSize(entry("Cartella", 0, folder = true)))
        assertNull(shownSize(entry("Cartella", FileEntry.UNKNOWN, folder = true)))
    }

    @Test fun theTotalIsNotASureZero() {
        assertEquals(5000L, totalSize(listOf(empty, big)))
        assertNull(totalSize(listOf(empty, big, google)))
    }

    @Test fun byWeightTheUnknownGoLast() {
        val all = listOf(google, big, empty)
        assertEquals(listOf(empty, big, google), FileList.sort(all, SortOrder(SortBy.SIZE, false, true)))
        assertEquals(listOf(big, empty, google), FileList.sort(all, SortOrder(SortBy.SIZE, true, true)))
    }
}
