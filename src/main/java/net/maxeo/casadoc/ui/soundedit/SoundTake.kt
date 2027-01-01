package net.maxeo.casadoc.ui.soundedit

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.VoiceRecorder
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.studio.Level
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.ui.window.AlertDialog
import net.maxeo.casadoc.video.VoiceClock
import java.io.File

/** Una registrazione dal microfono del telefono, da mettere in un audio; [over] riceve il file quando è al suo posto, o null se non ce n'è. Tutto sul thread principale. */
@Stable
class SoundTake(private val reserved: Reserved, private val app: CasadocApp, private val say: (UiText) -> Unit, private val over: (File?) -> Unit) {
    enum class Phase { STARTING, RECORDING, SAVING, OVER }

    var phase by mutableStateOf(Phase.STARTING)
        private set
    var elapsed by mutableLongStateOf(0L)
        private set
    var level by mutableFloatStateOf(0f)
        private set

    private val voices = app.montageDesk.voices
    private var recorder: VoiceRecorder? = null
    private var file: File? = null

    /** Si è fermata da sé prima ancora che si vedesse. */
    private var halted: UiText? = null

    init {
        app.scope.launch(Dispatchers.Main) { begin() }
    }

    private suspend fun begin() {
        // anche quella dei documenti usa il microfono
        if (app.recordings.state.value != null) return refused()
        val target = withContext(Dispatchers.IO) { voices.create() }
        val made = VoiceRecorder(reserved, target, VoiceClock(0, VoiceRecorder.RATE)) { why -> app.scope.launch(Dispatchers.Main) { stopped(UiText(if (why == VoiceRecorder.Stop.SPACE) R.string.audio_recording_space else R.string.voice_stopped)) } }
        file = target
        recorder = made
        val heard = withContext(Dispatchers.IO) { made.start() }
        if (phase != Phase.STARTING) return drop()
        if (!heard) {
            drop()
            return refused()
        }
        phase = Phase.RECORDING
        halted?.let { return stop(it) }
        val from = SystemClock.elapsedRealtime()
        while (phase == Phase.RECORDING) {
            elapsed = (SystemClock.elapsedRealtime() - from) * 1000
            level = made.level()
            delay(TICK)
        }
    }

    private fun refused() {
        phase = Phase.OVER
        say(UiText(R.string.audio_recording_microphone_busy))
        over(null)
    }

    private fun stopped(why: UiText) {
        if (phase == Phase.STARTING) halted = why else stop(why)
    }

    private suspend fun drop() {
        withContext(Dispatchers.IO) {
            recorder?.finish()
            file?.let(voices::discard)
        }
    }

    /** Ferma e tiene quello che c'è; [why] è l'avviso, se non l'ha chiesto chi registra. */
    fun stop(why: UiText? = null) {
        if (phase == Phase.STARTING) return cancel()
        if (phase != Phase.RECORDING) return
        phase = Phase.SAVING
        level = 0f
        // non nell'ambito della schermata: se si chiude, quello che si è detto si salva lo stesso
        app.scope.launch(Dispatchers.Main) {
            val made = withContext(Dispatchers.IO) {
                recorder?.finish()
                val f = checkNotNull(file)
                try {
                    app.soundDesk.length(f)
                    voices.publish(f)
                } catch (e: FileProblem) {
                    voices.discard(f)
                    null
                }
            }
            phase = Phase.OVER
            if (made == null) say(UiText(R.string.audio_recording_too_short)) else if (why != null) say(why)
            over(made)
        }
    }

    fun cancel() {
        if (phase != Phase.STARTING && phase != Phase.RECORDING) return
        // mentre il microfono si apre non si può chiudere: lo fa [begin] appena è pronto
        val open = phase == Phase.RECORDING
        phase = Phase.OVER
        if (open) app.scope.launch(Dispatchers.Main) { drop() }
        over(null)
    }

    private companion object {
        const val TICK = 40L
    }
}

/** La registrazione in corso. Toccando fuori non si perde niente: si ferma o si annulla coi pulsanti. */
@Composable
internal fun TakeDialog(take: SoundTake) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(take, owner) {
        // a schermo spento Android toglie il microfono
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) take.stop(UiText(R.string.voice_stopped)) }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    AlertDialog(
        {},
        title = { Text(stringResource(if (take.phase == SoundTake.Phase.SAVING) R.string.voice_saving else R.string.audio_recording_running), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(clock(take.elapsed), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"))
                Level(take.level)
                Text(stringResource(R.string.sound_record_kept), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ take.stop() }, enabled = take.phase == SoundTake.Phase.RECORDING) { Text(stringResource(R.string.sound_record_use)) } },
        dismissButton = { TextButton(take::cancel, enabled = take.phase != SoundTake.Phase.SAVING) { Text(stringResource(R.string.common_cancel)) } },
    )
}
