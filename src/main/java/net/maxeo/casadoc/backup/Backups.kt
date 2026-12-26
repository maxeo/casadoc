package net.maxeo.casadoc.backup

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.ui.Notice
import java.io.File
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.delivery
import java.io.FilterInputStream
import java.io.InputStream
import java.time.LocalDate

/** La pagina «Copia di sicurezza»: fare una copia, ricontrollarla, rimetterla, e ricordarsi di farla. Le operazioni lunghe le tiene vive `FileJobs`. */
class Backups(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library
    private val saved = app.getSharedPreferences("backup", Context.MODE_PRIVATE)

    var open by mutableStateOf(false)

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

    /** L'ultima copia fatta e riletta, in millisecondi; 0 se mai. */
    var last by mutableStateOf(saved.getLong(LAST, 0))
        private set
    var reminding by mutableStateOf(saved.getLong(REMIND, 0))
        private set

    /** È passato il tempo del promemoria: dall'ultima copia, o da quando lo si è acceso o rimandato. */
    val due get() = reminding > 0 && System.currentTimeMillis() - maxOf(last, reminding) > DAYS * DAY

    fun remind(on: Boolean) = remindFrom(if (on) System.currentTimeMillis() else 0)

    /** Fra una settimana. */
    fun later() = remindFrom(System.currentTimeMillis() - (DAYS - 7) * DAY)

    private fun remindFrom(at: Long) {
        reminding = at
        saved.edit().putLong(REMIND, at).apply()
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
        model.viewModelScope.launch { size = withContext(Dispatchers.IO) { library.backupSize(trash) } }
    }

    fun proposal() = tr(R.string.backup_file_name, LocalDate.now().toString()) + EXTENSION

    /** La cartella del telefono proposta. */
    val folder get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Casadoc")

    /** La copia nel posto scelto: una cartella del telefono, Download o un collegamento. */
    fun create(place: SavePlace, password: String?, trash: Boolean) {
        val extras = BackupSettings.read(app)
        app.files.start(UiText(R.string.backup_making)) { progress ->
            val size = library.backupSize(trash)
            // si scrive e poi si rilegge: metà e metà
            val total = size.whole * 2
            var done = 0L
            val name = BackupPlace.keepIn(place, app, app.delivery(), app.remoteWork(), progress, proposal(), size.whole, { out ->
                library.writeBackup(out, password, BackupContents(trash, extras), BuildConfig.VERSION_NAME) { n, name ->
                    done += n
                    progress.step(minOf(done, size.whole), total, if (app.lock.on) "" else name)
                }
            }) { input -> readBackup(Watched(input, progress, size.whole, total), password, object : BackupVisitor {}) }
            val now = System.currentTimeMillis()
            saved.edit().putLong(LAST, now).apply()
            app.scope.launch { last = now }
            Notice(UiText(R.string.backup_made, name))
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
                val fresh = library.backupSize(false).documents == 0
                val plan = opened(uri, progress).use { library.planRestore(it, password, true) }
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
            try {
                if (!plan.nothing) opened(r.uri, progress).use { library.restoreBackup(it, r.password, plan) }
            } finally {
                app.changed()
            }
            app.scope.launch { plan.extras?.let { BackupSettings.write(app, it, settings) } }
            val count = plan.added + plan.trashed
            Notice(UiText.plain((if (count == 0) tr(R.string.backup_nothing_new) else trCount(R.plurals.backup_restored, count, count)) + if (settings) " " + tr(R.string.backup_settings_later) else ""))
        }
    }

    private fun opened(uri: Uri, progress: Progress): InputStream {
        val size = model.describe(uri).second
        val input = app.contentResolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))
        return Watched(input, progress, 0, size).buffered(256 * 1024)
    }

    // conta i byte letti a partire da [from], e si ferma se si annulla
    private class Watched(input: InputStream, private val progress: Progress, private val from: Long, private val total: Long) : FilterInputStream(input) {
        private var done = 0L

        private fun passed(n: Int) {
            done += n
            progress.step(if (total > 0) minOf(from + done, total) else done, total, "")
        }

        override fun read(): Int = super.read().also { if (it >= 0) passed(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) passed(it) }
    }

    companion object {
        const val EXTENSION = ".casadocbackup"
        const val MIN_PASSWORD = 8
        private const val LAST = "last"
        private const val REMIND = "remind"
        private const val DAYS = 30L
        private const val DAY = 24 * 60 * 60 * 1000L
    }
}
