package net.maxeo.casadoc.ui.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.camera.Speed
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.ChoiceSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.CameraTool
import net.maxeo.casadoc.camera.Steady
import net.maxeo.casadoc.ui.Icons

/** «Altro», e le scelte con più voci che si aprono da lì. */
@Composable
internal fun CameraToolsSheet(c: CameraController, guide: () -> Unit, dismiss: () -> Unit) {
    var pick by remember { mutableStateOf<CameraTool?>(null) }
    when (pick) {
        CameraTool.MODE -> ChoiceSheet(stringResource(R.string.cam_mode), c.photoModes, c.mode, dismiss, c::choose) {
            Text(stringResource(it.label), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(it.detail), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        CameraTool.SPEED -> ChoiceSheet(stringResource(R.string.cam_speed), c.speeds, c.speed, dismiss, c::choose) {
            Text(c.name(it), style = MaterialTheme.typography.bodyLarge)
            val detail = when (it) {
                Speed.Normal -> return@ChoiceSheet
                is Speed.Slow -> stringResource(R.string.cam_slow_detail, it.fps)
                is Speed.Fast -> stringResource(R.string.cam_fast_detail, Formats.decimal(it.everyMs / 1000.0))
            }
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        else -> ToolsGrid(c, guide, dismiss) { tool ->
            when (tool) {
                CameraTool.MODE, CameraTool.SPEED -> pick = tool
                CameraTool.MANUAL -> {
                    c.manualOpen = true
                    dismiss()
                }
                else -> c.use(tool)
            }
        }
    }
}

/** I comandi che non servono ogni giorno, ognuno con com'è adesso e che cosa fa. Un tocco passa alla scelta dopo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsGrid(c: CameraController, guide: () -> Unit, dismiss: () -> Unit, use: (CameraTool) -> Unit) = ModalBottomSheet(
    dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.common_more), Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (!c.recording) TextButton({ dismiss(); guide() }, Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Info, null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.guides_how))
            }
        }
        BoxWithConstraints {
            val columns = (maxWidth / (160.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in c.tools.chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                    for (tool in row) ToolCard(c, tool, Modifier.weight(1f).fillMaxHeight()) { use(tool) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(c: CameraController, tool: CameraTool, modifier: Modifier, use: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val name = stringResource(tool.label)
    val state = c.state(tool)
    val detail = if (tool == CameraTool.FULL) stringResource(tool.detail, Formats.number(c.megapixels.toDouble(), 0)) else stringResource(tool.detail)
    val on = when (tool) {
        CameraTool.GRID -> c.grid
        CameraTool.LEVEL -> c.level
        CameraTool.MIRROR -> c.mirror
        CameraTool.STEADY -> c.steadyNow != Steady.OFF
        else -> tool in c.marks
    }
    val enabled = c.free && c.changeable(tool)
    Column(
        modifier.clip(shape).background(if (on) colors.secondaryContainer else colors.surfaceContainerHigh)
            .then(if (on) Modifier.border(2.dp, colors.primary, shape) else Modifier)
            .clickable(enabled, role = Role.Button) { use() }.clearAndSetSemantics {
                contentDescription = "$name. $detail"
                stateDescription = state
                role = Role.Button
                if (!enabled) disabled()
                onClick { use(); true }
            }.padding(12.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Icon(tool.icon, null, Modifier.size(24.dp), if (on) colors.primary else colors.onSurfaceVariant)
        Text(name, style = MaterialTheme.typography.titleSmall)
        Text(state, color = colors.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
