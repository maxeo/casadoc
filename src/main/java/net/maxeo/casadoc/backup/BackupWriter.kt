package net.maxeo.casadoc.backup

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.library.Library
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Quanto c'è da copiare. */
class BackupSize(val documents: Int, val files: Int, val bytes: Long) {
    /** Quanto peserà la copia, abbondando: i nomi, le impronte e la chiusura dei blocchi. */
    val whole get() = bytes + bytes / 4096 + files * 400L + (1 shl 20)
}

private fun Library.entries(trashed: Boolean): List<File> = atomically {
    if (trashed) trash.listFiles().orEmpty().filter { it.isDirectory } else documents.listFiles().orEmpty().filter { present(it.name) }
}

private fun filesOf(home: File): List<File> = home.walkTopDown().filter { it.isFile }.toList()

fun Library.backupSize(trash: Boolean): BackupSize {
    var documents = 0
    var files = 0
    var bytes = 0L
    for (home in entries(false) + if (trash) entries(true) else emptyList()) {
        documents++
        for (f in filesOf(home)) {
            files++
            bytes += f.length()
        }
    }
    return BackupSize(documents, files, bytes)
}

/** Una riga per file, con misura e data: cambia se cambia qualcosa. */
internal fun Library.stamps(trash: Boolean): List<String> = (listOf(false) + if (trash) listOf(true) else emptyList()).flatMap { binned ->
    entries(binned).flatMap { home -> filesOf(home).map { "$binned/${home.name}/${it.relativeTo(home).invariantSeparatorsPath}|${it.length()}|${it.lastModified()}" } }
}.sorted()

/** Che cosa mettere nella copia oltre ai documenti e alle cartelle. */
class BackupContents(val trash: Boolean, val extras: JsonObject? = null)

/** Come sotto, con una chiave nuova ricavata da [password]. */
fun Library.writeBackup(out: OutputStream, password: String?, contents: BackupContents, app: String, step: (Int, String) -> Unit) =
    writeSealed(out, password?.let(BackupKey::of), contents, app, step)

/**
 * Scrive in [out] una copia della libreria, cifrata se c'è una [key]; [step] riceve i byte man mano. Va avanti a pezzi, senza file di
 * passaggio, e intanto la libreria si può usare: di ogni documento si copia com'era quando è toccato a lui. Non chiude [out].
 */
fun Library.writeSealed(out: OutputStream, key: BackupKey?, contents: BackupContents, app: String, step: (Int, String) -> Unit) {
    val chunks = ChunkOutput(out, BackupHeader.create(key), key?.secret)
    val records = RecordWriter(chunks)
    records.json(Record.ABOUT, JsonObject("app" to JsonText(app), "created" to JsonText(OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)),
        "trash" to JsonBool(contents.trash)))
    val done = HashSet<String>()
    fun all(trashed: Boolean): Boolean {
        var some = false
        for (home in entries(trashed)) if (home.name !in done && item(records, home, trashed, step)) {
            done += home.name
            some = true
        }
        return some
    }
    // un documento può arrivare, o andare e tornare dal cestino, mentre si copiano gli altri: si finisce quando non c'è più niente di nuovo
    do {
        val some = all(false)
        val more = contents.trash && all(true)
    } while (some || more)
    records.json(Record.FOLDERS, Json.parse(String(folders().bytes())) as JsonObject)
    contents.extras?.let { records.json(Record.EXTRAS, it) }
    records.end()
    chunks.finish()
}

private const val MAX_OPEN = 100

/**
 * Un documento, com'è in un momento preciso. La libreria non cambia mai un file: ne scrive uno nuovo e lo mette al suo posto. Così basta
 * tenerla ferma mentre si aprono i file più grandi, che poi si leggono con calma; i più piccoli si copiano subito. Falso se non c'è più.
 */
private fun Library.item(records: RecordWriter, home: File, trashed: Boolean, step: (Int, String) -> Unit): Boolean {
    val open = ArrayList<Pair<String, java.io.FileInputStream>>()
    fun path(f: File) = f.relativeTo(home).invariantSeparatorsPath
    fun copy(path: String, size: Long, input: InputStream) = records.file(path, size, input) { step(it, path.substringAfterLast('/')) }
    try {
        val there = atomically {
            if (!home.isDirectory || !trashed && !present(home.name)) return@atomically false
            records.item(home.name, trashed)
            val files = filesOf(home).sortedBy { it.length() }
            for (f in files.takeLast(MAX_OPEN)) open += path(f) to f.inputStream()
            for (f in files.dropLast(MAX_OPEN)) f.inputStream().use { copy(path(f), it.channel.size(), it) }
            true
        }
        if (!there) return false
        for ((path, input) in open) copy(path, input.channel.size(), input)
        records.itemEnd()
        return true
    } finally {
        open.forEach { (_, input) -> (input as Closeable).close() }
    }
}
