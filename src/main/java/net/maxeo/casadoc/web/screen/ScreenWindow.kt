package net.maxeo.casadoc.web.screen

import android.app.Presentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Insets
import android.os.Build
import android.view.ActionMode
import android.view.Display
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.PopupMenu
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.window.FlatWindows
import net.maxeo.casadoc.ui.window.LocalFlatWindows

/**
 * La finestra dell'app su uno schermo virtuale privato. Una Presentation e non un'attività: da Android 11 un'app non può aprire nemmeno le proprie
 * attività su uno schermo suo (ActivityTaskSupervisor.isCallerAllowedToLaunchOnDisplay chiede ACTIVITY_EMBEDDING, che è solo del sistema).
 */
internal class ScreenWindow(app: CasadocApp, private val owner: ScreenOwner, display: Display, viewer: Viewer, /** L'ha chiusa Android, e non [end]. */ gone: () -> Unit, /** È cambiato [selecting]. */ changed: () -> Unit, content: @Composable () -> Unit) :
    Presentation(AppLanguage.wrap(app), display, R.style.Theme_Casadoc) {
    private val flat = FlatWindows(ScreenClipboard(app, viewer))
    private val root = Root(context, changed)
    private var ending = false

    /** In una pagina web c'è del testo scelto, che si può copiare. */
    val selecting get() = root.selecting

    init {
        // non prende il fuoco dello schermo vero: chi usa il telefono continua a scrivere dov'era, e la sua tastiera qui non si apre
        window!!.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        window!!.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 30) window!!.setDecorFitsSystemWindows(false)
        setCancelable(false)
        val decor = window!!.decorView
        // le password salvate nel telefono non si offrono a chi guarda da un browser
        decor.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        decor.setViewTreeLifecycleOwner(owner)
        decor.setViewTreeViewModelStoreOwner(owner)
        decor.setViewTreeSavedStateRegistryOwner(owner)
        decor.setViewTreeOnBackPressedDispatcherOwner(owner)
        val compose = ComposeView(ScreenContext(context, app, viewer)).apply {
            // con lo stesso nome una finestra rifatta ritrova quello che Compose ha salvato
            id = R.id.screen_content
            setContent {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner, LocalActivityResultRegistryOwner provides owner, LocalFlatWindows provides flat) { flat.Clipboards(content) }
            }
        }
        root.addView(compose, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        // in Android 10 a una finestra su uno schermo senza barre i bordi non arrivano mai, e l'app crede che la tastiera sia aperta
        if (Build.VERSION.SDK_INT < 30) setOnShowListener { compose.post { root.covered(0) } }
        setOnDismissListener { if (!ending) gone() }
        setContentView(root)
    }

    /** La tastiera di chi guarda copre [height] punti in basso: l'app si sposta come farebbe con la sua. */
    fun keyboard(height: Int) {
        flat.keyboard = height
        root.covered(height)
    }

    fun end() {
        ending = true
        dismiss()
    }

    private class Root(context: Context, private val changed: () -> Unit) : FrameLayout(context) {
        private var keyboard = 0
        var selecting = false
            private set

        fun covered(height: Int) {
            keyboard = height
            if (Build.VERSION.SDK_INT >= 30) requestApplyInsets() else dispatchApplyWindowInsets(WindowInsets.Builder().build())
        }

        override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
            val bottom = Insets.of(0, 0, 0, keyboard)
            @Suppress("DEPRECATION")
            return super.dispatchApplyWindowInsets(if (Build.VERSION.SDK_INT >= 30) WindowInsets.Builder(insets).setInsets(WindowInsets.Type.ime(), bottom).setVisible(WindowInsets.Type.ime(), keyboard > 0).build()
            else WindowInsets.Builder(insets).setSystemWindowInsets(bottom).setStableInsets(Insets.NONE).build())
        }

        /**
         * Il menu di una pagina web («Copia», «Incolla», «Condividi») userebbe gli appunti del telefono e altre app. Non si mostra, ma la pagina lo vede
         * aperto, se no toglierebbe la scelta: «Copia» la dà il browser di chi guarda.
         */
        override fun startActionModeForChild(original: View, callback: ActionMode.Callback, type: Int): ActionMode? {
            if (original !is WebView) return super.startActionModeForChild(original, callback, type)
            val mode = Held(original, callback) { show(false) }
            return mode.takeIf { it.start() }?.also { show(true) }
        }

        override fun startActionModeForChild(original: View, callback: ActionMode.Callback): ActionMode? = startActionModeForChild(original, callback, ActionMode.TYPE_PRIMARY)

        private fun show(on: Boolean) {
            selecting = on
            changed()
        }
    }

    private class Held(private val view: View, private val callback: ActionMode.Callback, private val ended: () -> Unit) : ActionMode() {
        private val items = PopupMenu(view.context, view).menu
        private var over = false

        fun start() = callback.onCreateActionMode(this, items).also { if (it) callback.onPrepareActionMode(this, items) }

        override fun finish() {
            if (over) return
            over = true
            callback.onDestroyActionMode(this)
            ended()
        }

        override fun invalidate() {
            if (!over) callback.onPrepareActionMode(this, items)
        }

        override fun getMenu(): Menu = items
        override fun getMenuInflater() = MenuInflater(view.context)
        override fun getTitle(): CharSequence? = null
        override fun getSubtitle(): CharSequence? = null
        override fun getCustomView(): View? = null
        override fun setTitle(title: CharSequence?) = Unit
        override fun setTitle(title: Int) = Unit
        override fun setSubtitle(subtitle: CharSequence?) = Unit
        override fun setSubtitle(subtitle: Int) = Unit
        override fun setCustomView(view: View?) = Unit
    }
}

/** Gli appunti delle schermate mandate al browser: quello che si copia va a chi guarda, e si incolla solo quello che si è copiato da qui. Quelli del telefono non si leggono e non si toccano. */
@Suppress("DEPRECATION")
internal class ScreenClipboard(private val app: CasadocApp, private val viewer: Viewer) : Clipboard, androidx.compose.ui.platform.ClipboardManager {
    private var last: String? = null

    private fun keep(text: String) {
        last = text
        viewer.copied(text)
    }

    override val nativeClipboard: ClipboardManager get() = app.getSystemService(ClipboardManager::class.java)
    override fun getClip(): ClipEntry? = last?.let { ClipData.newPlainText("CasaDoc", it).toClipEntry() }
    override fun setClip(clipEntry: ClipEntry?) {
        val clip = clipEntry?.clipData ?: return
        keep((0 until clip.itemCount).mapNotNull { clip.getItemAt(it).text }.joinToString("\n"))
    }

    override suspend fun getClipEntry() = getClip()
    override suspend fun setClipEntry(clipEntry: ClipEntry?) = setClip(clipEntry)
    override fun getText() = last?.let(::AnnotatedString)
    override fun setText(annotatedString: AnnotatedString) = keep(annotatedString.text)
    override fun hasText() = !last.isNullOrEmpty()
}
