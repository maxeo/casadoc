package net.maxeo.casadoc.backup

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.text.Normalizer

/**
 * La chiave ricavata da una password, con quello che serve a ricavarla di nuovo ([numbers]: i numeri di Argon2 e il sale, come stanno
 * nell'intestazione). Chi la conserva fa altre copie senza la password, e quelle si riaprono con la password su qualunque telefono.
 */
class BackupKey private constructor(internal val numbers: ByteArray, private val made: ByteArray) {
    internal val secret get() = made.copyOf(32)

    /** Per riconoscere una password sbagliata senza provare a decifrare. */
    internal val check get() = made.copyOfRange(32, MADE)

    /** Distingue una chiave dall'altra senza dirne niente: il sale, che sta in chiaro in ogni copia. */
    val id get() = hex(numbers.copyOfRange(9, NUMBERS))

    // coi numeri: se una versione dopo ne usasse altri, le copie fatte con questa chiave non si aprirebbero più
    fun pack(): ByteArray = numbers + made

    companion object {
        internal const val NUMBERS = 25
        private const val MADE = 48
        // la seconda scelta consigliata dalla RFC 9106, per chi non ha 2 GB da dedicarci
        private const val MEMORY = 64 * 1024
        private const val PASSES = 3
        private const val LANES = 4

        /** Una chiave nuova, con un sale a caso. Ci mette un po'. */
        fun of(password: String): BackupKey = of(password, ByteBuffer.allocate(NUMBERS).put(LANES.toByte()).putInt(MEMORY).putInt(PASSES).put(ByteArray(16).also(SecureRandom()::nextBytes)).array())

        internal fun of(password: String, numbers: ByteArray): BackupKey {
            val view = ByteBuffer.wrap(numbers)
            val lanes = view.get().toInt()
            val memory = view.getInt()
            val passes = view.getInt()
            val out = ByteArray(MADE)
            try {
                Argon2BytesGenerator().run {
                    init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
                        .withIterations(passes).withMemoryAsKB(memory).withParallelism(lanes).withSalt(numbers.copyOfRange(9, NUMBERS)).build())
                    // la stessa parola accentata può arrivare scritta in due modi
                    generateBytes(Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray(), out)
                }
            } catch (e: OutOfMemoryError) {
                throw BackupException(BackupProblem.MEMORY)
            }
            return BackupKey(numbers, out)
        }

        /** Quella di [pack]; null se non lo è. */
        fun unpack(b: ByteArray): BackupKey? = if (b.size != NUMBERS + MADE) null else BackupKey(b.copyOf(NUMBERS), b.copyOfRange(NUMBERS, b.size))
    }
}
