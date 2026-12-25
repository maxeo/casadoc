package net.maxeo.casadoc.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import net.maxeo.casadoc.audio.FilePlaybackService

/**
 * Quello che succede toccando il widget [id]. Tutto va a componenti di Casadoc che le altre app non possono aprire. Gli intent sono immutabili,
 * tranne i due degli elenchi, in cui la schermata iniziale deve mettere la riga toccata: chi li riceve controlla che sia fra quelle del widget.
 */
class WidgetIntents(private val context: Context, private val id: Int) {
    // l'indirizzo non si apre: serve ad Android per non confondere due intent
    private fun Intent.own(what: String) = putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(Uri.fromParts("casadoc-widget", "$id/$what", null))

    private fun go(action: String, key: String?) = Intent(context, WidgetActivity::class.java).setAction(action).own(action + key.orEmpty()).apply { if (key != null) putExtra(KEY, key) }

    fun activity(action: String, key: String? = null): PendingIntent = PendingIntent.getActivity(context, 0, go(action, key), FIXED)

    /** Le righe che si aprono. */
    fun rows(): PendingIntent = PendingIntent.getActivity(context, 0, go(OPEN, null), FILLED)

    /** Le righe che si spuntano. */
    fun ticks(): PendingIntent = PendingIntent.getBroadcast(context, 0, receiver(TICK), FILLED)

    fun stopRecording(): PendingIntent = PendingIntent.getBroadcast(context, 0, receiver(STOP), FIXED)
    fun pauseRecording(): PendingIntent = PendingIntent.getBroadcast(context, 0, receiver(PAUSE), FIXED)

    private fun receiver(action: String) = Intent(context, WidgetReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND).own(action)

    fun setup(): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, WidgetSetupActivity::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).own("setup").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FIXED)

    /** Indietro, riprendi o pausa, e avanti nei file audio: gli stessi tasti delle cuffie, che Media3 conosce. */
    fun media(playing: Boolean): List<PendingIntent> = listOf(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD).map { key ->
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, FilePlaybackService::class.java).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, key))
        // in primo piano solo se poi suona davvero: un servizio che lo promette e non lo fa viene chiuso
        if (!playing && key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) PendingIntent.getForegroundService(context, key, intent, FIXED) else PendingIntent.getService(context, key, intent, FIXED)
    }

    companion object {
        const val KEY = "key"
        const val DONE = "done"

        const val OPEN = "open"
        const val CREATE = "create"
        const val SEARCH = "search"
        const val CLEAN = "clean"
        const val ACCESS = "access"
        const val HOME = "home"
        const val RECORD = "record"
        const val RESUME = "resume"
        const val OPEN_LISTENED = "openListened"
        const val TICK = "tick"
        const val STOP = "stopRecording"
        const val PAUSE = "pauseRecording"

        private const val FIXED = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private val FILLED = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    }
}
