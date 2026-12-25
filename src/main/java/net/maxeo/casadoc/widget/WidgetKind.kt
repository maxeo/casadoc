package net.maxeo.casadoc.widget

import android.content.ComponentName
import android.content.Context
import androidx.annotation.StringRes
import net.maxeo.casadoc.R

/** I nove widget; [configured] se c'è da scegliere che cosa mostrano. */
enum class WidgetKind(val provider: Class<out CasadocWidget>, @StringRes val label: Int, @StringRes val detail: Int, val configured: Boolean = false) {
    RECORD(RecordWidget::class.java, R.string.widget_record, R.string.widget_record_detail),
    NEW(NewWidget::class.java, R.string.widget_new, R.string.widget_new_detail),
    RECENT(RecentWidget::class.java, R.string.widget_recent, R.string.widget_recent_detail, configured = true),
    NOTE(NoteWidget::class.java, R.string.widget_note, R.string.widget_note_detail, configured = true),
    TODO(TodoWidget::class.java, R.string.widget_todo, R.string.widget_todo_detail, configured = true),
    SPACE(SpaceWidget::class.java, R.string.files_space, R.string.widget_space_detail),
    FOLDER(FolderWidget::class.java, R.string.widget_folder, R.string.widget_folder_detail, configured = true),
    SEARCH(SearchWidget::class.java, R.string.common_search, R.string.widget_search_detail),
    LISTEN(ListenWidget::class.java, R.string.widget_listen, R.string.widget_listen_detail);

    fun component(context: Context) = ComponentName(context, provider)

    companion object {
        /** Quelli che mostrano dei documenti. */
        val OF_DOCUMENTS = setOf(RECENT, NOTE, TODO, FOLDER)
    }
}
