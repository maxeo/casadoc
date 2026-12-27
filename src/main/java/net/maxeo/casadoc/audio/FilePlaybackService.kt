@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.audio

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.tr

/**
 * Tiene vivo l'ascolto di [FileAudioPlayer] a schermo spento, con la notifica dei comandi: a metterlo in primo piano e a
 * toglierlo pensa Media3. [PlaybackService] resta alle registrazioni dei documenti, che hanno una sessione e regole loro.
 */
class FilePlaybackService : MediaSessionService() {
    private val files get() = (application as CasadocApp).fileAudio

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).setChannelId("playback").setChannelName(R.string.audio_playback_channel).setNotificationId(3).build()
            .apply { setSmallIcon(R.drawable.ic_notification) })
        files.session?.let(::addSession)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // il servizio può essere ancora quello di un ascolto di prima
        files.session?.let { if (!isSessionAdded(it)) addSession(it) }
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON && files.session != null && !files.outside.open && !files.state.value.playing) return refused()
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    // un «play» che non si può accettare: Android vuole lo stesso che un servizio avviato in primo piano ci vada, anche se solo per un attimo
    private fun refused(): Int {
        val notification = Notification.Builder(this, "playback").setSmallIcon(R.drawable.ic_notification).setContentTitle(tr(R.string.app_name)).setContentIntent(MainActivity.pending(this)).build()
        try {
            startForeground(3, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            stopForeground(STOP_FOREGROUND_DETACH)
        } catch (e: IllegalStateException) {
            // avviato senza prometterlo, dal secondo piano
        }
        return START_NOT_STICKY
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo) = files.session

    // app tolta dalle recenti: l'ascolto finisce con lei
    override fun onTaskRemoved(rootIntent: Intent?) {
        files.close()
        stopSelf()
    }
}
