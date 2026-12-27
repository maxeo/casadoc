package net.maxeo.casadoc.ui.intro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.sizeText

/** Sotto il titolo della pagina degli esempi: da dove vengono e quanto pesano, poi a che punto si è. */
@Composable
internal fun IntroSamples(model: AppViewModel) {
    val samples = model.samples
    val colors = MaterialTheme.colorScheme
    Text(stringResource(R.string.samples_source, sizeText(samples.pack.size)), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    val folder = samples.folder
    val job by model.app.files.state.collectAsState()
    // lo stato cambia da solo mentre si guarda: chi non vede lo sente
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        when {
            folder != null -> Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, colors.surfaceContainerLow) {
                Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 8.dp), Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Check, null, Modifier.size(20.dp), colors.secondary)
                        Text(stringResource(R.string.samples_present, folder.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    }
                    OutlinedButton({ samples.open() }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.common_open)) }
                }
            }
            samples.running -> {
                job?.let { Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium) { JobCard(it, model.app.files::cancel, Modifier) } }
                Text(stringResource(R.string.samples_go_on), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            samples.failure != null -> {
                Text(samples.failure.toString(), style = MaterialTheme.typography.bodyLarge, color = colors.error, textAlign = TextAlign.Center)
                OutlinedButton(samples::download, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_retry)) }
            }
        }
    }
}

/** Le due scelte della pagina degli esempi, in basso: pesano uguale, nessuna è quella giusta; se un testo va a capo, sono alte uguali, e se una parola non ci sta vanno una sotto l'altra. */
@Composable
internal fun SampleChoices(model: AppViewModel, mode: IntroMode) {
    val style = MaterialTheme.typography.titleMedium
    val without = stringResource(if (mode == IntroMode.FIRST) R.string.samples_start_without else R.string.common_close)
    val download = stringResource(R.string.samples_download)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // metà riga meno lo spazio in mezzo e i margini del pulsante
        val room = with(LocalDensity.current) { ((maxWidth - 12.dp) / 2 - 48.dp).roundToPx() }
        val beside = "$without $download".split(' ').all { measurer.measure(it, style, softWrap = false).size.width <= room }
        if (beside) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            Choice(without, style, Modifier.weight(1f).fillMaxHeight(), model::finishIntro)
            Choice(download, style, Modifier.weight(1f).fillMaxHeight(), model.samples::download)
        } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Choice(without, style, Modifier.fillMaxWidth(), model::finishIntro)
            Choice(download, style, Modifier.fillMaxWidth(), model.samples::download)
        }
    }
}

@Composable
private fun Choice(text: String, style: TextStyle, modifier: Modifier, onClick: () -> Unit) = FilledTonalButton(onClick, modifier.heightIn(min = 52.dp)) {
    Text(text, style = style, textAlign = TextAlign.Center)
}

/** Le scelte servono solo finché non si è deciso niente: dopo resta il pulsante per andare avanti. */
internal val AppViewModel.samplesUndecided get() = samples.folder == null && !samples.running && samples.failure == null
