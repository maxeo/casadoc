package net.maxeo.casadoc.backup.auto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.ConnectivityManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupContents
import net.maxeo.casadoc.backup.BackupKey
import net.maxeo.casadoc.backup.BackupSettings
import net.maxeo.casadoc.backup.BackupSource
import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.backup.LibraryBackup
import net.maxeo.casadoc.cloud.RemoteSecrets
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.SavePlace
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Le copie automatiche: le fa [AutoBackupJob] quando il telefono è in carica, o «Fai adesso» con l'app davanti. Una alla volta. Come si fa
 * una copia lo sa [AutoCopy], che cosa ci entra [source]. Dal thread principale, salvo dove è detto.
 */
class AutoBackups(private val app: CasadocApp) {
    private val store = AutoStore(File(app.filesDir, "backup/auto.json"))
    private val keys = KeptKey(RemoteSecrets(RemoteSecrets.phoneKey("backup")))

    var state by mutableStateOf(store.read())
        private set

    /** Se ne sta facendo una. */
    var running by mutableStateOf(false)
        private set
    private var progress: Progress? = null

    private val engine = AutoCopy(store, keys, cleanup = { AppLog.warning(TAG, LogEvent.BACKUP_CLEANUP, it) }) { place, part, use ->
        when (place) {
            is SavePlace.Phone -> use(FolderShelf(place.folder, part, app))
            SavePlace.Downloads -> use(DownloadsShelf(app, part))
            is SavePlace.Remote -> {
                if (app.remotes.find(place.account)?.locked != false) throw AutoException(AutoProblem.ACCOUNT)
                app.remotes.use(place.account) { use(RemoteShelf(it, place.steps.last().id, part, WorkFiles.folder("auto-backup"))) }
            }
        }
    }

    /** Quello che entra nella copia, com'è adesso. */
    private fun source(): BackupSource = LibraryBackup(app.library, BackupContents(state.trash, BackupSettings.read(app)), BuildConfig.VERSION_NAME)

    /** All'avvio: se il lavoro in programma non c'è più, lo rimette. */
    fun attach() = AutoBackupJob.schedule(app, state, replace = false)

    private fun change(block: (AutoState) -> AutoState) {
        state = store.update(block)
    }

    /** Cambia una scelta; quello che si sta facendo finisce con quelle di prima. */
    fun choose(block: (AutoState) -> AutoState) {
        change(block)
        // se se ne sta facendo una, il prossimo lo mette in programma lei finendo
        if (!running) AutoBackupJob.schedule(app, state)
    }

    /** Accende le copie, o ne cambia la password, e la butta: resta solo la chiave che se ne ricava. Falso se il telefono non la sa custodire. */
    suspend fun protect(password: String?): Boolean {
        val closed = if (password == null) null else withContext(Dispatchers.Default) {
            try {
                keys.close(BackupKey.of(password))
            } catch (e: Exception) {
                AppLog.error(TAG, LogEvent.BACKUP, e)
                null
            }
        }
        if (password != null && closed == null) return false
        choose { it.copy(on = true, key = closed, open = password == null, problem = if (it.stopped) null else it.problem, failures = if (it.stopped) 0 else it.failures) }
        return true
    }

    /** Spegne tutto e dimentica la chiave. Le copie già fatte restano dove sono. */
    fun turnOff() {
        if (running) progress?.cancel() ?: app.files.cancel()
        choose { it.copy(on = false, key = null, open = false, problem = null, failures = 0, cuts = 0) }
        quiet()
    }

    /** Mandare adesso la copia userebbe una rete a consumo, e non si è detto che va bene. */
    val wouldCost get() = state.place is SavePlace.Remote && !state.metered && try {
        app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
    } catch (e: SecurityException) {
        true
    }

    /** «Fai adesso»: come le altre operazioni lunghe, con l'avanzamento, «Annulla» e il servizio che la tiene viva quanto serve. */
    fun now() {
        if (running || app.files.state.value != null) return app.files.say(UiText(R.string.files_busy))
        running = true
        val source = source()
        app.files.start(UiText(R.string.backup_making)) { p ->
            try {
                val made = work(source, p)
                Notice(if (made == null) UiText(R.string.backup_auto_same) else UiText(R.string.backup_made, made))
            } finally {
                app.scope.launch { finished() }
            }
        }
    }

    /** Quella del lavoro programmato. */
    internal fun begin(run: AutoBackupJob.Run) {
        if (running || !state.on || state.stopped) return run.done()
        running = true
        val own = Progress()
        progress = own
        val source = source()
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { work(source, own) }
            } catch (e: CancellationException) {
                // com'è andata lo dice end()
            } catch (e: Exception) {
                AppLog.error(TAG, LogEvent.BACKUP, e)
            }
            progress = null
            run.done()
            finished()
            if (state.failures == PATIENCE) warn()
        }
    }

    /** Android la ferma; [late] se aveva avuto tutto il suo tempo. Riparte da capo alla prossima occasione. */
    internal fun end(late: Boolean) {
        progress?.cancel()
        change { it.cut(late, System.currentTimeMillis()) }
    }

    // da un thread qualunque; dà il nome della copia, null se quella di prima andava bene
    private fun work(source: BackupSource, progress: Progress): String? = try {
        progress.interruptible { engine.run(source, Backups.proposal(), progress) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        store.update { it.failed(AutoCopy.problemOf(e), System.currentTimeMillis()) }
        throw e
    }

    private fun finished() {
        running = false
        state = store.read()
        if (state.problem == null) quiet()
        AutoBackupJob.schedule(app, state)
    }

    private val notifications get() = app.getSystemService(NotificationManager::class.java)

    private fun quiet() = notifications.cancel(NOTIFICATION)

    // una sola per ogni serie di tentativi andati male; che cosa fare lo dice la scheda in Documenti
    private fun warn() {
        val problem = state.problem ?: return
        val why = tr(problem.reason).replaceFirstChar { it.titlecase() }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.backup_title), NotificationManager.IMPORTANCE_DEFAULT))
        notifications.notify(NOTIFICATION, Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.backup_auto_failing)).setContentText(why).setStyle(Notification.BigTextStyle().bigText(why + "\n" + tr(problem.advice)))
            .setContentIntent(MainActivity.pending(app)).setAutoCancel(true).build())
    }

    private companion object {
        const val TAG = "CasadocBackup"
        const val CHANNEL = "backup"
        const val NOTIFICATION = 7

        /** I tentativi andati male di fila dopo i quali si avvisa anche fuori dall'app. */
        const val PATIENCE = 3
    }
}
