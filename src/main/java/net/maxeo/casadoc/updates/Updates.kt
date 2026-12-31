package net.maxeo.casadoc.updates

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.InstalledApps
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.l10n.tr
import kotlin.coroutines.resume

/**
 * Dice quando c'è una versione nuova di CasaDoc: chiede al Play Store se l'app viene da lì, se no a GitHub. Una volta al giorno e basta,
 * finché l'impostazione è accesa; non scarica e non installa niente. Dal thread principale.
 */
class Updates(private val app: CasadocApp) {
    private val saved = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val play by lazy { InstalledApps(app).installer(app.packageName) == PLAY }

    /** La versione nuova che si è trovata, finché non la si installa. */
    var found by mutableStateOf(Release.read(saved.getString(FOUND, null))?.takeIf(::isNew))
        private set

    /** Quella di cui si deve ancora avvisare dentro l'app, perché le notifiche sono spente. */
    var untold by mutableStateOf(found?.takeIf { it.save() != saved.getString(TOLD, null) })
        private set

    fun turn(on: Boolean) {
        app.settings.updates(on)
        attach()
    }

    /** Le beta escono solo su GitHub: chi ha l'app dal Play Store non può averle. */
    val betas get() = !play

    /** Se proporre anche le beta: si guarda subito se ce n'è una, senza aspettare domani. */
    fun beta(on: Boolean) {
        app.settings.updateBeta(on)
        if (!on && found?.beta == true) keep(null)
        saved.edit().putLong(LAST, 0).apply()
        app.scope.launch { check() }
    }

    /** All'avvio e quando cambia l'impostazione: mette in programma il controllo di ogni giorno, o lo toglie. */
    fun attach() {
        val on = app.settings.updates
        UpdateJob.schedule(app, on)
        if (!on) {
            keep(null)
            return
        }
        // la prima volta si aspetta un giorno: c'è il tempo di spegnerlo
        if (!saved.contains(LAST)) saved.edit().putLong(LAST, System.currentTimeMillis()).apply()
        // certi telefoni chiudendo l'app buttano anche il lavoro in programma: si recupera qui
        else if (due(saved.getLong(LAST, 0), System.currentTimeMillis())) app.scope.launch { check() }
    }

    /** Chiede se c'è una versione nuova, ma solo se è passato un giorno. Se la rete non va si riprova domani. */
    suspend fun check() {
        val now = System.currentTimeMillis()
        if (!app.settings.updates || !due(saved.getLong(LAST, 0), now)) return
        saved.edit().putLong(LAST, now).apply()
        val beta = app.settings.updateBeta
        val latest = if (play) askPlay() else askGitHub(beta)
        // spento o cambiato mentre si aspettava la risposta
        if (latest == null || !app.settings.updates || beta != app.settings.updateBeta) return
        keep(latest.takeIf(::isNew))
        if (untold != null && app.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) announce()
    }

    /** L'avviso si è visto: per questa versione non si ripete. */
    fun told() {
        saved.edit().putString(TOLD, untold?.save() ?: return).apply()
        untold = null
    }

    /** La pagina da cui si aggiorna. */
    fun page(): Intent = found?.version.let { version ->
        if (version == null) InstalledApps(app).storePage(app.packageName, PLAY) else Intent(Intent.ACTION_VIEW, Uri.parse(GitHubReleases.page(version)))
    }

    private fun isNew(release: Release) = release.newerThan(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)

    private fun keep(release: Release?) {
        found = release
        untold = release?.takeIf { it.save() != saved.getString(TOLD, null) }
        saved.edit().putString(FOUND, release?.save()).apply()
        if (release == null) app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }

    private suspend fun askGitHub(beta: Boolean): Release? = try {
        runInterruptible(Dispatchers.IO) { GitHubReleases().run { if (beta) newest() else latest() } }
    } catch (_: RemoteException) {
        null
    }

    /** Null se il Play Store non risponde. Senza novità dà la versione che c'è già. */
    private suspend fun askPlay(): Release? = withTimeoutOrNull(60_000) {
        suspendCancellableCoroutine { wait ->
            AppUpdateManagerFactory.create(app).appUpdateInfo.addOnCompleteListener { task ->
                if (wait.isActive) wait.resume(if (!task.isSuccessful) null else task.result.let { info ->
                    Release(null, if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE) info.availableVersionCode() else BuildConfig.VERSION_CODE)
                })
            }
        }
    }

    private fun announce() {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.update_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(app, NOTIFICATION, page().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(NOTIFICATION, Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(tr(R.string.update_available))
            .setContentText(tr(R.string.update_tap)).setContentIntent(open).setAutoCancel(true).build())
        told()
    }

    companion object {
        private const val PLAY = "com.android.vending"
        private const val CHANNEL = "updates"
        private const val NOTIFICATION = 41
        private const val LAST = "last"
        private const val FOUND = "found"
        private const val TOLD = "told"

        /** Un giorno, meno il poco di cui il lavoro in programma può anticipare. */
        private const val WAIT = 23 * 3_600_000L

        /** Vero se dall'ultimo controllo è passato un giorno, o se l'orologio è tornato indietro. */
        fun due(last: Long, now: Long) = now < last || now - last >= WAIT
    }
}
