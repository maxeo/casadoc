package net.maxeo.casadoc.ui.camera

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.R

/** Dopo una raffica: si toccano le foto da tenere, e l'ultima toccata si vede in grande. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BurstReview(making: CameraMaking, still: @Composable (java.io.File, Modifier) -> Unit) {
    val all = making.series
    var kept by rememberSaveable(all) { mutableStateOf(listOf(0)) }
    var shown by rememberSaveable(all) { mutableIntStateOf(0) }
    var effects by rememberSaveable { mutableStateOf(false) }
    val file = all.getOrNull(shown) ?: return
    val choices: @Composable () -> Unit = {
        Text(stringResource(R.string.cam_burst_keep), Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        LazyRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(all, { _, f -> f.name }) { i, f ->
                val on = i in kept
                val name = stringResource(R.string.cam_burst_photo, i + 1, all.size)
                Box(Modifier.toggleable(on, !making.finishing, Role.Checkbox) {
                    shown = i
                    kept = if (it) (kept + i).sorted() else kept - i
                }.semantics { contentDescription = name }.border(BorderStroke(if (i == shown) 3.dp else 0.dp, if (i == shown) Glow else Color.Transparent), RoundedCornerShape(6.dp))) {
                    CaptureThumbnail(f, 192, Modifier.size(76.dp), filter = making.photoFilter)
                    Checkbox(on, null, Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.Black.copy(alpha = .45f), RoundedCornerShape(4.dp)),
                        colors = CheckboxDefaults.colors(Color.White, Color.White, Color.Black))
                }
            }
        }
        if (!making.finishing) FilterChoice(making, file, effects, scrolls = false)
        if (making.finishing) {
            Text(stringResource(R.string.cam_saving))
            LinearProgressIndicator(Modifier.widthIn(max = 432.dp).fillMaxWidth().padding(vertical = 12.dp), Color.White, Color.White.copy(alpha = .25f))
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            OutlinedButton(making::retake, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_retake), color = Color.White) }
            FilterButton(making, effects) { effects = !effects }
            Button({ making.keep(kept.map(all::get)) }, Modifier.heightIn(min = 48.dp), kept.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(disabledContainerColor = Color.White.copy(alpha = .2f), disabledContentColor = Color.White.copy(alpha = .6f))) {
                Text(pluralStringResource(R.plurals.cam_burst_save, kept.size, kept.size))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // di traverso su un telefono le scelte stanno accanto alla foto
        if (maxHeight < 480.dp && maxWidth > maxHeight) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            still(file, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { choices() }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            still(file, Modifier.weight(1f).fillMaxWidth())
            Column(Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * .75f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { choices() }
        }
    }
}
