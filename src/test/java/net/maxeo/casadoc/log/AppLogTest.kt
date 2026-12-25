package net.maxeo.casadoc.log

import net.maxeo.casadoc.ui.developer.Taps
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val entry = Entry(1, Level.ERROR, "Audio", LogEvent.AUDIO_READ, "prima\nseconda")

    @Test fun conservaSoloDueFile() {
        val files = LogFiles(folder.root, entry.encode().length + 1)
        for (i in 1L..4L) files.append(entry.copy(time = i))
        assertEquals(listOf(entry.copy(time = 4), entry.copy(time = 3)), files.read())
        files.clear()
        assertTrue(files.read().isEmpty())
    }

    @Test fun ignoraRigheRovinate() {
        val files = LogFiles(folder.root)
        files.append(entry)
        folder.root.resolve("current").appendText("incompleta\n1\tXXX\ta\tb\tc\n")
        assertEquals(listOf(entry), files.read())
    }

    @Test fun filtraAncheLeChiusure() {
        assertTrue(entry.matches(null, "audio"))
        assertTrue(entry.copy(level = Level.CRASH).matches(Level.ERROR, "SECONDA"))
        assertFalse(entry.matches(Level.WARNING, ""))
        assertFalse(entry.matches(null, "video"))
    }

    @Test fun setteTocchiInUnMinuto() {
        val taps = Taps()
        assertEquals(6, taps.remaining(0))
        assertEquals(5, taps.remaining(1000))
        assertEquals(5, taps.remaining(60000))
        assertEquals(listOf(4, 3, 2, 1, 0, 6), (1..6).map { taps.remaining(60000L + it) })
    }

    @Test fun escludeMessaggiAncheAnnidati() {
        val secret = "/private/documento.pdf"
        val error = IllegalStateException(secret, IllegalArgumentException(secret))
        error.addSuppressed(UnsupportedOperationException(secret))
        val trace = safeTrace(error)
        assertFalse(trace.contains(secret))
        assertTrue(trace.contains("IllegalArgumentException"))
        assertTrue(trace.contains("UnsupportedOperationException"))
        assertTrue(trace.contains("escludeMessaggi"))
    }
}
