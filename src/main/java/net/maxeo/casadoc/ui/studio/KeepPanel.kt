package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.photoedit.PartSlider
import net.maxeo.casadoc.video.Keep

/** Quello che «Tieni» ha di suo nello spazio delle zone: quanto sfuma il bordo e, su A, la proposta di portare il pezzo sopra gli altri. */
@Composable
internal fun KeepRows(editing: ZoneEditing, playing: Boolean, lift: (String) -> Unit) {
    editing.alone?.let { id -> SheetRow(Icons.Up, stringResource(R.string.keep_lift), stringResource(R.string.keep_alone)) { lift(id) } }
    PartSlider(stringResource(R.string.keep_soft), editing.soft, { editing.settle(commit = true) }, 0f, Keep.SOFT, editing::soften)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.Center) {
        for ((icon, name, by) in listOf(Triple(Icons.Minus, R.string.keep_sharper, -STEP), Triple(Icons.Add, R.string.keep_softer, STEP)))
            IconAction(icon, stringResource(name), enabled = !playing) {
                editing.soften(editing.soft + by)
                editing.settle(commit = true)
            }
    }
}

/** Di quanto cambia il bordo a ogni tocco dei pulsanti. */
private const val STEP = .05f

internal val KeepIcon = Icons.stroke("Keep", "M20 12a8 6 0 1 1-16 0 8 6 0 1 1 16 0M2 5V3h2M20 3h2v2M22 19v2h-2M4 21H2v-2")
