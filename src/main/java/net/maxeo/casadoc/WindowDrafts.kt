package net.maxeo.casadoc

import android.content.SharedPreferences
import net.maxeo.casadoc.edit.EditStore
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.ui.Viewer
import java.io.File

/**
 * Dove una finestra tiene quello che si sta facendo e non è ancora salvato. Chi guarda da un browser ha posti suoi: quello rimasto a metà sul
 * telefono non lo riprende, non lo vede e non lo butta.
 */
class WindowDrafts(private val app: CasadocApp, private val viewer: Viewer?) {
    /** Quello che è rimasto senza che nessuno lo dicesse si può riprendere: da un browser potrebbe essere di chi guardava prima. */
    val kept get() = viewer == null

    fun file(name: String): File = if (viewer == null) app.filesDir.resolve(name) else afar(app, name)

    fun saved(name: String): SharedPreferences = app.getSharedPreferences(if (viewer == null) name else "$name-screen", 0)

    /** Il tipo delle copie di lavoro ([net.maxeo.casadoc.files.WorkFiles]). */
    fun work(kind: String) = if (viewer == null) kind else "$kind-screen"

    /**
     * Se quello che si faceva su [target], di impronta [digest], può tornare. A chi guarda solo se il file si legge ancora ed è lo stesso: intanto può
     * essere entrato nella Cassaforte, o sotto il lucchetto. Bloccante.
     */
    fun back(target: EditTarget, digest: String, limit: Int): Boolean {
        if (viewer == null) return true
        val seen = when (target) {
            is EditTarget.LibraryFile -> !app.lock.isLocked(target.id)
            is EditTarget.Attachment -> !app.lock.isLocked(target.document)
            is EditTarget.Phone -> app.visible.shown(File(target.path))
            is EditTarget.Shared, is EditTarget.Remote -> true
        }
        return seen && runCatching { SafeFile.digest(EditStore(app).read(target, limit)) == digest }.getOrDefault(false)
    }

    companion object {
        const val TEXT = "draft/draft.txt"
        const val OFFICE = "draft/office"
        const val PAGES = "shots/pages"
        const val COLLAGE = "collage"
        private const val SCREEN = "draft/screen"

        /** Lo stesso posto sul telefono e per chi guarda. */
        fun both(app: CasadocApp, name: String): List<File> = listOf(app.filesDir.resolve(name), afar(app, name))

        /** Quello che chi guarda ha lasciato a metà con il nome [name]. */
        fun afar(app: CasadocApp, name: String): File = app.filesDir.resolve("$SCREEN/${name.substringAfterLast('/')}")
    }
}
