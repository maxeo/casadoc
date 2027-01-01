package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.cutoutMiddle
import net.maxeo.casadoc.photoedit.PhotoCommands.cutout
import net.maxeo.casadoc.photoedit.PhotoCommands.backdropNone
import net.maxeo.casadoc.photoedit.PhotoCommands.backdropColor
import net.maxeo.casadoc.photoedit.PhotoCommands.backdropBlur
import net.maxeo.casadoc.photoedit.PhotoCommands.adjust
import net.maxeo.casadoc.photoedit.PhotoCommands.RADIUS
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.KEEP
import net.maxeo.casadoc.photoedit.PhotoCommands.COLOR
import net.maxeo.casadoc.photoedit.PhotoCommands.AT
import net.maxeo.casadoc.photoedit.PhotoCommands.ADJUSTMENT
import net.maxeo.casadoc.l10n.UiText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Cutouts
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.photoedit.Blur
import net.maxeo.casadoc.photoedit.Cutting
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.sizeText

/** Un soggetto dentro una cornice tratteggiata. */
internal val CutoutIcon = Icons.stroke("Cutout", "M4 8V5q0-1 1-1h3M16 4h3q1 0 1 1v3M4 16v3q0 1 1 1h2M20 16v3q0 1-1 1h-2M14.800 9.500a2.800 2.800 0 1 1-5.600 0 2.800 2.800 0 1 1 5.600 0M7.500 20q0-5 4.500-5t4.500 5")

/** «Scontorna»: si tocca il soggetto, poi si sceglie che cosa metterci dietro. La prima volta si chiede di scaricare il modello. */
@Composable
internal fun CutoutPanel(model: AppViewModel, session: PhotoSession) {
    val cutouts = model.cutouts
    DisposableEffect(Unit) {
        cutouts.watch(true)
        onDispose { cutouts.watch(false) }
    }
    if (!cutouts.present) return Missing(model, cutouts)
    val p = session.project
    val l = Cutting.target(p, session.selected)
    val cut = l?.mask != null
    val hand = session.hand
    Hint(stringResource(if (cut) R.string.cutout_more else R.string.cutout_tap))
    if (cut) Chips(listOf(true, false), hand.keeping, { stringResource(if (it) R.string.cutout_keep else R.string.cutout_remove) }) { hand.keeping = it }
    ChipRow {
        // senza vedere la foto, o senza poterla toccare, si parte da quello che sta in mezzo
        if (!cut) OutlinedButton({ if (l != null) session.run(cutoutMiddle(LAYER of l.id)) else model.say(UiText(R.string.photoedit_choose_picture)) }, Modifier.heightIn(min = 48.dp), enabled = session.waiting.isEmpty()) {
            Icon(CutoutIcon, null)
            Text(stringResource(R.string.cutout_center), Modifier.padding(start = 8.dp))
        } else OutlinedButton({
            session.selected = l?.id
            session.tool = PhotoTool.MASK
        }, Modifier.heightIn(min = 48.dp)) {
            Icon(BrushIcon, null)
            Text(stringResource(R.string.cutout_correct), Modifier.padding(start = 8.dp))
        }
    }
    if (l == null || !cut) return
    val pick = rememberFilePicker(PickKind.PHOTOS, multiple = false, limit = 1) { it.firstOrNull()?.let { uri -> model.photoEditor.behind(l.id, uri) } }
    val back = Cutting.behind(p, l.id)
    val kind = Cutting.kind(back)
    Part(stringResource(R.string.cutout_backdrop))
    Chips(Cutting.Behind.entries, kind, {
        stringResource(when (it) {
            Cutting.Behind.NOTHING -> R.string.cutout_transparent
            Cutting.Behind.COLOR -> R.string.photoedit_color
            Cutting.Behind.PHOTO -> R.string.cutout_photo
            Cutting.Behind.BLUR -> R.string.cutout_blurred
        })
    }) {
        if (session.waiting.isEmpty()) when (it) {
            Cutting.Behind.NOTHING -> if (back != null) session.run(backdropNone(LAYER of l.id))
            Cutting.Behind.COLOR -> if (kind != it) session.run(backdropColor(LAYER of l.id, COLOR of 0xffffff))
            Cutting.Behind.PHOTO -> pick()
            Cutting.Behind.BLUR -> if (kind != it) session.run(backdropBlur(LAYER of l.id))
        }
    }
    if (kind == Cutting.Behind.COLOR) ColorRow(stringResource(R.string.photoedit_color), session, Cutting.colorOf(back)) { c -> if (c != null) session.run(backdropColor(LAYER of l.id, COLOR of c)) }
    val soft = if (kind == Cutting.Behind.BLUR) Cutting.soft(p, l.id) else null
    (soft?.adjustment as? Blur)?.let { b -> PartSlider(stringResource(R.string.cutout_blur_amount), b.radius, session::settle, 0f, Cutting.BLUR) { session.run(adjust(LAYER of soft.id, ADJUSTMENT of Blur(it)), live = true) } }
}

/** Il modello non c'è ancora: si dice quanto pesa e si chiede, poi si vede a che punto è. */
@Composable
private fun Missing(model: AppViewModel, cutouts: Cutouts) {
    // la domanda arriva da sola la prima volta; a dire di no resta il pulsante
    var asking by rememberSaveable { mutableStateOf(!cutouts.running && cutouts.failure == null) }
    val job by model.app.files.state.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        val failure = cutouts.failure
        if (cutouts.running) job?.let { Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium) { JobCard(it, model.app.files::cancel, Modifier) } }
        else {
            Text(failure?.toString() ?: stringResource(R.string.cutout_ask_text, sizeText(cutouts.weight)), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge, color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Button({ if (failure != null) cutouts.download() else asking = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(if (failure != null) R.string.common_retry else R.string.cutout_download)) }
        }
    }
    if (asking) AlertDialog({ asking = false }, title = { Text(stringResource(R.string.cutout_ask_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }, text = {
        val metered = remember { cutouts.metered }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (cutouts.damaged) Text(stringResource(R.string.cutout_damaged), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.cutout_ask_text, sizeText(cutouts.weight)), style = MaterialTheme.typography.bodyLarge)
            if (metered) Text(stringResource(R.string.cutout_ask_metered), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton({
            asking = false
            cutouts.download()
        }) { Text(stringResource(R.string.cutout_download)) }
    }, dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cutout_later)) } })
}

/** Un tocco sceglie la cosa che c'è sotto il dito; trascinando si sposta la vista. */
internal class CutoutTouch(private val cutouts: Cutouts, private val session: PhotoSession, private val looking: Looking, private val dp: Float, private val refused: (Int) -> Unit) : Touching {
    override val taps get() = true
    override val holds get() = true
    private var from = Offset.Zero
    private var last = Offset.Zero

    override fun start(at: Offset): Boolean {
        from = at
        last = Offset.Zero
        return cutouts.present
    }

    override fun move(at: Offset, by: Offset) {
        looking.zoom(session.project, 1f, at, by - last)
        last = by
    }

    override fun end(moved: Boolean) {
        if (moved || session.waiting.isNotEmpty()) return
        val p = session.project
        val at = looking.point(p, from).let { Spot(it.x.toDouble(), it.y.toDouble()) }
        if (!cutouts.present || at.x !in 0.0..p.width.toDouble() || at.y !in 0.0..p.height.toDouble()) return
        val l = Cutting.target(p, session.selected) ?: return refused(R.string.photoedit_choose_picture)
        session.run(cutout(LAYER of l.id, AT of at, KEEP of session.hand.keeping, RADIUS of 14 * dp / looking.of(p).zoom))
    }

    override fun cancel() = Unit
}
