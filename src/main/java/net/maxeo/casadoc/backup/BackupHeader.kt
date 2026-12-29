package net.maxeo.casadoc.backup

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32

/** Perché una copia non si legge. */
enum class BackupProblem(@StringRes val message: Int) {
    NOT_BACKUP(R.string.backup_problem_not_backup), NEWER(R.string.backup_problem_newer), PASSWORD_NEEDED(R.string.backup_problem_password_needed),
    WRONG_PASSWORD(R.string.backup_problem_wrong_password), CUT(R.string.backup_problem_cut), DAMAGED(R.string.backup_problem_damaged),
    MEMORY(R.string.backup_problem_memory), CHANGED(R.string.backup_problem_changed),

    /** La cassaforte da copiare non si legge. */
    VAULT(R.string.backup_problem_vault)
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
    val version = bytes[8].toInt()
    val protected = bytes[9].toInt() == ARGON2_AES
    val chunk = 1 shl bytes[10].toInt()
    private val lanes = bytes[11].toInt()
    private val memory = view.getInt(12)
    private val passes = view.getInt(16)
    private val prefix = bytes.copyOfRange(36, 43)

    /** Il nonce del blocco [index]: mai due uguali con la stessa chiave, e l'ultimo si distingue, così un file tagliato non passa per intero. */
    fun nonce(index: Int, last: Boolean): ByteArray = ByteBuffer.allocate(12).put(prefix).putInt(index).put(if (last) 1 else 0).array()

    /** La chiave da [password], o null se la copia non è protetta. */
    fun key(password: String?): ByteArray? {
        if (!protected) return null
        return key(BackupKey.of(password ?: throw BackupException(BackupProblem.PASSWORD_NEEDED), numbers))
    }

    /** Come sopra, con la chiave già ricavata; una ricavata con altro sale non va bene. */
    fun key(key: BackupKey?): ByteArray? {
        if (!protected) return null
        if (key == null) throw BackupException(BackupProblem.PASSWORD_NEEDED)
        if (!key.numbers.contentEquals(numbers) || !MessageDigest.isEqual(key.check, bytes.copyOfRange(CHECK, CHECK + 16))) throw BackupException(BackupProblem.WRONG_PASSWORD)
        return key.secret
    }

    /** Come si ricava la chiave dalla password: i numeri di Argon2 e il sale. */
    private val numbers get() = bytes.copyOfRange(NUMBERS, NUMBERS + BackupKey.NUMBERS)

    private fun seal() = view.putInt(CRC, crc(bytes))

    companion object {
        const val SIZE = 64
        const val VERSION = 1

        /** Con almeno una cassaforte dentro: chi conosce solo la prima chiede di aggiornare, invece di dirla rovinata. */
        const val WITH_VAULT = 2

        /** Con almeno un progetto dell'editor video, e magari anche una cassaforte. */
        const val WITH_PROJECTS = 3

        /** Con un progetto che usa novità della 0.4.14, o file che la 0.4.13 non sa rimettere: lei lo ripristinerebbe e, salvandolo, le perderebbe. */
        const val WITH_NEEDS = 4
        private const val ARGON2_AES = 1
        private const val NUMBERS = 11
        private const val CHECK = 44
        private const val CRC = 60
        private const val CHUNK_BITS = 18
        // un file ostile non deve poter chiedere ore o tutta la memoria
        private const val MAX_MEMORY = 256 * 1024
        private const val MAX_PASSES = 16

        val MAGIC = byteArrayOf(0x89.toByte(), 'C'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 13, 10, 26, 10)

        fun isBackup(head: ByteArray) = head.size >= MAGIC.size && MAGIC.indices.all { head[it] == MAGIC[it] }

        private fun crc(b: ByteArray) = CRC32().run {
            update(b, 0, CRC)
            value.toInt()
        }

        /** Un'intestazione nuova per [key], col prefisso a caso: anche con la stessa chiave due copie non hanno mai un nonce uguale. */
        fun create(key: BackupKey?, version: Int = VERSION): BackupHeader {
            val b = ByteArray(SIZE)
            ByteBuffer.wrap(b).put(MAGIC).put(version.toByte()).put((if (key == null) 0 else ARGON2_AES).toByte()).put(CHUNK_BITS.toByte())
            key?.numbers?.copyInto(b, NUMBERS)
            key?.check?.copyInto(b, CHECK)
            ByteArray(7).also(SecureRandom()::nextBytes).copyInto(b, 36)
            return BackupHeader(b).also { it.seal() }
        }

        fun read(input: InputStream): BackupHeader {
            val b = ByteArray(SIZE)
            val n = input.fill(b)
            if (n < MAGIC.size || !isBackup(b)) throw BackupException(BackupProblem.NOT_BACKUP)
            if (n > 8 && b[8].toInt() !in VERSION..WITH_NEEDS) throw BackupException(BackupProblem.NEWER)
            if (n < SIZE) throw BackupException(BackupProblem.CUT)
            val h = BackupHeader(b)
            if (h.view.getInt(CRC) != crc(b) || b[9].toInt() !in 0..ARGON2_AES || b[10].toInt() !in 12..22) throw BackupException(BackupProblem.DAMAGED)
            if (h.protected && (h.lanes !in 1..16 || h.memory !in 8 * h.lanes..MAX_MEMORY || h.passes !in 1..MAX_PASSES)) throw BackupException(BackupProblem.DAMAGED)
            return h
        }
    }
}
