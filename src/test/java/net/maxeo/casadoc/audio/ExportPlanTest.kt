package net.maxeo.casadoc.audio

import net.maxeo.casadoc.media.Mp4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ExportPlanTest {
    @get:Rule val folder = TemporaryFolder()

    private val paragraphs = listOf(
        Paragraph(0, "Intestazione", true), Paragraph(0, "Prima frase. Seconda frase."), Paragraph(1, "Vai su www.example.com."),
        Paragraph(1, "* * *"), Paragraph(2, "Fine."),
    )

    @Test fun `tutto il testo, senza quello che non si legge`() {
        val plan = ExportPlan(ExportRange.ALL, 2, Place(4), 5)
        assertEquals(0..4, plan.sections)
        assertEquals(listOf("Prima frase. Seconda frase.", "Vai su collegamento.", "Fine."), plan.pieces(2, paragraphs))
    }

    @Test fun `da qui in poi comincia dalla frase, e nelle sezioni dopo dall'inizio`() {
        val plan = ExportPlan(ExportRange.FROM_HERE, 1, Place(1, 13), 3)
        assertEquals(1..2, plan.sections)
        assertEquals(listOf("Seconda frase.", "Vai su collegamento.", "Fine."), plan.pieces(1, paragraphs))
        assertEquals(3, plan.pieces(2, paragraphs).size)
        assertEquals("Prima frase. Seconda frase.", plan.pieces(2, paragraphs)[0])
        assertEquals(listOf("Fine."), ExportPlan(ExportRange.FROM_HERE, 0, Place(4), 1).pieces(0, paragraphs))
    }

    @Test fun `solo la pagina, tutta anche se si è a metà`() {
        val plan = ExportPlan(ExportRange.PAGE, 0, Place(1, 13), 1)
        assertEquals(0..0, plan.sections)
        assertEquals(listOf("Prima frase. Seconda frase."), plan.pieces(0, paragraphs))
        assertEquals(7..7, ExportPlan(ExportRange.PAGE, 7, Place(0), 9).sections)
    }

    @Test fun `un pezzo sta sempre in quello che la voce accetta`() {
        val long = SpokenText.pieces((1..3000).joinToString(" ") { "parola$it" + if (it % 11 == 0) "." else "" }).map { Paragraph(0, it) }
        val pieces = ExportPlan(ExportRange.ALL, 0, Place(0), 1).pieces(0, long)
        assertTrue(pieces.size > 10 && pieces.all { it.length <= 1500 })
        assertEquals((1..3000).toList(), Regex("parola(\\d+)").findAll(pieces.joinToString(" ")).map { it.groupValues[1].toInt() }.toList())
        // niente spazi: si taglia dove capita, senza perdere lettere
        assertEquals("a".repeat(5000), SpokenText.pieces("a".repeat(5000)).joinToString(""))
    }

    private fun wav(data: ByteArray, rate: Int = 24000, channels: Int = 1, bits: Int = 16, said: Int = data.size, extra: Boolean = false): File {
        val b = ByteBuffer.allocate(100 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        if (extra) b.put("LIST".toByteArray()).putInt(3).put(ByteArray(4))
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        b.put("data".toByteArray()).putInt(said).put(data)
        return folder.newFile().apply { writeBytes(b.array().copyOf(b.position())) }
    }

    @Test fun `i campioni di un wav`() {
        val data = ByteArray(1000) { it.toByte() }
        for (file in listOf(wav(data), wav(data, extra = true), wav(data, said = 0), wav(data, said = -1))) {
            val w = Wave.read(file)
            assertEquals(24000, w.rate)
            assertEquals(1000L, w.size)
            assertArrayEquals(data, file.readBytes().drop(w.from.toInt()).toByteArray())
        }
        // un campione a metà non conta
        assertEquals(996L, Wave.read(wav(data.copyOf(999), channels = 2)).size)
        assertThrows(IOException::class.java) { Wave.read(wav(data, bits = 8)) }
        assertThrows(IOException::class.java) { Wave.read(folder.newFile().apply { writeText("niente di buono") }) }
        assertThrows(IOException::class.java) { Wave.read(folder.newFile()) }
    }

    private fun mp4(vararg boxes: Pair<String, Int>): File {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        for ((type, size) in boxes) {
            data.writeInt(8 + size)
            data.writeBytes(type)
            data.write(ByteArray(size))
        }
        return folder.newFile().apply { writeBytes(out.toByteArray()) }
    }

    @Test fun `i capitoli si scrivono in fondo e si rileggono`() {
        val file = mp4("ftyp" to 16, "mdat" to 100, "moov" to 0)
        ChapterWriter.write(file, listOf(0.0 to "Perché", 61.5 to "è".repeat(300)))
        val read = Mp4.chapters(file)
        assertEquals(listOf(0.0, 61.5), read.map { it.start })
        assertEquals("Perché", read[0].title)
        assertEquals("è".repeat(127), read[1].title)
        // se il capitolo è uno, il file non si tocca
        val one = mp4("mdat" to 9, "moov" to 0)
        val before = one.readBytes()
        ChapterWriter.write(one, listOf(0.0 to "Uno"))
        assertArrayEquals(before, one.readBytes())
    }

    @Test fun `in un file corto l'indice è in testa, e i capitoli ci vanno lo stesso`() {
        val file = mp4("ftyp" to 16, "moov" to 40, "free" to 30, "mdat" to 100)
        val before = file.readBytes()
        ChapterWriter.write(file, listOf(0.0 to "Uno", 2.5 to "Due"))
        assertEquals(listOf(0.0 to "Uno", 2.5 to "Due"), Mp4.chapters(file).map { it.start to it.title })
        // il suono resta allo stesso posto, e di indici ce n'è uno: quello di prima è spazio vuoto
        val after = file.readBytes()
        "free".toByteArray().copyInto(before, 28)
        assertArrayEquals(before, after.copyOf(before.size))
    }
}
