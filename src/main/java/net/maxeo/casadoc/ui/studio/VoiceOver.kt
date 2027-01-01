package net.maxeo.casadoc.ui.studio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.VoiceRecorder
import net.maxeo.casadoc.camera.Microphones
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.VoiceClock
import net.maxeo.casadoc.video.VoiceTakes
import java.io.File
import net.maxeo.casadoc.studio.VideoCommands.FILE
import net.maxeo.casadoc.studio.VideoCommands.AT
import net.maxeo.casadoc.studio.VideoCommands.FROM
import net.maxeo.casadoc.studio.VideoCommands.TO
import net.maxeo.casadoc.studio.VideoCommands.INSTEAD
import net.maxeo.casadoc.studio.VideoCommands

/** La voce registrata guardando il montaggio: a che punto si è, e la registrazione in corso. Tutto sul thread principale. */
@Stable
internal class VoiceOver(private val model: AppViewModel, private val s: EditorSession, private val preview: MontagePreview, private val sources: Sources, private val scope: CoroutineScope) {
    enum class Phase { CLOSED, READY, COUNTING, STARTING, RECORDING, SAVING }

    private val app = model.app
    private val outputs = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    // il lasciapassare arriva con chi ha aperto il microfono: [enter]
    private var reserved: Reserved? = null
    private var microphones: Microphones? = null

    var phase by mutableStateOf(Phase.CLOSED)
        private set
    val open get() = phase != Phase.CLOSED

    /** Si sta per registrare o si registra: il resto dell'editor sta fermo. */
    val busy get() = open && phase != Phase.READY

    /** Quanto manca, da 3 a 1. */
    var count by mutableIntStateOf(3)
        private set
    var elapsed by mutableLongStateOf(0L)
        private set
    var level by mutableFloatStateOf(0f)
        private set

    /** Ci sono le cuffie: l'audio del video non rientra nel microfono. */
    var headphones by mutableStateOf(false)
        private set
    private var chosen by mutableStateOf<Boolean?>(null)

    /** L'audio del video si sente anche registrando. */
    val videoSound get() = chosen ?: headphones

    /** L'ultima registrazione, da riascoltare o rifare finché resta scelta. */
    private var take by mutableStateOf<String?>(null)
    val reviewed: Sound? get() = if (open || s.selectedSound != take) null else SoundEdits.find(s.project, take)

    /** Un avviso da dire quando la schermata si vede. */
    var notice by mutableStateOf<UiText?>(null)

    /** Quella che si sta rifacendo: intanto non si vede e non si sente. */
    private var again by mutableStateOf<String?>(null)
    private var growing by mutableStateOf<Sound?>(null)

    /** Il montaggio da guardare. */
    val project: VideoProject get() = if (again == null) s.project else VoiceTakes.without(s.project, again)

    /** Lo stesso con la registrazione in corso, per la striscia. */
    val strip: VideoProject get() = growing?.let { VoiceTakes.add(project, it) } ?: project
    val growingId get() = growing?.id

    private var job: Job? = null
    private var skip = CompletableDeferred<Unit>()
    private var recorder: VoiceRecorder? = null
    private var file: File? = null
    private var clock: VoiceClock? = null
    private var from = 0L

    private val plugged = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = look()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
    }

    private fun look() {
        // mentre si registra non cambia da solo
        if (phase == Phase.CLOSED || phase == Phase.READY) headphones = outputs.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES }
    }

    fun enter(reserved: Reserved) {
        if (open || s.project.clips.isEmpty()) return
        this.reserved = reserved
        microphones = Microphones(reserved, app)
        preview.pause()
        s.clear()
        take = null
        begin()
        phase = Phase.READY
    }

    private fun begin() {
        chosen = null
        elapsed = 0
        look()
        outputs.registerAudioDeviceCallback(plugged, null)
    }

    private fun end() {
        outputs.unregisterAudioDeviceCallback(plugged)
        microphones?.stop()
        preview.volume = 1f
        recorder = null
        file = null
        growing = null
        again = null
        phase = Phase.CLOSED
    }

    fun changeSound(on: Boolean) {
        chosen = on
        if (phase == Phase.RECORDING) preview.volume = if (on) 1f else 0f
    }

    /** Il microfono si guarda anche prima di cominciare, finché chi chiama non smette. */
    suspend fun listen() {
        if (phase != Phase.READY && phase != Phase.COUNTING) return
        try {
            microphones?.start(null)
            while (true) {
                level = microphones?.level() ?: 0f
                delay(TICK)
            }
        } finally {
            microphones?.stop()
        }
    }

    /** Rifà l'ultima registrazione dallo stesso punto. */
    fun redo(seek: (Long) -> Unit) {
        val old = reviewed ?: return
        preview.pause()
        begin()
        again = old.id
        seek(old.at)
        record(seek)
    }

    /** Il conto alla rovescia, poi video e microfono insieme. */
    fun record(seek: (Long) -> Unit) {
        if (phase != Phase.READY && again == null || busy) return
        preview.pause()
        if (s.position >= project.length - 100_000) seek(0)
        from = s.position
        elapsed = 0
        skip = CompletableDeferred()
        phase = Phase.COUNTING
        job = scope.launch {
            for (n in 3 downTo 1) {
                count = n
                if (withTimeoutOrNull(1000) { skip.await() } != null) break
            }
            phase = Phase.STARTING
            level = 0f
            microphones?.stop()
            // il montaggio può essere ancora in preparazione, per esempio senza quella da rifare
            val ready = preview.settled()
            if (!ready || !openMicrophone()) {
                notice = UiText(if (ready) R.string.audio_recording_microphone_busy else R.string.studio_broken)
                return@launch cancel()
            }
            preview.volume = if (videoSound) 1f else 0f
            preview.play()
            if (withTimeoutOrNull(15_000) { while (!preview.moving || !preview.playing) delay(5) } == null) {
                notice = UiText(R.string.studio_broken)
                return@launch cancel()
            }
            phase = Phase.RECORDING
            follow()
        }
    }

    fun skipCount() {
        skip.complete(Unit)
    }

    private suspend fun openMicrophone(): Boolean {
        // anche quella dei documenti usa il microfono
        if (app.recordings.state.value != null) return false
        val reserved = reserved ?: return false
        val clock = VoiceClock(from, VoiceRecorder.RATE)
        val target = withContext(Dispatchers.IO) { model.studio.voices.create() }
        val made = VoiceRecorder(reserved, target, clock) { why -> app.scope.launch(Dispatchers.Main) { halted(why) } }
        recorder = made
        file = target
        this.clock = clock
        return withContext(Dispatchers.IO) { made.start() }
    }

    private suspend fun follow() {
        val id = VideoProjects.newId()
        val name = file ?: return
        val mode = outputs.mode
        while (true) {
            val at = preview.position
            if (preview.moving) clock?.video(at, System.nanoTime())
            val now = at.coerceIn(from, project.length)
            s.position = now
            elapsed = now - from
            level = recorder?.level() ?: 0f
            if (elapsed > 0) growing = Sound(id, name, from, 0, elapsed, duck = false, recorded = true)
            // fermo senza che lo si sia chiesto: è finito il video, o un'altra app ha preso l'audio
            if (!preview.playing || preview.held || calling(mode) || at >= project.length) return stop(if (VoiceTakes.ended(project, at)) null else UiText(R.string.voice_stopped))
            delay(TICK)
        }
    }

    /** Il telefono squilla, o è cominciata una chiamata: prima, il modo dell'audio era [before]. */
    private fun calling(before: Int) = outputs.mode.let { it != before && it != AudioManager.MODE_NORMAL }

    private fun halted(why: VoiceRecorder.Stop) {
        if (phase == Phase.RECORDING) stop(UiText(if (why == VoiceRecorder.Stop.SPACE) R.string.audio_recording_space else R.string.voice_stopped))
        else if (phase == Phase.STARTING) {
            notice = UiText(if (why == VoiceRecorder.Stop.SPACE) R.string.common_no_space_on_phone else R.string.audio_recording_microphone_busy)
            cancel()
        }
    }

    /** Ferma e tiene quello che c'è; [why] è l'avviso, se non l'ha chiesto chi registra. */
    fun stop(why: UiText? = null) {
        if (phase != Phase.RECORDING) return
        phase = Phase.SAVING
        level = 0f
        preview.pause()
        val recorder = checkNotNull(recorder)
        val file = checkNotNull(file)
        val clock = checkNotNull(clock)
        val from = from
        val watched = elapsed
        val old = again
        job?.cancel()
        // non nell'ambito della schermata: se si chiude, quello che si è detto si salva lo stesso
        app.scope.launch(Dispatchers.Main) {
            val voice = withContext(Dispatchers.IO) {
                // anche se non si è chiusa bene: se si legge, si tiene
                recorder.finish()
                val length = sources.length(file)
                val start = (clock.start() ?: 0) + VoiceRecorder.DELAY
                VoiceTakes.place(s.project, Sound(VideoProjects.newId(), file, from, 0, 0, duck = false, recorded = true), from, start, length, watched)?.let {
                    if (s.document) it else it.copy(file = model.studio.voices.publish(file))
                }
            }
            if (voice == null) {
                withContext(Dispatchers.IO) { model.studio.voices.discard(file) }
                notice = UiText(R.string.audio_recording_too_short)
                leave()
                return@launch
            }
            val gone = SoundEdits.find(s.project, old)?.file
            val before = s.project.sounds.mapTo(HashSet()) { it.id }
            s.run(VideoCommands.addVoice(FILE of voice.file.path, AT of voice.at, FROM of voice.start, TO of voice.end, INSTEAD of old))
            val added = s.project.sounds.find { it.id !in before }?.id
            // annullando non ci si torna più: il file di quella rifatta non serve a nessuno
            if (gone != null && s.history.run { past + now + future }.none { gone in it.files }) withContext(Dispatchers.IO) { model.studio.voices.discard(gone) }
            s.clear()
            s.selectedSound = added
            take = added
            notice = why
            end()
        }
    }

    /** Lascia perdere la registrazione in corso; quella che si stava rifacendo resta. */
    fun cancel() {
        if (!open || phase == Phase.SAVING) return
        job?.cancel()
        preview.pause()
        val recorder = recorder
        val file = file
        this.recorder = null
        this.file = null
        if (recorder != null) app.scope.launch(Dispatchers.IO) {
            recorder.finish()
            file?.let(model.studio.voices::discard)
        }
        leave()
    }

    /** Si torna a dove si era: all'editor, o alla registrazione che si stava rifacendo. */
    private fun leave() {
        val old = again
        end()
        if (old != null && SoundEdits.find(s.project, old) != null) {
            s.clear()
            s.selectedSound = old
        }
    }

    /** L'app non si vede più, o la schermata si chiude: quello che si è detto si tiene. */
    fun interrupt() {
        if (phase == Phase.RECORDING) stop(UiText(R.string.voice_stopped)) else if (busy) cancel()
    }

    fun close() {
        interrupt()
        if (phase == Phase.READY) end()
    }

    fun done() {
        take = null
        s.clear()
    }

    private companion object {
        const val TICK = 40L

        val HEADPHONES = setOfNotNull(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
        )
    }
}
