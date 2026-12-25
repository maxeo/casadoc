package net.maxeo.casadoc.backup

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.zip.CRC32

/** Perché una copia non si legge. */
enum class BackupProblem(@StringRes val message: Int) {
    NOT_BACKUP(R.string.backup_problem_not_backup), NEWER(R.string.backup_problem_newer), PASSWORD_NEEDED(R.string.backup_problem_password_needed),
    WRONG_PASSWORD(R.string.backup_problem_wrong_password), CUT(R.string.backup_problem_cut), DAMAGED(R.string.backup_problem_damaged),
    MEMORY(R.string.backup_problem_memory), CHANGED(R.string.backup_problem_changed)
}

class BackupException(val problem: BackupProblem) : IOException(problem.name), ShownProblem {
    override val text = UiText(problem.message)
}

internal fun InputStream.fill(b: ByteArray, size: Int = b.size): Int {
    var at = 0
    while (at < size) {
        val n = read(b, at, size - at)
        if (n < 0) break
        at += n
    }
    return at
}

/** I primi [SIZE] byte di una copia (docs/backup-format.md): come è protetta e con che numeri. Entrano nell'autenticazione di ogni blocco. */
internal class BackupHeader private constructor(val bytes: ByteArray) {
    private val view = ByteBuffer.wrap(bytes)
    val protected = bytes[9].toInt() == ARGON2_AES
    val chunk = 1 shl bytes[10].toInt()
    private val lanes = bytes[11].toInt()
    private val memory = view.getInt(12)
    private val passes = view.getInt(16)
    private val salt = bytes.copyOfRange(20, 36)
    private val prefix = bytes.copyOfRange(36, 43)

    /** Il nonce del blocco [index]: mai due uguali con la stessa chiave, e l'ultimo si distingue, così un file tagliato non passa per intero. */
    fun nonce(index: Int, last: Boolean): ByteArray = ByteBuffer.allocate(12).put(prefix).putInt(index).put(if (last) 1 else 0).array()

    /** La chiave da [password], o null se la copia non è protetta. */
    fun key(password: String?): ByteArray? {
        if (!protected) return null
        val made = derive(password ?: throw BackupException(BackupProblem.PASSWORD_NEEDED))
        if (!MessageDigest.isEqual(made.copyOfRange(32, 48), bytes.copyOfRange(CHECK, CHECK + 16))) throw BackupException(BackupProblem.WRONG_PASSWORD)
        return made.copyOf(32)
    }

    // 32 byte di chiave e 16 per riconoscere una password sbagliata senza provare a decifrare
    private fun derive(password: String): ByteArray {
        val out = ByteArray(48)
        try {
            Argon2BytesGenerator().run {
                init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withIterations(passes).withMemoryAsKB(memory).withParallelism(lanes).withSalt(salt).build())
                // la stessa parola accentata può arrivare scritta in due modi
                generateBytes(Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray(), out)
            }
        } catch (e: OutOfMemoryError) {
            throw BackupException(BackupProblem.MEMORY)
        }
        return out
    }

    private fun seal() = view.putInt(CRC, crc(bytes))

    companion object {
        const val SIZE = 64
        const val VERSION = 1
        private const val ARGON2_AES = 1
        private const val CHECK = 44
        private const val CRC = 60
        private const val CHUNK_BITS = 18
        // la seconda scelta consigliata dalla RFC 9106, per chi non ha 2 GB da dedicarci
        private const val MEMORY = 64 * 1024
        private const val PASSES = 3
        private const val LANES = 4
        // un file ostile non deve poter chiedere ore o tutta la memoria
        private const val MAX_MEMORY = 256 * 1024
        private const val MAX_PASSES = 16

        val MAGIC = byteArrayOf(0x89.toByte(), 'C'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 13, 10, 26, 10)

        fun isBackup(head: ByteArray) = head.size >= MAGIC.size && MAGIC.indices.all { head[it] == MAGIC[it] }

        private fun crc(b: ByteArray) = CRC32().run {
            update(b, 0, CRC)
            value.toInt()
        }

        /** Un'intestazione nuova, con sale e prefisso a caso, e la sua chiave. */
        fun create(password: String?): Pair<BackupHeader, ByteArray?> {
            val b = ByteArray(SIZE)
            val random = SecureRandom()
            ByteBuffer.wrap(b).put(MAGIC).put(VERSION.toByte()).put((if (password == null) 0 else ARGON2_AES).toByte()).put(CHUNK_BITS.toByte())
            if (password != null) {
                ByteBuffer.wrap(b, 11, 9).put(LANES.toByte()).putInt(MEMORY).putInt(PASSES)
                ByteArray(16).also(random::nextBytes).copyInto(b, 20)
            }
            ByteArray(7).also(random::nextBytes).copyInto(b, 36)
            val header = BackupHeader(b)
            val made = password?.let(header::derive)
            made?.copyInto(b, CHECK, 32, 48)
            header.seal()
            return header to made?.copyOf(32)
        }

        fun read(input: InputStream): BackupHeader {
            val b = ByteArray(SIZE)
            val n = input.fill(b)
            if (n < MAGIC.size || !isBackup(b)) throw BackupException(BackupProblem.NOT_BACKUP)
            if (n > 8 && b[8].toInt() != VERSION) throw BackupException(BackupProblem.NEWER)
            if (n < SIZE) throw BackupException(BackupProblem.CUT)
            val h = BackupHeader(b)
            if (h.view.getInt(CRC) != crc(b) || b[9].toInt() !in 0..ARGON2_AES || b[10].toInt() !in 12..22) throw BackupException(BackupProblem.DAMAGED)
            if (h.protected && (h.lanes !in 1..16 || h.memory !in 8 * h.lanes..MAX_MEMORY || h.passes !in 1..MAX_PASSES)) throw BackupException(BackupProblem.DAMAGED)
            return h
        }
    }
}
