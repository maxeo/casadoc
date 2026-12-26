package net.maxeo.casadoc.widget

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.BackgroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.l10n.tr

/** Le righe di un elenco, già disegnate. */
class WidgetRows(private val context: Context, private val content: WidgetContent.Rows) {
    fun all(): List<RemoteViews> = content.rows.map(::row) + if (content.more) listOf(rest()) else emptyList()

    private fun row(r: WidgetRow): RemoteViews {
        val tap = Intent().putExtra(WidgetIntents.KEY, r.key)
        if (r.block != null) return views(R.layout.widget_text).apply {
            setTextViewText(R.id.widget_row_title, styled(r.block, r.text))
            setOnClickFillInIntent(R.id.widget_row_title, tap)
        }
        if (r.done != null) return views(if (r.done) R.layout.widget_task_done else R.layout.widget_task).apply {
            setTextViewText(R.id.widget_row_title, if (r.done) SpannableStringBuilder(r.text).apply { setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } else r.text)
            setContentDescription(R.id.widget_row, tr(if (r.done) R.string.widget_todo_done else R.string.widget_todo_open, r.text))
            // si dice com'è da mettere, non «cambia»: due tocchi di fila non si annullano
            setOnClickFillInIntent(R.id.widget_row, if (content.ticks) tap.putExtra(WidgetIntents.DONE, !r.done) else tap)
        }
        return views(R.layout.widget_row).apply {
            setImageViewResource(R.id.widget_row_icon, r.icon)
            setTextViewText(R.id.widget_row_title, r.text)
            setTextViewText(R.id.widget_row_detail, r.detail.orEmpty())
            setViewVisibility(R.id.widget_row_detail, if (r.detail == null) View.GONE else View.VISIBLE)
            setOnClickFillInIntent(R.id.widget_row, tap)
        }
    }

    private fun rest() = views(R.layout.widget_text).apply {
        setTextViewText(R.id.widget_row_title, SpannableStringBuilder(tr(R.string.widget_more)).apply { setSpan(StyleSpan(Typeface.ITALIC), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) })
        if (!content.ticks) setOnClickFillInIntent(R.id.widget_row_title, Intent().putExtra(WidgetIntents.KEY, content.open.key))
    }

    private fun views(layout: Int) = RemoteViews(context.packageName, layout)

    private fun styled(b: Markdown.Block, text: String): CharSequence = SpannableStringBuilder().apply {
        append("│ ".repeat(b.quote))
        append(when (b) {
            is Markdown.Block.Bullet -> "•  "
            is Markdown.Block.Numbered -> "${b.number}.  "
            is Markdown.Block.Checkbox -> if (b.done) "☑  " else "☐  "
            is Markdown.Block.Rule -> "———"
            else -> ""
        })
        for (x in Markdown.inline(text)) if (x is Markdown.Inline.Text) {
            val from = length
            append(x.text)
            if (x.bold) setSpan(StyleSpan(Typeface.BOLD), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (x.italic) setSpan(StyleSpan(Typeface.ITALIC), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (x.underline) setSpan(UnderlineSpan(), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (x.strike) setSpan(StrikethroughSpan(), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            // mezzo trasparente: va bene sul chiaro e sullo scuro
            if (x.highlight) setSpan(BackgroundColorSpan(0x55FFC400), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (b is Markdown.Block.Heading) {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(RelativeSizeSpan(if (b.level == 1) 1.25f else 1.12f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    companion object {
        /** Quanti layout diversi ci sono fra le righe. */
        const val TYPES = 4
    }
}

/** Dà le righe alla schermata iniziale di Android 10 e 11; da Android 12 non serve. La può chiamare solo il sistema. */
class WidgetRowsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory((application as CasadocApp),
        WidgetKind.valueOf(intent.getStringExtra(KIND)!!), intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 0))

    private class Factory(private val app: CasadocApp, private val kind: WidgetKind, private val id: Int) : RemoteViewsFactory {
        private var rows = emptyList<RemoteViews>()
        override fun onCreate() = Unit
        override fun onDestroy() = Unit

        // qui Android aspetta: si può leggere
        override fun onDataSetChanged() {
            rows = (app.widgets.content(kind, id) as? WidgetContent.Rows)?.let { WidgetRows(app, it).all() }.orEmpty()
        }

        override fun getCount() = rows.size
        // l'elenco può essersi accorciato mentre lo si leggeva
        override fun getViewAt(at: Int): RemoteViews? = rows.getOrNull(at)
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = WidgetRows.TYPES
        override fun getItemId(at: Int) = at.toLong()
        override fun hasStableIds() = true
    }

    companion object {
        private const val KIND = "kind"

        fun intent(context: Context, kind: WidgetKind, id: Int): Intent = Intent(context, WidgetRowsService::class.java).putExtra(KIND, kind.name)
            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(Uri.fromParts("widget", "$id", null))
    }
}
