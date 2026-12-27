package net.maxeo.casadoc.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/**
 * Registra dal microfono con un servizio in primo piano di tipo microfono e un wake lock parziale: continua a schermo
 * spento e con l'app in secondo piano. Ogg Opus (uno dei formati del casadoc), mono, 32 kbit/s come la card: si scrive a
 * pagine, quindi quello che è già sul disco resta buono anche se l'app muore. Si ferma da sé se lo spazio sta per finire.
 */
class RecordingService : Service() {
    private val recordings get() = (application as CasadocApp).recordings
    private var recorder: MediaRecorder? = null
    private var files: Recordings.Files? = null
    private var wake: PowerManager.WakeLock? = null
    private var closing = 0
    private val main = Handler(Looper.getMainLooper())
    private val quiet get() = (application as CasadocApp).lock.on
    private var told = false
    private val watch = object : Runnable {
        override fun run() {
            if (filesDir.usableSpace < CasadocReader.RESERVE) {
                recordings.say(UiText(R.string.audio_recording_space))
                finish()
            } else {
                // il blocco si può mettere o togliere mentre si registra
                recordings.state.value?.takeIf { quiet != told }?.let { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(it)) }
                main.postDelayed(this, 5_000)
            }
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> finish()
            PAUSE -> togglePause()
            else -> if (recorder == null) begin(intent?.getStringExtra(TITLE) ?: return ended(), intent.getStringExtra(DOCUMENT), intent.getStringExtra(FOLDER))
        }
        // se Android uccide il processo il file si recupera al prossimo avvio: niente riavvio da soli
        return START_NOT_STICKY
    }

    private fun ended(): Int {
        stopSelf()
        return START_NOT_STICKY
    }

    private fun begin(title: String, document: String?, folder: String?) {
        val state = RecordingState(document, title, SystemClock.elapsedRealtime(), 0, paused = false)
        try {
            createChannel()
            ServiceCompat.startForeground(this, NOTIFICATION, notification(state),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.FOREGROUND, e)
            recordings.say(UiText(R.string.audio_recording_no_microphone))
            stopSelf()
            return
        }
        val own = recordings.prepare(document, title, folder)
        files = own
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(48_000)
            r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(own.audio)
            r.setOnErrorListener { _, _, _ ->
                AppLog.error(TAG, LogEvent.RECORDER)
                recordings.say(UiText(R.string.audio_recording_interrupted))
                finish()
            }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDER_START, e)
            r.release()
            own.audio.delete()
            own.info.delete()
            files = null
            recordings.say(UiText(R.string.audio_recording_microphone_busy))
            stopSelf()
            return
        }
        recorder = r
        recordings.level = { runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0) / 32767f }
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Casadoc:registrazione").apply {
            setReferenceCounted(false)
            acquire(MAX_HOURS * 60 * 60 * 1000L)
        }
        recordings.update(state.copy(since = SystemClock.elapsedRealtime()))
        main.postDelayed(watch, 5_000)
    }

    private fun togglePause() {
        val r = recorder ?: return
        val s = recordings.state.value ?: return
        try {
            if (s.paused) r.resume() else r.pause()
        } catch (e: IllegalStateException) {
            AppLog.warning(TAG, LogEvent.PAUSE, e)
            return
        }
        val next = s.copy(paused = !s.paused, before = s.elapsed(), since = SystemClock.elapsedRealtime())
        recordings.update(next)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(next))
    }

    private fun finish() {
        val r = recorder
        val own = files
        val held = wake
        recorder = null
        files = null
        main.removeCallbacks(watch)
        recordings.level = { 0f }
        wake = null
        if (r == null || own == null) {
            if (closing == 0) stopSelf()
            return
        }
        closing++
        // su qualche telefono fermare il microfono prende parecchi secondi: si aspetta fuori dal thread della schermata, e il servizio resta acceso
        recordings.finished(own) {
            // stop fallisce se non è arrivato ancora niente: il controllo del file dice cosa c'è
            runCatching { r.stop() }
            r.release()
            main.post {
                held?.let { if (it.isHeld) it.release() }
                closing--
                if (closing == 0 && recorder == null) stopSelf()
            }
        }
    }

    override fun onDestroy() {
        finish()
        super.onDestroy()
    }

    private fun createChannel() = getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, tr(R.string.common_recording), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })

    private fun notification(s: RecordingState): Notification {
        told = quiet
        fun action(title: String, action: String) = NotificationCompat.Action(0, title,
            PendingIntent.getService(this, action.hashCode(), Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE))
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(if (s.paused) tr(R.string.audio_recording_paused) else tr(R.string.audio_recording_running))
            .setContentText(if (quiet) "" else s.title)
            .setContentIntent(MainActivity.pending(this))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(!s.paused)
            .setUsesChronometer(!s.paused)
            .setWhen(System.currentTimeMillis() - s.elapsed())
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(action(if (s.paused) tr(R.string.audio_resume) else tr(R.string.audio_pause), PAUSE))
            .addAction(action(tr(R.string.audio_recording_stop), STOP))
            .build()
    }

    companion object {
        private const val TAG = "CasadocRecorder"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION = 1
        private const val MAX_HOURS = 12
        const val DOCUMENT = "document"
        const val TITLE = "title"
        const val FOLDER = "folder"
        const val STOP = "stop"
        const val PAUSE = "pause"
    }
}
