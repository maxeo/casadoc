package net.maxeo.casadoc.web.screen

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.ActivityOptionsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.ui.window.LocalFlatWindows

/** Quello che un'attività dà di solito alle schermate; qui non c'è nessuna attività. Dura quanto lo schermo, anche se la finestra si rifà. */
internal class ScreenOwner(val app: CasadocApp, /** Si è provato ad aprire un'altra schermata, dell'app o di Android. */ val refused: (Intent?) -> Unit) :
    LifecycleOwner, ViewModelStoreOwner, HasDefaultViewModelProviderFactory, SavedStateRegistryOwner, OnBackPressedDispatcherOwner, ActivityResultRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    override val savedStateRegistry get() = saved.savedStateRegistry
    override val onBackPressedDispatcher = OnBackPressedDispatcher { }

    init {
        saved.performAttach()
        enableSavedStateHandles()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    // chiesti già qui sopra, mentre nasce
    override val defaultViewModelCreationExtras: CreationExtras get() = MutableCreationExtras().also {
        it[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] = app
        it[SAVED_STATE_REGISTRY_OWNER_KEY] = this
        it[VIEW_MODEL_STORE_OWNER_KEY] = this
    }
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory get() = SavedStateViewModelFactory(app, this)

    /** Permessi, scelta dei file, fotocamera di Android: tutte si aprono in un'altra attività, e qui la risposta è sempre «annullato». */
    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            refused(null)
            app.mainExecutor.execute { dispatchResult(requestCode, Activity.RESULT_CANCELED, null) }
        }
    }

    fun end() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** Il contesto delle schermate mandate al browser. È l'unica strada da cui aprono altre finestre dell'app o di altre app, e qui è chiusa. */
internal class ScreenContext(base: Context, private val refused: (Intent?) -> Unit) : ContextWrapper(base) {
    override fun startActivity(intent: Intent?) = refused(intent)
    override fun startActivity(intent: Intent?, options: Bundle?) = refused(intent)
    override fun startActivities(intents: Array<out Intent>?) = refused(intents?.lastOrNull())
    override fun startActivities(intents: Array<out Intent>?, options: Bundle?) = refused(intents?.lastOrNull())
}

/**
 * La finestra dell'app su uno schermo virtuale privato. Una Presentation e non un'attività: da Android 11 un'app non può aprire nemmeno le proprie
 * attività su uno schermo suo (ActivityTaskSupervisor.isCallerAllowedToLaunchOnDisplay chiede ACTIVITY_EMBEDDING, che è solo del sistema).
 */
internal class ScreenWindow(private val owner: ScreenOwner, display: Display, content: @Composable () -> Unit) : Presentation(AppLanguage.wrap(owner.app), display, R.style.Theme_Casadoc) {
    /** Il numero dell'ultimo tocco arrivato, disegnato a quadretti: lo legge la misura del ritardo dentro l'immagine. */
    val mark = Mark(context)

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
        val compose = ComposeView(ScreenContext(context, owner.refused)).apply {
            setContent {
                CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner, LocalActivityResultRegistryOwner provides owner, LocalFlatWindows provides true, content = content)
            }
        }
        // in Android 10 a una finestra su uno schermo senza barre i bordi non arrivano mai, e l'app crede che la tastiera sia aperta
        if (Build.VERSION.SDK_INT < 30) setOnShowListener { compose.post { ViewCompat.dispatchApplyWindowInsets(compose, WindowInsetsCompat.Builder().build()) } }
        setContentView(FrameLayout(context).apply {
            addView(compose, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            addView(mark, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        })
    }

    /** Sedici quadretti in alto a sinistra, 1 bianco e 0 nero, solo mentre si misura. */
    class Mark(context: Context) : View(context) {
        private val paint = Paint()
        var value = -1
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            if (value < 0) return
            val side = SIDE.toFloat()
            for (i in 0 until BITS) {
                paint.color = if (value shr i and 1 == 1) Color.WHITE else Color.BLACK
                canvas.drawRect(i * side, 0f, (i + 1) * side, side, paint)
            }
        }

        companion object {
            const val BITS = 16
            const val SIDE = 16
        }
    }
}
