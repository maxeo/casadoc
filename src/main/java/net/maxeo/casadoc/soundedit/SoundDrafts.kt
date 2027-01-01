package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.PhotoPlace
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Un audio lasciato a metà. */
class SoundDraft(
    val id: String, val title: String, val origin: PhotoPlace, val file: File, val project: SoundProject,
    /** Il contenuto dei suoi file quando ci sono entrati, da [Drafts.mark]: un altro con lo stesso nome non è lui. Dal browser senza non si riapre. */
    val marks: Map<File, String>,
)

/** Gli audio a metà, un file ciascuno in [root]: si scrivono a ogni passo, e si ritrovano riaprendo l'audio. Il suono non c'è: solo dove si è tagliato. */
class SoundDrafts(private val root: File) {
    private fun place(id: String) = File(root, "$id.json")

    /** Tutti, con la data dell'ultimo passo. */
    fun all(): Map<SoundDraft, Long> = root.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f -> load(f.nameWithoutExtension)?.let { it to f.lastModified() } }.toMap()

    /** Le voci di Documenti di cui c'è un audio a metà. */
    fun documents(): Set<String> = all().keys.mapNotNullTo(HashSet()) { it.origin.document ?: it.origin.item }

    fun save(d: SoundDraft) {
        root.mkdirs()
        val temp = File(root, "${d.id}.tmp")
        val o = d.origin
        FileOutputStream(temp).use {
            it.write(Json.compact(JsonObject("title" to JsonText(d.title), "path" to o.path?.let(::JsonText), "volume" to o.volume?.let(::JsonText), "document" to o.document?.let(::JsonText), "item" to o.item?.let(::JsonText),
                "file" to JsonText(d.file.path), "marks" to JsonObject(d.marks.entries.associate { it.key.path to JsonText(it.value) }), "project" to SoundJson.write(d.project))).toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), place(d.id).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** Null se non c'è, o non si legge. */
    fun load(id: String): SoundDraft? = runCatching {
        val o = Json.parse(place(id).readText()) as JsonObject
        SoundDraft(id, o["title"].text!!, PhotoPlace(o["path"].text, o["volume"].text, o["document"].text, o["item"].text), File(o["file"].text!!), SoundJson.read(o["project"]),
            (o["marks"] as? JsonObject)?.fields.orEmpty().entries.associate { File(it.key) to it.value.text!! })
    }.getOrNull()

    fun delete(id: String) {
        place(id).delete()
    }

    /** Quelli che usano uno di [files] se ne vanno. */
    fun forget(files: Collection<File>) {
        for (d in all().keys) if (files.any { f -> d.file.startsWith(f) || d.project.files.any { it.startsWith(f) } }) delete(d.id)
    }
}
