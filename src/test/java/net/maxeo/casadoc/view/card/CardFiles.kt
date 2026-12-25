package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.fail
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** I file inventati delle prove: restano in build/samples/card, così si guardano con l'anteprima (PreviewTest). */
object CardFiles {
    fun file(name: String, bytes: ByteArray) = File("build/samples/card", name).apply {
        parentFile!!.mkdirs()
        writeBytes(bytes)
    }

    fun file(name: String, text: String) = file(name, text.toByteArray())

    /** Un PNG disegnato punto per punto. */
    fun png(width: Int, height: Int, color: (Int, Int) -> Int): ByteArray {
        val pixels = ByteArrayOutputStream()
        for (y in 0 until height) {
            pixels.write(0)
            for (x in 0 until width) color(x, y).let { c -> for (shift in listOf(16, 8, 0)) pixels.write(c shr shift) }
        }
        val packed = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(pixels.toByteArray()) } }.toByteArray()
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        fun chunk(type: String, body: ByteArray) {
            data.writeInt(body.size)
            val named = type.toByteArray() + body
            data.write(named)
            data.writeInt(CRC32().apply { update(named) }.value.toInt())
        }
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(byteArrayOf(8, 2, 0, 0, 0)).array())
        chunk("IDAT", packed)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    fun PageSource.all() = info.parts.indices.joinToString("\n") { html(it) }

    fun unreadable(open: () -> PageSource) {
        try {
            open().use { it.all() }
        } catch (e: UnreadableException) {
            return
        }
        fail("Il file rovinato è stato aperto")
    }

    /** Un file tagliato o con byte cambiati si apre o si rifiuta con parole nostre: mai un'altra eccezione. */
    fun survives(name: String, bytes: ByteArray, open: (File, String) -> PageSource) {
        val random = java.util.Random(7)
        repeat(120) { n ->
            val broken = if (n % 2 == 0) bytes.copyOf(random.nextInt(bytes.size)) else bytes.copyOf().also { b -> repeat(1 + n / 10) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() } }
            val f = file("broken-$name", broken)
            try {
                open(f, name).use { it.all() }
            } catch (e: UnreadableException) {
                // va bene: lo dice a chi guarda
            } catch (e: java.io.IOException) {
                // PageServer la racconta come file danneggiato
            } finally {
                f.delete()
            }
        }
    }
}
