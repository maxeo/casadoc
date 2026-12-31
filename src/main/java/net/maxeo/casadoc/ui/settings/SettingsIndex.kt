package net.maxeo.casadoc.ui.settings

import androidx.annotation.StringRes
import net.maxeo.casadoc.AppTheme
import net.maxeo.casadoc.DocumentSort
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.ui.apps.AppSort

/*
 * La descrizione delle impostazioni: le pagine la seguono per disegnare le voci e la ricerca per trovarle, così quello che si vede si trova
 * sempre. Ogni voce ha le parole da cercare in una stringa sua (settings_keys_…), tradotta in ogni lingua.
 */

/** Una pagina di impostazioni, aperta da una voce della prima pagina. */
enum class SettingsPage(@StringRes val title: Int, @StringRes val keys: Int) {
    LOOK(R.string.settings_appearance, R.string.settings_keys_look),
    LOCK(R.string.lock_section, R.string.settings_keys_lock),
    DOCUMENTS(R.string.common_documents, R.string.settings_keys_documents),
    PHONE(R.string.common_phone, R.string.settings_keys_phone),
    SEARCH(R.string.settings_page_search, R.string.settings_keys_search),
    APPS(R.string.common_apps, R.string.settings_keys_apps),
    PDF(R.string.settings_page_pdf, R.string.settings_keys_pdf),
    VIDEO(R.string.common_videos, R.string.settings_keys_video),
    UPDATES(R.string.update_title, R.string.settings_keys_updates);

    /** Le voci, nell'ordine in cui si vedono. */
    val settings get() = Setting.entries.filter { it.page == this }
}

/** Una singola impostazione: [options] sono i nomi delle scelte che hanno un testo, [detail] la spiegazione quando non cambia. */
enum class Setting(val page: SettingsPage, @StringRes val title: Int, @StringRes val keys: Int, @StringRes val detail: Int? = null, val options: List<Int> = emptyList()) {
    LANGUAGE(SettingsPage.LOOK, R.string.settings_language, R.string.settings_keys_language, options = listOf(R.string.settings_language_system)),
    THEME(SettingsPage.LOOK, R.string.settings_theme, R.string.settings_keys_theme, options = AppTheme.entries.map { it.label }),
    START(SettingsPage.LOOK, R.string.settings_start, R.string.settings_keys_start, options = Section.entries.map { it.label }),

    LOCK_SCOPE(SettingsPage.LOCK, R.string.lock_what, R.string.settings_keys_lock_scope, R.string.lock_about,
        listOf(R.string.lock_scope_off, R.string.lock_scope_app, R.string.common_documents, R.string.lock_scope_folders)),
    LOCK_WAIT(SettingsPage.LOCK, R.string.lock_wait, R.string.settings_keys_lock_wait, R.string.lock_wait_detail, listOf(R.string.lock_wait_now)),

    DOCUMENT_ORDER(SettingsPage.DOCUMENTS, R.string.settings_order, R.string.settings_keys_doc_order, options = DocumentSort.entries.map { it.label }),
    DOCUMENT_REVERSE(SettingsPage.DOCUMENTS, R.string.settings_reverse, R.string.settings_keys_doc_reverse, options = DocumentSort.entries.flatMap { listOf(it.up, it.down) }.distinct()),
    KEEP_OPENED(SettingsPage.DOCUMENTS, R.string.settings_keep_opened, R.string.settings_keys_keep_opened, R.string.settings_keep_opened_detail),
    RECENT_FILES(SettingsPage.DOCUMENTS, R.string.settings_recent_files, R.string.settings_keys_recent_files, R.string.settings_recent_files_detail),

    FILE_ORDER(SettingsPage.PHONE, R.string.settings_order, R.string.settings_keys_file_order, options = SortBy.entries.map { it.label }),
    FILE_REVERSE(SettingsPage.PHONE, R.string.settings_reverse, R.string.settings_keys_file_reverse, options = SortBy.entries.flatMap { listOf(it.up, it.down) }.distinct()),
    FOLDERS_FIRST(SettingsPage.PHONE, R.string.settings_folders_first, R.string.settings_keys_folders_first),
    GRID(SettingsPage.PHONE, R.string.settings_grid, R.string.settings_keys_grid),
    HIDDEN(SettingsPage.PHONE, R.string.settings_show_hidden, R.string.settings_keys_hidden, R.string.settings_show_hidden_detail),
    CONFIRM_DELETE(SettingsPage.PHONE, R.string.settings_confirm_delete, R.string.settings_keys_confirm_delete, R.string.settings_confirm_delete_detail),
    TRASH_DAYS(SettingsPage.PHONE, R.string.settings_trash_days, R.string.settings_keys_trash_days),
    QUICK_ARCHIVE(SettingsPage.PHONE, R.string.settings_quick_archive, R.string.settings_keys_quick_archive),

    SEARCH_INSIDE(SettingsPage.SEARCH, R.string.search_inside_setting, R.string.settings_keys_search_inside, R.string.search_inside_detail),
    SEARCH_PHOTOS(SettingsPage.SEARCH, R.string.search_photos, R.string.settings_keys_search_photos, R.string.search_photos_detail),
    SEARCH_ERASE(SettingsPage.SEARCH, R.string.search_erase, R.string.settings_keys_search_erase),

    APP_ORDER(SettingsPage.APPS, R.string.settings_order, R.string.settings_keys_app_order, options = AppSort.entries.map { it.label }),
    APP_REVERSE(SettingsPage.APPS, R.string.settings_reverse, R.string.settings_keys_app_reverse, options = AppSort.entries.flatMap { listOf(it.up, it.down) }.distinct()),
    UNUSED_DAYS(SettingsPage.APPS, R.string.settings_unused_days, R.string.settings_keys_unused_days),

    PDF_SCROLL(SettingsPage.PDF, R.string.settings_pdf_scroll, R.string.settings_keys_pdf_scroll, options = listOf(R.string.settings_pdf_down, R.string.settings_pdf_side)),
    READ_SCANS(SettingsPage.PDF, R.string.settings_read_scans, R.string.settings_keys_read_scans, R.string.settings_read_scans_detail),
    SCRIPTS(SettingsPage.PDF, R.string.settings_scripts, R.string.settings_keys_scripts, R.string.settings_scripts_detail, listOf(R.string.settings_script_latin)),

    RESUME_VIDEO(SettingsPage.VIDEO, R.string.settings_resume_video, R.string.settings_keys_resume_video),
    VIDEO_JUMP(SettingsPage.VIDEO, R.string.settings_video_jump, R.string.settings_keys_video_jump),
    HOLD_SPEED(SettingsPage.VIDEO, R.string.settings_hold_speed, R.string.settings_keys_hold_speed),

    UPDATE_CHECK(SettingsPage.UPDATES, R.string.update_check, R.string.settings_keys_update_check, R.string.update_check_detail),
    UPDATE_BETA(SettingsPage.UPDATES, R.string.update_beta, R.string.settings_keys_update_beta, R.string.update_beta_detail),
    UPDATE_GET(SettingsPage.UPDATES, R.string.update_get, R.string.settings_keys_update_get, R.string.update_available),
}

/** Una voce della prima pagina: apre una [page], o fa qualcosa da sé (i widget, la copia di sicurezza…). */
enum class HomeItem(@StringRes val title: Int, @StringRes val keys: Int, val page: SettingsPage? = null, @StringRes val detail: Int? = null) {
    LOOK(R.string.settings_appearance, R.string.settings_keys_look, SettingsPage.LOOK),
    LOCK(R.string.lock_section, R.string.settings_keys_lock, SettingsPage.LOCK),
    WIDGET(R.string.widget_title, R.string.settings_keys_widget, detail = R.string.widget_title_detail),
    DOCUMENTS(R.string.common_documents, R.string.settings_keys_documents, SettingsPage.DOCUMENTS),
    PHONE(R.string.common_phone, R.string.settings_keys_phone, SettingsPage.PHONE),
    SEARCH(R.string.settings_page_search, R.string.settings_keys_search, SettingsPage.SEARCH),
    APPS(R.string.common_apps, R.string.settings_keys_apps, SettingsPage.APPS),
    PDF(R.string.settings_page_pdf, R.string.settings_keys_pdf, SettingsPage.PDF),
    VIDEO(R.string.common_videos, R.string.settings_keys_video, SettingsPage.VIDEO),
    BACKUP(R.string.backup_title, R.string.settings_keys_backup, detail = R.string.backup_row_detail),
    CUTOUT(R.string.cutout_row, R.string.settings_keys_cutout, detail = R.string.cutout_row_detail),
    UPDATES(R.string.update_title, R.string.settings_keys_updates, SettingsPage.UPDATES),
    INTRO(R.string.intro_show, R.string.settings_keys_intro, detail = R.string.intro_show_detail),
    GUIDES(R.string.guides_title, R.string.settings_keys_guides, detail = R.string.guides_settings_detail),
    SAMPLES(R.string.samples_title, R.string.settings_keys_samples, detail = R.string.samples_row_detail),
    PRIVACY(R.string.settings_privacy, R.string.settings_keys_privacy, detail = R.string.settings_privacy_detail),
    PROBLEMS(R.string.problems_title, R.string.settings_keys_problems, detail = R.string.problems_detail),
    THANKS(R.string.thanks_title, R.string.settings_keys_thanks, detail = R.string.thanks_row),
    COFFEE(R.string.settings_coffee, R.string.settings_keys_coffee, detail = R.string.settings_coffee_detail),
    DEVELOPER(R.string.dev_options, R.string.settings_keys_developer, detail = R.string.dev_detail_home),
}

/** Un riquadro della prima pagina, col suo titolo. */
class HomeGroup(@StringRes val title: Int, val items: List<HomeItem>)

/** La prima pagina, tutta. */
val SETTINGS_HOME = listOf(
    HomeGroup(R.string.settings_group_app, listOf(HomeItem.LOOK, HomeItem.LOCK, HomeItem.WIDGET)),
    HomeGroup(R.string.settings_group_content, listOf(HomeItem.DOCUMENTS, HomeItem.PHONE, HomeItem.SEARCH, HomeItem.APPS)),
    HomeGroup(R.string.settings_group_viewers, listOf(HomeItem.PDF, HomeItem.VIDEO)),
    HomeGroup(R.string.settings_group_data, listOf(HomeItem.BACKUP, HomeItem.CUTOUT)),
    HomeGroup(R.string.settings_group_info, listOf(HomeItem.UPDATES, HomeItem.INTRO, HomeItem.GUIDES, HomeItem.SAMPLES, HomeItem.PRIVACY, HomeItem.PROBLEMS, HomeItem.THANKS, HomeItem.COFFEE)),
    HomeGroup(R.string.dev_group, listOf(HomeItem.DEVELOPER)),
)

/** I riquadri che si vedono e si cercano adesso: «Sviluppatore» solo dopo averlo sbloccato toccando la versione, il file per scontornare solo se c'è ([cutout]). */
fun homeGroups(developer: Boolean, cutout: Boolean = false) = SETTINGS_HOME.filter { developer || HomeItem.DEVELOPER !in it.items }
    .map { g -> if (cutout || HomeItem.CUTOUT !in g.items) g else HomeGroup(g.title, g.items - HomeItem.CUTOUT) }
