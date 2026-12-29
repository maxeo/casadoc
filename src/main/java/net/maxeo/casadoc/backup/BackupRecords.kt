package net.maxeo.casadoc.backup

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.VideoProjects
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

// Quello che c'è dentro i blocchi: una fila di voci (docs/backup-format.md). Niente è compresso: quello che si estrae pesa quanto si è letto.

internal enum class Record { ABOUT, ITEM, FILE, ITEM_END, FOLDERS, EXTRAS, END, VAULT, PROJECT }

/** Un file di un documento: [path] parte dalla cartella del documento. */
internal data class BackupFile(val path: String, val size: Long, val sha: String)

internal fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

internal class RecordWriter(out: OutputStream) {
    private val out = DataOutputStream(out)
    private val buffer = ByteArray(64 * 1024)
    private var items = 0L
    private var files = 0L
    private var vaults = 0
    private var projects = 0L

    fun json(type: Record, o: JsonObject) {
        val b = Json.compact(o).toByteArray()
        out.writeByte(type.ordinal)
        out.writeInt(b.size)
        out.write(b)
    }

    fun item(id: String, trashed: Boolean) {
        items++
        json(Record.ITEM, JsonObject("id" to JsonText(id), "trash" to JsonBool(trashed)))
    }

    /** Un pezzo della cassaforte [number], che ne può avere tanti; finisce come un documento. */
    fun vault(number: Int, id: String) {
        vaults = maxOf(vaults, number + 1)
        json(Record.VAULT, JsonObject("number" to JsonNumber(number.toLong()), "id" to JsonText(id)))
    }

    /** Un progetto dell'editor video; [base] è dove l'app tiene i suoi file, da cui partono certi percorsi scritti dentro. Finisce come un documento. */
    fun project(id: String, base: String) {
        projects++
        json(Record.PROJECT, JsonObject("id" to JsonText(id), "files" to JsonText(base)))
    }

    /** [size] byte di [input], né più né meno: la misura è già scritta davanti. */
    fun file(path: String, size: Long, input: InputStream, step: (Int) -> Unit) {
        files++
        val name = path.toByteArray()
        out.writeByte(Record.FILE.ordinal)
        out.writeShort(name.size)
        out.write(name)
        out.writeLong(size)
        val sha = MessageDigest.getInstance("SHA-256")
        var left = size
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException("un file si è accorciato mentre si copiava")
            out.write(buffer, 0, n)
            sha.update(buffer, 0, n)
            left -= n
            step(n)
        }
        out.write(sha.digest())
    }

    fun itemEnd() = out.writeByte(Record.ITEM_END.ordinal)

    fun end() = json(Record.END, JsonObject("items" to JsonNumber(items), "files" to JsonNumber(files), "vaults" to if (vaults > 0) JsonNumber(vaults.toLong()) else null,
        "projects" to if (projects > 0) JsonNumber(projects) else null))
}

/** Chi guarda una copia mentre si legge. Quello che riceve è già autenticato, ma non per questo è ben fatto. */
internal interface BackupVisitor {
    fun about(o: JsonObject) {}
    fun item(id: String, trashed: Boolean) {}

    /** Il contenuto di un file; quello che non si legge si controlla lo stesso. */
    fun file(path: String, size: Long, input: InputStream) {}
    fun itemEnd(files: List<BackupFile>) {}
    fun folders(o: JsonObject) {}

    /** Un pezzo di una cassaforte: quello che c'è dentro è già controllato. */
    fun vault(v: VaultFound) {}
    fun vaultFile(path: String, size: Long, input: InputStream) {}

    /** Tutte, a copia finita. */
    fun vaults(all: List<VaultFound>) {}
    fun extras(o: JsonObject) {}

    /** Un progetto dell'editor video, fatto da un'app che teneva i suoi file in [base]. */
    fun project(id: String, base: String) {}
    fun projectFile(path: String, size: Long, input: InputStream) {}
    fun projectEnd(files: List<BackupFile>) {}
}

/** Legge tutta la copia [source], fino in fondo, dicendola a [visitor]; lancia [BackupException] al primo byte che non torna. */
internal fun readBackup(source: InputStream, password: String?, visitor: BackupVisitor) = readBackup(source, visitor) { it.key(password) }

/** Legge tutta la copia [source] solo per sapere se è buona. */
internal fun checkBackup(source: InputStream, key: BackupKey?) = readBackup(source, object : BackupVisitor {}) { it.key(key) }

private fun readBackup(source: InputStream, visitor: BackupVisitor, key: (BackupHeader) -> ByteArray?) {
    val header = BackupHeader.read(source)
    val input = DataInputStream(ChunkInput(source, header, key(header)))
    try {
        RecordReader(input, visitor, header.version).read()
    } catch (e: EOFException) {
        throw BackupException(BackupProblem.DAMAGED)
    } catch (e: JsonException) {
        throw BackupException(BackupProblem.DAMAGED)
    } catch (e: OutOfMemoryError) {
        throw BackupException(BackupProblem.MEMORY)
    }
}

private class RecordReader(private val input: DataInputStream, private val visitor: BackupVisitor, private val version: Int) {
    private val buffer = ByteArray(64 * 1024)
    private var items = 0L
    private var files = 0L
    private var inside: ArrayList<BackupFile>? = null
    private val seen = HashSet<String>()
    private val vaults = VaultReader()
    private val projects = HashSet<String>()

    /** Che cosa è [inside]: un documento, un pezzo di una cassaforte o un progetto. */
    private var kind = Record.ITEM

    private fun bad(): Nothing = throw BackupException(BackupProblem.DAMAGED)

    private fun json(max: Int = MAX_SHORT): JsonObject {
        val size = input.readInt()
        if (size !in 0..max) bad()
        // non si prenota la memoria sulla parola del file
        val data = java.io.ByteArrayOutputStream(minOf(size, buffer.size))
        var left = size
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size))
            if (n < 0) throw EOFException()
            data.write(buffer, 0, n)
            left -= n
        }
        return Json.parse(data.toByteArray().decodeToString()) as? JsonObject ?: bad()
    }

    fun read() {
        if (input.readUnsignedByte() != Record.ABOUT.ordinal) bad()
        visitor.about(json())
        while (true) {
            val type = Record.entries.getOrNull(input.readUnsignedByte()) ?: bad()
            if ((inside != null) != (type == Record.FILE || type == Record.ITEM_END)) bad()
            when (type) {
                Record.ABOUT -> bad()
                Record.ITEM -> {
                    val o = json()
                    val id = o["id"].text ?: bad()
                    if (!ID.matches(id)) bad()
                    items++
                    begin(Record.ITEM)
                    visitor.item(id, (o["trash"] as? JsonBool)?.value ?: bad())
                }
                Record.FILE -> file(inside!!)
                Record.ITEM_END -> {
                    val files = inside!!
                    when (kind) {
                        Record.VAULT -> vaults.end(files)
                        Record.PROJECT -> if (files.none { it.path == PROJECT }) bad() else visitor.projectEnd(files)
                        else -> visitor.itemEnd(files)
                    }
                    inside = null
                }
                Record.VAULT -> {
                    if (version < BackupHeader.WITH_VAULT) bad()
                    val o = json()
                    val number = (o["number"] as? JsonNumber)?.raw?.toIntOrNull() ?: bad()
                    visitor.vault(vaults.begin(number, o["id"].text ?: bad()))
                    begin(Record.VAULT)
                }
                Record.PROJECT -> {
                    if (version < BackupHeader.WITH_PROJECTS) bad()
                    val o = json()
                    val id = o["id"].text ?: bad()
                    if (!VideoProjects.validId(id) || !projects.add(id)) bad()
                    begin(Record.PROJECT)
                    visitor.project(id, o["files"].text ?: bad())
                }
                Record.FOLDERS -> visitor.folders(json(MAX_JSON))
                Record.EXTRAS -> visitor.extras(json(MAX_JSON))
                Record.END -> {
                    val o = json()
                    val all = vaults.done()
                    if (((o["vaults"] as? JsonNumber)?.raw ?: "0") != "${all.size}" || ((o["projects"] as? JsonNumber)?.raw ?: "0") != "${projects.size}") bad()
                    if ((o["items"] as? JsonNumber)?.raw != "$items" || (o["files"] as? JsonNumber)?.raw != "$files" || input.read() >= 0) bad()
                    visitor.vaults(all)
                    return
                }
            }
        }
    }

    private fun begin(what: Record) {
        kind = what
        inside = ArrayList()
        seen.clear()
    }

    private fun file(all: ArrayList<BackupFile>) {
        val path = ByteArray(input.readUnsignedShort()).also(input::readFully).decodeToString()
        val size = input.readLong()
        if (size < 0 || !safe(path) || !seen.add(path) || all.size >= MAX_FILES) bad()
        files++
        val content = Content(size)
        if (kind == Record.VAULT) {
            // chi scrive e chi controlla leggono tutti e due: di qui passano solo cose piccole
            val kept = if (vaults.reads(path, size)) content.readBytes() else null
            vaults.file(path, size, kept)
            visitor.vaultFile(path, size, kept?.inputStream() ?: content)
        } else if (kind == Record.PROJECT) {
            if (!inProject(path, size, version)) bad()
            visitor.projectFile(path, size, content)
        } else visitor.file(path, size, content)
        while (content.read(buffer) >= 0) Unit
        val sha = content.sha.digest()
        if (!sha.contentEquals(ByteArray(32).also(input::readFully))) bad()
        all += BackupFile(path, size, hex(sha))
    }

    private inner class Content(private var left: Long) : InputStream() {
        val sha: MessageDigest = MessageDigest.getInstance("SHA-256")

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val n = input.read(b, off, minOf(left, len.toLong()).toInt())
            if (n < 0) throw EOFException()
            sha.update(b, off, n)
            left -= n
            return n
        }
    }

    private companion object {
        const val MAX_JSON = 8 * 1024 * 1024

        /** Le voci con dentro solo un id, una data o dei conti. */
        const val MAX_SHORT = 64 * 1024

        /** Un casadoc ne ha al più 50.000, ma una cartella nel cestino ha tutti i suoi documenti. */
        const val MAX_FILES = 2_000_000
        val ID = Regex("[A-Za-z0-9-]{1,64}")

        /** Un percorso che resta nella cartella in cui lo si estrae, su qualunque disco. */
        fun safe(path: String): Boolean = path.length <= 4096 && '\\' !in path && path.none { it.isISOControl() } &&
            path.split('/').let { parts -> parts.size <= 40 && parts.all { it.isNotBlank() && it != "." && it != ".." && it.toByteArray().size <= 255 } }
    }
}
