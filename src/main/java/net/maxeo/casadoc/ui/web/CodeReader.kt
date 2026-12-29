package net.maxeo.casadoc.ui.web

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable

/**
 * Il lettore di codici che «Dal computer» usa per far entrare un browser: l'unico punto da collegare. [view] a tutto schermo chiede il permesso
 * della fotocamera, dà il testo di ogni codice che legge e chiude quando si torna indietro. Finché è null il codice non si propone, né qui né nella pagina.
 */
internal object CodeReader {
    val view: (@Composable (found: (String) -> Unit, close: () -> Unit) -> Unit)? = null

    fun scans(context: Context) = view != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
}
