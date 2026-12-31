package net.maxeo.casadoc.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Un foglio dal basso con le voci una sotto l'altra, da scegliere una sola; [row] disegna la voce, [head] quello che sta prima di tutte. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ChoiceSheet(title: String, all: List<T>, chosen: T, onDismiss: () -> Unit, onChoose: (T) -> Unit, head: @Composable () -> Unit = {}, row: @Composable (T) -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        SheetTitle(title)
        head()
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup().navigationBarsPadding().padding(bottom = 16.dp)) {
            for (x in all) Row(
                Modifier.fillMaxWidth().selectable(x == chosen, role = Role.RadioButton) {
                    onDismiss()
                    if (x != chosen) onChoose(x)
                }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 6.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                RadioButton(x == chosen, null)
                Column(Modifier.weight(1f)) { row(x) }
            }
        }
    }

/** Una scelta con tante voci: la riga dice quella di adesso, e toccandola si apre l'elenco. */
@Composable
internal fun <T> LongChoice(title: String, all: List<T>, chosen: T, label: @Composable (T) -> String, detail: String?, modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickRow(title, detail, label(chosen), modifier) { open = true }
    if (open) ChoiceSheet(title, all, chosen, { open = false }, onChoose) { Text(label(it), style = MaterialTheme.typography.bodyLarge) }
}

/** La riga di una scelta che si fa altrove: titolo, spiegazione, la scelta di adesso; [icon] se serve a riconoscerla. */
@Composable
internal fun PickRow(title: String, detail: String?, value: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) =
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Icon(Icons.Down, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
