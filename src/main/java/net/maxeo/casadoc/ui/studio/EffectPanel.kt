package net.maxeo.casadoc.ui.studio

import android.graphics.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.LookPictures
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ColorKey
import net.maxeo.casadoc.video.ColorTuning
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.EffectShapes
import net.maxeo.casadoc.video.PairPoint
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** In cima allo spazio degli effetti, al posto della barra dell'editor. */
@Composable
internal fun EffectBar(s: EditorSession, editing: EffectEditing) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = s.history.canUndo) { editing.undo() }
        IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = s.history.canRedo) { editing.redo() }
        Text(stringResource(R.string.studio_effects), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, textAlign = TextAlign.Center,
            // fra i pulsanti c'è poco posto: coi caratteri molto grandi il titolo cresce meno
            fontSize = 16.sp * minOf(1f, 1.3f / LocalDensity.current.fontScale), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Button({ editing.leave() }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text(stringResource(R.string.pair_done)) }
    }

private val COLORS = listOf(EffectKind.COLOR) + EffectKind.PRESETS
private val PICTURE = listOf(EffectKind.BLUR, EffectKind.SHARPEN, EffectKind.GLOW, EffectKind.VIGNETTE, EffectKind.MOSAIC, EffectKind.GRAIN, EffectKind.SPLIT)

/** Gli effetti fra cui scegliere, sul proprio fotogramma, e i cursori di quello scelto. */
@Composable
internal fun EffectPanel(s: EditorSession, editing: EffectEditing, sources: Sources, missing: Set<File>, aspect: Float, playing: Boolean) {
    val target = editing.target ?: return
    val project = s.project
    val index = Edits.clipAt(project, s.position)
    val clip = project.clips.getOrNull(index) ?: return
    val whole = clip.file !in missing && clip.second?.file !in missing
    val at = Edits.fileTime(project, index, s.position)
    val samples by produceState<Samples?>(null, clip.id, clip.file, clip.second, if (playing) null else at, whole, aspect) {
        if (playing || !whole) return@produceState
        // scorrendo non se ne legge uno per ogni istante
        if (value != null) delay(250)
        value = withContext(Dispatchers.IO) { runCatching { samples(sources, clip, at, aspect) }.onFailure { AppLog.error("CasadocStudio", LogEvent.TRIM, it) }.getOrNull() } ?: value
    }
    val keyed = clip.second != null
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(stringResource(R.string.studio_applies, "${clock(target.first)} – ${clock(target.last)}"), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Group(R.string.studio_fx_colors, COLORS, editing, samples)
        Group(R.string.studio_fx_picture, if (keyed) PICTURE + EffectKind.KEY else PICTURE, editing, samples)
        val kind = editing.current ?: return@Column
        val effect = editing.at(kind) ?: return@Column
        Settings(effect, editing, keyed && KeyedShot.index(clip, at) != null)
    }
}

/** Le miniature, per tipo; [background] è il colore da cui si comincia per toglierlo. */
private class Samples(val pictures: Map<EffectKind, ImageBitmap>, val background: Int?)

private const val SAMPLE = 256

private fun samples(sources: Sources, clip: Clip, at: Long, aspect: Float): Samples? {
    val picture = sources.aspect(clip.file) ?: aspect
    val frame = KeyedShot.frame(sources, clip, at, 0, picture, SAMPLE) ?: return null
    val kinds = COLORS + PICTURE
    // piene, così si riconoscono anche in piccolo
    val made = LookPictures.render(frame, kinds.map { listOf(Effect(it, 0, 1)) }, picture, at)
    val all = kinds.zip(made.map { it.asImageBitmap() }).toMap()
    val second = clip.second ?: return Samples(all, null)
    val top = KeyedShot.index(clip, at) ?: 1
    val shape = sources.aspect(if (top == 0) clip.file else second.file) ?: aspect
    val upper = KeyedShot.frame(sources, clip, at, top, picture, SAMPLE) ?: return Samples(all, null)
    val lower = KeyedShot.frame(sources, clip, at, 1 - top, picture, SAMPLE)
    val color = KeyedShot.background(upper, shape)
    val cut = LookPictures.render(upper, listOf(Effect(EffectKind.KEY, 0, 1, key = ColorKey(color ?: ColorKey.GREEN))), shape, at)
    val both = (lower ?: frame).copy(android.graphics.Bitmap.Config.ARGB_8888, true).also { Canvas(it).drawBitmap(cut, 0f, 0f, null) }
    return Samples(all + (EffectKind.KEY to both.asImageBitmap()), color)
}

@Composable
private fun Group(title: Int, kinds: List<EffectKind>, editing: EffectEditing, samples: Samples?) {
    Text(stringResource(title), Modifier.padding(start = 16.dp, top = 8.dp, bottom = 6.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        for (kind in kinds) Tile(kind, editing.at(kind) != null, editing.current == kind, samples?.pictures?.get(kind)) {
            editing.choose(kind, EffectShapes.first(kind).let { first -> samples?.background?.takeIf { kind == EffectKind.KEY }?.let { first.copy(key = ColorKey(it)) } ?: first })
        }
    }
}

@Composable
private fun Tile(kind: EffectKind, on: Boolean, current: Boolean, picture: ImageBitmap?, choose: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    val active = stringResource(R.string.studio_fx_on)
    val width = 92.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Surface(Modifier.width(width).fillMaxHeight().clip(shape).clickable(role = Role.Button, onClick = choose).semantics { if (on) stateDescription = active }, shape,
        if (on) colors.secondaryContainer else colors.surfaceContainerHigh, border = if (current && on) BorderStroke(2.dp, colors.onSurface) else null) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(56.dp).background(Color.Black)) {
                if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (kind == EffectKind.COLOR) Icon(StyleIcon, null, Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .5f), RoundedCornerShape(14.dp)).padding(4.dp).size(20.dp), Color.White)
                if (on) Icon(Icons.Check, null, Modifier.align(Alignment.TopEnd).padding(4.dp).background(colors.primary, RoundedCornerShape(10.dp)).padding(3.dp).size(14.dp), colors.onPrimary)
            }
            Text(stringResource(effectName(kind)), Modifier.padding(horizontal = 6.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium.copy(hyphens = Hyphens.Auto), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Settings(effect: Effect, editing: EffectEditing, framed: Boolean) =
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(stringResource(effectName(effect.kind)), Modifier.padding(horizontal = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        val finish = { editing.settle(commit = true) }
        if (effect.kind == EffectKind.COLOR) {
            val t = effect.tuning
            @Composable fun part(label: Int, value: Float, change: (Float) -> ColorTuning) =
                // vicino a zero ci si va del tutto: col dito non ci si riuscirebbe
                Setting(label, value, -1f..1f, { v -> editing.attempt(effect.copy(tuning = change(if (abs(v) < .04f) 0f else v))) }, finish)
            part(R.string.video_brightness, t.brightness) { t.copy(brightness = it) }
            part(R.string.retouch_contrast, t.contrast) { t.copy(contrast = it) }
            part(R.string.retouch_saturation, t.saturation) { t.copy(saturation = it) }
            part(R.string.retouch_warmth, t.warmth) { t.copy(warmth = it) }
        }
        if (effect.kind == EffectKind.KEY) {
            val k = effect.key
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(Color(0xFF000000 or k.color.toLong()), RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)))
                Text(stringResource(if (framed) R.string.studio_fx_pick else R.string.studio_fx_key_where), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
            Setting(R.string.studio_fx_tolerance, k.tolerance, 0f..1f, { editing.attempt(effect.copy(key = k.copy(tolerance = it))) }, finish)
            Setting(R.string.studio_fx_softness, k.softness, 0f..1f, { editing.attempt(effect.copy(key = k.copy(softness = it))) }, finish)
            Setting(R.string.studio_fx_spill, k.spill, 0f..1f, { editing.attempt(effect.copy(key = k.copy(spill = it))) }, finish)
        }
        Setting(R.string.studio_fx_amount, effect.amount, 0f..1f, { editing.attempt(effect.copy(amount = it)) }, finish)
        SheetRow(Icons.Trash, stringResource(R.string.studio_fx_remove)) { editing.remove() }
    }

@Composable
private fun Setting(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit, finish: () -> Unit) {
    val name = stringResource(label)
    val percent = (value * 100).roundToInt().let { if (range.start < 0 && it > 0) "+$it" else "$it" }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(percent, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value, change, Modifier.fillMaxWidth().semantics {
            contentDescription = name
            stateDescription = percent
        }, valueRange = range, onValueChangeFinished = finish)
    }
}

/** Sul video, mentre si toglie un colore: si tocca quello che deve sparire. */
@Composable
internal fun KeyPicker(s: EditorSession, editing: EffectEditing, sources: Sources, aspect: Float) {
    val scope = rememberCoroutineScope()
    val hint = stringResource(R.string.studio_fx_pick)
    Box(Modifier.fillMaxSize().semantics { contentDescription = hint }.pointerInput(aspect) {
        detectTapGestures { tap ->
            val project = s.project
            val index = Edits.clipAt(project, s.position)
            val clip = project.clips.getOrNull(index) ?: return@detectTapGestures
            val at = Edits.fileTime(project, index, s.position)
            val point = PairPoint(tap.x / size.width, tap.y / size.height)
            scope.launch {
                val color = withContext(Dispatchers.IO) { KeyedShot.colorAt(sources, clip, at, aspect, point) } ?: return@launch
                val effect = editing.at(EffectKind.KEY) ?: return@launch
                editing.attempt(effect.copy(key = effect.key.copy(color = color)))
                editing.settle(commit = true)
            }
        }
    })
}
