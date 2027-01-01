package net.maxeo.casadoc.audio

import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.content.setContent
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.abs

/** Che cosa suona. [key] dice quale audio (documento e voce); null quando non c'è niente di caricato. */
data class PlayerState(
    val key: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val playing: Boolean = false,
    /** In secondi; 0 finché non si sa. */
    val duration: Double = 0.0,
    val speed: Float = 1f,
    val failed: Boolean = false,
    /** Si sta preparando la copia in cui ci si può spostare ([SeekableAudio]), e qualcuno la aspetta. */
    val waiting: Boolean = false,
    /** Falso per quello di cui non deve restare né vedersi niente fuori dall'app. */
    val traces: Boolean = true,
) {
    /** Se fuori dall'app, nella notifica e sulla schermata di blocco, il titolo non si deve leggere. */
    fun hidden(locked: Boolean) = locked || !traces
}

/**
 * Il lettore audio, uno per tutta l'app, col MediaPlayer di Android (legge tutti i formati del casadoc). Quando suona tiene
 * acceso [PlaybackService], così l'ascolto continua a schermo spento, e mostra i comandi di sistema. Si usa dal thread
 * principale.
 */
class AudioPlayer(private val context: Context, private val scope: CoroutineScope, private val away: Away? = null) : Listening {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** L'ultimo file caricato. */
    var file: File? = null
        private set

    private var player: MediaPlayer? = null
    private var source: Closeable? = null
    private var prepared = false
    private var wantsPlay = false
    private var copying: Job? = null    // finché c'è, nell'audio caricato non ci si può spostare
    private var target: Double? = null   // dove si sta andando, finché il lettore non ci arriva
    private var resumeAfterFocus = false
    private val positions = HashMap<String, Double>()

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(::focusChanged).build()

    // cuffie staccate: si ferma, non parte dall'altoparlante
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pause()
    }
    private var listening = false

    override val session: MediaSession by lazy {
        MediaSession(context, "Casadoc").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = outside.pass(::play)
                override fun onPause() = pause()
                override fun onStop() = pause()
                override fun onSeekTo(pos: Long) = outside.pass { seek(pos / 1000.0) }
                override fun onRewind() = outside.pass { skip(-SKIP) }
                override fun onFastForward() = outside.pass { skip(SKIP) }
            })
        }
    }

    /** Il secondo a cui si è adesso. */
    override fun position(): Double {
        target?.let { return it }
        val p = player ?: return 0.0
        return if (prepared) p.currentPosition / 1000.0 else 0.0
    }

    /**
     * Prepara un audio (se non è già quello) senza farlo partire; [duration] è quella scritta nel documento, che vale se il
     * file non la dice (le registrazioni del browser). Riparte da dove si era rimasti.
     */
    fun load(key: String, file: File, title: String, subtitle: String, duration: Double) = load(key, file.content(), title, subtitle, duration)

    fun load(key: String, content: Content, title: String, subtitle: String, duration: Double) {
        if (_state.value.key == key && !_state.value.failed) return
        release()
        file = content.file
        _state.value = PlayerState(key, title, subtitle, duration = duration, speed = _state.value.speed, traces = content.leavesTraces)
        target = positions[key]?.takeIf { it > 0 }
        // la copia sta sul disco: di quello che non è un file si ascolta l'originale, senza potersi spostare
        val original = content.file.takeIf { content.leavesTraces }
        val copy = try {
            original != null && SeekableAudio.needed(original)
        } catch (e: IOException) {
            false
        }
        if (copy) copying = scope.launch {
            val better = try {
                SeekableAudio.copy(original!!, File(context.cacheDir, "audio"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.warning(TAG, LogEvent.SEEK_COPY, e)
                null
            }
            copying = null
            // si continua dallo stesso punto, sull'audio nuovo
            val going = _state.value.playing || wantsPlay
            if (better != null) {
                val at = position()
                free()
                prepared = false
                target = at.takeIf { it > 0 }
                wantsPlay = going
                _state.value = _state.value.copy(waiting = false)
                open(better.content())
            } else {
                target = null
                _state.value = _state.value.copy(waiting = false)
                if (wantsPlay && prepared) start()
            }
        }
        open(content)
    }

    private fun open(content: Content) {
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(attributes)
            source = p.setContent(content)
            p.setOnPreparedListener {
                prepared = true
                val real = p.duration / 1000.0
                // mezzo secondo di differenza col documento non conta: il totale scritto non deve cambiare sotto gli occhi
                if (real > 0 && abs(real - _state.value.duration) > 0.5) _state.value = _state.value.copy(duration = real)
                val at = target
                if (at != null && copying == null) p.seekTo((at * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
                if (at != null && copying != null && wantsPlay) _state.value = _state.value.copy(waiting = true)
                else if (wantsPlay) start()
            }
            p.setOnSeekCompleteListener {
                target = null
                publish()
            }
            p.setOnCompletionListener { ended() }
            p.setOnErrorListener { _, _, _ ->
                AppLog.warning(TAG, LogEvent.AUDIO_READ)
                fail()
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            AppLog.warning(TAG, LogEvent.AUDIO_READ, e)
            fail()
        }
    }

    private fun fail() {
        val s = _state.value
        release()
        _state.value = s.copy(playing = false, failed = true)
    }

    private fun ended() {
        // un file senza durata scritta: quella vera è dove finisce
        val end = position()
        halt()
        val s = _state.value
        _state.value = s.copy(duration = if (s.duration <= 0) end else s.duration)
        positions.remove(s.key)
        target = null
    }

    override fun toggle() = if (_state.value.playing || _state.value.waiting) pause() else play()

    fun play() {
        if (player == null) return
        wantsPlay = true
        if (copying != null && target != null) _state.value = _state.value.copy(waiting = true)
        else if (prepared) start()
    }

    private fun start() {
        val p = player ?: return
        if (away?.mayPlay?.invoke() == false || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            wantsPlay = false
            return
        }
        // dalla fine si ricomincia
        val length = _state.value.duration
        if (length > 0 && position() >= length - 0.6) seek(0.0)
        try {
            p.start()
            speedUp()
        } catch (e: IllegalStateException) {
            fail()
            return
        }
        wantsPlay = false
        resumeAfterFocus = false
        if (!listening) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            listening = true
        }
        _state.value = _state.value.copy(playing = true)
        publish()
        if (away == null) PlaybackService.start(context)
    }

    override fun pause() {
        wantsPlay = false
        // anche durante una telefonata: poi non riparte
        resumeAfterFocus = false
        if (_state.value.waiting) _state.value = _state.value.copy(waiting = false)
        if (!_state.value.playing) return
        runCatching { player?.pause() }
        halt()
    }

    private fun halt() {
        _state.value.key?.let { positions[it] = position() }
        audio.abandonAudioFocusRequest(focus)
        if (listening) {
            context.unregisterReceiver(noisy)
            listening = false
        }
        _state.value = _state.value.copy(playing = false)
        publish()
    }

    override fun seek(seconds: Double) {
        val p = player ?: return
        val length = _state.value.duration
        val at = seconds.coerceIn(0.0, if (length > 0) length else Double.MAX_VALUE)
        target = at
        if (copying != null) {
            // ci si sposta appena la copia è pronta; intanto non si continua a sentire il punto di prima
            if (_state.value.playing) {
                pause()
                wantsPlay = true
                _state.value = _state.value.copy(waiting = true)
            }
        } else if (prepared) p.seekTo((at * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
        publish()
    }

    override fun skip(seconds: Double) = seek(position() + seconds)

    override fun setSpeed(speed: Float) {
        _state.value = _state.value.copy(speed = speed)
        if (_state.value.playing) speedUp()
        publish()
    }

    // da fermo cambiare la velocità farebbe partire l'audio: si imposta solo mentre suona
    private fun speedUp() {
        val p = player ?: return
        runCatching { p.playbackParams = p.playbackParams.setSpeed(_state.value.speed) }
    }

    /** Toglie l'audio (si esce dal documento, o il file sta per sparire). */
    override fun stop() {
        if (_state.value.playing) pause()
        release()
        _state.value = PlayerState(speed = _state.value.speed)
        if (sessionUsed) session.isActive = false
    }

    private fun release() {
        if (_state.value.playing) pause()
        _state.value.key?.let { if (prepared) positions[it] = position() }
        copying?.cancel()
        copying = null
        free()
        prepared = false
        wantsPlay = false
        target = null
        (context.applicationContext as CasadocApp).traces.released()
    }

    private fun free() {
        player?.release()
        player = null
        source?.close()
        source = null
    }

    private fun focusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> if (resumeAfterFocus) play()
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeAfterFocus = false
                pause()
            }
            else -> if (_state.value.playing) {
                // una telefonata o un avviso: si riprende da soli quando finisce
                runCatching { player?.pause() }
                _state.value.key?.let { positions[it] = position() }
                _state.value = _state.value.copy(playing = false)
                resumeAfterFocus = true
                publish()
            }
        }
    }

    private var sessionUsed = false
    private val app get() = context.applicationContext as CasadocApp

    override val outside = OutsideGate({ app.lock.engaged }) { key -> withContext(Dispatchers.IO) { app.lock.isLocked(app.widgets.recording(key)) } }
        .also { it.follow(scope, state.map { s -> s.key }, app.revision, ::publish) }

    // lo stato per i comandi di sistema (notifica, cuffie, schermata di blocco)
    private fun publish() {
        val s = _state.value
        if (away != null || !sessionUsed && !s.playing) return
        sessionUsed = true
        val quiet = s.hidden(app.lock.on)
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, if (quiet) tr(R.string.app_name) else s.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, if (quiet) "" else s.subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (s.duration * 1000).toLong()).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(if (!outside.open) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD)
            .setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (position() * 1000).toLong(), s.speed)
            .build())
        session.isActive = s.key != null
    }

    companion object {
        private const val TAG = "CasadocPlayer"
        const val SKIP = 15.0
    }
}
