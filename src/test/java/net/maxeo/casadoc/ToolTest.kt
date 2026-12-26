package net.maxeo.casadoc

import net.maxeo.casadoc.Tool.*
import org.junit.Assert.*
import org.junit.Test

class ToolTest {
    @Test fun recentiUniciInOrdineDiUso() {
        assertTrue(Tool.recent("").isEmpty())
        assertEquals(listOf(READ, SCAN, FILL, MERGE, CLEAN),
            Tool.recent("SCAN,FILL,READ,SCAN,IGNOTO,MERGE,CLEAN,OCR", READ))
        assertEquals(listOf(SCAN, READ), Tool.recent("SCAN,READ"))
    }

    @Test fun leVecchieVociDiConvertiNeDannoUnaSola() {
        assertEquals(listOf(CONVERT, FILL, SCAN), Tool.recent("PHOTOS,FILL,OTHER,SCAN,VIDEO,DOCUMENTS,AUDIO"))
        assertEquals(listOf(CONVERT, SCAN), Tool.recent("SCAN,AUDIO", CONVERT))
    }

    @Test fun soloFileAdatti() {
        for (tool in listOf(FILL, MERGE, SPLIT, COMPRESS, PASSWORD)) {
            assertTrue(tool.accepts("A.PDF") { false })
            assertFalse(tool.accepts("a.docx") { true })
        }
        for (tool in listOf(PHOTO_PDF, RETOUCH, OCR)) {
            assertTrue(tool.accepts("a.jpg") { false })
            assertFalse(tool.accepts("a.mp4") { true })
        }
        assertTrue(TRIM.accepts("a.mp4") { false })
        assertFalse(TRIM.accepts("a.jpg") { true })
        for (tool in listOf(READ, EXPORT)) {
            assertTrue(tool.accepts("a.pdf") { false })
            assertTrue(tool.accepts("a.txt") { false })
            assertFalse(tool.accepts("a.mp3") { true })
        }
        assertEquals(listOf(PHOTO_PDF, CONVERT, MERGE), Tool.entries.filter { it.multiple })
    }

    @Test fun siConverteOgniTipoCheSiPuo() {
        for (name in listOf("a.jpg", "a.docx", "a.mp3", "a.mp4", "a.zip", "a.xyz")) {
            assertTrue(CONVERT.accepts(name) { true })
            assertFalse(CONVERT.accepts(name) { false })
        }
        assertTrue(AUDIO.accepts("a.mp3") { true })
        assertFalse(AUDIO.accepts("a.mp4") { true })
    }
}
