package net.maxeo.casadoc.ui.photoedit

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.ui.Icons

internal val FilterIcon = Icons.stroke("Filters", "M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12.500 15.500a5 5 0 1 0 5-5M6.500 10.500a5 5 0 1 0 5 5")
internal val StyleIcon = Icons.stroke("Effects", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 16v4M17 18h4M5 4v3M3.500 5.500h3")

internal val Mood.label get() = when (this) {
    Mood.VIVID -> R.string.photoedit_mood_vivid
    Mood.WARM -> R.string.photoedit_mood_warm
    Mood.COLD -> R.string.photoedit_mood_cold
    Mood.GOLDEN -> R.string.photoedit_mood_golden
    Mood.PASTEL -> R.string.photoedit_mood_pastel
    Mood.FADED -> R.string.photoedit_mood_faded
    Mood.VINTAGE -> R.string.photoedit_mood_vintage
    Mood.CINEMA -> R.string.photoedit_mood_cinema
    Mood.DRAMA -> R.string.photoedit_mood_drama
    Mood.NIGHT -> R.string.photoedit_mood_night
    Mood.SEPIA -> R.string.photoedit_tint_sepia
    Mood.MONO -> R.string.photoedit_mood_mono
    Mood.NOIR -> R.string.photoedit_mood_noir
    Mood.SILVER -> R.string.photoedit_mood_silver
}

internal val Trick.label get() = when (this) {
    Trick.GLOW -> R.string.photoedit_trick_glow
    Trick.PIXELS -> R.string.photoedit_trick_pixels
    Trick.MOSAIC -> R.string.photoedit_trick_mosaic
    Trick.SPLIT -> R.string.photoedit_trick_split
    Trick.DOTS -> R.string.photoedit_trick_dots
    Trick.SKETCH -> R.string.photoedit_trick_sketch
    Trick.POSTER -> R.string.photoedit_trick_poster
}

/** I filtri e gli effetti, provati sulla foto che si sta modificando. */
@Composable
internal fun FilterPanel(session: PhotoSession) {
    var effects by rememberSaveable { mutableStateOf(session.layer?.adjustment is Style) }
    Chips(listOf(false, true), effects, { stringResource(if (it) R.string.photoedit_effects else R.string.photoedit_filters) }) { effects = it }
    Hint(stringResource(if (effects) R.string.photoedit_effects_detail else R.string.photoedit_filters_detail))
    fun mine(l: Layer) = if (effects) l.adjustment is Style else l.adjustment is Filter
    val p = session.project
    val now = session.layer?.takeIf(::mine) ?: p.layers.lastOrNull(::mine)
    val offered: List<Adjustment> = if (effects) Trick.entries.map { Style(it) } else Mood.entries.map { Filter(it) }
    // le prove si fanno su quello che c'è sotto, e non cambiano mentre se ne prova una
    val under = p.copy(selection = null, layers = p.layers.takeWhile { it.id != now?.id })
    val samples = produceState<Map<Adjustment?, Bitmap>>(emptyMap(), under, effects) {
        value = emptyMap()
        withContext(Dispatchers.Default) {
            runCatching {
                Painter(session.store).use { painter ->
                    for (a in listOf(null) + offered) {
                        ensureActive()
                        val b = painter.small(under.copy(layers = under.layers + listOfNotNull(a?.let { Layer("sample", "", Adjust(it)) })), 180)
                        value = value + (a to b)
                    }
                }
            }
        }
    }.value
    fun name(a: Adjustment) = if (a is Style) a.kind.label else (a as Filter).mood.label
    fun same(a: Adjustment) = now?.adjustment.let { x -> if (x is Style) a is Style && x.kind == a.kind else x == a }
    fun choose(a: Adjustment?) = when {
        a == null -> if (now != null) session.step(Edits.remove(p, now.id)) else Unit
        now != null -> {
            session.selected = now.id
            // restano quanto si vede e la grandezza scelte
            session.update(now.id) { it.copy(name = tr(name(a)), visible = true, content = Adjust(if (a is Style) (now.adjustment as Style).copy(kind = a.kind) else a)) }
        }
        else -> {
            val l = Layer(Edits.newId(), tr(name(a)), Adjust(a), mask = p.selection)
            session.step(Edits.add(p, l, p.layers.last().id))
            session.selected = l.id
        }
    }
    SampleRow {
        Sample(samples[null], stringResource(R.string.photoedit_filter_none), now == null) { choose(null) }
        for (a in offered) Sample(samples[a], stringResource(name(a)), same(a)) { choose(a) }
    }
    if (now == null) return
    val a = now.adjustment
    if (a is Style) {
        PartSlider(stringResource(R.string.photoedit_amount), a.amount, session::settle, 0f, 1f) { session.adjust(now.id, true, a.copy(amount = it)) }
        PartSlider(stringResource(R.string.photoedit_effect_size), a.size, session::settle, 0f, 0.3f) { session.adjust(now.id, true, a.copy(size = it)) }
    } else PartSlider(stringResource(R.string.photoedit_strength), now.opacity, session::settle, 0f, 1f) { v -> session.update(now.id, live = true) { it.copy(opacity = v) } }
}

@Composable
internal fun SampleRow(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 12.dp, vertical = 4.dp), Arrangement.spacedBy(4.dp)) { content() }

/** Una prova col suo nome. */
@Composable
internal fun Sample(image: Bitmap?, name: String, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.clip(MaterialTheme.shapes.small).selectable(on, role = Role.RadioButton, onClick = onClick).padding(4.dp).widthIn(max = 84.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
) {
    Box(Modifier.size(76.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).border(if (on) 3.dp else 0.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, MaterialTheme.shapes.small)) {
        if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    Text(name, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, maxLines = 2)
}
