package net.maxeo.casadoc.vault

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Il codice di recupero: 128 bit a caso scritti nell'alfabeto di Crockford, che non ha lettere facili da confondere, e due caratteri per
 * accorgersi di uno sbaglio prima di provare. Non si conserva da nessuna parte.
 */
class RecoveryCode private constructor(internal val secret: ByteArray) {
    /** Com'è da scrivere: sette gruppi di quattro. */
    val text: String get() = (letters(BigInteger(1, secret), BODY) + sum(secret)).chunked(4).joinToString("-")

    companion object {
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val BODY = 26

        /** I caratteri da scrivere, senza contare i trattini. */
        const val LENGTH = BODY + 2

        fun create() = RecoveryCode(Seals.random(16))

        /** Quello che si è scritto, senza spazi né trattini e con le lettere confuse già rimesse a posto. */
        fun clean(typed: String): String = typed.uppercase(java.util.Locale.ROOT).filterNot { it.isWhitespace() || it in "-–—_." }
            .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")

        /** Null se manca qualcosa o c'è un errore di scrittura. */
        fun parse(typed: String): RecoveryCode? {
            val s = clean(typed)
            if (s.length != LENGTH || s.any { it !in ALPHABET }) return null
            val value = s.take(BODY).fold(BigInteger.ZERO) { sum, c -> sum.shiftLeft(5).or(BigInteger.valueOf(ALPHABET.indexOf(c).toLong())) }
            if (value.bitLength() > 128) return null
            val bytes = value.toByteArray().let { b -> ByteArray(16).also { b.copyInto(it, maxOf(0, 16 - b.size), maxOf(0, b.size - 16)) } }
            return RecoveryCode(bytes).takeIf { sum(bytes) == s.drop(BODY) }
        }

        private fun letters(value: BigInteger, count: Int) = (count - 1 downTo 0).map { ALPHABET[value.shiftRight(it * 5).toInt() and 31] }.joinToString("")
        private fun sum(secret: ByteArray) = letters(BigInteger(1, MessageDigest.getInstance("SHA-256").digest(secret).copyOf(2)).shiftRight(6), 2)
    }
}
