package net.maxeo.casadoc.format

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.Samples.archive
import net.maxeo.casadoc.Samples.entry
import net.maxeo.casadoc.Samples.manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CasadocInspectorTest {
    private fun inspect(data: ByteArray) = CasadocInspector().inspect { data.inputStream() }
    private val text = entry("testo.md", "x")

    @Test fun buoni() {
        for (data in listOf(Samples.valid(), Samples.full(), Samples.visit())) {
            val r = inspect(data)
            assertNull(r.problem?.toString(), r.problem)
            assertEquals(data.size.toLong(), r.packed)
            assertEquals(1, r.container)
            assertEquals("1", r.version)
            val read = CasadocReader().read(data.inputStream())
            assertEquals(read.digest, r.digest)
            assertTrue(r.verified)
            assertEquals(read.files, r.parts.map { it.name })
            assertTrue(r.missing.isEmpty())
            assertTrue(r.parts.all { it.listed && it.sha.length == 64 })
            // quello che il formato lascia agli altri si segnala, ma non è un errore
            assertTrue(r.parts.filter { !it.known }.toString(), r.parts.filter { !it.known }.all { it.name.startsWith("extensions/") || it.name.endsWith(".json") })
            assertTrue("\"titolo\"" in r.manifest!!)
        }
    }

    @Test fun partiSconosciuteEMancanti() {
        val audio = ""","audio":[{"id":"a1","file":"audio/a1.ogg","titolo":"Prova","inizio":"2026-12-18T10:00:00","durata_s":1}]"""
        val r = inspect(archive(manifest(audio), text, entry("altro.json", "{}"), entry("extensions/prova/dato.txt", "ciao"), entry("strano.bin", "?"), entry("attachments/b.pdf", "%PDF-")))
        assertEquals(listOf("audio/a1.ogg"), r.missing)
        assertEquals(listOf("altro.json", "extensions/prova/dato.txt", "strano.bin"), r.parts.filter { !it.known }.map { it.name })
        assertEquals(listOf("attachments/b.pdf"), r.parts.filter { !it.listed }.map { it.name })
        assertNotNull(r.problem)
        assertFalse(r.verified)
        assertEquals(listOf("casadoc.json"), inspect(archive(text)).missing)
        assertEquals(listOf("testo.md"), inspect(archive(manifest())).missing)
        assertEquals(listOf("audio/uno-ascolto.ogg"), inspect(Samples.visit(listening = null)).missing)
        assertEquals(listOf("visit.json"), inspect(archive(manifest(kind = "visita"))).missing)
    }

    @Test fun versioniFuture() {
        val format = inspect(archive(manifest(version = "7"), text, entry("futuro.json", "{}")))
        assertEquals("7", format.version)
        assertEquals("le parti si vedono lo stesso", 3, format.parts.size)
        assertTrue(format.problem.toString(), "7" in format.problem.toString())
        val container = inspect(archive(manifest(), text, container = 2))
        assertEquals(2, container.container)
        assertNull(container.version)
        assertTrue(container.parts.isEmpty())
        assertTrue("non si sa che cosa manchi", container.missing.isEmpty())
        assertNotNull(container.problem)
    }

    @Test fun rovinati() {
        val good = Samples.full()
        for (n in listOf(0, 5, 8, 9, 10, 600, 5000, good.size / 2, good.size - 1)) inspect(good.copyOf(n)).let { r ->
            assertNotNull("tagliato a $n", r.problem)
            assertFalse(r.verified)
            assertEquals(n.toLong(), r.packed)
            assertTrue(r.missing.isEmpty())
        }
        val hurt = (0 until good.size step 97).map { at -> inspect(good.copyOf().also { it[at] = (it[at] + 41).toByte() }) }
        assertTrue("fin dove si legge, si vede", hurt.any { it.problem != null && it.parts.isNotEmpty() })
        val broken = inspect(archive(entry("casadoc.json", "{non è json"), text))
        assertEquals("{non è json", broken.manifest)
        assertNotNull(broken.problem)
        assertNull(inspect("%PDF-1.7 e altro".toByteArray()).container)
    }

    @Test fun siFerma() {
        assertThrows(CasadocCancelled::class.java) { CasadocInspector { false }.inspect { Samples.full().inputStream() } }
    }
}
