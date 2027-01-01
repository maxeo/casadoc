package net.maxeo.casadoc.ui.camera

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.SavedTake
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.VideoPlayer
import net.maxeo.casadoc.ui.window.AlertDialog
import java.io.File

/** Si toglie trascinandola di lato; con TalkBack, dal menu delle azioni. */
@Composable
internal fun TakeCard(take: SavedTake, close: () -> Unit, play: () -> Unit, edit: () -> Unit, reveal: () -> Unit) = key(take) {
    val swipe = rememberSwipeToDismissBoxState()
    val done by rememberUpdatedState(close)
    LaunchedEffect(swipe) { snapshotFlow { swipe.currentValue }.first { it != SwipeToDismissBoxValue.Settled }; done() }
    SwipeToDismissBox(swipe, {}, Modifier.semantics { dismiss { done(); true } }) { TakeContent(take, play, edit, reveal) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TakeContent(take: SavedTake, play: () -> Unit, edit: () -> Unit, reveal: () -> Unit) {
    val directory = take.file.parentFile?.let { "${it.parentFile?.name}/${it.name}" }.orEmpty()
    Surface(Modifier.widthIn(max = 510.dp).fillMaxWidth().padding(4.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CaptureThumbnail(take.file, 160, Modifier.size(64.dp, 52.dp))
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(R.string.cam_take_saved), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    Text(longClock(take.clips.sumOf { it.length } / 1_000_000.0), style = MaterialTheme.typography.labelMedium)
                    Text(if (take.videos == 1) stringResource(R.string.cam_take_location, directory, take.project.name)
                        else stringResource(R.string.cam_take_location_more, directory, take.project.name, take.videos), style = MaterialTheme.typography.bodySmall)
                    take.reason?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(play, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_watch)) }
                TextButton(edit, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_edit_action)) }
                TextButton(reveal, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_reveal)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExportedVideo(file: File, close: () -> Unit, play: () -> Unit, reveal: () -> Unit) {
    val directory = file.parentFile?.let { "${it.parentFile?.name}/${it.name}" }.orEmpty()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.cam_exported_to, directory), Modifier.semantics { heading() }) },
        text = { Text(file.name) },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                TextButton(close, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_close)) }
                TextButton(play, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_watch)) }
                TextButton(reveal, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_reveal)) }
            }
        },
    )
}

@Composable
internal fun SavedVideoPlayer(file: File, close: () -> Unit) {
    BackHandler(onBack = close)
    LightSystemIcons()
    var bars by rememberSaveable(file.path) { mutableStateOf(true) }
    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Box {
            VideoPlayer(file.content(), file.name, true, bars, { bars = it })
            if (bars) IconAction(Icons.Back, stringResource(R.string.common_back),
                Modifier.align(Alignment.TopStart).statusBarsPadding(), tint = Color.White, onClick = close)
        }
    }
}
