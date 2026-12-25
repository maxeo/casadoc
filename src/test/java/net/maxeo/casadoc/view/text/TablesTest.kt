package net.maxeo.casadoc.view.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Log, sottotitoli, scalette. */
class TablesTest {
    @Test fun logLines() {
        fun check(line: String, stamp: String?, level: String, message: String) = LogLine.of(line).let { assertEquals(listOf(stamp, level, message), listOf(it.stamp, it.level, it.message)) }
        check("2026-08-20 17:40:58.128 [ERROR] Testo", "2026-08-20 17:40:58.128", "ERROR", "Testo")
        check("2026-08-20T17:40:58,1Z WARNING: Testo", "2026-08-20T17:40:58,1Z", "WARN", "Testo")
        check("2026-08-20 17:40:58 [main] INFO a.b - Testo", "2026-08-20 17:40:58", "INFO", "[main] INFO a.b - Testo")
        check("08-20 17:40:58.128  123  456 E Tag: Testo", "08-20 17:40:58.128", "ERROR", "Tag: Testo")
        check("Aug 20 17:40:58 casa sshd[1]: Testo", "Aug 20 17:40:58", "", "casa sshd[1]: Testo")
        check("ERROR: Testo", null, "ERROR", "Testo")
        check("    at a.b.ERROR(x)", null, "", "    at a.b.ERROR(x)")
    }

    private val log = "2026-01-01 10:00:00 [INFO] Avvio {\"chiave\":\"valore\",\"numero\":12345}\n2026-01-01 10:00:01 [ERROR] Rotto\n" + (1..9).joinToString("") { "   at riga$it\n" } + "2026-01-01 10:00:02 [WARN] Attento\n"

    @Test fun logFoldsStacksAndJson() = withText("a.log", log) {
        val html = it.html(0)
        assertTrue(html.contains("<summary>JSON</summary>") && html.contains("altre 8 righe"))
        assertEquals(3, Regex("class=\"r ").findAll(html).count())
        val errors = String(it.resource("error")!!.bytes)
        assertTrue(errors.contains("Rotto") && errors.contains("riga9") && !errors.contains("Attento"))
        assertTrue(String(it.resource("debug")!!.bytes).contains("nessuno"))
        assertNull(it.resource("altro"))
    }

    @Test fun logFilterSeesTheWholeFile() = withText("a.log", log.repeat(3000)) {
        assertTrue(it.info.parts.size > 3)
        val errors = String(it.resource("error")!!.bytes)
        assertEquals(3000, Regex("class=\"r error").findAll(errors).count())
    }

    @Test fun logWithHugeLine() = withText("a.log", "2026-01-01 10:00:00 [INFO] " + "{[".repeat(5_000_000)) {
        assertTrue(it.html(0).length < 30_000 && it.html(1).length < 30_000)
    }

    @Test fun subtitles() {
        fun cues(s: String) = SubtitleReader.parse(s).map { Triple(it.start, it.end, it.text) }
        assertEquals(listOf(Triple(1000L, 2500L, "Uno\ndue"), Triple(3_600_000L, 3_601_000L, "Tre")), cues("1\n00:00:01,000 --> 00:00:02,500\n<i>Uno</i>\n{\\an8}due\n\n2\n01:00:00,000 --> 01:00:01,000\nTre"))
        assertEquals(listOf(Triple(1000L, 2000L, "Ciao")), cues("WEBVTT\n\n00:01.000 --> 00:02.000 align:start\n<v Anna>Ciao"))
        assertEquals(listOf(Triple(1000L, 2000L, "a\nb")), cues("{25}{50}a|b"))
        assertEquals(listOf(Triple(1000L, 2000L, "x, y\nz")), cues("[Events]\nFormat: Layer, Start, End, Style, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,{\\b1}x, y\\Nz"))
        assertEquals(listOf(Triple(1000L, -1L, "Verso"), Triple(61_500L, -1L, "Verso")), cues("[ar:Nome]\n[00:01.00][01:01.50]Verso"))
        withText("a.srt", "niente tempi") { assertTrue(it.all().contains("niente tempi")) }
    }

    @Test fun playlists() {
        withText("a.m3u", "#EXTM3U\n#EXTINF:125,Una canzone\nhttps://x.it/a.mp3\nmusica/b.mp3\njavascript:alert(1)\n") {
            val html = it.all()
            assertTrue(html.contains("<b>Una canzone</b> <u>2:05</u>") && html.contains("href=\"https://x.it/a.mp3\"") && html.contains("<b>b.mp3</b>"))
            assertFalse(html.contains("href=\"javascript"))
        }
        withText("a.pls", "[playlist]\nFile1=http://x.it/r\nTitle1=Radio\nLength1=-1\nNumberOfEntries=1\nVersion=2") {
            assertTrue(it.all().contains("<b>Radio</b>"))
            assertEquals(1, Regex("<li>").findAll(it.all()).count())
        }
    }
}
