package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import java.security.MessageDigest

/**
 * La cifratura RC4 dei vecchi xls. Excel usa una password sua, uguale per tutti, per i file con la struttura protetta ma senza una
 * password per aprirli: solo quelli si possono leggere.
 */
internal class XlsCipher private constructor(private val keyOf: (block: Int) -> ByteArray) {
    private val state = IntArray(256)
    private var block = -1
    private var used = 0
    private var i = 0
    private var j = 0

    /** Decifra [data] da [from] in poi; [position] è il posto nel flusso del byte [from]. */
    fun decrypt(data: ByteArray, from: Int, position: Long) {
        for (n in from until data.size) {
            val at = position + n - from
            val inside = (at % BLOCK).toInt()
            if ((at / BLOCK).toInt() != block || inside < used) start((at / BLOCK).toInt())
            while (used < inside) next()
            data[n] = (data[n].toInt() xor next()).toByte()
        }
    }

    // la chiave cambia ogni 1024 byte
    private fun start(block: Int) {
        this.block = block
        val key = keyOf(block)
        for (n in 0..255) state[n] = n
        var k = 0
        for (n in 0..255) {
            k = (k + state[n] + (key[n % key.size].toInt() and 0xff)) and 0xff
            swap(n, k)
        }
        i = 0
        j = 0
        used = 0
    }

    private fun next(): Int {
        used++
        i = (i + 1) and 0xff
        j = (j + state[i]) and 0xff
        swap(i, j)
        return state[(state[i] + state[j]) and 0xff]
    }

    private fun swap(a: Int, b: Int) {
        val x = state[a]
        state[a] = state[b]
        state[b] = x
    }

    companion object {
        private const val BLOCK = 1024
        private const val PASSWORD = "VelvetSweatshop"

        /** Dal record FILEPASS; [UnreadableException] se la password non è quella di Excel. */
        fun of(filePass: ByteArray): XlsCipher {
            val cipher = when {
                filePass.u16(0) != 1 -> null
                filePass.u16(2) == 1 -> standard(filePass)
                filePass.u16(2) in 2..4 && filePass.u16(4) == 2 -> cryptoApi(filePass)
                else -> null
            }
            return cipher ?: throw UnreadableException(tr(R.string.common_password_protected))
        }

        private fun hash(name: String, vararg parts: ByteArray): ByteArray = MessageDigest.getInstance(name).run {
            parts.forEach(::update)
            digest()
        }

        private fun number(n: Int) = ByteArray(4) { (n shr (it * 8)).toByte() }

        private fun standard(b: ByteArray): XlsCipher? {
            val salt = b.copyOfRange(6, 22)
            val short = hash("MD5", PASSWORD.toByteArray(Charsets.UTF_16LE)).copyOf(5)
            val base = hash("MD5", *Array(32) { if (it % 2 == 0) short else salt }).copyOf(5)
            return checked(b.copyOfRange(22, 54), "MD5", 16) { hash("MD5", base, number(it)) }
        }

        private fun cryptoApi(b: ByteArray): XlsCipher? {
            val headerSize = b.i32(10)
            if (headerSize !in 32..1000 || b.i32(14 + 8) != RC4) return null
            val bits = b.i32(14 + 16).let { if (it == 0) 40 else it }
            if (bits !in 40..128) return null
            val verifier = 14 + headerSize
            val base = hash("SHA-1", b.copyOfRange(verifier + 4, verifier + 20), PASSWORD.toByteArray(Charsets.UTF_16LE))
            // una chiave di 40 bit si allunga con degli zeri
            val key = { block: Int -> hash("SHA-1", base, number(block)).copyOf(bits / 8).let { if (bits == 40) it.copyOf(16) else it } }
            return checked(b.copyOfRange(verifier + 20, verifier + 36) + b.copyOfRange(verifier + 40, verifier + 60), "SHA-1", 20, key)
        }

        /** Il file ha 16 byte a caso e la loro impronta, cifrati: se tornano, la chiave è giusta. */
        private fun checked(test: ByteArray, name: String, size: Int, key: (Int) -> ByteArray): XlsCipher? {
            val cipher = XlsCipher(key)
            cipher.decrypt(test, 0, 0)
            return if (hash(name, test.copyOf(16)).contentEquals(test.copyOfRange(16, 16 + size))) XlsCipher(key) else null
        }

        private const val RC4 = 0x6801
    }
}
