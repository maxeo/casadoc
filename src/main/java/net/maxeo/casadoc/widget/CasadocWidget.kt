package net.maxeo.casadoc.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.CasadocApp

/**
 * Un widget della schermata iniziale: qui arriva solo quello che dice Android (messo, ridimensionato, tolto, telefono riacceso, app
 * aggiornata, lingua cambiata); a disegnare è [Widgets]. I nomi delle classi non si cambiano: i widget già messi sparirebbero.
 */
abstract class CasadocWidget(private val kind: () -> WidgetKind) : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_LOCALE_CHANGED) return work(context) { it.update(kind()) }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = work(context) { it.update(kind(), ids) }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = work(context) { it.update(kind(), intArrayOf(id)) }

    override fun onDeleted(context: Context, ids: IntArray) = work(context) { it.removed(ids) }

    // fuori dal thread principale, prima dei dieci secondi che Android concede
    private fun work(context: Context, block: suspend (Widgets) -> Unit) {
        val app = context.applicationContext as CasadocApp
        val pending = goAsync()
        app.scope.launch {
            try {
                withTimeoutOrNull(8_000) { block(app.widgets) }
            } finally {
                pending.finish()
            }
        }
    }
}

class RecordWidget : CasadocWidget({ WidgetKind.RECORD })
class NewWidget : CasadocWidget({ WidgetKind.NEW })
class RecentWidget : CasadocWidget({ WidgetKind.RECENT })
class NoteWidget : CasadocWidget({ WidgetKind.NOTE })
class TodoWidget : CasadocWidget({ WidgetKind.TODO })
class SpaceWidget : CasadocWidget({ WidgetKind.SPACE })
class FolderWidget : CasadocWidget({ WidgetKind.FOLDER })
class SearchWidget : CasadocWidget({ WidgetKind.SEARCH })
class ListenWidget : CasadocWidget({ WidgetKind.LISTEN })
