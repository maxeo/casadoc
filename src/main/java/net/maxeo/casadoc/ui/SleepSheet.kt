package net.maxeo.casadoc.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.Sleep

/** Il timer di spegnimento, uguale per musica, lettura e libri; [end] dice quale fine si può aspettare, null se non ce n'è una. */
@Composable
internal fun SleepSheet(chosen: Sleep, end: String?, onClose: () -> Unit, onChoose: (Sleep) -> Unit) =
    ChoiceSheet(stringResource(R.string.audio_sleep_timer), Sleep.entries.filter { it != Sleep.END || end != null }, chosen, onClose, onChoose) {
        Text(when (it) {
            Sleep.OFF -> stringResource(R.string.audio_sleep_off)
            Sleep.END -> end.orEmpty()
            else -> stringResource(R.string.audio_timer_in, it.minutes)
        }, style = MaterialTheme.typography.bodyLarge)
    }
