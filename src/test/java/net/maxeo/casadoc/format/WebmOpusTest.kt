package net.maxeo.casadoc.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class WebmOpusTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()
    private fun el(id: String, data: ByteArray) = hex(id) + byteArrayOf((0x40 or (data.size shr 8)).toByte(), data.size.toByte()) + data
    private fun open(id: String) = hex(id) + hex("01 ff ff ff ff ff ff ff")   // misura ignota, come i browser

    private val head = "OpusHead".toByteArray() + byteArrayOf(1, 1, 0x38, 1, 0x80.toByte(), 0xbb.toByte(), 0, 0, 0, 0, 0)
    private fun start(codec: String = "A_OPUS") = el("1a 45 df a3", "webm".toByteArray()) + open("18 53 80 67") +
        el("15 49 a9 66", el("2a d7 b1", hex("0f 42 40"))) +
        el("16 54 ae 6b", el("ae", el("d7", hex("01")) + el("86", codec.toByteArray()) + el("63 a2", head)))

    // un pacchetto da 20 ms (configurazione 31), lungo [size]
    private fun packet(size: Int = 300) = ByteArray(size) { if (it == 0) 0xf8.toByte() else it.toByte() }
    private fun cluster(time: Int, count: Int, size: Int = 300) = open("1f 43 b6 75") + el("e7", hex("%02x".format(time shr 8) + " %02x".format(time and 255))) +
        (0 until count).map { i -> el("a3", hex("81") + byteArrayOf((i * 20 shr 8).toByte(), (i * 20).toByte(), 0x80.toByte()) + packet(size)) }.reduce(ByteArray::plus)

    private fun convert(webm: ByteArray) = File.createTempFile("webm", ".ogg").apply {
        deleteOnExit()
        writeBytes(ByteArrayOutputStream().also { WebmOpus.toOgg(webm.inputStream(), it) }.toByteArray())
    }

    @Test
    fun keepsLengthAndPackets() {
        val ogg = convert(start() + cluster(0, 100) + cluster(2000, 100))
        val info = OggFile.inspect(ogg)!!
        assertEquals(4.0 - 312 / 48000.0, info.seconds, 0.001)
        assertEquals(ogg.length(), info.validBytes)
        // 200 pacchetti da 300 byte, più testate e pagine
        assertEquals(60_000.0, ogg.length().toDouble(), 900.0)
    }

    @Test
    fun keepsTimeAcrossAHole() {
        val ogg = convert(start() + cluster(0, 50) + cluster(10_000, 50))
        assertEquals(11.0, OggFile.inspect(ogg)!!.seconds, 0.01)
    }

    @Test
    fun stopsAtATruncatedBlock() {
        val webm = start() + cluster(0, 100)
        assertEquals(1.98, OggFile.inspect(convert(webm.copyOf(webm.size - 100)))!!.seconds, 0.02)
    }

    @Test
    fun refusesOtherContent() {
        assertThrows(WebmOpus.Unsupported::class.java) { convert(start("A_VORBIS") + cluster(0, 5)) }
        assertThrows(WebmOpus.Unsupported::class.java) { convert(ByteArray(100)) }
    }

    /** Con un WebM vero, a mano: CASADOC_WEBM=file.webm, il risultato gli va accanto. */
    @Test
    fun realFile() {
        val from = System.getenv("CASADOC_WEBM")
        assumeTrue(from != null)
        val t = System.nanoTime()
        File(from!!).inputStream().buffered(1 shl 18).use { i -> File("$from.ogg").outputStream().buffered(1 shl 18).use { WebmOpus.toOgg(i, it) } }
        println("fatto in ${(System.nanoTime() - t) / 1_000_000} ms")
    }
}
