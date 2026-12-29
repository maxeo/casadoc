package net.maxeo.casadoc.backup

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.MADE_TO_ADD
import net.maxeo.casadoc.library.PROJECTS_TO_ADD
import net.maxeo.casadoc.library.VOICES_TO_ADD
import net.maxeo.casadoc.video.ProjectNames
import net.maxeo.casadoc.video.ProjectNeeds
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.SavedProject
import net.maxeo.casadoc.video.Spot
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID

// I progetti dell'editor video dentro una copia (docs/backup-format.md): entra quello che sta nell'app, i filmati del telefono restano dove sono.

internal const val PROJECT = "project.json"

/** Se [path] è uno di quelli che un progetto può avere, in una copia di quella [version]. */
internal fun inProject(path: String, size: Long, version: Int) = path == PROJECT && size <= CasadocFormat.MAX_STORED_BYTES || when (ProjectPlace.own(path)) {
    is Spot.Voice -> true
    is Spot.Made -> version >= BackupHeader.WITH_NEEDS
    null -> false
}

/** La versione della copia che ci vuole per questo progetto: una versione dell'app che non lo saprebbe rimettere deve fermarsi all'intestazione. */
private fun ProjectPlace.versionOf(p: VideoProject) =
    if (ProjectNeeds.of(p).isNotEmpty() || p.files.any { ProjectPlace.spot(it, base) is Spot.Made }) BackupHeader.WITH_NEEDS else BackupHeader.WITH_PROJECTS

/** Quella che ci vuole per tutti i progetti di adesso. */
internal fun Library.projectsVersion(): Int = projects?.run { all().maxOfOrNull { versionOf(it.project) } } ?: BackupHeader.VERSION

/** I progetti dell'editor: quanti sono e quanto pesano coi file che sono solo loro, e i file del telefono che usano, che nella copia non entrano. */
class ProjectsSize(val count: Int = 0, val files: Int = 0, val bytes: Long = 0, val outside: Int = 0, val outsideBytes: Long = 0)

// un documento nel cestino può tornare; uno che non c'è più può essere in cassaforte
private fun Library.there(id: String) = has(id) || File(trash, id).isDirectory

/** I file che sono solo dei progetti usati da [p]: quello che ne dice il percorso, e dove stanno. */
private fun ProjectPlace.ownOf(p: VideoProject): Map<String, File> = p.files.mapNotNull { f -> (ProjectPlace.spot(f, base) as? Spot.Own)?.let { it.path to File(files, it.path) } }.toMap()

internal fun Library.projectsSize(): ProjectsSize {
    val place = projects ?: return ProjectsSize()
    val all = place.all()
    val own = all.flatMap { x -> place.ownOf(x.project).values.filter { it.isFile } }
    val outside = all.flatMap { it.project.files }.distinct().filter { f ->
        when (val spot = ProjectPlace.spot(f, place.base)) {
            is Spot.Own -> false
            is Spot.Document -> !there(spot.id)
            else -> true
        } && f.isFile
    }
    return ProjectsSize(all.size, all.size + own.size, all.sumOf { it.bytes.size.toLong() } + own.sumOf { it.length() }, outside.size, outside.sumOf { it.length() })
}

/** Una riga per file, come [stamps] della libreria. */
internal fun ProjectPlace.stamps(): List<String> = all().flatMap { x -> listOf(x.file) + ownOf(x.project).values }.distinct().map { "${it.relativeTo(files).invariantSeparatorsPath}|${it.length()}|${it.lastModified()}" }.sorted()

/** In una copia di quella [version]: un progetto che intanto ne vuole una più alta la fa rifare. */
internal fun Library.writeProjects(records: RecordWriter, version: Int, step: (Int, String) -> Unit) {
    val place = projects ?: return
    place.reading { writeProjects(place, records, version, step) }
}

private fun Library.writeProjects(place: ProjectPlace, records: RecordWriter, version: Int, step: (Int, String) -> Unit) {
    for (x in place.all()) {
        if (place.versionOf(x.project) > version) throw BackupException(BackupProblem.CHANGED)
        records.project(x.project.id, place.base)
        // il nome di un documento entrato in cassaforte non deve restare scritto qui
        val kept = place.move(x.project) { f ->
            when (val spot = ProjectPlace.spot(f, place.base)) {
                is Spot.Document -> f.takeIf { there(spot.id) }
                Spot.Nowhere -> null
                else -> f
            }
        }
        val bytes = if (kept == x.project) x.bytes else bytesOf(kept)
        records.file(PROJECT, bytes.size.toLong(), bytes.inputStream()) { step(it, x.project.name) }
        for ((path, own) in place.ownOf(x.project)) try {
            own.inputStream()
        } catch (e: FileNotFoundException) {
            // rifatto intanto, o già perso: il progetto lo dà per mancante
            if (Files.notExists(own.toPath())) null else throw e
        }?.use { input -> records.file(path, input.channel.size(), input) { step(it, own.name) } }
        records.itemEnd()
    }
}

private fun bytesOf(p: VideoProject) = Json.write(VideoProjects.write(p)).toByteArray()

/** Un progetto letto da una copia; [base] è dove l'app aveva i suoi file, [own] le impronte dei file che ha con sé, dal loro percorso. */
internal class ProjectFound(val project: VideoProject, val bytes: ByteArray, val base: String, val own: Map<String, String>, val digest: String, val size: Long, val files: Int) {
    companion object {
        fun of(id: String, base: String, bytes: ByteArray, files: List<BackupFile>) = ProjectFound(
            ProjectPlace.parse(bytes, id) ?: throw BackupException(if (ProjectNeeds.newer(bytes)) BackupProblem.NEWER else BackupProblem.DAMAGED), bytes, base,
            files.filter { it.path != PROJECT }.associate { it.path to it.sha }, digestOf(files.map { "${it.path}|${it.size}|${it.sha}" }), files.sumOf { it.size }, files.size)
    }
}

/** Che cosa succede ai progetti di una copia: [items] ha per ognuno, nell'ordine, l'impronta e l'id che prenderà, null se c'è già. */
class ProjectsPlan internal constructor(internal val items: List<Pair<String, String?>> = emptyList(), internal val same: Map<File, ByteArray> = emptyMap(),
    internal val size: Long = 0, internal val files: Int = 0,
    /** Quanti dei file che usano quelli da aggiungere qui non si trovano. */
    val missing: Int = 0) {
    val added get() = items.count { it.second != null }
    val present get() = same.size
}

/** Il montaggio senza id né data, coi file detti per quello che sono: due progetti uguali hanno la stessa impronta anche su telefoni diversi. */
private fun mark(p: VideoProject, base: String, own: (String) -> String?, document: (String) -> String?): String {
    val names = ProjectNames("file", { f ->
        when (val spot = ProjectPlace.spot(f, base)) {
            Spot.Phone -> f.invariantSeparatorsPath
            is Spot.Voice -> own(spot.path)?.let { "voice:$it" }
            is Spot.Made -> own(spot.path)?.let { "made:$it" }
            is Spot.Document -> document(spot.id)?.let { "document:$it/${spot.rest}" }
            is Spot.Missing -> "missing:${spot.rest}"
            Spot.Nowhere -> null
        } ?: "nowhere"
    }, ::File)
    return digestOf(listOf(Json.compact(VideoProjects.write(p.copy(id = "", changed = 0), names))))
}

/** [documents] dice che id hanno qui i documenti della copia, [fresh] dà un id libero a partire da quello che si vorrebbe. */
internal fun Library.planProjects(all: List<ProjectFound>, documents: Map<String, String>, fresh: (String) -> String): ProjectsPlan {
    if (all.isEmpty()) return ProjectsPlan()
    val place = checkNotNull(projects)
    fun document(id: String) = documents[id] ?: id.takeIf { there(it) }
    val here = place.all().map { x -> x to lazy { mark(x.project, place.base, { File(place.files, it).takeIf(File::isFile)?.let(::shaOf) }, { id -> id.takeIf { there(it) } }) } }
    val same = LinkedHashMap<File, ByteArray>()
    val missing = HashSet<String>()
    var size = 0L
    var files = 0
    // prima quelli con lo stesso id: due copie uguali di un progetto ritrovano ognuna la sua
    val twins = HashMap<ProjectFound, SavedProject>()
    for (sameId in listOf(true, false)) for (x in all) if (x !in twins) here.firstOrNull { (h, print) ->
        h.file !in same && (h.project.id == x.project.id) == sameId && h.project.name == x.project.name && h.project.length == x.project.length && print.value == mark(x.project, x.base, x.own::get, ::document)
    }?.let { (h, _) ->
        same[h.file] = h.bytes
        twins[x] = h
    }
    val items = all.map { x ->
        if (x in twins) return@map x.digest to null
        size += x.size
        files += x.files
        for (f in x.project.files) if (!when (val spot = ProjectPlace.spot(f, x.base)) {
            Spot.Phone -> f.isFile
            is Spot.Own -> spot.path in x.own
            // uno della copia porta con sé i suoi file
            is Spot.Document -> spot.id in documents || there(spot.id) && place.inDocument(spot.id, spot.rest).isFile
            else -> false
        }) missing += "${x.project.id.takeIf { _ -> ProjectPlace.spot(f, x.base) != Spot.Phone }}|${f.path}"
        x.digest to fresh(x.project.id)
    }
    return ProjectsPlan(items, same, size, files, missing.size)
}

/** Prepara in [staged] i progetti di una copia, riletta. Un nome o un id già presi ne prendono un altro, e il montaggio lo segue. */
internal class ProjectsBack(private val library: Library, private val plan: RestorePlan, private val staged: File) {
    private val place = library.projects

    /** Che posto prende ogni file dei progetti, dal suo percorso nella copia e dalla sua impronta. */
    private val given = HashMap<Pair<String, String>, File>()
    private var index = 0

    /** Dove appoggiare un file finché non se ne sa l'impronta. */
    fun aside(path: String) = File(staged, "aside/$path")

    val wanted get() = plan.projects.items.getOrNull(index)?.second != null

    fun settle(x: ProjectFound) {
        val (digest, id) = plan.projects.items.getOrNull(index++) ?: throw BackupException(BackupProblem.CHANGED)
        if (x.digest != digest) throw BackupException(BackupProblem.CHANGED)
        if (id == null) return
        val place = checkNotNull(place)
        val own = x.own.mapValues { (path, sha) ->
            given.getOrPut(path to sha) {
                val wanted = File(place.files, path)
                val voice = wanted.parentFile == place.voices
                val free = if (wanted.exists() || wanted in given.values) File(wanted.parentFile, "${UUID.randomUUID()}.${wanted.name.substringAfterLast('.', if (voice) "m4a" else "jpg").take(10)}") else wanted
                free.also { library.move(aside(path), File(staged, "${if (voice) VOICES_TO_ADD else MADE_TO_ADD}/${it.name}").also { f -> f.parentFile!!.mkdirs() }) }
            }
        }
        val project = place.move(x.project.copy(id = id)) { f ->
            when (val spot = ProjectPlace.spot(f, x.base)) {
                Spot.Phone -> f
                is Spot.Own -> own[spot.path]
                is Spot.Document -> (plan.places[spot.id] ?: spot.id.takeIf { library.there(it) })?.let { place.inDocument(it, spot.rest) }
                is Spot.Missing -> place.missing(spot.rest)
                Spot.Nowhere -> null
            }
        }
        val target = File(staged, "$PROJECTS_TO_ADD/$id.json").also { it.parentFile!!.mkdirs() }
        library.write(target, if (project == x.project) x.bytes else bytesOf(project))
        File(staged, "aside").deleteRecursively()
    }

    /** Finita la copia: ci sono stati tutti? */
    fun finish() {
        if (index != plan.projects.items.size) throw BackupException(BackupProblem.CHANGED)
    }

    /** A libreria ferma: quelli che c'erano ci sono ancora, e i posti scelti sono rimasti liberi. */
    fun check() {
        val place = place ?: return
        if (plan.projects.same.any { (file, before) -> !file.isFile || !file.readBytes().contentEquals(before) } ||
            plan.projects.items.any { (_, id) -> id != null && File(place.folder, "$id.json").exists() } || given.values.any { it.exists() }) throw BackupException(BackupProblem.CHANGED)
    }
}
