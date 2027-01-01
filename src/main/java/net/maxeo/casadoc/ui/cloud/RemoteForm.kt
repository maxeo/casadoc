package net.maxeo.casadoc.ui.cloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteDraft
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStores
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.cloud.SavedRemote
import net.maxeo.casadoc.cloud.host
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.files.FileJobs
import java.util.UUID

/** Il modulo di un collegamento, nuovo o già salvato ([saved]). Quello che ci si scrive resta in memoria: i segreti non vanno altrove. */
class RemoteForm(private val app: CasadocApp, private val scope: CoroutineScope, private val viewer: Viewer?, val saved: SavedRemote?) {
    var kind by mutableStateOf(saved?.account?.kind ?: RemoteStores.available.singleOrNull())
        private set
    var name by mutableStateOf(saved?.account?.name.orEmpty())
    val values = mutableStateMapOf<RemoteField, String>().apply { saved?.account?.fields?.forEach { (f, v) -> if (!f.secret) put(f, v) } }

    /** I campi da riempire o correggere. */
    var wrong by mutableStateOf<Set<RemoteField>>(emptySet())
        private set
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<UiText?>(null)
        private set

    /** L'impronta da far vedere, prima di fidarsi di un server mai visto. */
    var asking by mutableStateOf<String?>(null)
        private set
    var trusted by mutableStateOf(saved?.account?.trusted)
        private set

    /** Salvato: il collegamento da aprire. */
    var done by mutableStateOf<RemoteAccount?>(null)
        private set
    private val id = saved?.account?.id ?: UUID.randomUUID().toString()
    private var job: Job? = null

    fun choose(x: RemoteKind) {
        kind = x
    }

    fun type(field: RemoteField, text: String) {
        values[field] = text
        wrong = wrong - field
        problem = null
        // l'impronta accettata prima di salvare era di un altro server
        if (saved == null && (field == RemoteField.ADDRESS || field == RemoteField.PORT)) trusted = null
    }

    /** La password del campo c'è già: vuoto vuol dire tenerla. */
    fun kept(field: RemoteField) = saved != null && !saved.locked && field.secret && !saved.account.fields[field].isNullOrEmpty()

    val plain get() = RemoteDraft.isPlain(kind, values)

    fun forgetTrusted() {
        trusted = null
        problem = null
    }

    /** Indietro dentro il modulo: ferma la prova, o torna alla scelta del servizio. Falso se si esce. */
    fun back(): Boolean {
        if (busy) {
            stop()
            return true
        }
        if (saved != null || kind == null || RemoteStores.available.size < 2) return false
        kind = null
        values.clear()
        wrong = emptySet()
        problem = null
        trusted = null
        return true
    }

    fun stop() {
        job?.cancel()
        busy = false
        asking = null
    }

    fun connect() {
        val kind = kind ?: return
        if (busy) return
        val draft = try {
            RemoteDraft.of(kind, values, saved, trusted)
        } catch (e: RemoteDraft.Incomplete) {
            wrong = e.fields
            return app.files.say(e.text)
        }
        attempt(RemoteAccount(id, kind, name.trim(), draft.fields, draft.trusted))
    }

    private fun attempt(account: RemoteAccount) {
        busy = true
        problem = null
        job = scope.launch {
            try {
                var now = account
                RemoteStores.signIn(account.kind)?.let { page ->
                    // l'accesso si fa nel browser del telefono
                    viewer?.let { return@launch it.refused() }
                    val got = page.run(app)
                    now = account.copy(name = account.name.ifEmpty { got.name }, fields = account.fields + got.fields)
                }
                now = now.copy(name = now.name.ifEmpty { now.host.ifEmpty { RemoteTexts.name(now.kind) } })
                runInterruptible(Dispatchers.IO) { RemoteStores.open(now) { now = now.copy(fields = now.fields + (RemoteField.TOKEN to it)) }.use { it.check() } }
                withContext(Dispatchers.IO) { app.remotes.save(now) }
                AppLog.info("CasadocCloud", LogEvent.CONNECTED)
                done = now
            } catch (e: RemoteException) {
                // interrotto con «Annulla»: il servizio lo racconta come connessione persa
                ensureActive()
                val print = e.fingerprint
                if (e.problem != RemoteProblem.CERTIFICATE || print == null) {
                    AppLog.error("CasadocCloud", LogEvent.CONNECTION, e)
                    problem = RemoteTexts.of(e)
                } else if (account.trusted == null) {
                    pending = account
                    asking = print
                } else problem = UiText(R.string.cloud_server_changed)
            } catch (e: Exception) {
                ensureActive()
                AppLog.error("CasadocCloud", LogEvent.CONNECTION_SAVE, e)
                problem = FileJobs.explain(e)
            } finally {
                if (isActive) busy = false
            }
        }
    }

    private var pending: RemoteAccount? = null

    /** La risposta sull'impronta: vale solo quella che si è vista. */
    fun answer(trust: Boolean) {
        val print = asking ?: return
        val account = pending
        asking = null
        pending = null
        if (!trust || account == null) return
        trusted = print
        attempt(account.copy(trusted = print))
    }
}
