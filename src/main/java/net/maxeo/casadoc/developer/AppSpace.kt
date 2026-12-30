package net.maxeo.casadoc.developer

import java.io.File

/** Una parte dello spazio dell'app. Si svuota solo quello che si rifà da sé guardandolo di nuovo. */
enum class SpacePart(val renewable: Boolean = false) {
    DOCUMENTS, PROJECTS, UNFINISHED, INDEX, OCR, THUMBNAILS(true), TEMPORARY, OTHER
}

/** Quanto occupano le cartelle dell'app, in [data]. Bloccante. */
class AppSpace(private val data: File, files: File, private val cache: File, unsaved: File) {
    private val own = mapOf(
        SpacePart.DOCUMENTS to listOf(File(files, "library")),
        // coi file che sono solo loro
        SpacePart.PROJECTS to listOf("video-projects", "shots/voice", "shots/made").map { File(files, it) },
        // registrazioni, riprese e bozze ancora da mettere al loro posto
        SpacePart.UNFINISHED to listOf("recordings", "shots", "draft", "photo-edit", "collage").map { File(files, it) },
        SpacePart.INDEX to listOf(File(unsaved, "index")),
        SpacePart.OCR to listOf(File(cache, "ocr")),
        SpacePart.THUMBNAILS to listOf(File(cache, "thumbnails"), File(cache, "remote-thumbnails")),
    )

    fun measure(): Map<SpacePart, Long> {
        // una cartella dentro un'altra è solo della sua parte
        val known = own.mapValues { (_, folders) -> folders.sumOf { f -> size(f) - own.values.flatten().filter { it != f && it.startsWith(f) }.sumOf(::size) } }
        val temporary = (size(cache) - (known.getValue(SpacePart.OCR) + known.getValue(SpacePart.THUMBNAILS))).coerceAtLeast(0)
        val other = (size(data) - known.values.sum() - temporary).coerceAtLeast(0)
        return known + mapOf(SpacePart.TEMPORARY to temporary, SpacePart.OTHER to other)
    }

    /** Toglie i file e lascia le cartelle: chi ci sta scrivendo non se le trova sparite. */
    fun empty(part: SpacePart) {
        check(part.renewable)
        for (folder in own.getValue(part)) plain(folder).forEach { it.delete() }
    }

    private fun size(folder: File) = plain(folder).sumOf { it.length() }

    // i collegamenti (come le librerie dell'app) portano fuori: non si seguono
    private fun plain(folder: File) = folder.walkTopDown().onEnter { it == folder || !java.nio.file.Files.isSymbolicLink(it.toPath()) }
        .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
}
