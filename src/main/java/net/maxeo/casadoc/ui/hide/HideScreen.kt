package net.maxeo.casadoc.ui.hide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.DrawnBox
import net.maxeo.casadoc.Hiding
import net.maxeo.casadoc.HidingPhoto
import net.maxeo.casadoc.R
import net.maxeo.casadoc.hide.CoverStyle
import net.maxeo.casadoc.hide.DataKind
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.photoedit.Chips
import net.maxeo.casadoc.ui.photoedit.Hint
import net.maxeo.casadoc.ui.photoedit.Looking
import net.maxeo.casadoc.ui.retouch.LeaveDialog
import net.maxeo.casadoc.ui.retouch.RetouchTop
import net.maxeo.casadoc.ui.retouch.SavingDialog

internal val HideIcon = Icons.stroke("Hide", "M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M7 10h10v4H7z")

/** «Nascondi i dati» fra le parti del ritocco. */
@Composable
internal fun HideChip(enabled: Boolean, onClick: () -> Unit) =
    FilterChip(false, onClick, { Text(stringResource(R.string.hide_data)) }, Modifier.heightIn(min = 48.dp), enabled, leadingIcon = { Icon(HideIcon, null) })

/** I dati trovati in una foto, da coprire o lasciar vedere, e i riquadri fatti a mano. Sul nero e coi colori del tema scuro, come il ritocco. */
@Composable
internal fun HideScreen(model: AppViewModel, session: HidingPhoto) = CasadocTheme(dark = true) {
    val hiding = model.hiding
    var asking by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val looking = remember(session) { Looking() }
    val leave = { if (session.steps.canUndo) leaving = true else hiding.close() }
    LightSystemIcons()
    TopBackHandler(model) { if (!hiding.saving) leave() }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            RetouchTop(stringResource(R.string.hide_data), session.findings != null && session.zones.isNotEmpty() && !hiding.saving, leave, { asking = true }) {
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.steps.canUndo, onClick = session::undo)
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.steps.canRedo, onClick = session::redo)
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                if (maxWidth > maxHeight * 1.1f) Row(Modifier.fillMaxSize()) {
                    HideView(session, looking, Modifier.weight(1f).fillMaxHeight())
                    Panel(hiding, session, looking, Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    HideView(session, looking, Modifier.weight(1f).fillMaxWidth())
                    Panel(hiding, session, looking, Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.5f))
                }
            }
        }
    }
    if (asking) AlertDialog({ asking = false }, title = { Text(stringResource(R.string.retouch_save_title), style = MaterialTheme.typography.headlineSmall) }, text = {
        Text(stringResource(R.string.hide_save_text), Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge)
    }, confirmButton = {
        TextButton({ asking = false; hiding.save() }) { Text(stringResource(R.string.common_save)) }
    }, dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.common_cancel)) } })
    if (hiding.saving) SavingDialog(stringResource(R.string.retouch_saving_photo), null, stop = if (session.vault != null) hiding::stop else null)
    if (leaving) LeaveDialog({ leaving = false }) { hiding.close() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Panel(hiding: Hiding, session: HidingPhoto, looking: Looking, modifier: Modifier) = Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Status(hiding, session)
        val now = session.now
        Chips(CoverStyle.entries, now.style, { stringResource(it.label) }) { session.step(session.now.copy(style = it)) }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            for (f in session.found) {
                val on = f.id !in now.shown
                FilterChip(on, { session.toggle(f.id) }, { Text(name(f.kind, f.number, session.found.count { it.kind == f.kind })) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(if (on) Icons.EyeOff else Icons.Eye, null) })
            }
            now.drawn.forEachIndexed { i, d ->
                FilterChip(d.id == session.selected, { session.selected = d.id.takeIf { it != session.selected } }, { Text(name(DataKind.DRAWN, i + 1, now.drawn.size)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(Icons.Edit, null) })
            }
        }
        now.drawn.firstOrNull { it.id == session.selected }?.let { Handles(session, it) }
        Hint(stringResource(R.string.hide_hint))
        OutlinedButton({ session.add(looking.middle(session)) }, Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
            Icon(Icons.Add, null)
            Text(stringResource(R.string.hide_add), Modifier.padding(start = 8.dp))
        }
    }
}

/** Quanto si è trovato, o che cosa non si è riuscito a guardare: due cose diverse. Mai che sia tutto nascosto. */
@Composable
private fun Status(hiding: Hiding, session: HidingPhoto) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp)) {
    val f = session.findings
    if (f == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text(stringResource(R.string.hide_searching), style = MaterialTheme.typography.bodyLarge)
        }
        return@Column
    }
    if (session.found.isNotEmpty()) Text(stringResource(R.string.hide_found, session.found.size), style = MaterialTheme.typography.bodyLarge)
    else if (f.text && f.faces) Text(stringResource(R.string.hide_none), style = MaterialTheme.typography.bodyLarge)
    if (!f.text) Failed(R.string.hide_text_failed)
    if (!f.faces) Failed(R.string.hide_faces_failed)
    if (!f.text || !f.faces) TextButton({ hiding.look(session) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_retry)) }
}

@Composable
private fun Failed(text: Int) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error)
    Text(stringResource(text), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
}

/** Sposta e allarga coi pulsanti il riquadro scelto, per chi non riesce a disegnarlo giusto col dito. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Handles(session: HidingPhoto, d: DrawnBox) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
    val b = d.box
    // passi piccoli per un riquadro piccolo
    val step = (minOf(b.width, b.height) / 4).coerceAtLeast(1.0)
    fun move(x: Double, y: Double) = session.change(d.id, b.moved(x * step, y * step))
    fun grow(by: Double) = session.change(d.id, Box(b.left - by, b.top - by, b.right + by, b.bottom + by))
    IconAction(Icons.Left, stringResource(R.string.photoedit_move_left)) { move(-1.0, 0.0) }
    IconAction(Icons.Up, stringResource(R.string.photoedit_move_up)) { move(0.0, -1.0) }
    IconAction(Icons.Down, stringResource(R.string.photoedit_move_down)) { move(0.0, 1.0) }
    IconAction(Icons.Right, stringResource(R.string.photoedit_move_right)) { move(1.0, 0.0) }
    IconAction(Icons.Minus, stringResource(R.string.hide_smaller), enabled = minOf(b.width, b.height) > 4) { grow(-step / 2) }
    IconAction(Icons.Add, stringResource(R.string.hide_bigger)) { grow(step / 2) }
    IconAction(Icons.Trash, stringResource(R.string.hide_remove)) { session.remove(d.id) }
}

@Composable
private fun name(kind: DataKind, number: Int, count: Int): String {
    val word = stringResource(when (kind) {
        DataKind.PHONE -> R.string.hide_phone
        DataKind.EMAIL -> R.string.hide_email
        DataKind.IBAN -> R.string.hide_iban
        DataKind.CARD -> R.string.hide_card
        DataKind.TAX_CODE -> R.string.hide_tax_code
        DataKind.FACE -> R.string.hide_face
        DataKind.DRAWN -> R.string.hide_drawn
    })
    return if (count > 1) "$word $number" else word
}

private val CoverStyle.label get() = when (this) {
    CoverStyle.SOLID -> R.string.hide_solid
    CoverStyle.PIXELS -> R.string.hide_pixels
    CoverStyle.BLUR -> R.string.hide_blur
}
