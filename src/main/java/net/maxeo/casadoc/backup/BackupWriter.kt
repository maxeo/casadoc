package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.entries
import net.maxeo.casadoc.files.everyFile
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.vault.itemNames
import net.maxeo.casadoc.vault.keysToCopy
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Quanto c'è da copiare. [vaults] sono le cassaforti; [codeless] se una non ha il codice di recupero, e altrove non si aprirebbe; [unreadable]
 * se una non si legge, e nella copia non può entrare. [projects] sono i progetti dell'editor video, già contati in [files] e [bytes].
 */
class BackupSize(val documents: Int, val files: Int, val bytes: Long, val vaults: Int = 0, val codeless: Boolean = false, val unreadable: Boolean = false,
    val projects: ProjectsSize = ProjectsSize()) {
    val nothing get() = documents + vaults + projects.count == 0

    /** Quanto peserà la copia, abbondando: i nomi, le impronte e la chiusura dei blocchi. */
    val whole get() = bytes + bytes / 4096 + files * 400L + (1 shl 20)
}

private fun Library.entries(trashed: Boolean): List<File> = atomically {
    // una che non si legge non è vuota: la copia riuscirebbe senza documenti, e toglierebbe le ultime in cui c'erano
    if (trashed) if (Files.notExists(trash.toPath())) emptyList() else trash.entries().filter { it.isDirectory } else documents.entries().filter { present(it.name) }
}

fun Library.backupSize(trash: Boolean, withVaults: Boolean = true): BackupSize {
    var documents = 0
    var files = 0
    var bytes = 0L
    // qui è solo una misura: a fermarsi, se qualcosa non si legge, è la copia
    fun counted(trashed: Boolean) = runCatching { entries(trashed) }.getOrDefault(emptyList())
    for (home in counted(false) + if (trash) counted(true) else emptyList()) {
        documents++
        for (f in home.walkTopDown().filter { it.isFile }) {
            files++
            bytes += f.length()
        }
    }
    // una che non si legge la copia la rifiuterà: qui si conta lo stesso, per dirlo
    var unreadable = false
    val safes = if (!withVaults) emptyList() else try {
        vaults?.all().orEmpty()
    } catch (e: IOException) {
        unreadable = true
        emptyList()
    }
    for (v in safes) for (f in v.root.walkTopDown().onEnter { it != v.incoming }) if (f.isFile) {
        files++
        bytes += f.length()
    }
    val codes = safes.map { v ->
        runCatching {
            v.itemNames()
            v.keysToCopy().first().hasCode
        }.getOrNull()
    }
    val own = runCatching { projectsSize() }.getOrDefault(ProjectsSize())
    return BackupSize(documents, files + own.files, bytes + own.bytes, if (unreadable) 1 else safes.size, false in codes, unreadable || null in codes, own)
}

/** Una riga per file, con misura e data: cambia se cambia qualcosa. */
internal fun Library.stamps(trash: Boolean): List<String> = (listOf(false) + if (trash) listOf(true) else emptyList()).flatMap { binned ->
    entries(binned).flatMap { home ->
        // col turno in mano: uno eliminato intanto non è uno che non si legge
        atomically { if (Files.notExists(home.toPath())) emptyList() else home.everyFile().map { "$binned/${home.name}/${it.relativeTo(home).invariantSeparatorsPath}|${it.length()}|${it.lastModified()}" } }
    }
}.sorted()

/** Che cosa mettere nella copia oltre ai documenti e alle cartelle. Senza [vaults] solo se una non si legge, e l'ha scelto chi la fa a mano. */
class BackupContents(val trash: Boolean, val extras: JsonObject? = null, val vaults: Boolean = true)

/** Come sotto, con una chiave nuova ricavata da [password]. */
fun Library.writeBackup(out: OutputStream, password: String?, contents: BackupContents, app: String, step: (Int, String) -> Unit) =
    writeSealed(out, password?.let(BackupKey::of), contents, app, step)

/**
 * Scrive in [out] una copia della libreria, cifrata se c'è una [key]; [step] riceve i byte man mano. Va avanti a pezzi, senza file di
 * passaggio, e intanto la libreria si può usare: di ogni documento si copia com'era quando è toccato a lui. Non chiude [out].
 */
fun Library.writeSealed(out: OutputStream, key: BackupKey?, contents: BackupContents, app: String, step: (Int, String) -> Unit) {
    val header = BackupHeader.create(key, versionFor(vaults.takeIf { contents.vaults }).let { if (projects?.all().isNullOrEmpty()) it else BackupHeader.WITH_PROJECTS })
    writeSealed(out, header, key, OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), contents, app, step)
}

/** Quello che cambia ogni volta è fuori di qui: le prove lo fissano. */
internal fun Library.writeSealed(out: OutputStream, header: BackupHeader, key: BackupKey?, created: String, contents: BackupContents, app: String, step: (Int, String) -> Unit) {
    val chunks = ChunkOutput(out, header, key?.secret)
    val records = RecordWriter(chunks)
    val place = this.vaults.takeIf { contents.vaults }
    val vaults = VaultWriter(place, records, step)
    records.json(Record.ABOUT, JsonObject("app" to JsonText(app), "created" to JsonText(created),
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
        // nata mentre si copiava: chi conosce solo la prima versione direbbe rovinata la copia
        if (header.version < BackupHeader.WITH_VAULT && readable { place?.all().orEmpty() }.isNotEmpty()) throw BackupException(BackupProblem.CHANGED)
        val safe = vaults.pass()
        // anche fra la libreria e la cassaforte: a tutte e due ferme, quello che c'è dev'essere già copiato
        val left = !some && !more && !safe && !vaults.holding { atomically { vaults.complete() && (entries(false) + if (contents.trash) entries(true) else emptyList()).all { it.name in done } } }
    } while (some || more || safe || left)
    vaults.finish()
    // dopo i documenti: se uno è entrato in cassaforte mentre si copiava, qui si sa già. Il primo progetto nato intanto aspetta la prossima copia
    if (header.version >= BackupHeader.WITH_PROJECTS) writeProjects(records, step)
    records.json(Record.FOLDERS, Json.parse(String(folders().bytes())) as JsonObject)
    contents.extras?.let { records.json(Record.EXTRAS, it) }
    records.end()
    chunks.finish()
}

/** Un documento, com'è in un momento preciso. Falso se non c'è più. */
private fun Library.item(records: RecordWriter, home: File, trashed: Boolean, step: (Int, String) -> Unit): Boolean = records.snapshot({ atomically(it) }, step) {
    if (!home.isDirectory || !trashed && !present(home.name)) null else {
        records.item(home.name, trashed)
        home.everyFile().map { it.relativeTo(home).invariantSeparatorsPath to it }
    }
}

private const val MAX_OPEN = 100

/**
 * I file che dà [begin], tutti come sono nello stesso momento; niente se dà null. Nessuno cambia mai un file: se ne scrive uno nuovo e lo si
 * mette al suo posto. Così basta tenere ferma la cartella, con [still], mentre si aprono i file più grandi, che poi si leggono con calma; i
 * più piccoli si copiano subito.
 */
internal fun RecordWriter.snapshot(still: (() -> Boolean) -> Boolean, step: (Int, String) -> Unit, read: (File) -> FileInputStream = ::FileInputStream, begin: () -> List<Pair<String, File>>?): Boolean {
    val open = ArrayList<Pair<String, FileInputStream>>()
    fun copy(path: String, input: FileInputStream) = file(path, input.channel.size(), input) { step(it, path.substringAfterLast('/')) }
    try {
        val there = still {
            val files = begin()?.sortedBy { it.second.length() } ?: return@still false
            for ((path, f) in files.takeLast(MAX_OPEN)) open += path to read(f)
            for ((path, f) in files.dropLast(MAX_OPEN)) read(f).use { copy(path, it) }
            true
        }
        if (!there) return false
        for ((path, input) in open) copy(path, input)
        itemEnd()
        return true
    } finally {
        open.forEach { (_, input) -> input.close() }
    }
}
