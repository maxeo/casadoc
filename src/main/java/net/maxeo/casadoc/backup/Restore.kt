package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.FOLDERS_TO_ADD
import net.maxeo.casadoc.library.VAULTS_TO_ADD
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.MAX_FOLDERS
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.library.adoptRestored
import net.maxeo.casadoc.library.matchFolders
import net.maxeo.casadoc.library.sane
import net.maxeo.casadoc.vault.VaultDisk
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** Come torna una cassaforte, sempre chiusa. */
enum class VaultBack {
    /** C'è già, identica: non si aggiunge niente. */
    SAME,

    /** Qui non ce n'era una: si apre col codice di recupero di allora. */
    CODE,

    /** Come sopra, ma il codice non ce l'ha: si apre solo con la chiave di questo telefono, se c'è ancora. */
    PHONE,

    /** È la stessa che c'è qui: quello che manca si aggiunge dopo la prossima apertura, o col codice di allora se intanto è cambiato. */
    LATER,

    /** È un'altra: resta a parte finché non si apre, col suo codice o senza codice con la chiave di questo telefono. */
    OTHER_CODE, OTHER_PHONE
}

/** Una cassaforte della copia: [name] è come si chiamerà la sua cartella, null se c'è già. */
class VaultPlan internal constructor(val back: VaultBack, val bytes: Long, internal val files: Int, internal val digest: String, internal val name: String?)

/** Che cosa farà un ripristino: si decide leggendo tutta la copia prima di scrivere un solo file. */
class RestorePlan internal constructor(
    /** Quando è stata fatta la copia, come sta scritto dentro. */
    val created: String?,
    /** Per ogni voce della copia, nell'ordine, l'impronta e l'id che prenderà; null se quella voce qui c'è già. */
    internal val items: List<Pair<String, String?>>,
    internal val folders: Map<String, String>, internal val newFolders: List<LibraryFolder>,
    /** Le voci di qui prese per uguali a una della copia, con la data che avevano. */
    internal val same: Map<File, ByteArray>,
    internal val renamed: Map<String, String>,
    val added: Int, val trashed: Int, val bytes: Long, internal val files: Int, val extras: JsonObject?,
    /** Le cassaforti della copia, nell'ordine. */
    val vaults: List<VaultPlan> = emptyList(),
    /** I progetti dell'editor video. */
    val projects: ProjectsPlan = ProjectsPlan(),
    /** L'id che qui ha, o prenderà, ogni documento della copia. */
    internal val places: Map<String, String> = emptyMap(),
) {
    val present get() = same.size
    val nothing get() = added + trashed == 0 && newFolders.isEmpty() && vaults.all { it.name == null } && projects.added == 0
}

internal fun digestOf(parts: Iterable<String>) = hex(MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\n").toByteArray()))

private const val DOC = Library.DOCUMENTS + "/"
private const val CONTENT = Library.CONTENT + "/"
private const val FILE = Library.FILE + "/"

/** Se [path] è uno di quelli che una voce può avere, documento o cartella eliminata che sia. */
private fun allowed(path: String, trashed: Boolean, inner: Boolean = false): Boolean = when {
    path == Library.INFO || path.startsWith(CONTENT) -> true
    path.startsWith(FILE) -> '/' !in path.removePrefix(FILE)
    inner || !trashed -> false
    path == Library.DELETED || path == Library.FOLDER -> true
    path.startsWith(DOC) -> path.removePrefix(DOC).let { '/' in it && Regex("[A-Za-z0-9-]{1,64}").matches(it.substringBefore('/')) && allowed(it.substringAfter('/'), trashed = false, inner = true) }
    else -> false
}

/** Un file dentro `content/` che un documento non può avere: chi l'ha messo lì non è l'app, e non si ripristina. */
private fun stray(path: String): Boolean {
    val name = (if (path.startsWith(DOC)) path.removePrefix(DOC).substringAfter('/') else path).let { if (it.startsWith(CONTENT)) it.removePrefix(CONTENT) else return false }
    val rest = name.substringAfter('/', "")
    return !(name == CasadocFormat.MANIFEST || name == CasadocFormat.TEXT || CasadocFormat.validExtraJson(name) || CasadocFormat.validExtensionPath(name) || when (name.substringBefore('/')) {
        "images" -> CasadocFormat.validImageName(rest)
        "audio" -> CasadocFormat.validAudioName(rest)
        "attachments" -> CasadocFormat.validAttachmentName(rest)
        else -> false
    })
}

/** Se la libreria legge [path] tutto in memoria a ogni avvio: un allegato no, anche se è un json. */
private fun readWhole(path: String): Boolean = (if (path.startsWith(DOC)) path.removePrefix(DOC).substringAfter('/') else path).let { p ->
    p == Library.INFO || p == Library.FOLDER || p == CONTENT + CasadocFormat.TEXT || p.startsWith(CONTENT) && p.endsWith(".json") && '/' !in p.removePrefix(CONTENT)
}

/** Il contenuto di una voce, senza le cose dell'app. [size] serve a non leggere i file che uguali non possono essere. */
private class Contents(files: List<BackupFile>) {
    // il nome di un file che non è un casadoc si guarda a parte: rimettendolo a posto può aver preso un « (2)»
    val name = files.firstOrNull { it.path.startsWith(FILE) }?.path?.removePrefix(FILE)
    private val own = files.filter { f -> f.path.startsWith(CONTENT) || f.path.startsWith(FILE) || f.path.startsWith(DOC) && !f.path.endsWith("/" + Library.INFO) || f.path == Library.FOLDER }
    val digest = digestOf(own.map { "${if (it.path.startsWith(FILE)) FILE else it.path}|${it.size}|${it.sha}" }.sorted())
    val size = "${own.size}|${own.sumOf { it.size }}"
}

internal fun shaOf(f: File): String = f.inputStream().use { input ->
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        sha.update(buffer, 0, n)
    }
    hex(sha.digest())
}

private val NUMBERED = Regex(" \\(\\d+\\)$")

private fun sameName(a: String?, b: String?): Boolean {
    if (a == null || b == null) return a == b
    fun base(x: String) = FileNames.split(x, false).let { (name, extension) -> name.replace(NUMBERED, "") + extension }
    return a == b || base(a) == base(b)
}

/** Un documento o una voce del cestino che c'è già. */
private class Known(val home: File, private val files: List<File>) {
    private fun list(sha: (File) -> String) = files.map { BackupFile(it.relativeTo(home).invariantSeparatorsPath, it.length(), sha(it)) }
    val contents = Contents(list { "" })

    // quello che c'è si legge solo se potrebbe essere uguale; se intanto cambia, uguale non è
    val digest: String? by lazy {
        try {
            Contents(list(::shaOf)).digest
        } catch (e: IOException) {
            null
        }
    }
}

private fun stamp(home: File): ByteArray = File(home, Library.INFO).takeIf { it.isFile }?.readBytes() ?: ByteArray(0)

/**
 * Legge e controlla tutta la copia che [source] dà, e la confronta con la libreria: quello che c'è già identico non si aggiunge, quello che
 * è diverso si tiene accanto. Con [trash] rimette anche il cestino. Non scrive niente. [seen] riceve i byte riletti qui, a copia già letta, e
 * può lanciare per fermarsi.
 */
fun Library.planRestore(source: InputStream, password: String?, trash: Boolean, seen: (Int) -> Unit = {}): RestorePlan {
    val known = atomically {
        // l'id di una voce rimessa non deve essere già di un'altra, nemmeno dentro una cartella nel cestino
        val bin = this.trash.listFiles().orEmpty().filter { it.isDirectory }
        (documents.listFiles().orEmpty().filter { present(it.name) } + bin).map { home -> Known(home, home.walkTopDown().filter { it.isFile }.toList()) }
    }
    // anche quelli dei progetti: uno con l'id di un documento sarebbe scambiato per lui
    val taken = projects?.folder?.list().orEmpty().mapTo(HashSet()) { it.removeSuffix(".json") }
    known.flatMapTo(taken) { k -> listOf(k.home.name) + File(k.home, Library.DOCUMENTS).list().orEmpty() }
    val alike = known.groupByTo(HashMap()) { (it.home.parentFile == this.trash) to it.contents.size }
    val same = LinkedHashMap<File, ByteArray>()
    val renamed = HashMap<String, String>()
    val items = ArrayList<Pair<String, String?>>()
    var about = JsonObject()
    var theirs = FolderTree()
    var extras: JsonObject? = null
    var added = 0
    var trashed = 0
    var bytes = 0L
    var count = 0
    var safes = emptyList<VaultPlan>()
    val places = HashMap<String, String>()
    val montages = ArrayList<ProjectFound>()

    fun fresh(id: String) = (if (id in taken) UUID.randomUUID().toString() else id).also { taken += it }

    readBackup(source, password, object : BackupVisitor {
        private var id = ""
        private var binned = false

        override fun about(o: JsonObject) {
            about = o
        }

        override fun item(id: String, trashed: Boolean) {
            this.id = id
            binned = trashed
        }

        override fun file(path: String, size: Long, input: InputStream) {
            if (!allowed(path, binned) || readWhole(path) && size > CasadocFormat.MAX_STORED_BYTES) throw BackupException(BackupProblem.DAMAGED)
        }

        override fun itemEnd(files: List<BackupFile>) {
            val contents = Contents(files)
            if (binned && !trash) {
                items += contents.digest to null
                return
            }
            val near = alike[binned to contents.size].orEmpty().sortedByDescending { it.home.name == id }
            val twin = near.firstOrNull { k -> k.home !in same && (k.home.name == id || sameName(k.contents.name, contents.name)) && k.digest == contents.digest }
            if (twin != null) {
                same[twin.home] = stamp(twin.home)
                places[id] = twin.home.name
                items += contents.digest to null
                return
            }
            items += contents.digest to fresh(id).also { places[id] = it }
            files.filter { it.path.startsWith(DOC) }.map { it.path.removePrefix(DOC).substringBefore('/') }.distinct().forEach { inner -> fresh(inner).let { if (it != inner) renamed["$id/$inner"] = it } }
            if (binned) trashed++ else added++
            bytes += files.sumOf { it.size }
            count += files.size
        }

        override fun folders(o: JsonObject) {
            theirs = try {
                FolderTree.list(Json.compact(o)).also { if (it.size > MAX_FOLDERS) throw BackupException(BackupProblem.DAMAGED) }.let(::FolderTree)
            } catch (e: RuntimeException) {
                throw BackupException(BackupProblem.DAMAGED)
            }
            if (!theirs.sane) throw BackupException(BackupProblem.DAMAGED)
        }

        override fun extras(o: JsonObject) {
            extras = o
        }

        override fun vaults(all: List<VaultFound>) {
            safes = planVaults(all, seen)
        }

        private var base = ""
        private var montage = ByteArray(0)

        override fun project(id: String, base: String) {
            this.id = id
            this.base = base
        }

        override fun projectFile(path: String, size: Long, input: InputStream) {
            if (path == PROJECT) montage = input.readBytes()
        }

        override fun projectEnd(files: List<BackupFile>) {
            montages += ProjectFound.of(id, base, montage, files)
        }
    })
    val (map, new) = matchFolders(theirs, folders())
    return RestorePlan(about["created"].text, items, map, new, same, renamed, added, trashed, bytes, count, extras, safes, planProjects(montages, places, ::fresh), places)
}

private fun Library.planVaults(all: List<VaultFound>, seen: (Int) -> Unit): List<VaultPlan> {
    if (all.isEmpty()) return emptyList()
    val place = checkNotNull(vaults)
    var home = place.home()?.let { f -> f.root.name }
    return all.map { v ->
        val back = when {
            v.isWholeIn(place, seen) -> VaultBack.SAME
            home == null -> (if (v.hasCode) VaultBack.CODE else VaultBack.PHONE).also { home = v.id }
            home == v.id -> VaultBack.LATER
            else -> if (v.hasCode) VaultBack.OTHER_CODE else VaultBack.OTHER_PHONE
        }
        // in fila come nella copia: se di qui non ce n'è una, la prima diventa quella di casa
        VaultPlan(back, v.bytes, v.files.size, v.digest, if (back == VaultBack.SAME) null else "${v.number.toString().padStart(3, '0')}-${UUID.randomUUID()}")
    }
}

/**
 * Aggiunge alla libreria quello che dice [plan], rileggendo la stessa copia. Fino all'ultimo istante la libreria non cambia: se si annulla,
 * la copia si rompe o l'app muore resta com'era. [step] è per le prove, chiamato prima di ogni spostamento finale; [seen] come in [planRestore].
 */
fun Library.restoreBackup(source: InputStream, password: String?, plan: RestorePlan, step: () -> Unit = {}, seen: (Int) -> Unit = {}) {
    if (plan.nothing) return
    // ogni file occupa blocchi interi del disco
    val safes = plan.vaults.filter { it.name != null }
    if (plan.bytes + plan.projects.size + safes.sumOf { it.bytes } + (plan.files + plan.projects.files + safes.sumOf { it.files }) * 4096L > free() - CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
    val staged = atomically { temporary() }
    try {
        staged.mkdirs()
        var index = 0
        var found = emptyList<VaultFound>()
        val montages = ProjectsBack(this, plan, staged)
        readBackup(source, password, object : BackupVisitor {
            private var home: File? = null
            private var id = ""
            private var binned = false

            override fun item(id: String, trashed: Boolean) {
                this.id = id
                binned = trashed
                val target = plan.items.getOrNull(index)?.second
                home = target?.let { File(staged, "${if (trashed) "trash" else Library.DOCUMENTS}/$it") }?.also { it.mkdirs() }
            }

            override fun file(path: String, size: Long, input: InputStream) {
                val home = home ?: return
                if (!allowed(path, binned)) throw BackupException(BackupProblem.DAMAGED)
                if (stray(path)) return
                store(File(home, placed(path)), size, input)
            }

            // il nome vero di un file passa dalle stesse regole di uno importato; un documento dentro una cartella eliminata può avere un id nuovo
            private fun placed(path: String): String = when {
                path.startsWith(FILE) -> FILE + Library.realName(path.removePrefix(FILE))
                path.startsWith(DOC) -> path.removePrefix(DOC).let { rest -> rest.substringBefore('/').let { DOC + (plan.renamed["$id/$it"] ?: it) + "/" + placed(rest.substringAfter('/')) } }
                else -> path
            }

            override fun itemEnd(files: List<BackupFile>) {
                val expected = plan.items.getOrNull(index++)
                if (expected == null || Contents(files).digest != expected.first) throw BackupException(BackupProblem.CHANGED)
                home?.let { settle(it, plan) }
            }

            override fun vault(v: VaultFound) {
                home = null
                if (v.number >= plan.vaults.size) throw BackupException(BackupProblem.CHANGED)
                home = plan.vaults[v.number].name?.let { File(staged, "$VAULTS_TO_ADD/$it") }?.also { for (x in listOf("items", "incoming")) File(it, x).mkdirs() }
            }

            // il percorso l'ha già controllato chi legge
            override fun vaultFile(path: String, size: Long, input: InputStream) {
                home?.let { File(it, path) }?.let {
                    store(it, size, input)
                    VaultDisk.hide(it)
                }
            }

            override fun vaults(all: List<VaultFound>) {
                found = all
            }

            private var base = ""
            private var montage = ByteArray(0)

            override fun project(id: String, base: String) {
                this.id = id
                this.base = base
            }

            override fun projectFile(path: String, size: Long, input: InputStream) {
                if (path == PROJECT) montage = input.readBytes() else if (montages.wanted) store(montages.aside(path.substringAfterLast('/')), size, input)
            }

            override fun projectEnd(files: List<BackupFile>) = montages.settle(ProjectFound.of(id, base, montage, files))
        })
        if (index != plan.items.size) throw BackupException(BackupProblem.CHANGED)
        montages.finish()
        if (found.map { it.digest } != plan.vaults.map { it.digest }) throw BackupException(BackupProblem.CHANGED)
        File(staged, VAULTS_TO_ADD).walkBottomUp().forEach { if (it.isDirectory) vaults!!.disk.sync(it) }
        write(File(staged, FOLDERS_TO_ADD), JsonFolders.bytes(plan.newFolders))
        // rileggere i file può essere lungo: si fa prima di fermare la libreria, e lì si guarda solo che non sia cambiato niente
        val same = found.filter { v -> plan.vaults[v.number].name == null }
        if (same.any { !it.isWholeIn(vaults!!, seen) }) throw BackupException(BackupProblem.CHANGED)
        adoptRestored(staged, {
            // quello che si era trovato identico dev'essere ancora qui: se no mancherebbe senza che si sappia
            if (plan.same.any { (home, before) -> !home.isDirectory || !stamp(home).contentEquals(before) }) throw BackupException(BackupProblem.CHANGED)
            if (same.any { !it.isIn(vaults!!) }) throw BackupException(BackupProblem.CHANGED)
            montages.check()
        }, step)
    } finally {
        // a cose fatte non c'è già più
        staged.deleteRecursively()
    }
}

private fun Library.store(target: File, size: Long, input: InputStream) {
    if (size > free() - CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
    val buffer = ByteArray(64 * 1024)
    fun <T> disk(block: () -> T) = try {
        block()
    } catch (e: IOException) {
        throw StorageException(UiText(CasadocReader.NO_SPACE))
    }
    disk {
        target.parentFile!!.mkdirs()
        FileOutputStream(target)
    }.use { out ->
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            disk { out.write(buffer, 0, n) }
        }
        disk { out.fd.sync() }
    }
}

// le cartelle della copia diventano quelle di qui, e nel cestino i giorni ripartono da adesso: se no si svuoterebbe al prossimo avvio
private fun Library.settle(home: File, plan: RestorePlan) {
    fun folder(id: String?) = id?.let { plan.folders[it] ?: it }
    val inner = File(home, Library.DOCUMENTS)
    val gone = home.parentFile!!.name == "trash"
    if (gone) write(File(home, Library.DELETED), moment())
    if (File(home, Library.FOLDER).isFile || inner.isDirectory) {
        inner.mkdirs()
        val file = File(home, Library.FOLDER)
        try {
            val o = Json.parse(file.readText()) as? JsonObject
            folder(o?.get("parent").text)?.let { write(file, Json.write(o!!.with("parent", JsonText(it))).toByteArray()) }
        } catch (e: JsonException) {
            // i documenti si ripristinano lo stesso, senza le cartelle
        } catch (e: java.io.FileNotFoundException) {
        }
        return
    }
    refile(home, folder(folderIn(home)))
}

private object JsonFolders {
    // nell'ordine dato, da chi contiene a chi è contenuto: il genitore può essere una cartella che c'è già, e FolderTree qui non la conosce
    fun bytes(all: List<LibraryFolder>) = Json.write(JsonObject("folders" to JsonArray(all.map { JsonObject("id" to JsonText(it.id), "name" to JsonText(it.name), "parent" to it.parent?.let(::JsonText)) }))).toByteArray()
}
