package net.maxeo.casadoc.view.cfb

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class CompoundFileTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(bytes: ByteArray): File = folder.newFile().apply { writeBytes(bytes) }

    private fun noise(n: Int) = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }

    private fun ByteArray.withInt(at: Int, value: Int) = clone().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(at, value) }

    private fun ByteArray.sector(n: Int) = (n + 1) * 512

    @Test fun foldersAndStreams() {
        val short = noise(100)
        val long = noise(70_001)
        CompoundFile.open(file(CompoundBuilder.build("Uno" to short, "Cartella/Due" to long, "Cartella/Dentro/Tre" to ByteArray(0), "\u0001Segno" to noise(4095)))).use { c ->
            assertEquals(listOf("Uno", "Cartella", "\u0001Segno"), c.list())
            assertEquals(listOf("Due", "Dentro"), c.list("cartella"))
            assertEquals(emptyList<String>(), c.list("altro"))
            assertArrayEquals(short, c.bytes("uno"))
            assertArrayEquals(long, c.bytes("CARTELLA/due"))
            assertArrayEquals(noise(4095), c.bytes("\u0001segno"))
            assertEquals(0, c.bytes("Cartella/Dentro/Tre").size)
            assertEquals(70_001, c.size("Cartella/Due"))
            assertTrue(c.isFolder("Cartella/Dentro"))
            assertFalse(c.isFolder("Uno"))
            assertFalse(c.exists("Uno/Due"))
            c.stream("Cartella/Due").use {
                assertEquals(60_000, it.skip(60_000))
                assertArrayEquals(long.copyOfRange(60_000, 70_001), it.readBytes())
            }
            assertThrows(UnreadableException::class.java) { c.bytes("Cartella") }
            assertThrows(UnreadableException::class.java) { c.bytes("manca") }
            assertThrows(UnreadableException::class.java) { c.bytes("Cartella/Due", 1000) }
        }
    }

    // oltre 109 settori di tabella l'elenco continua fuori dall'intestazione
    @Test fun largeFile() {
        val data = noise(8_000_000)
        CompoundFile.open(file(CompoundBuilder.build("Grande" to data, "Poi" to noise(5000)))).use {
            assertArrayEquals(data, it.bytes("Grande"))
            assertArrayEquals(noise(5000), it.bytes("Poi"))
        }
    }

    @Test(timeout = 20_000) fun loopsEnd() {
        val good = CompoundBuilder.build("Grande" to noise(50_000), "Poi" to noise(10))
        val header = ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN)
        val table = good.sector(header.getInt(76))
        val folders = header.getInt(48)
        // la catena del flusso torna su sé stessa e la misura dichiarata è enorme
        CompoundFile.open(file(good.withInt(table + 4, 0).withInt(good.sector(folders) + 128 + 120, -1))).use {
            assertEquals(good.size.toLong(), it.size("Grande"))
            assertEquals(good.size, it.bytes("Grande").size)
        }
        // la catena delle cartelle
        CompoundFile.open(file(good.withInt(table + folders * 4, folders))).use { assertEquals(listOf("Grande", "Poi"), it.list()) }
        // le voci: «Poi» ha accanto «Grande», che ha accanto «Poi»; «Grande» è figlio di sé stesso
        CompoundFile.open(file(good.withInt(good.sector(folders) + 256 + 72, 1).withInt(good.sector(folders) + 128 + 76, 1))).use { assertEquals(listOf("Grande", "Poi"), it.list()) }
        // l'elenco dei settori della tabella
        CompoundFile.open(file(good.withInt(68, 0))).use { assertEquals(50_000, it.bytes("Grande").size) }
    }

    @Test(timeout = 60_000) fun damagedFiles() {
        val good = CompoundBuilder.build("Grande" to noise(20_000), "Cartella/Poi" to noise(300))
        assertThrows(UnreadableException::class.java) { CompoundFile.open(file(ByteArray(0))) }
        assertThrows(UnreadableException::class.java) { CompoundFile.open(file(noise(3000))) }
        assertThrows(UnreadableException::class.java) { CompoundFile.open(file(good.copyOf(512))) }
        val random = Random(1)
        repeat(400) {
            val bad = if (it % 4 == 0) good.copyOf(random.nextInt(good.size)) else good.clone()
            // si rovinano i numeri che contano: intestazione, cartelle e tabelle
            repeat(1 + random.nextInt(6)) { if (bad.size > 600) bad[if (random.nextBoolean()) 24 + random.nextInt(488) else bad.size - 1 - random.nextInt(minOf(3000, bad.size - 1))] = random.nextInt(256).toByte() }
            try {
                CompoundFile.open(file(bad)).use { c ->
                    fun walk(path: String) {
                        for (name in c.list(path)) (if (path.isEmpty()) name else "$path/$name").let { p -> if (c.isFolder(p)) walk(p) else if (c.exists(p)) assertTrue(c.bytes(p).size <= bad.size) }
                    }
                    walk("")
                }
            } catch (_: UnreadableException) {
            }
        }
    }
}
