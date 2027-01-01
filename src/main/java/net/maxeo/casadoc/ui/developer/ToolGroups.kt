package net.maxeo.casadoc.ui.developer

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.developer.Trials
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.settings.flashing

/** I gruppi di strumenti, in cima alle opzioni sviluppatore. */
@Composable
internal fun Reserved.ToolGroups(model: AppViewModel, flash: DeveloperItem?, onFlashed: () -> Unit, open: (DeveloperItem) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<DeveloperItem?>(null) }
    fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    for (group in DeveloperGroup.entries) {
        SectionTitle(stringResource(group.title), Modifier.padding(top = 8.dp))
        Panel(Modifier.fillMaxWidth()) {
            Column {
                group.items.forEachIndexed { i, item ->
                    if (i > 0) SettingsDivider()
                    val mark = if (item == flash) flashing(onFlashed) else Modifier
                    val tool = item.tool
                    if (tool != null) Toggle(stringResource(item.title), stringResource(item.detail), tool in DeveloperTools.active, mark) { on ->
                        // da accendere chiede conferma: apre il contenuto delle pagine a chi è collegato
                        if (on && item == DeveloperItem.WEB_INSPECTION) asking = item else DeveloperTools.set(tool, on)
                    } else ToolRow(item, mark) {
                        when {
                            item.opens -> open(item)
                            item == DeveloperItem.HINTS -> {
                                model.app.settings.introAgain()
                                model.templates.guideAgain()
                                say(R.string.dev_hints_done)
                            }
                            else -> asking = item
                        }
                    }
                }
            }
        }
    }
    fun stop(how: () -> Unit) {
        scope.launch { if (Trials.settle(model)) how() else say(R.string.dev_busy) }
    }
    when (val item = asking) {
        DeveloperItem.WEB_INSPECTION -> ConfirmDialog(stringResource(item.title), stringResource(R.string.dev_web_warning), stringResource(R.string.dev_turn_on), true, { asking = null }) { DeveloperTools.set(item.tool!!, true) }
        DeveloperItem.CRASH -> ConfirmDialog(stringResource(item.title), stringResource(R.string.dev_make_crash_confirm), stringResource(R.string.dev_make_crash_do), true, { asking = null }) { stop(Trials::crash) }
        DeveloperItem.FREEZE -> ConfirmDialog(stringResource(item.title), stringResource(R.string.dev_freeze_confirm), stringResource(R.string.dev_freeze_do), true, { asking = null }) { stop(Trials::freeze) }
        else -> {}
    }
}

@Composable
private fun Reserved.ToolRow(item: DeveloperItem, modifier: Modifier, onClick: () -> Unit) =
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(item.title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(item.detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.opens) Icon(Icons.Right, null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
    }

/** La pagina di uno strumento che ne ha una. */
@Composable
internal fun Reserved.ToolPage(item: DeveloperItem, model: AppViewModel, close: () -> Unit) = when (item) {
    DeveloperItem.CODECS -> CodecsPage(close)
    DeveloperItem.INSPECT -> InspectPage(close)
    else -> SpacePage(model, close)
}
