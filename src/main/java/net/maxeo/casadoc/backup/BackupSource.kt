package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.vault.stamps
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Che cosa entra in una copia. Quando e dove la si fa lo decide chi la chiede, che di quello che c'è dentro non sa niente. */
interface BackupSource {
    /** Quanti byte peserà al massimo il file. */
    fun size(): Long

    /** Un'impronta di quello che entrerebbe adesso: se è quella di una copia già fatta, rifarla non aggiunge niente. Non legge i contenuti. */
    fun print(): String

    fun write(out: OutputStream, key: BackupKey?, step: (Int, String) -> Unit)

    /** Rilegge tutta la copia, e lancia se non è buona. */
    fun check(input: InputStream, key: BackupKey?)
}

/** La libreria, con quello che dice [contents]. */
class LibraryBackup(private val library: Library, private val contents: BackupContents, private val app: String) : BackupSource {
    override fun size() = library.backupSize(contents.trash, contents.vaults).whole

    override fun print(): String {
        val sha = MessageDigest.getInstance("SHA-256")
        fun add(line: String) = sha.update((line + "\n").toByteArray())
        if (contents.vaults) readable { library.vaults?.all().orEmpty().flatMap { it.stamps() } }.forEach { add("vault/$it") }
        // un file della libreria non cambia mai sul posto: se ne scrive uno nuovo, con la sua data
        library.stamps(contents.trash).forEach(::add)
        library.projects?.stamps()?.forEach { add("project/$it") }
        add(String(library.folders().bytes()))
        add("${contents.trash}|${contents.extras?.let(Json::compact)}")
        return hex(sha.digest())
    }

    override fun write(out: OutputStream, key: BackupKey?, step: (Int, String) -> Unit) = library.writeSealed(out, key, contents, app, step)

    override fun check(input: InputStream, key: BackupKey?) = checkBackup(input, key)
}

/** Conta i byte passati, in tutte le letture e scritture di un lavoro, e si ferma se si annulla. Con [total] 0 non si sa quanti saranno. */
class Meter(private val progress: Progress, private val total: Long) {
    private var done = 0L

    fun passed(n: Int, name: String = "") {
        done += n
        progress.step(if (total > 0) minOf(done, total) else done, total, name)
    }

    fun watch(input: InputStream): InputStream = object : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) passed(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) passed(it) }
    }
}
