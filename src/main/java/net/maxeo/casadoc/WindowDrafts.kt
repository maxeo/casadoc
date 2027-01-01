package net.maxeo.casadoc

import android.content.SharedPreferences
import net.maxeo.casadoc.ui.Viewer
import java.io.File

/**
 * Dove una finestra tiene quello che si sta facendo e non è ancora salvato. Chi guarda da un browser ha posti suoi: quello rimasto a metà sul
 * telefono non lo riprende, non lo vede e non lo butta.
 */
class WindowDrafts(private val app: CasadocApp, private val viewer: Viewer?) {
    /** Quello che è rimasto senza che nessuno lo dicesse si può riprendere: da un browser potrebbe essere di chi guardava prima. */
    val kept get() = viewer == null

    fun file(name: String): File = app.filesDir.resolve(if (viewer == null) name else "$SCREEN/${name.substringAfterLast('/')}")

    fun saved(name: String): SharedPreferences = app.getSharedPreferences(if (viewer == null) name else "$name-screen", 0)

    /** Il tipo delle copie di lavoro ([net.maxeo.casadoc.files.WorkFiles]). */
    fun work(kind: String) = if (viewer == null) kind else "$kind-screen"

    private companion object {
        const val SCREEN = "draft/screen"
    }
}
