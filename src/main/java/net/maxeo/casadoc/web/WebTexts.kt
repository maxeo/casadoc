package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.tr

/** Le parole della pagina, nella lingua dell'app. Dentro ci restano i segnaposto: li riempie la pagina, che li mette sempre come testo. */
internal fun webTexts(): JsonObject = JsonObject(*(TEXTS.map { (name, id) -> name to JsonText(tr(id)) } +
    ("scan_how" to JsonText(listOf(R.string.tools_title, R.string.web_title, R.string.web_scan).joinToString(" → ") { tr(it) })) +
    ("shut" to JsonText(tr(R.string.web_page_shut, tr(R.string.web_reopen))))).toTypedArray())

private val TEXTS = listOf(
    "lang" to R.string.language_tag,
    "scan" to R.string.web_page_scan, "code" to R.string.web_entry_code, "use_password" to R.string.web_page_password, "password" to R.string.files_password, "show" to R.string.common_password_show,
    "enter" to R.string.web_page_enter, "wrong" to R.string.web_page_wrong, "slow" to R.string.web_page_slow, "ask" to R.string.web_page_ask, "asked" to R.string.web_page_asked,
    "refused" to R.string.web_page_refused, "later" to R.string.web_page_later, "off" to R.string.web_page_off, "ended" to R.string.web_page_ended,
    "need_password" to R.string.web_page_need_password, "insecure" to R.string.web_page_insecure, "retry" to R.string.common_retry,
    "documents" to R.string.common_documents, "phone" to R.string.common_phone, "search" to R.string.common_search, "leave" to R.string.web_disconnect,
    "upload" to R.string.web_page_upload, "upload_folder" to R.string.web_page_upload_folder, "new_folder" to R.string.common_new_folder, "name" to R.string.common_name,
    "create" to R.string.common_create, "tiles" to R.string.viewer_thumbnails, "list" to R.string.document_list, "select" to R.string.common_select, "select_all" to R.string.common_select_all,
    "clear" to R.string.common_clear_selection, "chosen" to R.string.web_page_chosen, "download" to R.string.web_page_download, "rename" to R.string.common_rename,
    "move" to R.string.files_move_to, "copy" to R.string.common_copy_to, "delete" to R.string.common_delete, "trash" to R.string.web_page_trash,
    "move_here" to R.string.web_page_move_here, "copy_here" to R.string.web_page_copy_here, "empty" to R.string.common_folder_empty, "none" to R.string.common_not_found,
    "more" to R.string.web_page_more, "drop" to R.string.web_page_drop, "cut" to R.string.web_page_cut, "cannot_show" to R.string.web_page_cannot_show,
    "uploaded" to R.string.web_page_uploaded, "not_done" to R.string.web_page_not_done, "skipped" to R.string.web_page_skipped, "cancel" to R.string.common_cancel, "close" to R.string.common_close,
    "previous" to R.string.audio_previous, "next" to R.string.audio_next, "position" to R.string.common_position_text, "failed" to R.string.files_failed,
)
