package net.maxeo.casadoc.developer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.webkit.WebView
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.CasadocApp

/** Quello che si accende dalle opzioni sviluppatore. Con [lasting] resta acceso ai prossimi avvii, se no finisce con l'app. */
enum class DeveloperTool(val lasting: Boolean) {
    COUNTER(true), SLOW_WORK(true), PREVIEW_DATA(true), SOFTWARE_DECODERS(true),
    WEB_INSPECTION(false),
    OFFLINE(false), FULL_STORAGE(false), LOW_MEMORY(false);

    /** Fa finta che qualcosa non vada: finché è acceso lo si ricorda sullo schermo. */
    val simulated get() = this == OFFLINE || this == FULL_STORAGE || this == LOW_MEMORY
}

/** Che cosa è acceso. Senza Android, per le prove: [apply] accende e spegne davvero quello che non si limita a leggere [active]. */
class DeveloperSwitches(
    private val read: (String) -> Boolean, private val write: (String, Boolean) -> Unit,
    private val unlocked: () -> Boolean, private val apply: (DeveloperTool, Boolean) -> Unit,
) {
    var active by mutableStateOf(emptySet<DeveloperTool>())
        private set

    /** All'avvio torna quello che dura, solo con le opzioni sbloccate. */
    fun start() {
        if (unlocked()) for (t in DeveloperTool.entries) if (t.lasting && read(t.name)) set(t, true)
    }

    fun set(tool: DeveloperTool, on: Boolean) {
        if (on == tool in active || on && !unlocked()) return
        active = if (on) active + tool else active - tool
        if (tool.lasting) write(tool.name, on)
        apply(tool, on)
    }

    fun clear() = active.forEach { set(it, false) }
}

/** Gli strumenti accesi adesso: chi ne ha uno da rispettare lo chiede qui, da qualunque thread. Si accendono solo dalla loro pagina. */
object DeveloperTools {
    private var switches: DeveloperSwitches? = null

    val active get() = switches?.active.orEmpty()

    fun on(tool: DeveloperTool) = tool in active

    fun set(tool: DeveloperTool, on: Boolean) {
        switches?.set(tool, on)
    }

    /** Nascoste le opzioni, non resta acceso niente. */
    fun clear() {
        switches?.clear()
    }

    fun start(app: CasadocApp, settings: () -> AppSettings) {
        val saved = app.getSharedPreferences("developer-tools", 0)
        switches = DeveloperSwitches({ saved.getBoolean(it, false) }, { name, on -> saved.edit().putBoolean(name, on).apply() }, { settings().developer }) { tool, on ->
            when (tool) {
                DeveloperTool.SLOW_WORK -> SlowWork.watch(on)
                DeveloperTool.WEB_INSPECTION -> WebView.setWebContentsDebuggingEnabled(on)
                else -> {}
            }
        }.also { it.start() }
    }
}
