package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/**
 * Le pagine dell'app (assets/) non partono con una WebView più vecchia di [MIN]: usano «??=» nei loro script (page.js, editor.js), che prima
 * non si legge nemmeno, e la pagina resterebbe vuota senza dire perché. Non è il «target» di web/build.mjs, che chiede più del necessario.
 */
object WebEngine {
    const val MIN = 85

    /** La versione di Chromium scritta nell'agente utente; il numero del pacchetto non vale, ogni produttore di WebView ha il suo. */
    fun major(agent: String): Int? = Regex("""Chrome/(\d+)""").find(agent)?.groupValues?.get(1)?.toIntOrNull()

    /** Senza una versione leggibile non si blocca niente. */
    fun tooOld(agent: String) = major(agent).let { it != null && it < MIN }

    fun tooOld(context: Context) = tooOld(runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault(""))
}

/** Al posto di una pagina che non partirebbe: perché, e dove si aggiorna. */
@Composable
fun OldWebView(color: Color = MaterialTheme.colorScheme.onBackground, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(18.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(stringResource(R.string.common_webview_old), color = color, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button({ updateWebView(context) }) { Text(stringResource(R.string.common_webview_update)) }
    }
}

/** La pagina dello store di quella che disegna le pagine qui (su certi telefoni è Chrome); senza store, nel browser. */
private fun updateWebView(context: Context) {
    val used = runCatching { WebViewCompat.getCurrentWebViewPackage(context)?.packageName }.getOrNull()
    // quella di AOSP non è nello store
    val id = if (used == null || used == "com.android.webview") "com.google.android.webview" else used
    for (address in listOf("market://details?id=$id", "https://play.google.com/store/apps/details?id=$id")) try {
        return context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
    } catch (_: ActivityNotFoundException) {
    }
    android.widget.Toast.makeText(context, tr(R.string.common_no_app_for_link_short), android.widget.Toast.LENGTH_SHORT).show()
}
