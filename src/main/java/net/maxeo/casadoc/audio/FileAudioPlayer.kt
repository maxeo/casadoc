@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.audio

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.media.QuietPlayer
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.media.remoteProblem
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.media.MediaProblem
import net.maxeo.casadoc.media.Positions
import net.maxeo.casadoc.media.Probe
import java.io.File

enum class RepeatMode { OFF, ONE, ALL }

/** Che cosa suona fra i file audio: [content] fra [contents], null quando non c'è niente. */
data class FileAudioState(
    val content: Content? = null,
    val contents: List<Content> = emptyList(),
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val cover: ByteArray? = null,
    val playing: Boolean = false,
    /** In secondi; 0 finché non si sa. */
    val duration: Double = 0.0,
    val seekable: Boolean = false,
    val speed: Float = 1f,
    val repeat: RepeatMode = RepeatMode.OFF,
    val problem: UiText? = null,
    /** Quando si ferma da solo ([SystemClock.elapsedRealtime]). */
    val sleepAt: Long? = null,
    val sleep: Sleep = Sleep.OFF,
) {
    /** Quello che suona e gli altri, se sono file del telefono. */
    val file get() = content?.file
    val queue get() = contents.mapNotNull { it.file }
}

/**
 * Il lettore dei file audio, uno per tutta l'app, con Media3: tag, copertina, coda, comandi nella notifica e nelle cuffie
 * ([FilePlaybackService]). Le registrazioni dei documenti restano di [AudioPlayer]: i due si passano il focus audio, quindi ne
 * suona sempre uno solo. Si usa dal thread principale.
 */
class FileAudioPlayer(private val context: Context, private val scope: CoroutineScope, private val positions: Positions) : Player.Listener {
    private val _state = MutableStateFlow(FileAudioState())
    val state: StateFlow<FileAudioState> = _state.asStateFlow()

    private var player: ExoPlayer? = null
    var session: MediaSession? = null
        private set
    private var preparing: Job? = null
    private var ticking: Job? = null
    private var sleeping: Job? = null
    private val names = HashMap<Content, String>()   // il nome da mostrare al posto di quello del file

    /** Prepara [file] senza farlo partire (se è già quello non cambia niente); [queue] sono gli altri da sentire, lui compreso. Con [start] si comincia da lì. */
    fun open(file: File, title: String, queue: List<File>, start: Double? = null) = open(file.content(), title, queue.map { it.content() }, start)

    fun open(content: Content, title: String, queue: List<Content>, start: Double? = null) {
        if (_state.value.content == content || player != null && content == opened) return
        close()
        opened = content
        names.clear()
        names[content] = title
        val contents = if (content in queue) queue else listOf(content)
        _state.value = FileAudioState(content, contents, speed = _state.value.speed)
        preparing = scope.launch {
            // le registrazioni del browser non hanno l'indice: si ascolta la copia in cui ci si può spostare
            // (sul disco: di quello che non è un file si ascolta l'originale)
            val file = content.file.takeIf { content.leavesTraces }
            val source = withContext(Dispatchers.IO) { if (file != null && runCatching { SeekableAudio.needed(file) }.getOrDefault(false)) runCatching { SeekableAudio.copy(file, File(context.cacheDir, "audio")) }.getOrNull()?.content() else null }
            val from = start ?: withContext(Dispatchers.IO) { positions.get(content) }
            val items = withContext(Dispatchers.IO) { contents.mapIndexed { i, c -> LocalPlayer.item(if (c == content) source ?: c else c).setMediaId(c.file?.path ?: "content-$i").build() } }
            val p = LocalPlayer.create(context, video = false)
            player = p
            p.setWakeMode(C.WAKE_MODE_LOCAL)
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            p.addListener(this@FileAudioPlayer)
            p.setMediaItems(items, contents.indexOf(content), (from * 1000).toLong())
            p.setPlaybackSpeed(_state.value.speed)
            session = MediaSession.Builder(context, QuietPlayer(context, p) { outside.open }).setId("files").setSessionActivity(MainActivity.pending(context)).setMediaButtonPreferences(buttons(contents.size > 1)).build()
            p.prepare()
            // il servizio si avvia adesso, che l'app è davanti: poi pensa da solo a mettersi in primo piano quando suona
            try {
                context.startService(Intent(context, FilePlaybackService::class.java))
            } catch (e: IllegalStateException) {
                AppLog.warning(TAG, LogEvent.PLAYBACK_START, e)
            }
            ticking = scope.launch {
                while (true) {
                    delay(5_000)
                    if (p.isPlaying) remember()
                }
            }
            if (wantsPlay) p.play()
            wantsPlay = false
        }
    }

    /** Come per gli altri lettori: a blocco chiuso notifica e cuffie possono solo fermare quello che è protetto. */
    val outside = (context.applicationContext as CasadocApp).let { app ->
        OutsideGate({ app.lock.engaged }) { val file = _state.value.file; withContext(Dispatchers.IO) { app.lock.isLocked(file) } }
            .also { it.follow(scope, state.map { s -> s.content?.let { c -> c.file?.path ?: c.name } }, app.revision) {} }
    }

    private var opened: Content? = null
    private var wantsPlay = false

    private fun buttons(queue: Boolean): List<CommandButton> {
        fun button(icon: Int, name: String, command: Int, slot: Int) = CommandButton.Builder(icon).setDisplayName(name).setPlayerCommand(command).setSlots(slot).build()
        return listOf(
            button(CommandButton.ICON_SKIP_BACK_15, tr(R.string.audio_back_15), Player.COMMAND_SEEK_BACK, if (queue) CommandButton.SLOT_BACK_SECONDARY else CommandButton.SLOT_BACK),
            button(CommandButton.ICON_SKIP_FORWARD_15, tr(R.string.audio_forward_15), Player.COMMAND_SEEK_FORWARD, if (queue) CommandButton.SLOT_FORWARD_SECONDARY else CommandButton.SLOT_FORWARD))
    }

    /** Il secondo a cui si è adesso. */
    fun position(): Double = (player?.currentPosition ?: 0) / 1000.0

    fun toggle() {
        val p = player
        if (p == null) wantsPlay = !wantsPlay else if (p.isPlaying) p.pause() else play()
    }

    private fun play() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(p.currentMediaItemIndex, 0)
        p.play()
    }

    fun pause() {
        wantsPlay = false
        player?.pause()
    }

    fun seek(seconds: Double) {
        player?.let { if (it.isCurrentMediaItemSeekable) it.seekTo((seconds.coerceAtLeast(0.0) * 1000).toLong()) }
    }

    fun skip(seconds: Double) = seek((position() + seconds).let { if (_state.value.duration > 0) it.coerceAtMost(_state.value.duration) else it })

    /** Passa a un altro della coda e lo fa partire. */
    fun jump(index: Int) {
        val p = player ?: return
        if (index !in 0 until p.mediaItemCount) return
        remember()
        p.seekTo(index, 0)
        p.prepare()
        p.play()
    }

    /** Al secondo [seconds] del file [index] della coda, senza cambiare se suona o no. */
    fun goTo(index: Int, seconds: Double) {
        val p = player ?: return
        if (index !in 0 until p.mediaItemCount) return
        remember()
        p.seekTo(index, (seconds.coerceAtLeast(0.0) * 1000).toLong())
    }

    fun next() = player?.let { jump(if (it.hasNextMediaItem()) it.nextMediaItemIndex else 0) }

    /** All'inizio del file va al precedente, altrimenti torna all'inizio. */
    fun previous() = player?.let { if (position() > 3 || !it.hasPreviousMediaItem()) seek(0.0) else jump(it.previousMediaItemIndex) }

    fun setSpeed(speed: Float) {
        _state.value = _state.value.copy(speed = speed)
        player?.setPlaybackSpeed(speed)
    }

    fun setRepeat(mode: RepeatMode) {
        _state.value = _state.value.copy(repeat = mode)
        player?.repeatMode = when (mode) { RepeatMode.OFF -> Player.REPEAT_MODE_OFF; RepeatMode.ONE -> Player.REPEAT_MODE_ONE; RepeatMode.ALL -> Player.REPEAT_MODE_ALL }
    }

    /** Quando fermarsi da solo. */
    fun sleep(choice: Sleep) {
        sleeping?.cancel()
        player?.pauseAtEndOfMediaItems = choice == Sleep.END
        val at = choice.minutes.takeIf { it > 0 }?.let { SystemClock.elapsedRealtime() + it * 60_000L }
        _state.value = _state.value.copy(sleepAt = at, sleep = choice)
        sleeping = if (at == null) null else scope.launch {
            // finché suona il telefono resta sveglio e il conto non si ferma
            while (SystemClock.elapsedRealtime() < at) delay(minOf(1_000, (at - SystemClock.elapsedRealtime()).coerceAtLeast(1)))
            pause()
            _state.value = _state.value.copy(sleepAt = null, sleep = Sleep.OFF)
        }
    }

    /** Si esce dall'ascolto: si libera tutto, notifica compresa. */
    fun close() {
        remember()
        preparing?.cancel()
        ticking?.cancel()
        sleeping?.cancel()
        wantsPlay = false
        opened = null
        session?.release()
        session = null
        player?.removeListener(this)
        player?.release()
        player = null
        context.stopService(Intent(context, FilePlaybackService::class.java))
        _state.value = FileAudioState(speed = _state.value.speed)
    }

    // solo i file lunghi si riprendono da dove si era: una canzone no
    private fun remember() {
        val s = _state.value
        if (s.content != null && s.duration >= LONG) positions.put(s.content, position(), s.duration)
    }

    // ---------------------------------------------------------------- dal lettore

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        _state.value = _state.value.copy(playing = isPlaying)
        if (!isPlaying) remember()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) sleep(Sleep.OFF)
    }

    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
        val content = contentOf(item) ?: return
        if (content == _state.value.content) return
        _state.value = _state.value.copy(content = content, title = null, artist = null, album = null, cover = null, duration = 0.0, seekable = false, problem = null)
    }

    override fun onMediaMetadataChanged(m: MediaMetadata) {
        fun CharSequence?.clean() = this?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        _state.value = _state.value.copy(title = m.title.clean(), artist = (m.artist ?: m.albumArtist).clean(), album = m.albumTitle.clean(), cover = m.artworkData)
    }

    override fun onEvents(p: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) (context.applicationContext as CasadocApp).widgets.listening.moved()
        if (!events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) return
        val s = _state.value
        _state.value = s.copy(duration = if (p.duration == C.TIME_UNSET) 0.0 else p.duration / 1000.0, seekable = p.isCurrentMediaItemSeekable)
        if (p.playbackState == Player.STATE_READY) {
            // senza un titolo nei tag la notifica resterebbe vuota
            val item = p.currentMediaItem
            if (p.mediaMetadata.title.isNullOrBlank() && item != null)
                p.replaceMediaItem(p.currentMediaItemIndex, item.buildUpon().setMediaMetadata(MediaMetadata.Builder().setTitle(contentOf(item)?.let(::nameOf)).build()).build())
        }
    }

    private fun contentOf(item: MediaItem?) = item?.let { i -> _state.value.contents.withIndex().firstOrNull { (n, c) -> (c.file?.path ?: "content-$n") == i.mediaId }?.value }

    fun nameOf(content: Content) = names[content] ?: content.name.substringBeforeLast('.')

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.isEmpty) return
        val sound = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (sound.any { it.isSupported(true) }) return
        fail(sound.firstOrNull()?.getTrackFormat(0)?.sampleMimeType)
    }

    override fun onPlayerError(error: PlaybackException) {
        AppLog.warning(TAG, LogEvent.AUDIO_READ, error)
        remoteProblem(error)?.let {
            player?.pause()
            _state.value = _state.value.copy(problem = RemoteTexts.of(it))
            return
        }
        fail((error as? ExoPlaybackException)?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }?.rendererFormat?.sampleMimeType)
    }

    private fun fail(mime: String?) {
        val content = _state.value.content ?: return
        player?.pause()
        scope.launch {
            val probe = withContext(Dispatchers.IO) { Probe.of(content) }
            // la traccia audio c'è ma il lettore l'ha scartata: il suo formato lo dicono i byte del file
            val text = if (mime == null && !probe.foreign && probe.audio != null) MediaProblem.unsupported(nameOf(content), false, probe.audio)
            else MediaProblem.of(nameOf(content), false, probe, mime)
            if (_state.value.content == content) _state.value = _state.value.copy(problem = text)
        }
    }

    companion object {
        private const val TAG = "CasadocPlayer"
        private const val LONG = 600.0
    }
}
