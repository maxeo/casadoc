package net.maxeo.casadoc.content

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class ZipIndexTest {
    @get:Rule val temp = TemporaryFolder()

    private val noise = Random(7).nextBytes(200_000)
    private val text = "castagne e mirtilli\n".repeat(5000).toByteArray()

    /** Due compresse (con la misura scritta dopo), una no, una cartella e una vuota. */
    private fun usual(comment: String? = null) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z ->
            z.putNextEntry(ZipEntry("Città/testo.txt").apply { time = 1_700_000_000_000 })
            z.write(text)
            z.putNextEntry(ZipEntry("rumore.bin"))
            z.write(noise)
            z.putNextEntry(ZipEntry("intera.bin").apply { method = ZipEntry.STORED; size = noise.size.toLong(); crc = sum(noise) })
            z.write(noise)
            z.putNextEntry(ZipEntry("cartella/"))
            z.putNextEntry(ZipEntry("vuota"))
            comment?.let(z::setComment)
        }
    }.toByteArray()

    private fun sum(b: ByteArray) = CRC32().apply { update(b) }.value

    private fun <T> index(b: ByteArray, use: (ZipSource) -> T): T {
        val content = HiddenContent("a.zip", b)
        try {
            return ZipSource.open(content).use(use)
        } finally {
            assertEquals("canali aperti", 0, content.open.get())
        }
    }

    private fun ZipSource.bytes(name: String) = stream(entry(name)!!)!!.use { it.readBytes() }

    /** Uno zip scritto a mano, per metterci quello che ZipOutputStream non scrive. */
    private class Raw(private val big: Boolean = false) {
        class Item(val name: String, val data: ByteArray, val size: Long = data.size.toLong(), val crc: Long? = null, val method: Int = 0, val flags: Int = 0x800)

        fun build(vararg items: Item, before: Int = 0, count: Int = items.size, comment: ByteArray = ByteArray(0)): ByteArray {
            val o = ByteArrayOutputStream()
            fun put(n: Int, f: ByteBuffer.() -> Unit) = o.write(ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array())
            val at = items.map { i ->
                val here = o.size()
                val packed = if (i.method == 8) deflate(i.data) else i.data
                val name = i.name.toByteArray()
                put(30) { putInt(0x04034b50); putShort(45); putShort(i.flags.toShort()); putShort(i.method.toShort()); putInt(0); putInt(0); putInt(packed.size); putInt(i.size.toInt()); putShort(name.size.toShort()) }
                o.write(name)
                o.write(packed)
                Triple(here, packed.size, (i.crc ?: CRC32().apply { update(i.data) }.value).toInt())
            }
            val from = o.size()
            items.forEachIndexed { n, i ->
                val (here, packed, crc) = at[n]
                val name = i.name.toByteArray()
                put(46) {
                    putInt(0x02014b50); putShort(45); putShort(45); putShort(i.flags.toShort()); putShort(i.method.toShort()); putInt(0); putInt(crc)
                    putInt(if (big) -1 else packed); putInt(if (big) -1 else i.size.toInt()); putShort(name.size.toShort()); putShort(if (big) 28 else 0); putShort(0); putShort(0); putShort(0); putInt(0); putInt(if (big) -1 else here)
                }
                o.write(name)
                if (big) put(28) { putShort(1); putShort(24); putLong(i.size); putLong(packed.toLong()); putLong(here.toLong()) }
            }
            val end = o.size()
            if (big) {
                put(56) { putInt(0x06064b50); putLong(44); putShort(45); putShort(45); putInt(0); putInt(0); putLong(count.toLong()); putLong(count.toLong()); putLong((end - from).toLong()); putLong(from.toLong()) }
                put(20) { putInt(0x07064b50); putInt(0); putLong(end.toLong()); putInt(1) }
            }
            put(22) { putInt(0x06054b50); putInt(0); putShort(if (big) -1 else count.toShort()); putShort(if (big) -1 else count.toShort()); putInt(if (big) -1 else end - from); putInt(if (big) -1 else from); putShort(comment.size.toShort()) }
            o.write(comment)
            return ByteArray(before) + o.toByteArray()
        }

        private fun deflate(b: ByteArray) = Deflater(6, true).run {
            setInput(b)
            finish()
            val out = ByteArray(b.size + 100)
            out.copyOf(deflate(out)).also { end() }
        }
    }

    private fun one(size: Long = 4, crc: Long? = null, method: Int = 0, flags: Int = 0x800, count: Int = 1) = Raw().build(Raw.Item("a", "ciao".toByteArray(), size, crc, method, flags), count = count)

    @Test fun sameAsZipFile() {
        val b = usual()
        val file = File(temp.root, "a.zip").apply { writeBytes(b) }
        ZipFile(file).use { real ->
            index(b) { z ->
                fun row(e: ZipEntry) = listOf(e.name, e.size, e.compressedSize, e.crc, e.method, e.time, e.isDirectory)
                assertEquals(real.entries().asSequence().map(::row).toList(), z.entries().map(::row).toList())
                assertEquals(real.size(), z.count)
                for (e in real.entries()) assertArrayEquals(e.name, real.getInputStream(e).readBytes(), z.bytes(e.name))
                assertEquals("cartella/", z.entry("cartella")!!.name)
                assertNull(z.entry("altro"))
            }
        }
    }

    @Test fun entriesReadTogether() = index(usual()) { z ->
        val (a, b) = listOf("rumore.bin", "intera.bin").map { z.stream(z.entry(it)!!)!! }
        val (x, y) = ByteArrayOutputStream() to ByteArrayOutputStream()
        val piece = ByteArray(977)
        do {
            val n = a.read(piece).also { if (it > 0) x.write(piece, 0, it) }
            val m = b.read(piece).also { if (it > 0) y.write(piece, 0, it) }
        } while (n > 0 || m > 0)
        assertArrayEquals(noise, x.toByteArray())
        assertArrayEquals(noise, y.toByteArray())
    }

    @Test fun emptyZip() = index(ByteArrayOutputStream().also { ZipOutputStream(it).close() }.toByteArray()) { assertEquals(0, it.count) }

    @Test fun bigFormat() = index(Raw(big = true).build(Raw.Item("uno", noise), Raw.Item("due", text, method = 8))) {
        assertArrayEquals(noise, it.bytes("uno"))
        assertArrayEquals(text, it.bytes("due"))
    }

    @Test fun commentsAndBytesBefore() {
        index(usual("un commento con PK\u0005\u0006 dentro e altri ventidue caratteri dopo")) { assertArrayEquals(text, it.bytes("Città/testo.txt")) }
        index(Raw().build(Raw.Item("a", text), before = 1000)) { assertArrayEquals(text, it.bytes("a")) }
    }

    @Test fun sameNameTwice() = index(Raw().build(Raw.Item("a", "prima".toByteArray()), Raw.Item("a", "dopo".toByteArray()))) { z ->
        assertEquals("dopo", String(z.bytes("a")))
        assertEquals(listOf("prima", "dopo"), z.entries().map { String(z.stream(it)!!.readBytes()) }.toList())
    }

    @Test fun liesAreRefused() {
        val good = one()
        index(good) { assertEquals("ciao", String(it.bytes("a"))) }
        for ((what, b) in listOf("più voci del vero" to one(count = 9), "meno voci del vero" to Raw().build(Raw.Item("a", text), Raw.Item("b", text), count = 1), "misura falsa" to one(size = 3), "cifrata" to one(flags = 0x801),
            "metodo raro" to one(method = 12), "non è uno zip" to noise, "vuoto" to ByteArray(0)))
            assertThrows(what, ZipException::class.java) { index(b) { } }
        for ((what, b) in listOf("crc" to one(crc = 5), "più corta" to Raw().build(Raw.Item("a", text, size = text.size + 5L, method = 8)), "più lunga" to Raw().build(Raw.Item("a", text, size = 5, method = 8))))
            assertThrows(what, ZipException::class.java) { index(b) { it.bytes("a") } }
        // un indice che dice di essere enorme non riempie la memoria
        val huge = good.copyOf()
        ByteBuffer.wrap(huge).order(ByteOrder.LITTLE_ENDIAN).run { putShort(huge.size - 12, -2); putInt(huge.size - 10, 0x7fffffff) }
        assertThrows(ZipException::class.java) { index(huge) { } }
    }

    @Test fun cutOrBrokenAnywhere() {
        val b = usual().let { whole -> Raw().build(Raw.Item("a", text.copyOf(300), method = 8), Raw.Item("b", noise.copyOf(100))) + ByteArray(0).also { assertTrue(whole.isNotEmpty()) } }
        for (n in b.indices) assertThrows(IOException::class.java) { index(b.copyOf(n)) { } }
        val random = Random(3)
        repeat(3000) {
            val bad = b.copyOf().also { x -> repeat(1 + random.nextInt(3)) { x[random.nextInt(x.size)] = random.nextInt().toByte() } }
            try {
                index(bad) { z -> for (e in z.entries()) z.stream(e)?.use { s -> s.readBytes() } }
            } catch (e: IOException) {
                // rovinato: va bene così
            }
        }
    }

    @Test fun lockedWhileReading() {
        val content = HiddenContent("a.zip", usual())
        val zip = ZipSource.open(content)
        val s = zip.stream(zip.entry("rumore.bin")!!)!!
        s.read(ByteArray(100))
        content.lock()
        assertThrows(IOException::class.java) { s.readBytes() }
        s.close()
        zip.close()
        assertEquals(0, content.open.get())
    }
}
