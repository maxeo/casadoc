package net.maxeo.casadoc.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Un file cifrato si legge da ogni punto, e se è cambiato in qualunque punto non si legge. */
class SealedFileTest {
    @get:Rule val temp = TemporaryFolder()
    private val random = Random(7)
    private val key = ByteArray(32) { it.toByte() }
    private val about = "prova".toByteArray()
    // l'intestazione di Tink: un byte con la sua misura, 32 di sale e 7 di prefisso del nonce
    private val head = 40
    private val tag = 16
    private val first = SealedFile.SEGMENT - head - tag
    private val next = SealedFile.SEGMENT - tag

    private fun bytes(size: Int) = ByteArray(size).also(random::nextBytes)
    private fun seal(plain: ByteArray, key: ByteArray = this.key, about: ByteArray = this.about) = ByteArrayOutputStream().also { out -> SealedFile.writer(out, key, about).use { it.write(plain) } }.toByteArray()
    private fun file(bytes: ByteArray): File = temp.newFile().apply { writeBytes(bytes) }
    private fun read(f: File, size: Int, key: ByteArray = this.key, about: ByteArray = this.about) = ChannelInput(SealedFile.open(f, key, about, size.toLong())).use { it.readBytes() }

    @Test fun everySizeComesBack() {
        for (size in listOf(0, 1, 15, 16, 17, 4096, first - 1, first, first + 1, first + next, first + next + 1, 700_000)) {
            val plain = bytes(size)
            val sealed = seal(plain)
            assertEquals("$size", SealedFile.sizeOf(size.toLong()), sealed.size.toLong())
            assertArrayEquals("$size", plain, read(file(sealed), size))
        }
    }

    @Test fun anyPoint() {
        val plain = bytes(first + 2 * next + 1234)
        SealedFile.open(file(seal(plain)), key, about, plain.size.toLong()).use { c ->
            repeat(400) {
                val from = random.nextInt(plain.size + 10)
                val b = ByteBuffer.allocate(1 + random.nextInt(5000))
                c.position(from.toLong())
                while (b.hasRemaining()) if (c.read(b) < 0) break
                assertArrayEquals(plain.copyOfRange(minOf(from, plain.size), minOf(from + b.capacity(), plain.size)), b.array().copyOf(b.position()))
            }
        }
    }

    private fun refused(name: String, sealed: ByteArray, size: Int, key: ByteArray = this.key, about: ByteArray = this.about) {
        val f = file(sealed)
        assertEquals(name, VaultProblem.DAMAGED, assertThrows(name, VaultException::class.java) { read(f, size, key, about) }.problem)
        f.delete()
    }

    @Test fun everyByteAndEveryCut() {
        for (size in listOf(0, 1, 100)) {
            val sealed = seal(bytes(size))
            for (i in sealed.indices) refused("$size, byte $i", sealed.copyOf().also { it[i] = (it[i] + 1).toByte() }, size)
            for (n in sealed.indices) refused("$size, tagliato a $n", sealed.copyOf(n), size)
            refused("$size, più lungo", sealed + 0, size)
        }
    }

    @Test fun blocks() {
        val size = first + 2 * next + 500
        val plain = bytes(size)
        val sealed = seal(plain)
        val s = SealedFile.SEGMENT
        for (i in listOf(0, 1, 33, 39, 40, s - 1, s, s + 7, 2 * s - 1, 2 * s, 3 * s - 17, 3 * s, sealed.size - 1)) refused("byte $i", sealed.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }, size)
        for (n in listOf(s, 2 * s, 3 * s, 3 * s + 16, sealed.size - 1)) refused("tagliato a $n", sealed.copyOf(n), size)
        fun swapped(a: Int, b: Int) = sealed.copyOf().also {
            sealed.copyInto(it, a * s, b * s, (b + 1) * s)
            sealed.copyInto(it, b * s, a * s, (a + 1) * s)
        }
        refused("blocchi scambiati", swapped(1, 2), size)
        // un file tagliato a un confine e con la misura giusta per quel taglio: l'ultimo blocco dice che non è l'ultimo
        refused("tagliato e misura cambiata", sealed.copyOf(2 * s), first + next)
        val other = seal(bytes(size), ByteArray(32) { 9 })
        refused("blocco di un altro file", sealed.copyOf().also { other.copyInto(it, s, s, 2 * s) }, size)
        refused("altro file intero", other, size)
        refused("altro posto", sealed, size, about = "altro".toByteArray())
    }

    /** Aprendo si controlla già la fine, anche se poi se ne legge solo un pezzo in mezzo. */
    @Test fun aCutFileDoesNotEvenOpen() {
        val size = first + 3 * next
        val f = file(seal(bytes(size)).let { it.copyOf(it.size - SealedFile.SEGMENT) })
        assertThrows(VaultException::class.java) { SealedFile.open(f, key, about, size.toLong()) }
        assertTrue("chi apre non lo tiene aperto", f.delete())
    }

    @Test fun closedWhileReading() {
        val c = SealedFile.open(file(seal(bytes(1000))), key, about, 1000)
        c.read(ByteBuffer.allocate(10))
        c.close()
        assertThrows(ClosedChannelException::class.java) { c.read(ByteBuffer.allocate(10)) }
        c.close()
    }

    /** Lo stesso formato letto senza Tink, com'è scritto in docs/vault-format.md. */
    @Test fun readWithoutTink() {
        val plain = bytes(first + next + 77)
        val sealed = seal(plain)
        val view = ByteBuffer.wrap(sealed)
        assertEquals(head, view.get().toInt())
        val salt = ByteArray(32).also(view::get)
        val prefix = ByteArray(7).also(view::get)
        fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
        val derived = hmac(hmac(salt, key), about + 1)
        val out = ByteArrayOutputStream()
        var index = 0
        while (view.hasRemaining()) {
            val b = ByteArray(minOf(view.remaining(), if (index == 0) SealedFile.SEGMENT - head else SealedFile.SEGMENT)).also(view::get)
            val nonce = ByteBuffer.allocate(12).put(prefix).putInt(index++).put(if (view.hasRemaining()) 0 else 1).array()
            out.write(Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(derived, "AES"), GCMParameterSpec(128, nonce))
                doFinal(b)
            })
        }
        assertArrayEquals(plain, out.toByteArray())
    }
}
