package net.maxeo.casadoc.web

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/**
 * Tiene acceso [WebAccess] a schermo spento o con l'app in secondo piano, e lo dice in una notifica con «Ferma». Da solo non accende niente.
 * Si ferma da sé quando [WebAccess] è spento: fermarlo da fuori prima che sia arrivato in primo piano chiude l'app, e così un avvio più nuovo ([last]) resta.
 */
class WebService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val web get() = (application as CasadocApp).web
    private var watching: Job? = null
    private var last = 0
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        last = startId
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr(R.string.web_title), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        try {
            startForeground(NOTIFICATION, notification(web.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            // senza notifica non resta acceso di nascosto
            AppLog.warning(TAG, LogEvent.WEB, e)
            web.stop()
            stopSelf(last)
            return START_NOT_STICKY
        }
        if (intent?.action == STOP) web.stop()
        if (web.state.value.address == null) stopSelf(last) else if (watching == null) {
            hold()
            watching = scope.launch {
                var asked = emptySet<Int>()
                var shut = false
                web.state.collect { s ->
                    if (s.address == null) return@collect stopSelf(last)
                    manager.notify(NOTIFICATION, notification(s))
                    // ogni richiesta suona una volta; quando non ce ne sono più l'avviso se ne va
                    val now = s.asking.map { it.id }.toSet()
                    if ((now - asked).isNotEmpty()) tell(this@WebService, ASKING, tr(R.string.web_asks, s.asking.last().name)) else if (now.isEmpty() && asked.isNotEmpty()) manager.cancel(ASKING)
                    asked = now
                    // una volta sola, finché non si riapre
                    if (s.shut != shut) if (s.shut) tell(this@WebService, SHUT, web.shutText.joinToString(" ") { tr(it) }) else manager.cancel(SHUT)
                    shut = s.shut
                }
            }
        }
        return START_NOT_STICKY
    }

    // a schermo spento un caricamento deve finire: il telefono resta sveglio finché è acceso, e acceso senza che nessuno lo usi dura poco
    @Suppress("DEPRECATION")
    private fun hold() {
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Casadoc:web").apply {
            setReferenceCounted(false)
            acquire(24 * 60 * 60 * 1000L)
        }
        wifi = applicationContext.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Casadoc:web")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        wifi?.let { if (it.isHeld) it.release() }
        getSystemService(NotificationManager::class.java).run {
            cancel(ASKING)
            cancel(SHUT)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(s: WebAccess.State): Notification {
        val stop = PendingIntent.getForegroundService(this, 0, Intent(this, WebService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val names = s.guests.joinToString(" · ") { it.name }
        return base(this, CHANNEL)
            .setContentTitle(tr(R.string.web_title))
            .setContentText(if (names.isEmpty()) s.address.orEmpty() else tr(R.string.web_connected, names))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification), tr(R.string.web_stop), stop).build())
            .build()
    }

    companion object {
        private const val TAG = "CasadocWeb"
        private const val CHANNEL = "web"
        private const val ASK_CHANNEL = "web-ask"
        private const val NOTIFICATION = 31
        private const val ASKING = 32
        private const val ENDED = 33
        private const val SHUT = 34
        private const val STOP = "stop"

        // l'indirizzo e chi è collegato non si leggono a schermo bloccato
        private fun base(context: Context, channel: String) = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(MainActivity.pending(context)).setVisibility(Notification.VISIBILITY_PRIVATE)

        fun start(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(ENDED)
            ContextCompat.startForegroundService(context, Intent(context, WebService::class.java))
        }

        /** Si è spento da solo: chi non sta guardando l'app deve saperlo. */
        fun tell(context: Context, why: UiText) = tell(context, ENDED, why.toString())

        private fun tell(context: Context, id: Int, text: String) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(ASK_CHANNEL, tr(R.string.web_page_ask), NotificationManager.IMPORTANCE_HIGH))
            manager.notify(id, base(context, ASK_CHANNEL).setContentTitle(tr(R.string.web_title)).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build())
        }
    }
}
