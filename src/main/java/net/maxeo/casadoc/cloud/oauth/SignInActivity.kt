package net.maxeo.casadoc.cloud.oauth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem

/**
 * Sta, trasparente, sotto il browser: lo apre, e riceve l'indirizzo di ritorno. Se torna davanti senza quello, chi entrava ha chiuso la pagina.
 * Mai una WebView: chi mostra la pagina potrebbe leggere la password, e i servizi la rifiutano.
 */
class SignInActivity : Activity() {
    private var opened = false
    /** Chi aspetta questa pagina: mentre si chiude può già essercene un altro. */
    private var mine: Waiting? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        opened = saved?.getBoolean(OPENED) ?: false
        mine = waiting
        // un ritorno quando l'app era stata chiusa: chi aspettava non c'è più, si rifà l'accesso
        if (stranger(intent.data)) {
            mine = null
            finish()
        } else if (intent.data != null || mine == null) back(intent.data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // non è la risposta che si aspetta: si torna alla pagina, che intanto è finita sotto
        if (stranger(intent.data)) {
            opened = false
            return
        }
        if (intent.data != null) return back(intent.data)
        // un accesso nuovo mentre questa era ancora aperta
        mine = waiting
        opened = false
    }

    override fun onDestroy() {
        super.onDestroy()
        // chiusa prima che il browser arrivasse davanti: chi aspetta deve saperlo
        if (isFinishing) answer(null)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        if (opened) return back(null)
        opened = true
        try {
            startActivity(page(mine?.url ?: return back(null)))
        } catch (_: ActivityNotFoundException) {
            mine?.result?.completeExceptionally(RemoteException(RemoteProblem.UNSUPPORTED, "nessun browser"))
            finish()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean(OPENED, opened)
    }

    /** Un indirizzo che non viene dall'accesso in corso: di uno vecchio, o di un'altra app. */
    private fun stranger(uri: Uri?) = uri != null && mine.let { it != null && !answers(it.url, uri.toString()) }

    private fun back(uri: Uri?) {
        answer(uri)
        finish()
    }

    /** La prima risposta vale, le altre non cambiano niente. */
    private fun answer(uri: Uri?) {
        mine?.result?.run { if (uri != null) complete(uri.toString()) else completeExceptionally(RemoteException(RemoteProblem.AUTH, "accesso annullato")) }
    }

    /** La pagina in una scheda sopra l'app (Custom Tabs): basta questo extra, chi non lo conosce apre il browser normale. */
    private fun page(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        .putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        // al browser, non all'app del servizio, che potrebbe prendersi l'indirizzo e non tornare
        .setPackage(packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://")).addCategory(Intent.CATEGORY_BROWSABLE), 0)?.activityInfo?.packageName?.takeIf { it != "android" })

    private class Waiting(val url: String, val result: CompletableDeferred<String>)

    companion object {
        private const val OPENED = "opened"
        @Volatile private var waiting: Waiting? = null

        /** Apre [url] e dà l'indirizzo di ritorno. Un accesso per volta: uno nuovo annulla quello rimasto aperto. */
        suspend fun open(context: Context, url: String): String {
            val mine = Waiting(url, CompletableDeferred())
            waiting?.result?.completeExceptionally(RemoteException(RemoteProblem.AUTH, "accesso annullato"))
            waiting = mine
            try {
                context.startActivity(Intent(context, SignInActivity::class.java).apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                return mine.result.await()
            } finally {
                if (waiting === mine) waiting = null
            }
        }
    }
}
