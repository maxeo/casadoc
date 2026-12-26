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
    PHOTOS(R.string.common_photos), DOCUMENTS(R.string.common_documents), AUDIO(R.string.common_audio),
    VIDEO(R.string.common_video), OTHER(R.string.common_more),
    FILL(R.string.tools_fill), MERGE(R.string.pdftools_merge_action), SPLIT(R.string.pdftools_split),
    COMPRESS(R.string.pdftools_compress), PASSWORD(R.string.pdftools_password),
    RETOUCH(R.string.tools_retouch), TRIM(R.string.tools_trim), EDITOR(R.string.studio_title), OCR(R.string.tools_ocr),
    BOOKS(R.string.books_title), READ(R.string.viewer_read_aloud), EXPORT(R.string.tools_export),
    CLEAN(R.string.files_cleanup), SIMILAR(R.string.similar_title), TRASH(R.string.common_trash), BACKUP(R.string.backup_title);

    val multiple get() = this == PHOTO_PDF || this == MERGE

    fun accepts(name: String, convertible: () -> Boolean): Boolean = when (this) {
        PHOTO_PDF, RETOUCH, OCR -> Category.of(name) == Category.PHOTOS
        TRIM, EDITOR -> Category.of(name) == Category.VIDEOS
        FILL, MERGE, SPLIT, COMPRESS, PASSWORD -> FileTypes.of(name)?.kind == FileKind.PDF
        READ, EXPORT -> FileTypes.of(name)?.kind == FileKind.PDF || SpokenFile.supports(name, "")
        PHOTOS -> Category.of(name) == Category.PHOTOS && convertible()
        DOCUMENTS -> Category.of(name) == Category.DOCUMENTS && convertible()
        AUDIO -> Category.of(name) == Category.AUDIO && convertible()
        VIDEO -> Category.of(name) == Category.VIDEOS && convertible()
        OTHER -> Category.of(name) in listOf(null, Category.ARCHIVES, Category.APPS) && convertible()
        else -> false
    }

    companion object {
        fun recent(saved: String, used: Tool? = null) = (listOfNotNull(used) +
            saved.split(',').mapNotNull { name -> entries.find { it.name == name } }).distinct().take(5)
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
