package net.maxeo.casadoc.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.ui.Reserved

/** I tocchi su un widget che non aprono l'app: spuntare una casella, fermare o mettere in pausa la registrazione. */
class WidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as CasadocApp
        val pending = goAsync()
        app.scope.launch {
            try {
                withTimeoutOrNull(8_000) {
                    when (intent.action) {
                        WidgetIntents.TICK -> if (intent.hasExtra(WidgetIntents.DONE)) app.widgets.tick(intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0),
                            intent.getStringExtra(WidgetIntents.KEY).orEmpty(), intent.getBooleanExtra(WidgetIntents.DONE, false))
                        // se intanto l'app era caduta non c'è niente da fermare: basta ridisegnare
                        WidgetIntents.STOP -> if (app.recordings.state.value != null) app.recordings.stop(Reserved(this@WidgetReceiver)) else app.widgets.update(WidgetKind.RECORD)
                        WidgetIntents.PAUSE -> if (app.recordings.state.value != null) app.recordings.togglePause(Reserved(this@WidgetReceiver)) else app.widgets.update(WidgetKind.RECORD)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
