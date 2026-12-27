package net.maxeo.casadoc.files

import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.media.Subtitles
import net.maxeo.casadoc.video.exchange.ProjectImport

/** Che cosa si sta scegliendo nel selettore di file: da qui vengono i file che si vedono e gli accessi rapidi ai tipi. */
enum class PickKind(val categories: List<Category>, val mimes: List<String>) {
    FILES(listOf(Category.PHOTOS, Category.VIDEOS, Category.AUDIO, Category.DOCUMENTS), listOf("*/*")),
    MEDIA(listOf(Category.PHOTOS, Category.VIDEOS), listOf("image/*", "video/*")),
    PHOTOS(listOf(Category.PHOTOS), listOf("image/*")),
    AUDIO(listOf(Category.AUDIO), listOf("audio/*")),
    PDF(listOf(Category.DOCUMENTS), listOf("application/pdf")),
    // i gestori di file danno ai sottotitoli tipi di ogni genere
    SUBTITLES(emptyList(), listOf("*/*")),

    /** I progetti degli altri editor video, anche dentro uno ZIP. */
    VIDEO_PROJECTS(emptyList(), listOf("*/*"));

    /** Foto e video, che si riconoscono guardandoli. */
    val media get() = this == MEDIA || this == PHOTOS

    /** Come si può restringere la ricerca. */
    val searches: List<Category> get() = when (this) { FILES -> Category.entries; MEDIA -> categories; PHOTOS, AUDIO, PDF, SUBTITLES, VIDEO_PROJECTS -> emptyList() }

    fun accepts(name: String) = when (this) {
        FILES -> true
        MEDIA, PHOTOS, AUDIO -> Category.of(name) in categories
        PDF -> FileTypes.of(name)?.kind == FileKind.PDF
        SUBTITLES -> Subtitles.isSubtitles(name)
        VIDEO_PROJECTS -> FileTypes.extensionOf(name).let { it == "zip" || it in ProjectImport.EXTENSIONS }
    }

    /** Le cartelle si vedono sempre: dentro può esserci quello che si cerca. */
    fun shows(e: FileEntry) = e.folder || accepts(e.name)
}
