@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.content.setContent
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.media.QuietPlayer
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.media.remoteProblem
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.media.MediaProblem
import net.maxeo.casadoc.media.Ogg
import net.maxeo.casadoc.media.Positions
import net.maxeo.casadoc.media.Probe
import net.maxeo.casadoc.media.SideSubtitle
import net.maxeo.casadoc.media.Subtitles
import net.maxeo.casadoc.media.TextFiles
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** I millisecondi che si sentono fra un salto all'indietro e l'altro. */
private const val REWIND_PIECE = 250L

/** Una traccia audio o di sottotitoli da scegliere. */
class VideoTrack(val group: TrackGroup, val label: String, val detail: String?, val selected: Boolean, val supported: Boolean)

/** Un video aperto: il lettore e quello che la schermata mostra. Vive quanto la pagina; [close] libera sempre tutto. [mayPlay] dice se si può suonare. */
class VideoState(private val context: Context, private val content: Content, private val title: String, private val positions: Positions, private val scope: CoroutineScope, private val resume: Boolean, private val mayPlay: () -> Boolean) : Player.Listener {
    /** Null per un contenuto senza file: intorno non ha niente, e di lui non resta niente. */
    private val file = content.file.takeIf { content.leavesTraces }
    val player = LocalPlayer.create(context, video = true)
    private val session = MediaSession.Builder(context, QuietPlayer(context, player) { title }).setId("video-${UUID.randomUUID()}").setSessionActivity(MainActivity.pending(context)).build()

    var playing by mutableStateOf(false)
        private set
    /** Suona o sta per farlo: il pulsante mostra la pausa anche mentre carica. */
    var wanted by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var duration by mutableStateOf(0.0)
        private set
    var seekable by mutableStateOf(false)
        private set
    /** Larghezza su altezza come si vede, 0 finché non si sa. */
    var ratio by mutableFloatStateOf(0f)
        private set
    var pixels by mutableStateOf(0 to 0)
        private set
    /** Si vede il primo fotogramma. */
    var shown by mutableStateOf(false)
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    var audio by mutableStateOf<List<VideoTrack>>(emptyList())
        private set
    var subtitles by mutableStateOf<List<VideoTrack>>(emptyList())
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    /** La velocità finché si tiene il dito sul video, negativa se si va all'indietro; null quando non lo si tiene. */
    var held by mutableStateOf<Float?>(null)
        private set
    var repeat by mutableStateOf(false)
        private set
    /** Il video non si riproduce, e perché. */
    var problem by mutableStateOf<UiText?>(null)
        private set
    /** Si riproduce solo in parte, e perché. */
    var notice by mutableStateOf<UiText?>(null)
        private set

    private val base = content.name.substringBeforeLast('.')
    private var probe = Probe(null)
    private var source = MediaItem.Builder()
    private var side: List<SideSubtitle> = emptyList()
    private var chosen = 0          // quale di [side] è acceso all'apertura
    private var broken = false      // il file si è già riaperto in un altro modo
    private val disabled = HashSet<Int>()
    private var closed = false
    private var away = false
    private var retried = 0L        // quando si è ripartiti dopo un errore passeggero
    private var rewinding: Job? = null

    init {
        player.addListener(this)
        player.setSeekParameters(SeekParameters.EXACT)
    }

    /** Legge quello che c'è intorno al video e lo prepara; [play] per farlo partire subito. */
    suspend fun open(play: Boolean) {
        val start = withContext(Dispatchers.IO) {
            probe = Probe.of(content)
            source = runCatching { LocalPlayer.item(content) }.getOrElse { if (file == null) throw it else MediaItem.Builder().setUri(Uri.fromFile(file)) }
            side = file?.let(Subtitles::beside).orEmpty().take(20).mapNotNull { f ->
                val language = Subtitles.languageOf(f.name, base)
                TextFiles.read(f)?.let { Subtitles.parse(f.name, language, it, frameRate(f)) }
            }
            if (resume) positions.get(content) else 0.0
        }
        if (closed) return
        player.playWhenReady = play && mayPlay()
        load((start * 1000).toLong())
    }

    // solo i `.sub` contano in fotogrammi
    private fun frameRate(subtitle: File): Double {
        if (!subtitle.name.endsWith(".sub", ignoreCase = true)) return 0.0
        val x = MediaExtractor()
        var media: Closeable? = null
        return try {
            media = x.setContent(content)
            (0 until x.trackCount).map(x::getTrackFormat).firstOrNull { it.containsKey(MediaFormat.KEY_FRAME_RATE) }?.getInteger(MediaFormat.KEY_FRAME_RATE)?.toDouble() ?: 0.0
        } catch (e: IOException) {
            0.0
        } finally {
            x.release()
            media?.close()
        }
    }

    private fun load(at: Long) {
        player.setMediaItem(source.setSubtitleConfigurations(side.mapIndexed { i, s -> LocalPlayer.subtitle(s, "side-$i", i == chosen) }).build(), at)
        if (!away) player.prepare()
    }

    fun position() = player.currentPosition / 1000.0

    fun toggle() = if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) pause() else play()

    fun play() {
        if (!mayPlay()) return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun pause() = player.pause()

    /** Non si vede più: si ferma e lascia il decodificatore, che altrimenti Android può riprendersi quando vuole. */
    fun leave() {
        pause()
        remember()
        away = true
        player.stop()
    }

    /** Si vede di nuovo: resta in pausa, al punto in cui era. */
    fun back() {
        if (!away) return
        away = false
        if (!closed && problem == null && player.mediaItemCount > 0) player.prepare()
    }

    /** [exact] falso mentre si trascina: basta il fotogramma intero più vicino, che è subito pronto. */
    fun seek(seconds: Double, exact: Boolean = true) {
        if (!seekable) return
        player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        player.seekTo((seconds.coerceIn(0.0, maxOf(0.0, duration)) * 1000).toLong())
    }

    fun changeSpeed(x: Float) {
        speed = x
        player.setPlaybackSpeed(x)
    }

    /** Mentre si tiene il dito si va a [x]; [release] torna alla velocità di prima. */
    fun hold(x: Float) {
        if (closed || held == x || x < 0 && !seekable) return
        held = x
        if (x > 0) {
            stopRewinding()
            player.setPlaybackSpeed(x)
        } else if (rewinding == null) {
            player.setPlaybackSpeed(1f)
            rewinding = scope.launch { rewind() }
        }
    }

    fun release() {
        if (held == null) return
        held = null
        stopRewinding()
        if (closed) return
        player.setPlaybackSpeed(speed)
        playing = player.isPlaying
    }

    private fun stopRewinding() {
        rewinding?.cancel()
        rewinding = null
    }

    // un video non si riproduce al contrario: suona a pezzetti e dopo ognuno torna indietro, un salto alla volta
    private suspend fun rewind() {
        var at = position()
        var last = SystemClock.elapsedRealtime()
        while (true) {
            delay(REWIND_PIECE)
            val now = SystemClock.elapsedRealtime()
            // se un salto è stato lento non si recupera tutto insieme
            at = maxOf(0.0, at + (held ?: return) * minOf(0.6, (now - last) / 1000.0))
            last = now
            seek(at)
            withTimeoutOrNull(1_500) { while (player.playbackState != Player.STATE_READY) delay(15) }
        }
    }

    fun toggleRepeat() {
        repeat = !repeat
        player.repeatMode = if (repeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun choose(track: VideoTrack) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(track.group.type, false)
            .setOverrideForType(TrackSelectionOverride(track.group, 0)).build()
    }

    fun hideSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    /** Aggiunge i sottotitoli scelti a mano e li mostra; falso se il file non ne contiene. */
    suspend fun addSubtitles(from: Uri): Boolean {
        val s = withContext(Dispatchers.IO) {
            try {
                val name = context.contentResolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: tr(R.string.media_subtitles)
                val text = context.contentResolver.openInputStream(from)?.use(TextFiles::read) ?: return@withContext null
                Subtitles.parse(name, Subtitles.languageOf(name, base), text, player.let { rate })
            } catch (e: IOException) {
                null
            } catch (e: SecurityException) {
                null
            }
        } ?: return false
        if (closed) return true
        side = side + s
        chosen = side.lastIndex
        val at = player.currentPosition
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
        load(at)
        return true
    }

    @Volatile private var rate = 0.0

    fun remember() {
        if (problem == null && player.playbackState != Player.STATE_IDLE && duration > 0) positions.put(content, if (player.playbackState == Player.STATE_ENDED) duration else position(), duration)
    }

    fun close() {
        if (closed) return
        remember()
        closed = true
        stopRewinding()
        session.release()
        player.removeListener(this)
        player.release()
        extracted?.delete()
    }

    // ---------------------------------------------------------------- dal lettore

    override fun onEvents(p: Player, events: Player.Events) {
        // tornando indietro suona e si ferma di continuo: per la schermata sta sempre andando
        playing = p.isPlaying || held != null
        wanted = p.playWhenReady && p.playbackState != Player.STATE_ENDED
        loading = p.playbackState == Player.STATE_BUFFERING
        if (p.duration != C.TIME_UNSET) duration = p.duration / 1000.0
        seekable = p.isCurrentMediaItemSeekable
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !playing) remember()
    }

    override fun onVideoSizeChanged(size: VideoSize) {
        if (size.width <= 0 || size.height <= 0) return
        ratio = size.width * size.pixelWidthHeightRatio / size.height
        pixels = size.width to size.height
    }

    override fun onRenderedFirstFrame() {
        shown = true
    }

    override fun onCues(group: CueGroup) {
        cues = group.cues
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.isEmpty) return
        fun list(type: Int, name: (Format, Int) -> Pair<String, String?>) = tracks.groups.filter { it.type == type }.mapIndexed { i, g ->
            val (label, detail) = name(g.getTrackFormat(0), i)
            VideoTrack(g.mediaTrackGroup, label, detail, g.isSelected, g.isSupported(true))
        }
        audio = list(C.TRACK_TYPE_AUDIO) { f, i ->
            val channels = when (f.channelCount) { 1 -> tr(R.string.media_mono); 2 -> tr(R.string.media_stereo); 6 -> "5.1"; 8 -> "7.1"; else -> null }
            (language(f.language) ?: f.label ?: tr(R.string.media_track_number, i + 1)) to listOfNotNull(f.label.takeIf { language(f.language) != null }, Probe.mimeName(f.sampleMimeType), channels).joinToString(" · ")
        }
        subtitles = list(C.TRACK_TYPE_TEXT) { f, i ->
            val own = f.label?.takeIf { it.isNotBlank() }
            (language(f.language) ?: own ?: tr(R.string.media_subtitles_number, i + 1)) to (if (language(f.language) != null) own else null)
        }
        val pictures = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        pictures.firstOrNull()?.getTrackFormat(0)?.frameRate?.takeIf { it > 0 }?.let { rate = it.toDouble() }
        val seen = pictures.any { it.isSupported(true) } && C.TRACK_TYPE_VIDEO !in disabled
        val heard = audio.any { it.supported } && C.TRACK_TYPE_AUDIO !in disabled
        // una traccia scartata già alla lettura non compare: il suo formato lo dicono i byte del file
        val videoFormat = pictures.firstOrNull()?.getTrackFormat(0)?.sampleMimeType?.let(Probe::mimeName) ?: probe.video
        val audioFormat = audio.firstOrNull { !it.supported || C.TRACK_TYPE_AUDIO in disabled }?.group?.getFormat(0)?.sampleMimeType?.let(Probe::mimeName) ?: probe.audio.takeIf { audio.isEmpty() }
        when {
            !seen && !heard -> fail(MediaProblem.of(title, true, probe, null).let { if (videoFormat ?: audioFormat != null) MediaProblem.unsupported(title, videoFormat != null, (videoFormat ?: audioFormat)!!) else it })
            !seen -> notice = MediaProblem.onlySound(videoFormat)
            !heard && audioFormat != null -> notice = MediaProblem.onlyPictures(audioFormat)
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        AppLog.warning("CasadocVideo", LogEvent.VIDEO_READ, error)
        val format = (error as? ExoPlaybackException)?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }?.rendererFormat
        val type = format?.sampleMimeType?.let { if (it.startsWith("video/")) C.TRACK_TYPE_VIDEO else if (it.startsWith("audio/")) C.TRACK_TYPE_AUDIO else null }
        val now = SystemClock.elapsedRealtime()
        remoteProblem(error)?.let { return fail(RemoteTexts.of(it)) }
        when {
            // se fino a un attimo fa andava, il formato non c'entra: Android si è ripreso il decodificatore, o la finestra è cambiata
            (error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT || type != null && type !in disabled && shown) && (retried == 0L || now - retried > 5_000) -> {
                retried = now
                scope.launch {
                    delay(300)
                    if (!closed && !away) player.prepare()
                }
            }
            // il decodificatore del telefono non ce la fa: si va avanti con l'altra metà
            type != null && disabled.add(type) && disabled.size < 2 -> {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
                val name = Probe.mimeName(format.sampleMimeType)
                notice = if (type == C.TRACK_TYPE_VIDEO) MediaProblem.onlySound(name) else MediaProblem.onlyPictures(name)
                player.prepare()
            }
            type != null -> fail(MediaProblem.unsupported(title, true, probe.video ?: Probe.mimeName(format.sampleMimeType)))
            side.isNotEmpty() -> {
                side = emptyList()
                load(player.currentPosition)
            }
            probe.container == "Ogg" && probe.audio != null && !broken && file != null -> {
                broken = true
                scope.launch { soundOnly(file) }
            }
            else -> fail(MediaProblem.of(title, true, probe, null))
        }
    }

    private fun fail(text: UiText) {
        player.playWhenReady = false
        problem = text
        notice = null
    }

    @Volatile private var extracted: File? = null

    // un `.ogv`: Android non legge il Theora, ma l'audio che sta nello stesso file sì
    private suspend fun soundOnly(file: File) {
        val copy = withContext(Dispatchers.IO) {
            val target = WorkFiles.file("video-sound", "ogg")
            try {
                val job = currentCoroutineContext()
                val track = Ogg.tracks(file).firstOrNull { it.codec in setOf("Opus", "Vorbis", "FLAC") } ?: return@withContext null
                // da subito, così chiudendo se ne va anche a metà
                extracted = target
                Ogg.extract(file, track.serial, target) { job.ensureActive() }
                target
            } catch (e: IOException) {
                target.delete()
                null
            } catch (e: CancellationException) {
                target.delete()
                throw e
            }
        }
        if (closed) {
            copy?.delete()
            return
        }
        if (copy == null) return fail(MediaProblem.of(title, true, probe, null))
        source = MediaItem.Builder().setUri(Uri.fromFile(copy))
        load(player.currentPosition)
    }

    private fun language(code: String?): String? = code?.takeIf { it != "und" && it.isNotBlank() }?.let {
        Locale.forLanguageTag(it).getDisplayLanguage(Formats.locale).takeIf { n -> n.isNotBlank() && n != it }?.replaceFirstChar(Char::uppercase)
    }
}
