package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.MotionPhoto
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photo.decode.RawPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Le foto rovinate hanno presto una risposta, e una foto buona si trova anche in mezzo a dati che non lo sono. */
class DamagedPhotosTest {
    private fun repeated(times: Int, vararg unit: Int) = ByteArray(unit.size * times) { unit[it % unit.size].toByte() }

    /** L'inizio di un jpeg di 800 × 600, quanto basta a riconoscerlo. */
    private val jpeg = byteArrayOf(-1, 0xd8.toByte(), -1, 0xc0.toByte(), 0, 17, 8, 2, 0x58, 3, 0x20, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1) + ByteArray(200)

    @Test(timeout = 20_000) fun rawWithoutPreview() = assertNull(RawPreview.find(Input(repeated(400_000, 0xff, 0xd8, 0xff, 0xe0, 0, 4))))

    @Test(timeout = 20_000) fun rawOfFillBytes() = assertNull(RawPreview.find(Input(repeated(400_000, 0xff, 0xd8, 0xff, 0xff))))

    @Test(timeout = 20_000) fun previewAfterDamagedPieces() {
        val before = repeated(1_000, 0xff, 0xd8, 0xff, 0, 0)
        assertEquals(before.size.toLong(), RawPreview.find(Input(before + jpeg))!!.at)
    }

    @Test(timeout = 20_000) fun photoThatDoesNotMove() {
        val f = File.createTempFile("photo", ".jpg")
        try {
            f.writeBytes(byteArrayOf(-1, 0xd8.toByte()) + repeated(60_000, 0, 0, 0, 8, 'f'.code, 't'.code, 'y'.code, 'p'.code))
            assertNull(MotionPhoto.find(f))
        } finally {
            f.delete()
        }
    }

    /** Un EXR a piastrelle che ne promette molte più di quante il file ne possa elencare. */
    @Test(timeout = 20_000) fun exrWithoutItsTiles() {
        val out = ByteArrayOutputStream()
        fun ints(vararg v: Int) = out.write(ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach(b::putInt) }.array())
        fun word(s: String) = out.write(s.toByteArray() + 0)
        fun field(name: String, type: String, size: Int) {
            word(name)
            word(type)
            ints(size)
        }
        ints(0x01312f76, 0x202)
        field("channels", "chlist", 19)
        word("R")
        ints(1, 0, 1, 1)
        out.write(0)
        field("compression", "compression", 1)
        out.write(0)
        field("dataWindow", "box2i", 16)
        ints(0, 0, 3_999, 299_999)
        field("tiles", "tiledesc", 9)
        ints(1, 1)
        out.write(0)
        out.write(0)
        val tile = out.size() + 4_000 * 8
        repeat(4_000) { ints(tile, 0) }
        ints(0, 0, 0, 0, 2, 0)
        Input(out.toByteArray()).use { f ->
            assertThrows(PhotoException::class.java) { Decoders.decode(Decoders.find(f, "exr")!!, f, { null }, 10_000) }
        }
    }
}
