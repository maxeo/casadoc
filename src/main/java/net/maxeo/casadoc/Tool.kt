package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.audio.SpokenFile
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes

enum class Tool(val label: Int) {
    SCAN(R.string.tools_scan), PHOTO_PDF(R.string.edit_photo_pdf), RECORD(R.string.document_record),
    RECORD_VIDEO(R.string.tools_record_video),
    CONVERT(R.string.convert_action),
    READ_CODE(R.string.codes_read), CREATE_CODE(R.string.codes_create),
    /** Non è in Strumenti: serve solo a scegliere un suono per l'editor video. */
    AUDIO(R.string.common_audio),
    FILL(R.string.tools_fill), MERGE(R.string.pdftools_merge_action), SPLIT(R.string.pdftools_split),
    COMPRESS(R.string.pdftools_compress), PASSWORD(R.string.pdftools_password),
    RETOUCH(R.string.tools_retouch), TRIM(R.string.tools_trim), EDITOR(R.string.studio_title), SOUNDS(R.string.sound_editor), OCR(R.string.tools_ocr),
    BOOKS(R.string.books_title), READ(R.string.viewer_read_aloud), EXPORT(R.string.tools_export),
    CLEAN(R.string.files_cleanup), SIMILAR(R.string.similar_title), TRASH(R.string.common_trash), BACKUP(R.string.backup_title), WEB(R.string.web_title);

    val multiple get() = this == MERGE || this == CONVERT

    fun accepts(name: String, convertible: () -> Boolean): Boolean = when (this) {
        RETOUCH, OCR -> Category.of(name) == Category.PHOTOS
        TRIM, EDITOR -> Category.of(name) == Category.VIDEOS
        FILL, MERGE, SPLIT, COMPRESS, PASSWORD -> FileTypes.of(name)?.kind == FileKind.PDF
        READ, EXPORT -> FileTypes.of(name)?.kind == FileKind.PDF || SpokenFile.supports(name, "")
        CONVERT -> convertible()
        AUDIO -> Category.of(name) == Category.AUDIO && convertible()
        else -> false
    }

    companion object {
        // fino alla 0.4.8 «Converti» era diviso per tipo di file
        private val OLD_CONVERT = setOf("PHOTOS", "DOCUMENTS", "AUDIO", "VIDEO", "OTHER")

        fun recent(saved: String, used: Tool? = null) = (listOfNotNull(used) +
            saved.split(',').mapNotNull { name -> if (name in OLD_CONVERT) CONVERT else entries.find { it.name == name } }).distinct().take(5)
    }
}

class ToolHistory(app: CasadocApp) {
    private val prefs = app.getSharedPreferences("tools", 0)
    var recent by mutableStateOf(Tool.recent(prefs.getString("recent", "").orEmpty()))
        private set

    fun used(tool: Tool) {
        recent = Tool.recent(prefs.getString("recent", "").orEmpty(), tool)
        prefs.edit().putString("recent", recent.joinToString(",") { it.name }).apply()
    }
}
