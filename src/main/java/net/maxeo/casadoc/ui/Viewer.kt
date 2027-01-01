package net.maxeo.casadoc.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.PersistableBundle
import net.maxeo.casadoc.audio.WindowSound
import net.maxeo.casadoc.l10n.UiText

/** Chi guarda l'app dal browser di un altro dispositivo. Le schermate e i modelli mandati a lui ce l'hanno; quelli della finestra del telefono no. */
interface Viewer {
    /** Come si chiama il suo dispositivo. */
    val name: String

    /** Si sta facendo sentire: gli si può chiedere qualcosa. */
    val here: Boolean

    /** Quello che copia va negli appunti del suo dispositivo, e non in quelli del telefono. */
    fun copied(text: String)

    /** Ha toccato una cosa che si fa solo dal telefono. Dal thread principale. */
    fun refused()

    /** Glielo dice in basso, come gli altri avvisi. */
    fun told(text: UiText)

    /** Quello che ascolta lui. */
    val sound: WindowSound
}

/** Un contesto fatto per [viewer]. */
internal interface ViewedContext {
    val viewer: Viewer
}

internal tailrec fun Context.viewer(): Viewer? = when (this) {
    is ViewedContext -> viewer
    is ContextWrapper -> baseContext.viewer()
    else -> null
}

/** Copia [text] negli appunti di chi sta usando questa schermata. Con [secret] Android non lo mostra nell'anteprima di quello che si è copiato. */
fun copyText(context: Context, text: String, title: String = "CasaDoc", secret: Boolean = false) {
    context.viewer()?.let { return it.copied(text) }
    val clip = ClipData.newPlainText(title, text)
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
