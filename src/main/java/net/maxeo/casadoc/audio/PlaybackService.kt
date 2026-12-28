package net.maxeo.casadoc.audio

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
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/**
 * Tiene vivo l'ascolto a schermo spento o con l'app in secondo piano: in primo piano finché [AudioPlayer] suona, con la
 * notifica dei comandi. In pausa la notifica resta (si può riprendere da lì) ma il servizio non è più in primo piano.
 */
open class PlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val player: Listening get() = (application as CasadocApp).player

    /** Il numero della notifica: ogni servizio ha la sua. */
    protected open val number = 2

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, tr(R.string.audio_playback_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        scope.launch {
            player.state.map { Triple(it.key, it.playing, it.title) }.distinctUntilChanged().collect { (key, playing) ->
                if (key == null) stopSelf() else if (!playing) paused()
            }
        }
        // il blocco si è chiuso o aperto: cambiano i comandi, se la notifica c'è ancora
        scope.launch {
            player.outside.opened.drop(1).collect {
                val shown = getSystemService(NotificationManager::class.java)
                if (shown.activeNotifications.any { it.id == number }) shown.notify(number, notification())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // ogni avvio in primo piano va onorato subito, anche se poi non c'è niente da fare
        try {
            startForeground(number, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: Exception) {
            AppLog.warning(TAG, LogEvent.PLAYBACK_FOREGROUND, e)
        }
        when (intent?.action) {
            // fermare si può sempre
            TOGGLE -> if (player.outside.open) player.toggle() else player.pause()
            BACK -> player.outside.pass { player.skip(-AudioPlayer.SKIP) }
            FORWARD -> player.outside.pass { player.skip(AudioPlayer.SKIP) }
        }
        val s = player.state.value
        if (s.key == null) stopSelf() else if (!s.playing) paused()
        (application as CasadocApp).widgets.listening.moved()
        return START_NOT_STICKY
    }

    private fun paused() {
        stopForeground(STOP_FOREGROUND_DETACH)
        getSystemService(NotificationManager::class.java).notify(number, notification())
    }

    // app tolta dalle recenti: l'ascolto finisce con lei
    override fun onTaskRemoved(rootIntent: Intent?) {
        player.stop()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(number)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val s = player.state.value
        val quiet = s.hidden((application as CasadocApp).lock.on)
        val open = player.outside.open
        fun action(icon: Int, title: String, action: String) = Notification.Action.Builder(Icon.createWithResource(this, icon), title, command(this, action, javaClass)).build()
        // protetto e bloccato: per riprendere si apre l'app, che chiede di sbloccare
        val play = if (open) action(R.drawable.ic_play, tr(R.string.audio_play), TOGGLE)
            else Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_play), tr(R.string.audio_play), MainActivity.pending(this)).build()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (quiet) tr(R.string.app_name) else s.title)
            .setContentText(if (quiet) "" else s.subtitle)
            .setContentIntent(MainActivity.pending(this))
            .setOngoing(s.playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .apply {
                if (open) addAction(action(R.drawable.ic_back, tr(R.string.audio_back_15), BACK))
                addAction(if (s.playing) action(R.drawable.ic_pause, tr(R.string.audio_pause), TOGGLE) else play)
                if (open) addAction(action(R.drawable.ic_forward, tr(R.string.audio_forward_15), FORWARD))
            }
            .setStyle(Notification.MediaStyle().setMediaSession(player.session.sessionToken).setShowActionsInCompactView(*if (open) intArrayOf(0, 1, 2) else intArrayOf(0)))
            .build()
    }

    companion object {
        private const val TAG = "CasadocPlayer"
        private const val CHANNEL = "playback"
        const val TOGGLE = "toggle"
        const val BACK = "back"
        const val FORWARD = "forward"

        /** Un comando da dare da fuori dall'app, nella notifica o in un widget: in primo piano, se no Android non lascerebbe ripartire. */
        fun command(context: Context, action: String, service: Class<out PlaybackService> = PlaybackService::class.java): PendingIntent =
            PendingIntent.getForegroundService(context, action.hashCode(), Intent(context, service).setAction(action), PendingIntent.FLAG_IMMUTABLE)

        fun start(context: Context, service: Class<out PlaybackService> = PlaybackService::class.java) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, service))
            } catch (e: Exception) {
                // dal secondo piano Android può non volerlo: si sente finché può
                AppLog.warning(TAG, LogEvent.PLAYBACK_START, e)
            }
        }
    }
}
