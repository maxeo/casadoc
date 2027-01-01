package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.tr

/** Le parole della pagina, nella lingua dell'app. Dentro ci restano i segnaposto: li riempie la pagina, che li mette sempre come testo. */
internal fun webTexts(): JsonObject = JsonObject(*((TEXTS + SCREEN).map { (name, id) -> name to JsonText(tr(id)) } +
    ("scan_how" to JsonText(listOf(R.string.tools_title, R.string.web_title, R.string.web_scan).joinToString(" → ") { tr(it) })) +
    ("shut" to JsonText(tr(R.string.web_page_shut, tr(R.string.web_reopen))))).toTypedArray())

// l'app sullo schermo di un altro telefono
private val SCREEN = listOf(
    "app" to R.string.screen_app, "app_page" to R.string.screen_page, "app_view" to R.string.screen_view, "app_sound" to R.string.screen_sound, "app_busy_title" to R.string.screen_busy_title, "app_busy" to R.string.screen_busy,
    "app_here" to R.string.screen_here, "app_taken" to R.string.screen_taken, "app_closed" to R.string.screen_closed, "app_cannot" to R.string.screen_cannot, "app_keyboard" to R.string.screen_keyboard, "app_paste" to R.string.screen_paste,
    "app_paste_how" to R.string.screen_paste_how, "app_send" to R.string.screen_send, "app_full" to R.string.over_full, "app_copied" to R.string.common_copied, "app_take_copy" to R.string.screen_take_copy, "app_wait" to R.string.screen_private_wait, "app_denied" to R.string.screen_private_no, "app_more" to R.string.common_more,
)

private val TEXTS = listOf(
    // si entra
    "lang" to R.string.language_tag,
    "scan" to R.string.web_page_scan, "code" to R.string.web_entry_code, "use_password" to R.string.web_page_password, "password" to R.string.files_password, "show" to R.string.common_password_show,
    "enter" to R.string.web_page_enter, "wrong" to R.string.web_page_wrong, "slow" to R.string.web_page_slow, "ask" to R.string.web_page_ask, "asked" to R.string.web_page_asked,
    "refused" to R.string.web_page_refused, "later" to R.string.web_page_later, "off" to R.string.web_page_off, "ended" to R.string.web_page_ended,
    "need_password" to R.string.web_page_need_password, "insecure" to R.string.web_page_insecure, "retry" to R.string.common_retry,
    // i file
    "documents" to R.string.common_documents, "phone" to R.string.common_phone, "places" to R.string.web_page_places, "links" to R.string.web_page_links, "favorites" to R.string.files_favorites, "free" to R.string.web_page_free,
    "folders" to R.string.files_folders, "files" to R.string.common_files, "connected" to R.string.web_page_connected,
    "search" to R.string.common_search, "leave" to R.string.web_disconnect, "up" to R.string.web_page_up, "path" to R.string.common_path, "items" to R.string.web_page_items,
    "upload" to R.string.web_page_upload, "upload_folder" to R.string.web_page_upload_folder, "new_folder" to R.string.common_new_folder, "name" to R.string.common_name, "create" to R.string.common_create,
    "tiles" to R.string.settings_grid, "list" to R.string.files_show_list, "sort" to R.string.common_sort, "modified" to R.string.common_last_modified, "type" to R.string.common_type, "size" to R.string.common_size,
    "folders_first" to R.string.files_folders_first, "info" to R.string.common_info, "folder" to R.string.common_folder, "file" to R.string.common_file, "document" to R.string.viewer_document,
    "select" to R.string.common_select, "select_all" to R.string.common_select_all, "clear" to R.string.common_clear_selection, "chosen" to R.string.web_page_chosen, "pick_one" to R.string.web_page_pick_one,
    "open" to R.string.common_open, "download" to R.string.web_page_download, "rename" to R.string.common_rename, "move" to R.string.files_move_to, "copy_to" to R.string.common_copy_to, "delete" to R.string.common_delete,
    "copy" to R.string.common_copy, "cut" to R.string.files_cut, "paste" to R.string.files_paste_here, "carry" to R.string.web_page_carry, "only_copy" to R.string.web_only_copy, "undo" to R.string.web_page_undo, "undo_short" to R.string.pages_undo,
    "undone" to R.string.common_cancelled, "moved" to R.string.web_page_moved, "copied" to R.string.web_page_copied, "binned" to R.string.web_page_binned, "restored" to R.string.web_page_restored,
    "trash" to R.string.web_page_trash, "bin" to R.string.common_trash, "bin_empty" to R.string.vault_items_trash_empty, "bin_locked" to R.string.web_page_bin_locked, "restore" to R.string.files_restore,
    "move_here" to R.string.web_page_move_here, "copy_here" to R.string.web_page_copy_here, "empty" to R.string.common_folder_empty, "hint" to R.string.web_page_hint, "none" to R.string.common_not_found,
    "more" to R.string.web_page_more, "drop" to R.string.web_page_drop, "keys" to R.string.web_page_keys, "key_move" to R.string.web_page_key_move, "key_extend" to R.string.web_page_key_extend, "key_toggle" to R.string.web_page_key_toggle,
    "key_names" to R.string.web_page_key_names, "letters" to R.string.web_page_letters,
    // i caricamenti
    "uploads" to R.string.web_page_uploads, "uploaded" to R.string.web_page_uploaded, "not_done" to R.string.web_page_not_done, "skipped" to R.string.web_page_skipped, "waiting" to R.string.web_page_waiting, "resumes" to R.string.web_page_resumes,
    "pick_again" to R.string.web_page_pick_again, "pause" to R.string.audio_pause, "resume" to R.string.audio_resume, "paused" to R.string.cam_paused, "cancel_all" to R.string.web_page_cancel_all, "position" to R.string.common_position_text,
    "taken" to R.string.files_conflict_title, "replace" to R.string.common_replace, "both" to R.string.common_keep_both, "both_folders" to R.string.files_keep_both_folders, "merge" to R.string.files_merge, "skip" to R.string.files_skip,
    "all_alike" to R.string.web_page_all_alike,
    "edit_audio" to R.string.sound_edit, "sound_editor" to R.string.sound_editor, "tools" to R.string.tools_title, "new" to R.string.studio_new, "sound_new" to R.string.sound_new_title, "sound_from_phone" to R.string.sound_from_phone,
    "sound_works_empty" to R.string.sound_works_empty, "sound_delete_title" to R.string.sound_delete_title, "sound_delete_text" to R.string.sound_delete_text, "edit_from_here" to R.string.webedit_from_here,
    "edit_where" to R.string.webedit_where, "edit_rising" to R.string.webedit_rising, "done" to R.string.common_done, "add" to R.string.common_add,
    // guardare e modificare
    "back" to R.string.common_back, "present" to R.string.viewer_present, "opening" to R.string.retouch_opening, "cannot_show" to R.string.web_page_cannot_show, "text_cut" to R.string.web_page_cut, "previous" to R.string.audio_previous, "next" to R.string.audio_next, "link" to R.string.web_page_link,
    "find" to R.string.edit_find, "find_next" to R.string.edit_find_next, "find_previous" to R.string.edit_find_previous, "zoom_in" to R.string.pages_zoom, "zoom_out" to R.string.export_make_smaller,
    "sheets" to R.string.files_content, "attachments" to R.string.common_attachments, "password_needed" to R.string.archive_password_needed, "password_wrong" to R.string.archive_password_wrong,
    "edit" to R.string.common_edit, "save" to R.string.common_save, "saved" to R.string.document_saved, "saving" to R.string.document_saving, "not_saved" to R.string.document_not_saved, "leave_title" to R.string.common_leave_title,
    "leave_text" to R.string.edit_save_text, "stay" to R.string.edit_continue, "leave_anyway" to R.string.common_leave, "redo" to R.string.document_redo, "undo_step" to R.string.document_undo,
    "clash_title" to R.string.edit_clash_title, "clash" to R.string.web_page_clash, "keep_two" to R.string.web_page_keep_two, "kept" to R.string.web_page_kept,
    "bold" to R.string.document_bold, "italic" to R.string.document_italic, "heading" to R.string.document_heading, "bullet" to R.string.document_list, "task" to R.string.card_tasks, "quote" to R.string.document_quote, "link_text" to R.string.edit_link,
    "as_text" to R.string.common_text, "table" to R.string.edit_table, "table_empty" to R.string.edit_table_empty, "table_full" to R.string.edit_table_too_large, "column" to R.string.edit_column, "row" to R.string.edit_row, "cell" to R.string.edit_cell,
    "row_above" to R.string.edit_row_above, "row_below" to R.string.edit_row_below, "row_delete" to R.string.edit_row_delete, "column_left" to R.string.edit_column_left, "column_right" to R.string.edit_column_right, "column_delete" to R.string.edit_column_delete,
    "add_row" to R.string.edit_add_row, "montage_begun" to R.string.webedit_montage_begun, "montage_resume" to R.string.webedit_montage_resume, "montage_new" to R.string.webedit_montage_new,
    "cancel" to R.string.common_cancel, "close" to R.string.common_close, "failed" to R.string.files_failed,
)
