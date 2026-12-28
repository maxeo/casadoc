package net.maxeo.casadoc.vault

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.maxeo.casadoc.content.ContentCopies
import net.maxeo.casadoc.content.CopyContent
import net.maxeo.casadoc.content.readBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Random

/** Un file dato a un'altra app: la cassaforte si chiude quando deve, e quel file solo si legge finché la condivisione non finisce. */
class VaultShareTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun readableUntilTheEndAndNoLonger() {
        val kit = VaultKit(temp.newFolder("a"))
        for (size in listOf(10, 700_000)) {
            val data = ByteArray(size).also { Random(3).nextBytes(it) }
            val v = kit.vaults.listFiles()!!.firstOrNull()?.let { kit.open() } ?: kit.create()
            val item = v.store.add(listOf(SealedSource("file/a.bin", data, 1)))
            val entry = item["file/a.bin"]!!
            val key = entry.key
            val lent = VaultContent(v.store, item.id, entry, VaultLevel.MAXIMUM).lend("Nome.bin")
            val token = VaultShares.put(lent, "application/octet-stream")
            v.close()
            assertFalse(v.store.isOpen)
            assertTrue("la chiave della cassaforte è azzerata", key == null || key.all { it == 0.toByte() })
            assertThrows(IOException::class.java) { v.store.stream(item.id, "file/a.bin") }

            val shared = VaultShares.find(token)!!.content
            assertEquals("Nome.bin" to size.toLong(), shared.name to shared.size)
            assertArrayEquals(data, shared.readBytes())
            val reading = shared.channel()
            reading.read(ByteBuffer.allocate(5))
            VaultShares.drop(token)
            assertNull(VaultShares.find(token))
            assertThrows(IOException::class.java) { reading.read(ByteBuffer.allocate(5)) }
            assertThrows(IOException::class.java) { shared.stream() }
        }
    }

    /** Letto da chi l'ha ricevuto e chiusa la cassaforte, non si aspetta oltre. */
    @Test fun servedOnceRead() = runBlocking {
        val token = VaultShares.put(CopyContent("a", temp.newFile()), "text/plain")
        VaultShares.find(token)!!.taken = true
        withTimeout(5_000) { VaultShares.served(token, { 0 }) { false } }
        VaultShares.drop(token)
    }

    /** Chi legge ha dieci minuti veri dalla chiusura, anche se il telefono intanto dorme; da aperta non lo ferma nessuno. */
    @Test fun tenMinutesFromTheClosing() = runBlocking {
        val token = VaultShares.put(CopyContent("a", temp.newFile()), "text/plain")
        VaultShares.find(token)!!.run { taken = true; reading.incrementAndGet() }
        var clock = 0L
        var turns = 0
        withTimeout(10_000) {
            // ogni giro sono quattro minuti: per tre è aperta, poi chiusa
            VaultShares.served(token, { clock }) { clock += 240_000; ++turns <= 3 }
        }
        assertEquals("tre da aperta, poi zero, quattro, otto e dodici minuti", 7, turns)
        VaultShares.drop(token)
    }

    /** Finita la condivisione, chi aveva già aperto una copia in chiaro non ne legge più niente. */
    @Test fun aLentCopyIsCutOffAtTheEnd() {
        val copies = ContentCopies(temp.newFolder("cut"))
        val copy = copies.make("a.txt") { it.writeText("ciao a tutti") }
        val token = VaultShares.put(copies.lend(CopyContent("a.txt", copy.file), "Nome.txt"), "text/plain")
        val shared = VaultShares.find(token)!!.content
        val reading = shared.channel()
        val stream = shared.stream()
        assertEquals(4, reading.read(ByteBuffer.allocate(4)))
        copies.clear()
        copy.close()
        // tolta mentre la si legge: si finisce
        assertEquals(4, reading.read(ByteBuffer.allocate(4)))
        assertEquals('c'.code, stream.read())
        VaultShares.drop(token)
        assertThrows(IOException::class.java) { reading.read(ByteBuffer.allocate(4)) }
        assertThrows(IOException::class.java) { stream.read() }
        assertThrows(IOException::class.java) { shared.channel() }
        assertFalse(copy.file.exists())
    }

    /** Lo stesso per una copia in chiaro: chiudendo se ne vanno tutte, tranne quella che un'altra app sta leggendo. */
    @Test fun aLentCopyWaitsForItsReader() {
        val folder = temp.newFolder("copies")
        val copies = ContentCopies(folder)
        val kept = copies.make("a.txt") { it.writeText("ciao") }
        val other = copies.make("b.txt") { it.writeText("via") }
        val lent = copies.lend(CopyContent("a.txt", kept.file), "Nome.txt")
        val twice = copies.lend(CopyContent("a.txt", kept.file), "Nome.txt")
        copies.clear()
        kept.close()
        assertFalse(other.file.exists())
        assertEquals("ciao", String(lent.readBytes()))
        (lent as AutoCloseable).close()
        lent.close()
        assertEquals("ciao", String(twice.readBytes()))
        (twice as AutoCloseable).close()
        assertTrue(folder.list()!!.isEmpty())
        // prestata e finita prima di chiudere: resta finché serve a chi la guarda
        val again = copies.make("c.txt") { it.writeText("resta") }
        (copies.lend(CopyContent("c.txt", again.file), "c") as AutoCloseable).close()
        assertTrue(again.file.exists())
        again.close()
        assertTrue(folder.list()!!.isEmpty())
    }
}
