package net.maxeo.casadoc.ui.camera

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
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
@Composable
internal fun BurstReview(making: CameraMaking, still: @Composable (java.io.File, Modifier) -> Unit) {
    val all = making.series
    var kept by rememberSaveable(all) { mutableStateOf(listOf(0)) }
    var shown by rememberSaveable(all) { mutableIntStateOf(0) }
    val file = all.getOrNull(shown) ?: return
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        still(file, Modifier.weight(1f).fillMaxWidth())
        Text(stringResource(R.string.cam_burst_keep), Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        LazyRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(all, { _, f -> f.name }) { i, f ->
                val on = i in kept
                val name = stringResource(R.string.cam_burst_photo, i + 1, all.size)
                Box(Modifier.toggleable(on, !making.finishing, Role.Checkbox) {
                    shown = i
                    kept = if (it) (kept + i).sorted() else kept - i
                }.semantics { contentDescription = name }.border(BorderStroke(if (i == shown) 3.dp else 0.dp, if (i == shown) Glow else Color.Transparent), RoundedCornerShape(6.dp))) {
                    CaptureThumbnail(f, 192, Modifier.size(76.dp))
                    Checkbox(on, null, Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.Black.copy(alpha = .45f), RoundedCornerShape(4.dp)),
                        colors = CheckboxDefaults.colors(Color.White, Color.White, Color.Black))
                }
            }
        }
        if (making.finishing) {
            Text(stringResource(R.string.cam_saving))
            LinearProgressIndicator(Modifier.widthIn(max = 432.dp).fillMaxWidth().padding(vertical = 12.dp), Color.White, Color.White.copy(alpha = .25f))
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(making::retake, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_retake), color = Color.White) }
            Button({ making.keep(kept.map(all::get)) }, Modifier.heightIn(min = 48.dp), kept.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(disabledContainerColor = Color.White.copy(alpha = .2f), disabledContentColor = Color.White.copy(alpha = .6f))) {
                Text(pluralStringResource(R.plurals.cam_burst_save, kept.size, kept.size))
            }
        }
    }
}
