package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.swapFilter
import net.maxeo.casadoc.photoedit.PhotoCommands.remove
import net.maxeo.casadoc.photoedit.PhotoCommands.opacity
import net.maxeo.casadoc.photoedit.PhotoCommands.adjust
import net.maxeo.casadoc.photoedit.PhotoCommands.addAdjustment
import net.maxeo.casadoc.photoedit.PhotoCommands.VALUE
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYERS
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.ADJUSTMENT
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
import net.maxeo.casadoc.photoedit.label
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.ui.Icons

internal val FilterIcon = Icons.stroke("Filters", "M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M12.500 15.500a5 5 0 1 0 5-5M6.500 10.500a5 5 0 1 0 5 5")
internal val StyleIcon = Icons.stroke("Effects", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 16v4M17 18h4M5 4v3M3.500 5.500h3")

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
    fun choose(a: Adjustment?): Any? = when {
        a == null -> if (now != null) session.run(remove(LAYERS of listOf(now.id))) else Unit
        now != null -> {
            session.selected = now.id
            // restano quanto si vede e la grandezza scelte
            session.run(swapFilter(LAYER of now.id, ADJUSTMENT of a))
        }
        else -> session.run(addAdjustment(ADJUSTMENT of a))
    }
    SampleRow {
        Sample(samples[null], stringResource(R.string.photoedit_filter_none), now == null) { choose(null) }
        for (a in offered) Sample(samples[a], stringResource(name(a)), same(a)) { choose(a) }
    }
    if (now == null) return
    val a = now.adjustment
    if (a is Style) {
        PartSlider(stringResource(R.string.photoedit_amount), a.amount, session::settle, 0f, 1f) { session.run(adjust(LAYER of now.id, ADJUSTMENT of a.copy(amount = it)), live = true) }
        PartSlider(stringResource(R.string.photoedit_effect_size), a.size, session::settle, 0f, 0.3f) { session.run(adjust(LAYER of now.id, ADJUSTMENT of a.copy(size = it)), live = true) }
    } else PartSlider(stringResource(R.string.photoedit_strength), now.opacity, session::settle, 0f, 1f) { v -> session.run(opacity(LAYER of now.id, VALUE of v), live = true) }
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
