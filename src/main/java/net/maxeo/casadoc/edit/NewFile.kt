package net.maxeo.casadoc.edit

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader

/** Quello che si può creare; [extension] c'è solo per i file da scrivere, [proposal] è il nome proposto, da completare con la data. */
enum class NewFile(@StringRes val title: Int, @StringRes val detail: Int, val extension: String?, @StringRes val proposal: Int) {
    NOTES(R.string.edit_casadoc, R.string.edit_casadoc_detail, null, R.string.library_new_document_title),
    TEXT(R.string.edit_text_file, R.string.edit_text_file_detail, "txt", R.string.edit_text_file_name),
    MARKDOWN(R.string.edit_markdown, R.string.edit_markdown_detail, "md", R.string.edit_text_file_name),
    TABLE(R.string.edit_table, R.string.edit_table_detail, "csv", R.string.edit_table_name),
    SCAN(R.string.scan_document, R.string.scan_document_detail, null, R.string.scan_name),
    PHOTO(R.string.common_photo, R.string.edit_photo_detail, null, R.string.edit_photo_name),
    VIDEO(R.string.common_video, R.string.edit_video_detail, null, R.string.edit_video_name),
    PDF(R.string.edit_photo_pdf, R.string.edit_photo_pdf_detail, null, R.string.edit_photo_pdf_name),
    RECORDING(R.string.common_recording, R.string.edit_recording_detail, null, R.string.edit_recording_name),
    TEMPLATE(R.string.edit_from_template, R.string.edit_from_template_detail, null, R.string.common_file);

    /** Se il nome si chiede prima: alle scansioni e alle registrazioni si dà alla fine, le foto e i video si rinominano dopo, e coi modelli si sceglie prima quale. */
    val asksName get() = this != SCAN && this != PHOTO && this != VIDEO && this != RECORDING && this != TEMPLATE

    /** Il nome del file: resta l'estensione scritta, se è di quelle giuste, altrimenti si aggiunge la solita. */
    fun fileName(typed: String): String {
        val name = typed.trim().trimEnd('.', ' ')
        val written = FileTypes.extensionOf(name)
        val good = when (this) {
            MARKDOWN -> written == "md" || written == "markdown"
            TABLE -> FileTypes.of("a.$written")?.reader == Reader.CSV
            else -> TextFiles.isTextExtension(written)
        }
        return if (extension == null || good) name else "$name.$extension"
    }

    companion object {
        /** Quelli che sono un file solo, da creare anche in una cartella del telefono. */
        val FILES = entries - NOTES - RECORDING
    }
}

/** Quali file si possono modificare come testo, a giudicare dal nome. */
object TextFiles {
    // hanno un lettore loro, ma sono scritti come testo
    private val OTHERS = setOf("html", "htm", "xhtml", "svg", "ts", "vcf", "vcard", "ics", "geojson", "gpx", "kml", "tcx", "url", "gcode")
    // scritti per essere letti: il resto è codice o dati
    private val PROSE = setOf("", "txt", "text", "md", "markdown", "nfo", "diz", "lst", "out")

    // codice anche senza un'estensione che lo dica
    private val CODE_NAMES = setOf("dockerfile", "makefile", "cmakelists.txt")

    fun isTextExtension(extension: String): Boolean =
        extension.isNotEmpty() && (extension in OTHERS || FileTypes.of("a.$extension")?.reader.let { it == Reader.TEXT || it == Reader.CSV })

    fun canEdit(name: String, type: String, kind: FileKind): Boolean {
        if (kind != FileKind.PAGE) return false
        val extension = FileTypes.extensionOf(name)
        if (extension in OTHERS) return true
        return FileTypes.readerOf(name, type).let { it == Reader.TEXT || it == Reader.CSV }
    }

    fun isTable(name: String, type: String = "") = FileTypes.readerOf(name, type) == Reader.CSV

    fun isMarkdown(name: String) = FileTypes.extensionOf(name).let { it == "md" || it == "markdown" }

    /** Se va scritto a spaziatura fissa. */
    fun isCode(name: String) = FileTypes.extensionOf(name) !in PROSE || name.lowercase() in CODE_NAMES
}
