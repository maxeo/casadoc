package net.maxeo.casadoc.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.FileAudioPlayer
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.File

/**
 * I widget della schermata iniziale: che cosa si è scelto per ognuno, e quando ridisegnarli. Non c'è niente di sempre acceso: si
 * ridisegnano quando nell'app cambia qualcosa, quando se ne esce, e quando lo dice Android ([CasadocWidget], [FolderWatch]).
 */
class Widgets(private val app: CasadocApp) {
    private val saved = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    // null sui telefoni senza widget
    private val manager: AppWidgetManager? = AppWidgetManager.getInstance(app)
    val reader = WidgetReader(app.library, { PhoneStorage(app).granted() }) { app.lock.run { WidgetLock(scope, folders) } }
    val listening = ListeningMemory(app.scope, { saved.getString(LISTENED, null) }, { saved.edit().putString(LISTENED, it).apply() }) { refresh(WidgetKind.LISTEN) }

    /** Quello che un widget ha chiesto all'app, finché [net.maxeo.casadoc.MainActivity] non lo prende: resta nel processo, e un'altra app non può metterci niente. */
    var request: WidgetRequest? = null

    // uno per volta: l'ultimo disegno è sempre quello con le cose più nuove
    private val drawing = Mutex()

    @OptIn(FlowPreview::class)
    fun start() {
        val scope = app.scope
        scope.launch { app.revision.drop(1).collectLatest { delay(300); update(*WidgetKind.OF_DOCUMENTS.toTypedArray()); if (app.lock.on) update(WidgetKind.LISTEN) } }
        scope.launch { app.recordings.state.drop(1).distinctUntilChanged().collect { update(WidgetKind.RECORD) } }
        listening.follow(ListeningSource.RECORDING, app.player.state.map { ListeningNow(it.key.takeIf { _ -> it.traces }, it.title, it.subtitle, it.playing, it.duration, it.speed) }, app.player::position) { recording(it).path }
        // appena acceso: l'app può essere caduta registrando, o essere stata aggiornata
        scope.launch {
            delay(1_500)
            update(*WidgetKind.entries.toTypedArray())
            offerPreviews()
        }
    }

    /** Il file che dice la chiave di `AudioPlayer`: un percorso, o il documento e la voce. */
    fun recording(key: String) = if (key.startsWith("/")) File(key) else app.library.fileIn(key.substringBefore('/'), key.substringAfter('/'))

    /** I due lettori nascono solo quando servono: è chi li crea a dirlo. */
    fun follow(player: FileAudioPlayer) = listening.follow(ListeningSource.FILE, player.state.map { s ->
        ListeningNow(s.content?.takeIf { it.leavesTraces }?.file?.path, s.title ?: s.content?.let(player::nameOf).orEmpty(), listOfNotNull(s.artist, s.album).joinToString(" · "), s.playing, s.duration, s.speed)
    }, player::position) { it }

    fun follow(speech: SpeechReader) = listening.follow(ListeningSource.SPEECH, speech.state.map { ListeningNow(it.key, it.title, it.subtitle, it.playing, it.duration, it.speed) }, speech::position) { speech.document?.file?.path }

    /** Segue anche le modifiche ai file del telefono fatte dall'app. */
    @OptIn(FlowPreview::class)
    fun follow(changes: kotlinx.coroutines.flow.Flow<Int>) = app.scope.launch { changes.drop(1).debounce(500).collect { update(WidgetKind.FOLDER, WidgetKind.SPACE) } }

    fun refresh(vararg kinds: WidgetKind = WidgetKind.entries.toTypedArray()) {
        app.scope.launch { update(*kinds) }
    }

    suspend fun update(vararg kinds: WidgetKind) {
        for (k in kinds) update(k, withContext(Dispatchers.IO) { idsOf(k) })
    }

    suspend fun update(kind: WidgetKind, ids: IntArray) {
        val manager = manager ?: return
        if (ids.isEmpty() && kind != WidgetKind.FOLDER) return
        withContext(Dispatchers.IO) {
            drawing.withLock {
                for (id in ids) try {
                    manager.updateAppWidget(id, WidgetDrawing(app, this@Widgets, kind, id).draw(manager.getAppWidgetOptions(id), manager.getAppWidgetInfo(id)))
                    if (!WidgetDrawing.BUNDLED && kind in WidgetKind.OF_DOCUMENTS) @Suppress("DEPRECATION") manager.notifyAppWidgetViewDataChanged(id, R.id.widget_rows)
                } catch (e: RuntimeException) {
                    // tolto proprio adesso, o troppo grande da passare: resta com'era. Niente contenuti nel registro
                    AppLog.warning(TAG, LogEvent.WIDGET, e)
                }
                if (kind == WidgetKind.FOLDER) FolderWatch.set(app, watching())
            }
        }
    }

    /** C'è un widget con una cartella del telefono. */
    fun watching() = idsOf(WidgetKind.FOLDER).any { choice(it) is WidgetChoice.Phone }

    private fun idsOf(kind: WidgetKind): IntArray = manager?.getAppWidgetIds(kind.component(app)) ?: IntArray(0)

    fun kindOf(id: Int): WidgetKind? = manager?.getAppWidgetInfo(id)?.provider?.let { p -> WidgetKind.entries.firstOrNull { it.component(app) == p } }

    // ---------------------------------------------------------------- scelte

    fun choice(id: Int): WidgetChoice? = WidgetChoice.decode(saved.getString("$CHOICE$id", null))

    fun choose(id: Int, choice: WidgetChoice) {
        saved.edit().putString("$CHOICE$id", choice.encoded()).apply()
        refresh(*WidgetKind.OF_DOCUMENTS.toTypedArray())
    }

    suspend fun removed(ids: IntArray) {
        saved.edit().apply { for (id in ids) remove("$CHOICE$id") }.apply()
        update(WidgetKind.FOLDER, IntArray(0))
    }

    /** Il contenuto di un widget con un elenco. */
    fun content(kind: WidgetKind, id: Int): WidgetContent = when (kind) {
        WidgetKind.RECENT -> reader.recent(choice(id))
        WidgetKind.NOTE -> reader.note(choice(id))
        WidgetKind.TODO -> reader.todo(choice(id))
        else -> reader.folder(choice(id))
    }

    // ---------------------------------------------------------------- cose da fare

    /** Spunta una casella nel documento scelto per il widget [id]. Se nell'app lo si sta scrivendo ci pensa la sua schermata. */
    suspend fun tick(id: Int, key: String, done: Boolean) {
        val document = (choice(id) as? WidgetChoice.One)?.document ?: return
        // protetto dopo che il widget era già stato disegnato
        if (withContext(Dispatchers.IO) { reader.protects(document) }) return update(WidgetKind.TODO)
        val problem = try {
            val writing = app.writing?.takeIf { it.id == document }
            val kept = if (writing != null) writing.outside { reader.tick(document, key, done) } else withContext(Dispatchers.IO) { reader.tick(document, key, done) }
            if (kept) null else UiText(R.string.library_text_changed)
        } catch (e: Exception) {
            (e as? ShownProblem)?.text ?: UiText(R.string.library_read_write_failed)
        }
        if (problem != null) Toast.makeText(app, problem.toString(), Toast.LENGTH_LONG).show()
        app.changed()
        update(WidgetKind.TODO)
    }

    // ---------------------------------------------------------------- anteprime

    /** Da Android 15 l'elenco dei widget mostra un'anteprima disegnata dall'app, con dati inventati: si rifà a ogni versione e lingua. */
    private suspend fun offerPreviews() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val now = "${BuildConfig.VERSION_CODE} ${Formats.locale.toLanguageTag()}"
        if (manager == null || saved.getString(PREVIEWS, null) == now) return
        withContext(Dispatchers.IO) {
            // Android ne accetta poche all'ora: se dice di no si riprova al prossimo avvio
            val all = WidgetKind.entries.map { k ->
                runCatching { manager.setWidgetPreview(k.component(app), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, WidgetDrawing(app, this@Widgets, k, 0).sample()) }.getOrDefault(false)
            }
            if (all.all { it }) saved.edit().putString(PREVIEWS, now).apply()
        }
    }

    /** Che cosa aprire per [listened]; null se non si sa, o non c'è più. */
    fun targetOf(listened: Listened): WidgetTarget? {
        val file = File(listened.path ?: return null).takeIf { it.isFile } ?: return null
        return app.library.ownerOf(file)?.let(WidgetTarget::OfLibrary) ?: if (file.startsWith(app.cacheDir)) null else WidgetTarget.OnPhone(file)
    }

    /** Se [target] è protetto dal blocco dell'app, aperta o chiusa. Bloccante. */
    fun protects(target: WidgetTarget): Boolean = when (target) {
        is WidgetTarget.OfLibrary -> reader.protects(target.document)
        is WidgetTarget.LibraryPlace -> reader.protects(app.library.folders(), target.folder)
        is WidgetTarget.OnPhone -> app.lock.scope == LockScope.APP
    }

    companion object {
        /** Toglie dal disco l'ultima cosa ascoltata, se è fra i file [paths]: vale anche all'avvio, quando i widget non ci sono ancora. */
        fun forget(context: Context, paths: Set<String>) {
            val saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            if (Library.sameOwner(Listened.decode(saved.getString(LISTENED, null))?.path, paths)) saved.edit().remove(LISTENED).commit()
        }

        private const val PREFERENCES = "widgets"
        private const val TAG = "CasadocWidgets"
        private const val CHOICE = "choice:"
        private const val LISTENED = "listened"
        private const val PREVIEWS = "previews"
    }
}
