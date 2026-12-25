package net.maxeo.casadoc.widget

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.l10n.tr

/** Quello che si vede nell'elenco dei widget, prima di metterne uno: dati inventati, mai quelli di chi usa l'app. */
object WidgetSamples {
    private val open = WidgetTarget.LibraryPlace(null)

    fun of(kind: WidgetKind): WidgetContent.Rows {
        fun row(text: Int, detail: Int, icon: Int) = WidgetRow(open.key, tr(text), tr(detail), icon)
        fun task(text: Int, done: Boolean) = WidgetRow("", tr(text), done = done)
        return when (kind) {
            WidgetKind.NOTE -> WidgetContent.Rows(tr(R.string.widget_sample_meeting), listOf(R.string.widget_sample_note, R.string.widget_sample_note_more).map { tr(it).let { t -> WidgetRow(open.key, t, block = Markdown.Block.Paragraph(t, 0)) } }, 0, open)
            WidgetKind.TODO -> WidgetContent.Rows(tr(R.string.widget_sample_list), listOf(task(R.string.widget_sample_bread, false), task(R.string.widget_sample_milk, true), task(R.string.widget_sample_apples, false)), 0, open)
            WidgetKind.FOLDER -> WidgetContent.Rows(tr(R.string.files_downloads), listOf(row(R.string.widget_sample_photo, R.string.common_photo, R.drawable.ic_widget_gallery), row(R.string.widget_sample_list, R.string.common_text, R.drawable.ic_widget_document)), 0, open)
            else -> WidgetContent.Rows(tr(R.string.widget_recent), listOf(row(R.string.widget_sample_list, R.string.library_kind_notes, R.drawable.ic_widget_document),
                row(R.string.widget_sample_photo, R.string.common_photo, R.drawable.ic_widget_gallery), row(R.string.widget_sample_meeting, R.string.library_kind_notes, R.drawable.ic_widget_document)), 0, open)
        }
    }
}
