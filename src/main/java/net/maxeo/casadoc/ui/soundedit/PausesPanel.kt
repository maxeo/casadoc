package net.maxeo.casadoc.ui.soundedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.soundedit.SoundPauses
import net.maxeo.casadoc.ui.studio.clock
import kotlin.math.roundToInt

/** Un cursore col suo nome e il suo valore; [change] riceve quello scelto, una volta sola. */
@Composable
internal fun Dial(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, shown: @Composable (Float) -> String, modifier: Modifier = Modifier, live: (Float) -> Unit = {}, change: (Float) -> Unit) {
    var now by remember(value) { mutableFloatStateOf(value) }
    val said = shown(now)
    Column(modifier) {
        Text("$label  $said", Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
        Slider(now, { x ->
            now = (((x - range.start) / step).roundToInt() * step + range.start).coerceIn(range)
            live(now)
        }, Modifier.padding(horizontal = 24.dp).semantics { contentDescription = label; stateDescription = said }, valueRange = range, steps = ((range.endInclusive - range.start) / step).roundToInt() - 1, onValueChangeFinished = { change(now) })
    }
}

/** Un valore di un cursore, senza le code dei decimali. */
internal fun figure(v: Float) = Formats.decimal((v * 100).roundToInt() / 100.0)

/** Quali pause togliere: finché non si dice di sì si vedono solo segnate sull'onda. */
class PausesChoice {
    var open by mutableStateOf(false)
    var floor by mutableFloatStateOf(-40f)
    var least by mutableLongStateOf(1_000_000)
}

/** Sta al posto dei comandi; [found] null: l'onda non è ancora letta. */
@Composable
internal fun PausesPanel(c: PausesChoice, found: List<LongRange>?, remove: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 600.dp
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(stringResource(R.string.sound_pauses), Modifier.padding(horizontal = 24.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            if (!wide) Text(stringResource(R.string.sound_pauses_hint), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val floor = @Composable { m: Modifier -> Dial(stringResource(R.string.sound_pauses_floor), c.floor, SoundPauses.FLOOR, 1f, { stringResource(R.string.studio_db, it.roundToInt().toString()) }, m, live = { c.floor = it }) {} }
            val least = @Composable { m: Modifier ->
                Dial(stringResource(R.string.sound_pauses_least), c.least / 1e6f, .3f..5f, .1f, { stringResource(R.string.studio_seconds, figure(it)) }, m, live = { c.least = (it * 10).roundToInt() * 100_000L }) {}
            }
            if (wide) Row {
                floor(Modifier.weight(1f))
                least(Modifier.weight(1f))
            } else {
                floor(Modifier)
                least(Modifier)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(
                    if (found == null) stringResource(R.string.sound_pauses_wait) else if (found.isEmpty()) stringResource(R.string.sound_pauses_none) else stringResource(R.string.sound_pauses_found, found.size.toString(), clock(found.sumOf { it.last - it.first })),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton({ c.open = false }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) }
                Button(remove, Modifier.heightIn(min = 48.dp), enabled = !found.isNullOrEmpty()) { Text(stringResource(R.string.studio_remove)) }
            }
        }
    }
}
