package net.maxeo.casadoc.backup

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.auto.AutoProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.ui.Notice
import java.io.File
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.delivery
import java.io.InputStream
import java.time.LocalDate

/** Le copie automatiche mentre si impostano: la password resta qui finché non se ne ricava la chiave, e non si scrive da nessuna parte. */
class AutoSetup {
    var protect by mutableStateOf(true)
    var password by mutableStateOf("")
    var again by mutableStateOf("")
    var busy by mutableStateOf(false)
    val good get() = !busy && (!protect || password.length >= Backups.MIN_PASSWORD && password == again)
}

/** La pagina «Copia di sicurezza»: fare una copia, ricontrollarla, rimetterla, e ricordarsi di farla. Le operazioni lunghe le tiene vive `FileJobs`. */
class Backups(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library
    private val saved = app.getSharedPreferences("backup", Context.MODE_PRIVATE)

    var open by mutableStateOf(false)

    fun close() {
        // chi esce prima di «Attiva» deve sapere che non è partito niente
        if (open && setup?.busy == false && !auto.state.on) model.say(UiText(R.string.backup_auto_not_on))
        open = false
        // la password scritta a metà non resta in giro
        setup = null
        stuck = null
    }

    /** Una copia che aspetta la password; [wrong] se quella di prima non andava. */
    class Closed(val uri: Uri, val wrong: Boolean)

    /** Una copia controllata: si dice che cosa si aggiungerebbe, e si aspetta la conferma. */
    class Ready internal constructor(internal val uri: Uri, internal val password: String?, val plan: RestorePlan, val fresh: Boolean)

    /** La copia da fare appena si è scelto dove. Sta solo in memoria: scegliendo si esce dall'app, e il blocco toglie la pagina con la password. */
    class Wanted(val password: String?, val trash: Boolean)

    var wanted: Wanted? = null
    var closed by mutableStateOf<Closed?>(null)
    var ready by mutableStateOf<Ready?>(null)
    var size by mutableStateOf<BackupSize?>(null)
        private set

    /** Com'è tornata la cassaforte dell'ultimo ripristino: resta scritto nella pagina, il messaggio passa. */
    var vaultBack by mutableStateOf<VaultBack?>(null)
        private set

    init {
        // aperta e senza niente che aspetta, quello che c'era da fare è fatto
        model.viewModelScope.launch { snapshotFlow { app.vault.returns.settled }.collect { if (it) vaultBack = null } }
    }

    /** Una copia a mano che la cassaforte ha fermato: si può rifare senza, ma lo sceglie chi la fa. Sta solo in memoria, come [wanted]. */
    class Stuck(val place: SavePlace, val password: String?, val trash: Boolean)

    var stuck by mutableStateOf<Stuck?>(null)
    private var leftOut by mutableStateOf(saved.getLong(LEFT_OUT, 0))

    /** C'è una cassaforte che in una copia non riesce a entrare: si dice finché una non riesce con dentro anche lei. */
    val vaultUnsaved get() = size?.run { unreadable || vaults > 0 && leftOut > last } ?: false

    private val auto = app.autoBackups
    private var manual by mutableStateOf(saved.getLong(LAST, 0))

    /** L'ultima copia fatta e riletta, a mano o da sé, in millisecondi; 0 se mai. */
    val last get() = maxOf(manual, auto.state.made)

    /** Una copia c'è, ma senza la cassaforte: dire che non ce n'è nessuna confonderebbe. */
    val onlyPartial get() = last == 0L && leftOut > 0

    // prima era spento finché non lo si accendeva: uno zero scritto vuol dire che qualcuno l'ha spento, un'altra data da quando contare
    var reminding by mutableStateOf(saved.getLong(REMIND, -1) != 0L)
        private set
    private var quiet by mutableStateOf(maxOf(saved.getLong(QUIET, 0), saved.getLong(REMIND, -1).let { if (it > 0) it + 30 * BackupReminder.DAY else 0 }))
    private var first by mutableStateOf(saved.getLong(FIRST, 0))

    /** La scheda in cima a Documenti. */
    enum class Card { FAILED, REMIND }

    val card get() = when {
        // delle copie si parla solo sul telefono
        model.viewer != null -> null
        auto.state.on && auto.state.problem != null -> Card.FAILED
        BackupReminder.due(System.currentTimeMillis(), model.documentCount, first, maxOf(last, auto.state.checked), !reminding, quiet) -> Card.REMIND
        else -> null
    }

    fun remind(on: Boolean) {
        reminding = on
        quiet = 0
        saved.edit().remove(QUIET).apply { if (on) remove(REMIND) else putLong(REMIND, 0) }.apply()
    }

    /** Fra una settimana. */
    fun later() {
        quiet = System.currentTimeMillis() + 7 * BackupReminder.DAY
        saved.edit().putLong(QUIET, quiet).apply()
    }

    /** I documenti di adesso: da quando ce n'è uno si conta la prima settimana. Uno ripristinato ha la data di prima, che qui non vale. */
    fun noticed(documents: List<DocumentSummary>) {
        if (first > 0 || documents.isEmpty()) return
        val installed = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime }.getOrDefault(0)
        first = maxOf(installed, documents.minOf { it.changed })
        saved.edit().putLong(FIRST, first).apply()
    }

    /** Le copie automatiche che si stanno impostando; stanno solo in memoria, come [wanted]. */
    var setup by mutableStateOf<AutoSetup?>(null)

    /** Apre la pagina pronta per accendere le copie automatiche. */
    fun showAuto() = show { if (!auto.state.on) setup = setup ?: AutoSetup() }

    /** Accende le copie automatiche, o ne cambia la password; se vanno ancora fatte, la prima parte subito. */
    fun activate(s: AutoSetup) {
        val place = autoPlace ?: return
        s.busy = true
        model.viewModelScope.launch {
            auto.choose { it.copy(place = place) }
            if (!auto.protect(s.password.takeIf { s.protect })) {
                s.busy = false
                return@launch model.say(UiText(R.string.files_failed))
            }
            setup = null
            autoNow()
        }
    }

    /** Dove vanno le copie automatiche, o dove si propone di metterle; null se è ancora da scegliere. */
    val autoPlace get() = auto.state.place ?: if (PhoneStorage(app).granted()) SavePlace.Phone(folder) else null

    /** Un posto nuovo: di là non c'è ancora niente, quindi se sono accese la prima copia parte subito. */
    fun moveAuto(place: SavePlace) {
        if (place == auto.state.place) return
        auto.choose { it.copy(place = place, checked = 0, problem = it.problem.takeIf { p -> p == AutoProblem.KEY }, failures = 0, cuts = 0) }
        if (auto.state.on && !auto.state.stopped) autoNow()
    }

    /** Si sta chiedendo se mandare la copia con una rete a consumo. */
    var costing by mutableStateOf(false)

    fun autoNow() {
        if (auto.wouldCost) costing = true else auto.now()
    }

    /** Apre la pagina; la copia ha dentro tutto, quindi se c'è qualcosa di bloccato prima si sblocca. */
    fun show(then: () -> Unit = {}) {
        model.viewModelScope.launch {
            if (!app.lock.ask()) return@launch
            open = true
            then()
        }
    }

    fun measure(trash: Boolean) {
        model.viewModelScope.launch { withContext(Dispatchers.IO) { runCatching { library.backupSize(trash) }.getOrNull() }?.let { size = it } }
    }

    /** La cartella del telefono proposta. */
    val folder get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Casadoc")

    /**
     * La copia nel posto scelto: una cartella del telefono, Download o un collegamento. Una [withVault] falso non conta come copia fatta, né per
     * il promemoria né per quelle automatiche: la cassaforte resta da salvare.
     */
    fun create(place: SavePlace, password: String?, trash: Boolean, withVault: Boolean = true) {
        val source = LibraryBackup(library, BackupContents(trash, BackupSettings.read(app), withVault), BuildConfig.VERSION_NAME)
        app.files.start(UiText(R.string.backup_making)) { progress ->
            val key = password?.let(BackupKey::of)
            val size = source.size()
            // si scrive e poi si rilegge: metà e metà
            val meter = Meter(progress, size * 2)
            val name = try {
                BackupPlace.keepIn(place, app, app.delivery(), app.remoteWork(), progress, proposal(), size, { out ->
                    source.write(out, key) { n, name -> meter.passed(n, if (app.lock.on) "" else name) }
                }) { source.check(meter.watch(it), key) }
            } catch (e: BackupException) {
                // fuori dalla pagina la domanda non si vede: resta il messaggio
                if (e.problem != BackupProblem.VAULT || !open) throw e
                app.scope.launch { stuck = Stuck(place, password, trash) }
                return@start null
            }
            val now = System.currentTimeMillis()
            saved.edit().putLong(if (withVault) LAST else LEFT_OUT, now).apply()
            app.scope.launch { if (withVault) manual = now else leftOut = now }
            Notice(UiText(if (withVault) R.string.backup_made else R.string.backup_made_without_vault, name))
        }
    }

    /** Una copia aperta da un'altra parte dell'app, o da un'altra app. */
    fun receive(uri: Uri) = show { check(uri, null) }

    /** Legge tutta la copia e dice che cosa farebbe; non cambia niente. */
    fun check(uri: Uri, password: String?) {
        closed = null
        ready = null
        app.files.start(UiText(R.string.backup_checking)) { progress ->
            try {
                val fresh = library.backupSize(false).nothing
                val plan = opened(uri, progress).use { library.planRestore(it, password, true) { progress.step(0, 0, "") } }
                app.scope.launch { ready = Ready(uri, password, plan, fresh) }
                null
            } catch (e: BackupException) {
                if (e.problem != BackupProblem.PASSWORD_NEEDED && e.problem != BackupProblem.WRONG_PASSWORD) throw e
                app.scope.launch { closed = Closed(uri, e.problem == BackupProblem.WRONG_PASSWORD) }
                null
            }
        }
    }

    fun restore(r: Ready, settings: Boolean) {
        ready = null
        val plan = r.plan
        app.files.start(UiText(R.string.backup_restoring)) { progress ->
            val back = plan.vaults.map { it.back }.firstOrNull { it != VaultBack.SAME }
            try {
                if (!plan.nothing) opened(r.uri, progress).use { library.restoreBackup(it, r.password, plan, seen = { progress.step(0, 0, "") }) }
                // prima di guardare che cosa è tornato: a togliere l'avviso ci pensa chi guarda
                app.scope.launch { vaultBack = back }
            } finally {
                app.changed()
                // la cassaforte tornata compare subito in Documenti, e se è aperta riporta i suoi
                app.scope.launch { app.vault.reload() }
            }
            app.scope.launch { plan.extras?.let { BackupSettings.write(app, it, settings) } }
            val count = plan.added + plan.trashed
            val projects = plan.projects
            Notice(UiText.plain(listOfNotNull(
                if (count > 0) trCount(R.plurals.backup_restored, count, count) else if (back == null && projects.added == 0) tr(R.string.backup_nothing_new) else null,
                if (projects.added > 0) trCount(R.plurals.backup_projects_restored, projects.added, projects.added) else null,
                if (projects.missing > 0) trCount(R.plurals.backup_projects_gone, projects.missing, projects.missing) else null,
                back?.text?.let { tr(it) },
                if (settings) tr(R.string.backup_settings_later) else null,
            ).joinToString(" ")))
        }
    }

    private fun opened(uri: Uri, progress: Progress): InputStream {
        val size = model.describe(uri).second
        val input = app.contentResolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))
        return Meter(progress, maxOf(size, 0)).watch(input).buffered(256 * 1024)
    }

    companion object {
        /** Con che cosa si apre una cassaforte appena tornata; niente se c'era già. */
        val VaultBack.text: Int? get() = when (this) {
            VaultBack.SAME -> null
            VaultBack.CODE -> R.string.backup_vault_back_code
            VaultBack.PHONE -> R.string.backup_vault_back_phone
            VaultBack.LATER -> R.string.backup_vault_back_same
            VaultBack.OTHER_CODE -> R.string.backup_vault_back_other
            VaultBack.OTHER_PHONE -> R.string.backup_vault_back_other_phone
        }

        const val EXTENSION = ".casadocbackup"
        const val MIN_PASSWORD = 8
        private const val LAST = "last"
        private const val LEFT_OUT = "leftOut"
        private const val REMIND = "remind"
        private const val QUIET = "quiet"
        private const val FIRST = "first"

        fun proposal() = tr(R.string.backup_file_name, LocalDate.now().toString()) + EXTENSION
    }
}
