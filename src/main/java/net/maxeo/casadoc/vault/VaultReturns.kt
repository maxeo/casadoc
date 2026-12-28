package net.maxeo.casadoc.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/**
 * Quello che una copia di sicurezza ha riportato: i documenti di questa stessa cassaforte tornano da soli dopo l'apertura, le altre restano a
 * parte finché non si aprono. Il lavoro è dell'app; chiudendo la cassaforte si ferma, e riprende alla prossima apertura.
 */
class VaultReturns internal constructor(private val app: CasadocApp, private val vault: Vault) {
    /** Una cassaforte a parte. [hasPhone] se la chiave del telefono di allora c'è ancora; [problem] se non si legge. */
    class Apart(val folder: VaultFolder, val level: VaultLevel, val hasCode: Boolean, val hasPhone: Boolean, val problem: VaultProblem? = null)

    var apart by mutableStateOf<List<Apart>>(emptyList())
        private set

    /** A che punto è l'unione; null se non ce n'è una, sotto zero se non si sa ancora. */
    var joining by mutableStateOf<Float?>(null)
        private set

    /** Documenti di questa cassaforte tornati da una copia, ma che non si leggono: restano di là. */
    var unread by mutableStateOf(0)
        private set

    /** Aperta, si è guardato fino in fondo e non aspetta più niente. */
    var settled by mutableStateOf(false)
        private set

    private val _notices = Channel<UiText>(Channel.BUFFERED)

    /** Com'è andata, senza nomi. */
    val notices = _notices.receiveAsFlow()

    private var job: Job? = null
    private var progress: Progress? = null
    private var stuck = emptySet<File>()
    private var again = false
    private var asked = false

    /** Guarda che cosa è tornato, e se è aperta riporta i suoi. */
    internal fun look() {
        again = true
        settled = false
        if (job?.isActive != true) job = app.scope.launch { pass() }
    }

    // chi lo chiede mentre si lavora fa rifare il giro
    private suspend fun pass() {
        while (again) {
            again = false
            if (vault.open == null) {
                stuck = emptySet()
                unread = 0
            } else if (withContext(Dispatchers.IO) { runCatching { app.vaults.waiting().isNotEmpty() }.getOrDefault(false) }) {
                work { x, stop -> x.joinSame(stop) }?.let { r ->
                    stuck = r.stuck
                    unread = r.left
                    // di quelli che non si leggono lo dice già l'elenco
                    if (r.added > 0) _notices.send(text(r.added, r.same, 0))
                }
            }
            refresh()
        }
        settled = vault.open != null && apart.isEmpty()
    }

    /** Unisce [other], appena aperta, e la chiude. */
    internal fun join(other: OpenVault) {
        val before = job
        settled = false
        job = app.scope.launch {
            before?.join()
            try {
                work { x, stop -> x.join(other, stop) }?.let { _notices.send(text(it.added, it.same, it.left)) }
            } finally {
                other.close()
            }
            again = true
            pass()
        }
    }

    private suspend fun work(block: (OpenVault, Progress) -> JoinReport): JoinReport? {
        val stop = Progress { done, total, _ -> if (total > 0) (done.toFloat() / total).let { if (abs(it - (joining ?: -1f)) >= 0.01f) joining = it } }
        progress = stop
        asked = false
        joining = -1f
        val keys = vault.waitingKeys()
        return try {
            vault.using(stop) { x, _ -> block(x, stop) }.also { vault.tidyKeys(keys) }
        } catch (e: CancellationException) {
            // fermata perché si è chiusa: riprende da sé, e non c'è niente da dire
            if (asked) _notices.send(UiText(R.string.vault_join_stopped))
            null
        } catch (e: Exception) {
            AppLog.warning("CasadocVault", LogEvent.AUTHENTICATION, e)
            if (vault.open != null) _notices.send(UiText(if (e is VaultException && e.problem == VaultProblem.FULL) R.string.common_no_space_on_phone else R.string.vault_join_failed))
            null
        } finally {
            progress = null
            joining = null
        }
    }

    private fun text(added: Int, same: Int, left: Int) = UiText.plain(listOfNotNull(
        if (added > 0) trCount(R.plurals.vault_join_done, added, added) else if (same > 0 || left == 0) tr(R.string.vault_join_same) else null,
        if (left > 0) trCount(R.plurals.vault_join_left, left, left) else null).joinToString(" "))

    /** «Annulla»: quello che è già passato resta. */
    fun cancel() {
        asked = true
        progress?.cancel()
    }

    /** Ferma, e aspetta che abbia finito. */
    internal suspend fun stop() {
        progress?.cancel()
        job?.join()
    }

    private suspend fun refresh() {
        apart = withContext(Dispatchers.IO) {
            try {
                app.vaults.waiting().filter { it.root !in stuck }.map(::describe)
            } catch (e: IOException) {
                // passeggero: si riguarda alla prossima apertura
                emptyList()
            }
        }
    }

    private fun describe(f: VaultFolder): Apart = try {
        // se il telefono adesso non risponde si propone lo stesso: a dirlo sarà lui
        f.keys().run { Apart(f, level, hasCode, phone?.alias?.let { runCatching { PhoneKeys.exists(it) }.getOrDefault(true) } == true) }
    } catch (e: IOException) {
        Apart(f, VaultLevel.RECOMMENDED, hasCode = false, hasPhone = false, problem = (e as? VaultException)?.problem ?: VaultProblem.KEY_BUSY)
    }
}
