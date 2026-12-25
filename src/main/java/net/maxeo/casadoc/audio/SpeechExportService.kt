package net.maxeo.casadoc.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr

/** Tiene viva l'app mentre [SpeechExport] salva un audio, anche a schermo spento, con la notifica di quanto manca. */
class SpeechExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val export get() = (application as CasadocApp).speechExport
    private val manager get() = getSystemService(NotificationManager::class.java)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.audio_export_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        scope.launch {
            // a ogni paragrafo sarebbero troppe: solo quando il numero cambia
            export.state.map { it?.let { s -> s.copy(fraction = (s.fraction * 100).toInt() / 100f) } }.distinctUntilChanged().collect { s ->
                if (s == null) stopSelf() else manager.notify(NUMBER, notification(s))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) export.cancel()
        else try {
            startForeground(NUMBER, notification(export.state.value ?: ExportState("")), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            Log.w(TAG, "Salvataggio non in primo piano: ${e.javaClass.simpleName}")
        }
        if (export.state.value == null) stopSelf()
        return START_NOT_STICKY
    }

    // Android dà a questi lavori sei ore al giorno
    override fun onTimeout(startId: Int, type: Int) {
        export.cancel(UiText(R.string.audio_export_too_long))
        stopSelf()
    }

    // app tolta dalle recenti: si smette e si pulisce
    override fun onTaskRemoved(rootIntent: Intent?) = export.cancel()

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        manager.cancel(NUMBER)
        super.onDestroy()
    }

    private fun notification(s: ExportState): Notification = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(tr(R.string.audio_saving))
        .setContentText(if ((application as CasadocApp).lock.on) "" else listOf(s.title, s.detail).filter { it.isNotEmpty() }.joinToString(" · "))
        .setProgress(100, (s.fraction * 100).toInt(), false)
        .setContentIntent(MainActivity.pending(this))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, tr(R.string.common_cancel), PendingIntent.getService(this, 0, Intent(this, SpeechExportService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        private const val TAG = "CasadocExport"
        private const val CHANNEL = "speech-export"
        private const val NUMBER = 5
        private const val CANCEL = "cancel"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, SpeechExportService::class.java))
            } catch (e: Exception) {
                // dal secondo piano Android può non volerlo: si salva finché l'app resta viva
                Log.w(TAG, "Servizio del salvataggio non avviato: ${e.javaClass.simpleName}")
            }
        }
    }
}
