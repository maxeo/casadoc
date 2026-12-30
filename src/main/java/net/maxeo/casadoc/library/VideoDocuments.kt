package net.maxeo.casadoc.library

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocCancelled
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.CasadocWriter
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.Manifest
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.VideoDocument
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.ZoneEdits
import java.io.File
import java.util.UUID
import java.util.concurrent.CancellationException

// I Video CasaDoc: il montaggio in video.json, le riprese intere fra gli allegati. Tutto bloccante; annullando non resta niente.

/** Scrive in un file l'immagine del documento, un JPEG; se non ci riesce il documento ne fa a meno. */
typealias CoverMaker = (VideoProject, File) -> Unit

private val UUID_IN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** Il montaggio di un casadoc già controllato, o null se non è un video o non si legge. */
internal fun Library.videoOf(id: String, m: Manifest): VideoProject? {
    val file = File(content(id), CasadocFormat.VIDEO)
    if (m.kind != CasadocFormat.KIND_VIDEO || m.unknownFeatures.isNotEmpty() || !file.isFile) return null
    return VideoDocument.read(file.readBytes(), id, m.title, content(id), m.attachments)
}

/** Il Video CasaDoc [id] come progetto dell'editor; null se non c'è o non si può modificare. */
fun Library.video(id: String): VideoProject? = atomically { if (exists(id)) videoOf(id, manifest(id)) else null }

/** Un Video CasaDoc nuovo in [folder]. Con [take] le riprese si spostano invece di copiarle: se qualcosa va storto tornano dov'erano. */
fun Library.createVideo(project: VideoProject, title: String, folder: String?, take: Boolean, progress: Progress, cover: CoverMaker): String =
    prepared(project, title, if (take) Tracks.MOVED else Tracks.COPIED, progress, cover) { temp, _, keep ->
        atomically {
            writeInfo(temp, emptyList(), readFolders()[folder]?.id)
            UUID.randomUUID().toString().also {
                move(temp, home(it))
                keep()
            }
        }
    }

/** Lo stesso, ma in un file fuori dalla libreria, riletto prima di dire che va bene. Le riprese restano dove sono. */
fun Library.writeVideo(project: VideoProject, title: String, target: File, progress: Progress, cover: CoverMaker) =
    prepared(project, title, Tracks.LEFT, progress, cover) { temp, tracks, _ ->
        // metà del lavoro è scrivere, metà rileggere
        val total = project.files.sumOf { it.length() }.coerceAtLeast(1) * 2
        val meter = Meter(total, progress)
        CasadocWriter.write(File(temp, Library.CONTENT), target, tracks) { meter.through(it, title) }
        try {
            target.inputStream().buffered().use { input -> CasadocReader(progress = { progress.step(minOf(total / 2 + it, total), total, title); true }).read(input) }
        } catch (e: CasadocCancelled) {
            throw CancellationException()
        }
        Unit
    }

private enum class Tracks { MOVED, COPIED, LEFT }

// il casadoc estratto in una cartella di lavoro; [block] ha anche le riprese lasciate dov'erano, col nome che prendono nell'archivio, e
// chiama la funzione che riceve quando ha messo il documento al suo posto
private fun <T> Library.prepared(given: VideoProject, title: String, tracks: Tracks, progress: Progress, cover: CoverMaker,
    block: (File, Map<String, File>, () -> Unit) -> T): T {
    val project = PhotoEdits.whole(given, File::isFile)
    val files = project.files
    if (files.isEmpty() || files.any { !it.isFile }) throw CasadocException(UiText(R.string.studio_missing_export))
    val size = files.sumOf { it.length() }
    if (tracks == Tracks.COPIED) requireSpace(size)
    val temp = atomically { temporary() }
    val content = File(temp, Library.CONTENT)
    val moved = ArrayList<Pair<File, File>>()
    var kept = false
    try {
        if (!File(content, "images").mkdirs()) throw CasadocException(UiText(R.string.library_changes_not_saved))
        val entries = entries(files)
        val clean = Library.cleanTitle(title)
        write(File(content, CasadocFormat.VIDEO), limited(VideoDocument.write(project, entries.mapValues { it.value["id"].text!! }, emptyList())))
        val drawn = draw(project, File(content, VideoDocument.COVER), cover)
        write(File(content, CasadocFormat.TEXT), about(clean, drawn).toByteArray())
        val m = requiring(newManifest(clean).with("tipologia", JsonText(CasadocFormat.KIND_VIDEO)).with("usa", JsonArray(listOf(JsonText("video")))).with("allegati", JsonArray(entries.values.toList())), VideoDocument.requires(project))
        write(File(content, CasadocFormat.MANIFEST), limited(Manifest.of(m).raw))
        File(content, "attachments").mkdirs()
        val meter = Meter(size, progress)
        val named = entries.map { (file, entry) -> entry["file"].text!! to file }.toMap()
        if (tracks == Tracks.LEFT) return block(temp, named) {}
        for ((name, file) in named) {
            progress.step(0, size, title)
            val target = File(content, name)
            if (tracks == Tracks.MOVED && file.renameTo(target)) moved += file to target
            else {
                if (tracks == Tracks.MOVED) requireSpace(file.length())
                file.inputStream().use { receive(meter.through(it, title), title, target) }
            }
        }
        return block(temp, emptyMap()) { kept = true }
    } finally {
        if (!kept) for ((from, to) in moved) to.renameTo(from)
        temp.deleteRecursively()
    }
}

/** Il manifesto coi nomi di [VideoDocument.FEATURES] fra le funzioni richieste solo se sono in [needed]; le altre restano. */
internal fun Library.requiring(raw: JsonObject, needed: List<String>): JsonObject {
    val others = items(raw, "richiede").filter { it.text !in VideoDocument.FEATURES }
    val all = others + needed.map(::JsonText)
    return if (all.isNotEmpty()) raw.with("richiede", JsonArray(all)) else if (others.size == items(raw, "richiede").size) raw else raw.without("richiede")
}

// le riprese della fotocamera si chiamano col loro id: nel documento diventano «Ripresa 1», «Ripresa 2»…
private fun Library.entries(files: List<File>, taken: Int = 0): Map<File, JsonObject> {
    var take = taken
    return files.associateWith { f ->
        val name = f.nameWithoutExtension
        val extension = f.extension.takeIf { x -> x.length in 1..10 && x.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
        attachmentEntry(if (UUID_IN.containsMatchIn(name)) tr(R.string.videodoc_take, ++take) else name.take(CasadocFormat.MAX_TITLE), extension,
            FileTypes.mimeOf(f.name) ?: "application/octet-stream", f.length(), null)
    }
}

private fun draw(project: VideoProject, target: File, cover: CoverMaker): Boolean {
    val done = runCatching {
        cover(project, target)
        target.inputStream().use { CasadocFormat.sniffImage(ByteArray(16).also(it::read)) } == "jpg" && target.length() < 4 * 1024 * 1024
    }.getOrDefault(false)
    if (!done) target.delete()
    return done
}

// per chi non conosce la tipologia
private fun about(title: String, cover: Boolean) = buildString {
    append("# ${VisitText.inline(title)}\n\n")
    if (cover) append("![${tr(R.string.videodoc_cover)}](${VideoDocument.COVER})\n\n")
    append("${tr(R.string.videodoc_about)}\n\n${tr(R.string.videodoc_about_takes)}\n")
}

/**
 * Salva [given] nel suo documento. I file che non sono ancora suoi ci entrano copiati, e se ne dà il posto nuovo; [moved] sono quelli già
 * entrati prima. Gli altri allegati non si toccano: quelli che non servono più se ne vanno con [tidyVideo].
 */
fun Library.saveVideo(given: VideoProject, moved: Map<File, File>, progress: Progress): Map<File, File> {
    val project = PhotoEdits.whole(given) { it.isFile || it in moved }
    val id = project.id
    val inside = File(content(id), "attachments")
    val outside = project.files.filter { it.parentFile != inside && it !in moved && it.isFile }
    val size = outside.sumOf { it.length() }
    if (outside.isNotEmpty()) requireSpace(size)
    val meter = Meter(size, progress)
    val copies = LinkedHashMap<File, File>()
    try {
        for (f in outside) f.inputStream().use { input ->
            val temp = atomically { temporary() }
            copies[f] = temp
            receive(meter.through(input, f.name), f.name, temp)
        }
        return atomically {
            val m = videoManifest(id)
            val added = entries(outside, m.attachments.size)
            val placed = added.mapValues { File(content(id), it.value["file"].text!!) }
            inside.mkdirs()
            for ((f, target) in placed) move(copies.getValue(f), target)
            val now = project.withFiles { moved[it] ?: placed[it] ?: it }
            var raw = if (project.name.isBlank()) m.raw else titled(content(id), m, Library.cleanTitle(project.name))
            if (added.isNotEmpty()) raw = raw.with("allegati", JsonArray(items(raw, "allegati") + added.values))
            val ids = Manifest.of(raw).attachments.associate { File(content(id), it.file) to it.id }
            val file = File(content(id), CasadocFormat.VIDEO)
            val before = VideoDocument.parse(file.readBytes())
            val used = now.files.mapNotNull { ids[it] }.toSet()
            // quelli che usava prima restano finché l'editor è aperto: annullando possono servire ancora
            val old = videoOf(id, m)?.files.orEmpty().mapNotNull { ids[it] } + VideoDocument.unused(before)
            val json = VideoDocument.write(now, ids, old.distinct() - used)
            // i campi che l'app non conosce si conservano
            val kept = VideoProjects.OPTIONAL.fold(before.without("unused")) { o, field -> o.without(field) }
            val montage = limited(JsonObject(kept.fields + json.fields))
            // il manifesto non deve mai promettere meno di quello che c'è nel montaggio, nemmeno fermandosi in mezzo: un nome nuovo si scrive prima, e uno che non serve più si toglie dopo
            val needed = VideoDocument.requires(now)
            // l'immagine di prima fa vedere quello che adesso si nasconde: chiudendo se ne fa una nuova, ma fin lì è meglio nessuna
            if (ZoneEdits.any(now) && ZoneEdits.all(now) != videoOf(id, m)?.let(ZoneEdits::all)) File(content(id), VideoDocument.COVER).delete()
            val until = items(m.raw, "richiede").mapNotNull { it.text }.filter { it in VideoDocument.FEATURES && it !in needed }
            save(id, requiring(raw, needed + until))
            write(file, montage)
            if (until.isNotEmpty()) save(id, requiring(raw, needed))
            moved + placed
        }
    } finally {
        copies.values.forEach { it.delete() }
    }
}

/** Chiuso l'editor: via gli allegati che il montaggio ha smesso di usare e, se c'è [cover], l'immagine nuova. */
fun Library.tidyVideo(id: String, cover: CoverMaker?) {
    val project = video(id) ?: return
    val picture = cover?.let { make -> atomically { temporary() }.takeIf { draw(project, it, make) } }
    atomically {
        if (!exists(id)) return@atomically picture?.delete()
        val m = videoManifest(id)
        if (picture != null) {
            File(content(id), "images").mkdirs()
            move(picture, File(content(id), VideoDocument.COVER))
        } else if (cover != null && ZoneEdits.any(project)) File(content(id), VideoDocument.COVER).delete()
        val file = File(content(id), CasadocFormat.VIDEO)
        val json = VideoDocument.parse(file.readBytes())
        val unused = VideoDocument.unused(json).toSet()
        if (unused.isEmpty()) return@atomically null
        val used = project.files.toSet()
        val gone = m.attachments.filter { it.id in unused && File(content(id), it.file) !in used }
        // prima gli elenchi, poi i file: se ci si ferma in mezzo resta solo un file che nessuno cita
        save(id, m.raw.with("allegati", JsonArray(items(m.raw, "allegati").filterNot { x -> gone.any { it.id == (x as? JsonObject)?.get("id").text } })))
        write(file, limited(json.without("unused")))
        for (a in gone) remove(File(content(id), a.file))
        null
    }
}

private fun Library.videoManifest(id: String): Manifest {
    if (!exists(id)) throw CasadocException(UiText(R.string.library_document_gone))
    val m = manifest(id)
    if (m.kind != CasadocFormat.KIND_VIDEO || m.unknownFeatures.isNotEmpty()) throw CasadocException(UiText(R.string.library_read_only))
    return m
}
