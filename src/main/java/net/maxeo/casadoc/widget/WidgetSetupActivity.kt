package net.maxeo.casadoc.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.lock.WindowGate

/** Che cosa mostra un widget: si apre mettendolo, tenendolo premuto (da Android 12), o toccandolo quando non ha ancora niente. */
class WidgetSetupActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as CasadocApp
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // tornando indietro senza scegliere il widget non si mette
        val answer = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, answer)
        val kind = app.widgets.kindOf(id)?.takeIf { it.configured } ?: return finish()
        setContent {
            CasadocTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    WindowGate(app) {
                        WidgetSetup(app, kind, app.widgets.choice(id), { Toast.makeText(this, it.toString(), Toast.LENGTH_LONG).show() }, ::finish) {
                            app.widgets.choose(id, it)
                            setResult(RESULT_OK, answer)
                            finish()
                        }
                    }
                }
            }
        }
    }
}
