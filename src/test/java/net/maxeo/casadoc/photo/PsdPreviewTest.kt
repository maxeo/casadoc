package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.PsdPreview
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.SequenceInputStream

/** La miniatura in testa ai psd, letta da file costruiti qui: quanti byte si leggono conta quanto il risultato. */
class PsdPreviewTest {
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5, 0xFF.toByte(), 0xD9.toByte())

    private fun out(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun resource(id: Int, data: ByteArray, name: String = "") = out {
        writeBytes("8BIM")
        writeShort(id)
        writeByte(name.length)
        writeBytes(name)
        if ((name.length + 1) % 2 == 1) writeByte(0)
        writeInt(data.size)
        write(data)
        if (data.size % 2 == 1) writeByte(0)
    }

    private fun thumbnail(image: ByteArray = jpeg, format: Int = 1, width: Int = 160, height: Int = 120, compressed: Int = image.size) = out {
        writeInt(format)
        writeInt(width)
        writeInt(height)
        writeInt(width * 3)
        writeInt(width * 3 * height)
        writeInt(compressed)
        writeShort(24)
        writeShort(1)
        write(image)
    }

    private fun psd(vararg resources: ByteArray, colors: Int = 0, resourcesLength: Int? = null) = out {
        writeBytes("8BPS")
        writeShort(1)
        write(ByteArray(6))
        writeShort(3)
        writeInt(4000)
        writeInt(6000)
        writeShort(8)
        writeShort(3)
        writeInt(colors)
        write(ByteArray(minOf(colors, 1000)))
        val all = resources.fold(ByteArray(0)) { a, b -> a + b }
        writeInt(resourcesLength ?: all.size)
        write(all)
        // i livelli e l'immagine: qui non si deve arrivare
        writeInt(0)
    }

    /** Il file seguito da [tail] byte di immagine, e quanti se ne leggono davvero. */
    private class Counting(head: ByteArray, tail: Long) : InputStream() {
        private val s: InputStream = SequenceInputStream(head.inputStream(), Zeros(tail))
        var read = 0L
        override fun read(): Int = s.read().also { if (it >= 0) read++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = s.read(b, off, len).also { if (it > 0) read += it }
    }

    private class Zeros(private var left: Long) : InputStream() {
        override fun read(): Int = if (left-- > 0) 0 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            b.fill(0, off, off + n)
            left -= n
            return n
        }
    }

    @Test fun newThumbnail() {
        val head = psd(resource(1005, ByteArray(16)), resource(1036, thumbnail()), resource(1057, ByteArray(4)))
        val s = Counting(head, 3L shl 30)
        val found = PsdPreview.find(s)!!
        assertArrayEquals(jpeg, found.jpeg)
        assertFalse(found.swapped)
        // si ferma appena trovata: non legge nemmeno la risorsa dopo
        assertEquals(head.size - resource(1057, ByteArray(4)).size - 4L - 1 /* il byte che pareggia la risorsa */, s.read)
    }

    @Test fun oldThumbnailHasRedAndBlueSwapped() {
        val found = PsdPreview.find(psd(resource(1033, thumbnail(), "vecchia")).inputStream())!!
        assertArrayEquals(jpeg, found.jpeg)
        assertTrue(found.swapped)
    }

    @Test fun newOneWinsOverOld() {
        val other = jpeg.copyOf().also { it[2] = 9 }
        val found = PsdPreview.find(psd(resource(1033, thumbnail()), resource(1036, thumbnail(other))).inputStream())!!
        assertArrayEquals(other, found.jpeg)
        assertFalse(found.swapped)
    }

    @Test fun withoutThumbnail() {
        val head = psd(resource(1005, ByteArray(16)))
        val s = Counting(head, 3L shl 30)
        assertNull(PsdPreview.find(s))
        // le risorse finiscono: il resto del file non si legge
        assertEquals(head.size - 4L, s.read)
    }

    @Test fun notPhotoshopOrRawThumbnail() {
        assertNull(PsdPreview.find("GIF89a ciao".byteInputStream()))
        assertNull(PsdPreview.find(psd(resource(1036, thumbnail(format = 0))).inputStream()))
        assertNull(PsdPreview.find(psd(resource(1036, thumbnail(byteArrayOf(1, 2, 3, 4, 5)))).inputStream()))
    }

    @Test fun truncated() {
        val whole = psd(resource(1036, thumbnail()))
        for (cut in listOf(3, 20, 30, 40, whole.size - 6)) assertNull("tagliato a $cut", PsdPreview.find(whole.copyOf(cut).inputStream()))
    }

    @Test fun absurdLengths() {
        // il JPEG dice di essere più lungo della risorsa
        assertNull(PsdPreview.find(psd(resource(1036, thumbnail(compressed = 1 shl 30))).inputStream()))
        // lati senza senso
        assertNull(PsdPreview.find(psd(resource(1036, thumbnail(width = 0))).inputStream()))
        assertNull(PsdPreview.find(psd(resource(1036, thumbnail(height = -1))).inputStream()))
        // una risorsa più lunga della sezione
        val bad = resource(1036, thumbnail()).also { it[8] = 0x7f }
        assertNull(PsdPreview.find(psd(bad).inputStream()))
        // la sezione dice 4 GB, ma la miniatura c'è e arriva prima
        assertArrayEquals(jpeg, PsdPreview.find(psd(resource(1036, thumbnail()), resourcesLength = -1).inputStream())!!.jpeg)
    }

    @Test fun neverMoreThanTheLimit() {
        // colori dichiarati a 2 GB: si rinuncia senza leggerli
        val s = Counting(psd(colors = Int.MAX_VALUE), 3L shl 30)
        assertNull(PsdPreview.find(s))
        assertTrue(s.read < 100)
        // tante risorse prima della miniatura: si legge fino al limite e non oltre
        val big = Counting(psd(*Array(6) { resource(1005, ByteArray(1 shl 20)) }, resource(1036, thumbnail())), 1L shl 30)
        assertNull(PsdPreview.find(big))
        assertTrue("letti ${big.read}", big.read <= PsdPreview.LIMIT)
        // con un limite più largo la si trova
        assertTrue(big.read > 3L shl 20)
        assertTrue(PsdPreview.find(psd(*Array(6) { resource(1005, ByteArray(1 shl 20)) }, resource(1036, thumbnail())).inputStream(), 8 shl 20) != null)
    }
}
