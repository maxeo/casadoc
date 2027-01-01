package net.maxeo.casadoc.web.screen

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.view.ContextThemeWrapper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.ui.ViewedContext
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.FilesViewModel

/**
 * Quello che un'attività dà di solito alle schermate; qui non c'è nessuna attività. Come quando Android ne rifà una, [viewModelStore] può passare da
 * uno all'altro e [saved] è quello che il precedente ha dato con [save].
 */
internal class ScreenOwner(private val app: CasadocApp, private val viewer: Viewer, override val viewModelStore: ViewModelStore, saved: Bundle?, /** «Indietro» dove non c'è più niente da chiudere. */ leave: () -> Unit) :
    LifecycleOwner, ViewModelStoreOwner, HasDefaultViewModelProviderFactory, SavedStateRegistryOwner, OnBackPressedDispatcherOwner, ActivityResultRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = controller.savedStateRegistry
    override val onBackPressedDispatcher = OnBackPressedDispatcher(leave)

    init {
        controller.performAttach()
        enableSavedStateHandles()
        controller.performRestore(saved)
        registry.currentState = Lifecycle.State.RESUMED
    }

    // chiesti già qui sopra, mentre nasce
    override val defaultViewModelCreationExtras: CreationExtras get() = MutableCreationExtras().also {
        it[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] = app
        it[SAVED_STATE_REGISTRY_OWNER_KEY] = this
        it[VIEW_MODEL_STORE_OWNER_KEY] = this
    }

    /** I modelli dell'app, che qui sanno di essere guardati da un browser. */
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory get() = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = when (modelClass) {
            AppViewModel::class.java -> AppViewModel(app, extras.createSavedStateHandle(), viewer)
            FilesViewModel::class.java -> FilesViewModel(app, extras.createSavedStateHandle(), viewer = viewer)
            AppsViewModel::class.java -> AppsViewModel(app, extras.createSavedStateHandle(), viewer)
            else -> throw IllegalArgumentException(modelClass.name)
        } as T
    }

    /** Permessi, scelta dei file, fotocamera di Android: tutte si aprono in un'altra attività, e qui la risposta è sempre «annullato». */
    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            viewer.refused()
            app.mainExecutor.execute { dispatchResult(requestCode, Activity.RESULT_CANCELED, null) }
        }
    }

    /** Quello che serve per ritrovare tutto com'era. */
    fun save() = Bundle().also(controller::performSave)

    fun end() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

/** Il contesto delle schermate mandate al browser. È la strada da cui aprono altre finestre dell'app, altre app e la stampa, e qui è chiusa. */
internal class ScreenContext(base: Context, app: Context, override val viewer: Viewer) : ContextThemeWrapper(base, R.style.Theme_Casadoc), ViewedContext {
    init {
        // un contesto fatto per un altro schermo torna alla lingua e ai colori del telefono, e perde quelli dell'app
        applyOverrideConfiguration(Configuration().apply {
            setLocales(LocaleList(*AppLanguage.used(app).toTypedArray()))
            uiMode = app.resources.configuration.uiMode
        })
    }

    override fun startActivity(intent: Intent?) = viewer.refused()
    override fun startActivity(intent: Intent?, options: Bundle?) = viewer.refused()
    override fun startActivities(intents: Array<out Intent>?) = viewer.refused()
    override fun startActivities(intents: Array<out Intent>?, options: Bundle?) = viewer.refused()

    // la finestra di stampa la apre Android, e vuole un'attività
    override fun getSystemService(name: String): Any? = if (name == Context.PRINT_SERVICE) null.also { viewer.refused() } else super.getSystemService(name)
}
