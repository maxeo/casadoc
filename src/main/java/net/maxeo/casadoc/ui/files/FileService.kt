package net.maxeo.casadoc.ui.files

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.tr

/** Tiene vive le operazioni di [FileJobs] a schermo spento o con l'app in secondo piano, con l'avanzamento nella notifica. */
class FileService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs get() = (application as CasadocApp).files
    private var watching: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.files_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        // ogni avvio in primo piano va onorato subito, anche se l'operazione è già finita
        try {
            startForeground(NOTIFICATION, notification(jobs.state.value, false), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            Log.w(TAG, "Servizio dei file non in primo piano: ${e.javaClass.simpleName}")
        }
        if (intent?.action == CANCEL) jobs.cancel()
        if (watching == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Casadoc:file").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
            watching = scope.launch {
                combine(jobs.state, jobs.question) { job, question -> job to (question != null) }.conflate().collect { (job, waiting) ->
                    if (job == null) stopSelf() else {
                        manager.notify(NOTIFICATION, notification(job, waiting))
                        delay(500)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 dà a questi servizi sei ore al giorno: scadute, o si smette o l'app viene chiusa
    override fun onTimeout(startId: Int, fgsType: Int) {
        jobs.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(job: FileJob?, waiting: Boolean): Notification {
        val quiet = (application as CasadocApp).lock.on
        val cancel = PendingIntent.getForegroundService(this, 0, Intent(this, FileService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(job?.label?.takeIf { !quiet }?.toString() ?: tr(if (quiet) R.string.lock_working else R.string.common_files))
            .setContentText(if (waiting) tr(R.string.files_waiting_choice) else if (quiet) "" else job?.name.orEmpty())
            .setProgress(1000, ((job?.fraction ?: 0f) * 1000).toInt(), job?.fraction == null)
            .setContentIntent(MainActivity.pending(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            // i nomi dei file non si leggono a schermo bloccato
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification), tr(R.string.common_cancel), cancel).build())
            .build()
    }

    companion object {
        private const val TAG = "CasadocFiles"
        private const val CHANNEL = "files"
        private const val NOTIFICATION = 3
        private const val CANCEL = "cancel"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FileService::class.java))
            } catch (e: Exception) {
                // dal secondo piano Android può non volerlo: l'operazione va avanti finché l'app è viva
                Log.w(TAG, "Servizio dei file non avviato: ${e.javaClass.simpleName}")
            }
        }
    }
}
