package net.maxeo.casadoc.widget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.LayoutRes
import androidx.core.os.BundleCompat
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.PlaybackService
import net.maxeo.casadoc.audio.RecordingState
import net.maxeo.casadoc.audio.SpeechService
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.sizeText
import java.io.File

/**
 * Disegna un widget nelle misure in cui la schermata iniziale lo può mostrare. I colori stanno tutti nei layout, che li prende chi li
 * mostra: col tema scuro cambiano da soli, senza passare di qui. Sulla schermata di blocco non si dà nessun contenuto.
 */
class WidgetDrawing(private val app: CasadocApp, private val widgets: Widgets, private val kind: WidgetKind, private val id: Int) {
    private val intents = WidgetIntents(app, id)
    private val text = app.resources.configuration.fontScale
    private var locked = false

    // niente titoli: sulla schermata di blocco, e col blocco dell'app come nelle notifiche
    private var quiet = false

    private fun views(@LayoutRes layout: Int) = RemoteViews(app.packageName, layout)

    fun draw(options: Bundle, info: AppWidgetProviderInfo?): RemoteViews {
        locked = options.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY) and AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD != 0
        quiet = locked || app.lock.on
        val content = if (kind !in WidgetKind.OF_DOCUMENTS) null else if (locked) WidgetContent.Problem(WidgetProblem.LOCKED) else widgets.content(kind, id)
        return sized(options, info) { w, h -> one(content, w, h) }
    }

    /** Con dati inventati, per l'elenco dei widget. */
    fun sample(): RemoteViews = when (kind) {
        WidgetKind.RECORD -> record(null, 220, 70)
        WidgetKind.NEW -> new(330, 76)
        WidgetKind.SPACE -> space(128_000_000_000, 32_000_000_000, 220, 170)
        WidgetKind.SEARCH -> search(300)
        WidgetKind.LISTEN -> listen(Listened(ListeningSource.RECORDING, "", tr(R.string.widget_sample_recording), tr(R.string.widget_sample_meeting), null, 192.0, 610.0), ready = true, playing = false, 300, 150)
        else -> list(WidgetSamples.of(kind), 220, 200)
    }

    private fun one(content: WidgetContent?, w: Int, h: Int): RemoteViews = when (kind) {
        WidgetKind.RECORD -> record(app.recordings.state.value, w, h)
        WidgetKind.NEW -> new(w, h)
        WidgetKind.SPACE -> PhoneStorage(app).primary.let { space(it.totalSpace, it.usableSpace, w, h) }
        WidgetKind.SEARCH -> search(w)
        WidgetKind.LISTEN -> widgets.listening.run { listen(last, ready, playing, w, h) }
        else -> when (content!!) {
            is WidgetContent.Problem -> problem(content.why, w, h)
            is WidgetContent.Rows -> list(content, w, h)
        }
    }

    // da Android 12 si danno tutte le misure insieme, e sceglie chi mostra; prima solo dritto e di traverso
    private fun sized(options: Bundle, info: AppWidgetProviderInfo?, draw: (Int, Int) -> RemoteViews): RemoteViews {
        val density = app.resources.displayMetrics.density
        val usualW = ((info?.minWidth ?: 0) / density).toInt().coerceAtLeast(110)
        val usualH = ((info?.minHeight ?: 0) / density).toInt().coerceAtLeast(56)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = BundleCompat.getParcelableArrayList(options, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java).orEmpty().filter { it.width > 0 && it.height > 0 }.distinct().take(4)
            if (sizes.isEmpty()) return draw(usualW, usualH)
            if (sizes.size == 1) return draw(sizes[0].width.toInt(), sizes[0].height.toInt())
            return RemoteViews(sizes.associateWith { draw(it.width.toInt(), it.height.toInt()) })
        }
        fun of(key: String, usual: Int) = options.getInt(key).takeIf { it > 0 } ?: usual
        val across = draw(of(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, usualW), of(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, usualH))
        val upright = draw(of(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, usualW), of(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, usualH))
        // gli elenchi hanno un solo disegno per misura: con due diversi Android 10 e 11 li legherebbero due volte allo stesso servizio
        if (kind in WidgetKind.OF_DOCUMENTS) return if (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) across else upright
        return RemoteViews(across, upright)
    }

    private fun RemoteViews.show(view: Int, shown: Boolean) = setViewVisibility(view, if (shown) View.VISIBLE else View.GONE)

    // ---------------------------------------------------------------- elenchi

    private fun list(content: WidgetContent.Rows, w: Int, h: Int): RemoteViews = views(R.layout.widget_list).apply {
        setImageViewResource(R.id.widget_icon, when (kind) {
            WidgetKind.RECENT -> R.drawable.ic_widget_recent
            WidgetKind.NOTE -> R.drawable.ic_widget_note
            WidgetKind.TODO -> R.drawable.ic_widget_todo
            else -> R.drawable.ic_widget_folder
        })
        setTextViewText(R.id.widget_title, content.title)
        show(R.id.widget_icon, w >= 150 * maxOf(1f, text))
        show(R.id.widget_count, content.count != null && w >= 190 * maxOf(1f, text))
        setTextViewText(R.id.widget_count, content.count.orEmpty())
        setOnClickPendingIntent(R.id.widget_header, intents.activity(WidgetIntents.OPEN, content.open.key))
        show(R.id.widget_rows, content.rows.isNotEmpty())
        show(R.id.widget_empty, content.rows.isEmpty())
        if (content.rows.isEmpty()) {
            setTextViewText(R.id.widget_empty, tr(content.empty))
            setOnClickPendingIntent(R.id.widget_empty, intents.activity(WidgetIntents.OPEN, content.open.key))
            return@apply
        }
        setPendingIntentTemplate(R.id.widget_rows, if (content.ticks) intents.ticks() else intents.rows())
        if (BUNDLED) setRemoteAdapter(R.id.widget_rows, RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(WidgetRows.TYPES).apply {
            WidgetRows(app, content).all().forEachIndexed { i, row -> addItem(i.toLong(), row) }
        }.build())
        else @Suppress("DEPRECATION") setRemoteAdapter(R.id.widget_rows, WidgetRowsService.intent(app, kind, id))
    }

    private fun problem(why: WidgetProblem, w: Int, h: Int): RemoteViews = views(R.layout.widget_message).apply {
        val (icon, message, action) = when (why) {
            WidgetProblem.CHOOSE -> Triple(when (kind) { WidgetKind.NOTE -> R.drawable.ic_widget_note; WidgetKind.TODO -> R.drawable.ic_widget_todo; WidgetKind.RECENT -> R.drawable.ic_widget_recent; else -> R.drawable.ic_widget_folder },
                when (kind) { WidgetKind.FOLDER -> R.string.widget_choose_folder; WidgetKind.RECENT -> R.string.widget_choose_documents; else -> R.string.widget_choose_document }, R.string.widget_choose)
            WidgetProblem.GONE_DOCUMENT -> Triple(R.drawable.ic_widget_warning, R.string.widget_gone_document, R.string.widget_choose)
            WidgetProblem.GONE_FOLDER -> Triple(R.drawable.ic_widget_warning, R.string.widget_gone_folder, R.string.widget_choose)
            WidgetProblem.ACCESS -> Triple(R.drawable.ic_widget_folder, R.string.widget_access, R.string.common_give_access)
            WidgetProblem.LOCKED -> Triple(R.drawable.ic_widget_lock, R.string.widget_locked, null)
            WidgetProblem.PROTECTED -> Triple(R.drawable.ic_widget_lock, R.string.widget_protected, null)
        }
        // il testo prima di tutto: l'icona e il pulsante solo se avanza posto
        val lines = 20 * text * if (w < 200 * text) 3 else 2
        setImageViewResource(R.id.widget_icon, icon)
        setTextViewText(R.id.widget_title, tr(message))
        show(R.id.widget_action, action != null && h >= 24 + lines + 56)
        show(R.id.widget_icon, h >= 24 + lines + 34 + if (action != null) 56 else 0)
        if (action != null) setTextViewText(R.id.widget_action, tr(action))
        val go = when (why) {
            WidgetProblem.CHOOSE, WidgetProblem.GONE_DOCUMENT, WidgetProblem.GONE_FOLDER -> intents.setup()
            WidgetProblem.ACCESS -> intents.activity(WidgetIntents.ACCESS)
            WidgetProblem.LOCKED, WidgetProblem.PROTECTED -> intents.activity(WidgetIntents.HOME)
        }
        setOnClickPendingIntent(android.R.id.background, go)
        setOnClickPendingIntent(R.id.widget_action, go)
    }

    // ---------------------------------------------------------------- registra, nuovo, cerca

    private fun record(state: RecordingState?, w: Int, h: Int): RemoteViews {
        val small = w < 170 * maxOf(1f, text)
        return views(if (small) R.layout.widget_record_small else R.layout.widget_record).apply {
            val start = intents.activity(WidgetIntents.RECORD)
            show(R.id.widget_main, state == null)
            show(R.id.widget_stop, state != null)
            show(R.id.widget_time, state != null && (!small || h >= 64 + 20 * text))
            setContentDescription(R.id.widget_main, tr(R.string.widget_record))
            setContentDescription(R.id.widget_stop, tr(R.string.audio_recording_stop))
            setOnClickPendingIntent(R.id.widget_main, start)
            setOnClickPendingIntent(R.id.widget_stop, intents.stopRecording())
            // da ferma si tocca dappertutto; mentre va solo i pulsanti, per non fermarla per sbaglio
            setOnClickPendingIntent(android.R.id.background, if (state == null) start else intents.activity(WidgetIntents.HOME))
            if (state != null) setChronometer(R.id.widget_time, state.since - state.before + if (state.paused) android.os.SystemClock.elapsedRealtime() - state.since else 0, null, !state.paused)
            if (small) {
                show(R.id.widget_title, state == null && h >= 64 + 18 * text)
                setTextViewText(R.id.widget_title, tr(R.string.widget_record))
                return@apply
            }
            show(R.id.widget_title, state == null)
            setTextViewText(R.id.widget_title, tr(R.string.widget_record))
            show(R.id.widget_detail, h >= 20 + 44 * text)
            setTextViewText(R.id.widget_detail, tr(when {
                state?.paused == true -> R.string.audio_recording_paused
                state != null -> R.string.audio_recording_running
                app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED && id != 0 -> R.string.widget_record_microphone
                else -> R.string.widget_record_hint
            }))
            // prima il tempo, poi la pausa: in stretto resta nella notifica
            show(R.id.widget_pause, state != null && w >= 135 + 85 * text)
            setImageViewResource(R.id.widget_pause, if (state?.paused == true) R.drawable.ic_mic else R.drawable.ic_pause)
            setContentDescription(R.id.widget_pause, tr(if (state?.paused == true) R.string.audio_recording_resume else R.string.audio_recording_pause))
            setOnClickPendingIntent(R.id.widget_pause, intents.pauseRecording())
        }
    }

    private fun new(w: Int, h: Int): RemoteViews = views(R.layout.widget_new).apply {
        val grid = NewGrid.of(w, h, NEW.size, text)
        // Android ridisegna sopra quello che c'è: senza svuotarlo le righe si aggiungerebbero
        removeAllViews(android.R.id.background)
        for (line in NEW.take(grid.columns * grid.lines).chunked(grid.columns)) {
            val row = views(R.layout.widget_new_line)
            for ((file, icon, label) in line) row.addView(R.id.widget_line, views(R.layout.widget_new_button).apply {
                setImageViewResource(R.id.widget_row_icon, icon)
                setTextViewText(R.id.widget_row_title, tr(label))
                show(R.id.widget_row_title, grid.labels)
                setContentDescription(R.id.widget_row, tr(R.string.widget_new_something, tr(file.title)))
                setOnClickPendingIntent(R.id.widget_row, if (file == NewFile.RECORDING) intents.activity(WidgetIntents.RECORD) else intents.activity(WidgetIntents.CREATE, file.name))
            })
            addView(android.R.id.background, row)
        }
    }

    private fun search(w: Int): RemoteViews = views(R.layout.widget_search).apply {
        show(R.id.widget_title, w >= 130)
        setTextViewText(R.id.widget_title, tr(R.string.library_search))
        setContentDescription(android.R.id.background, tr(R.string.library_search))
        setOnClickPendingIntent(android.R.id.background, intents.activity(WidgetIntents.SEARCH))
    }

    // ---------------------------------------------------------------- spazio e ascolto

    private fun space(total: Long, free: Long, w: Int, h: Int): RemoteViews {
        val small = h < 90 + 60 * text || w < 160
        val used = (total - free).coerceAtLeast(0)
        val full = if (total > 0) (used * 1000 / total).toInt() else 0
        return views(if (small) R.layout.widget_space_small else R.layout.widget_space).apply {
            setTextViewText(R.id.widget_count, tr(R.string.widget_space_free, sizeText(free)))
            setTextViewText(R.id.widget_detail, tr(R.string.files_space_used, sizeText(used), sizeText(total)))
            if (small) show(R.id.widget_detail, h >= 40 + 38 * text)
            show(R.id.widget_bar, full <= 900)
            show(R.id.widget_bar_full, full > 900)
            setProgressBar(R.id.widget_bar, 1000, full, false)
            setProgressBar(R.id.widget_bar_full, 1000, full, false)
            val clean = intents.activity(WidgetIntents.CLEAN)
            setOnClickPendingIntent(android.R.id.background, clean)
            if (small) return@apply
            // non fissi nel layout: lì sarebbero nella lingua del telefono, non in quella scelta per l'app
            setTextViewText(R.id.widget_title, tr(R.string.files_space))
            setTextViewText(R.id.widget_action, tr(R.string.files_cleanup))
            setOnClickPendingIntent(R.id.widget_action, clean)
        }
    }

    private fun listen(last: Listened?, ready: Boolean, playing: Boolean, w: Int, h: Int): RemoteViews {
        val known = last?.takeIf { ready || id == 0 || widgets.targetOf(it) != null }
        // protetto e bloccato: si può solo fermare; per riprendere si apre l'app, che chiede di sbloccare
        val shut = known != null && id != 0 && app.lock.engaged && app.lock.isLocked(known.path?.let(::File))
        val tall = h >= 80 + 40 * text
        return views(if (tall) R.layout.widget_listen else R.layout.widget_listen_row).apply {
            setTextViewText(R.id.widget_title, when {
                known == null -> tr(R.string.widget_listen_nothing)
                quiet -> tr(if (playing) R.string.widget_listen_running else R.string.widget_listen)
                else -> known.title
            })
            val where = known?.let { if (playing) tr(R.string.widget_listen_running) else if (it.duration > 0) "${clock(it.seconds)} / ${clock(it.duration)}" else null }
            val detail = if (known == null || quiet) "" else listOfNotNull(where, known.subtitle.ifEmpty { null }).joinToString(" · ")
            setTextViewText(R.id.widget_detail, detail)
            if (!tall) setInt(R.id.widget_title, "setMaxLines", if (h >= 24 + 66 * text) 2 else 1)
            show(R.id.widget_detail, detail.isNotEmpty() && (tall || h >= 16 + 40 * text))
            show(R.id.widget_main, known != null)
            // avanti e indietro solo se c'è ancora il lettore, e se ci stanno
            for (x in listOf(R.id.widget_back, R.id.widget_forward)) show(x, known != null && ready && !shut && (if (tall) w >= 200 else w >= 280))
            setOnClickPendingIntent(android.R.id.background, intents.activity(if (known == null) WidgetIntents.HOME else WidgetIntents.OPEN_LISTENED))
            if (known == null) return@apply
            setImageViewResource(R.id.widget_main, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            setContentDescription(R.id.widget_main, tr(if (playing) R.string.audio_pause else R.string.audio_resume))
            setContentDescription(R.id.widget_back, tr(R.string.audio_back_15))
            setContentDescription(R.id.widget_forward, tr(R.string.audio_forward_15))
            val commands = when {
                !ready || shut && !playing -> null
                known.source == ListeningSource.FILE -> intents.media(playing)
                else -> (if (known.source == ListeningSource.SPEECH) SpeechService::class.java else PlaybackService::class.java).let { s ->
                    listOf(PlaybackService.BACK, PlaybackService.TOGGLE, PlaybackService.FORWARD).map { PlaybackService.command(app, it, s) }
                }
            }
            setOnClickPendingIntent(R.id.widget_main, commands?.get(1) ?: intents.activity(WidgetIntents.RESUME))
            if (commands != null) {
                setOnClickPendingIntent(R.id.widget_back, commands[0])
                setOnClickPendingIntent(R.id.widget_forward, commands[2])
            }
        }
    }

    companion object {
        /** Da Android 12 le righe viaggiano col widget; prima le chiede la schermata iniziale a [WidgetRowsService]. */
        @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
        val BUNDLED get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        private val NEW = listOf(
            Triple(NewFile.NOTES, R.drawable.ic_widget_document, R.string.edit_casadoc), Triple(NewFile.RECORDING, R.drawable.ic_mic, R.string.widget_new_audio),
            Triple(NewFile.PHOTO, R.drawable.ic_widget_photo, R.string.common_photo), Triple(NewFile.TEXT, R.drawable.ic_widget_text, R.string.common_text),
            Triple(NewFile.PDF, R.drawable.ic_widget_gallery, R.string.widget_new_pdf))
    }
}
