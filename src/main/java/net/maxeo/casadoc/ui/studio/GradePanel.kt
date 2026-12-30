package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.photoedit.ADJUSTMENTS
import net.maxeo.casadoc.ui.photoedit.AdjustControls
import net.maxeo.casadoc.ui.photoedit.PartSlider
import net.maxeo.casadoc.ui.photoedit.counts
import net.maxeo.casadoc.ui.photoedit.kindOf
import net.maxeo.casadoc.ui.photoedit.label
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.Graded

/** Le regolazioni dell'editor di foto che un video può avere. */
private val KINDS = ADJUSTMENTS.filter { Grade.takes(it.start) }

/** Quella che c'è, o una nuova senza niente dentro. */
private fun grade(editing: EffectEditing) = editing.at(EffectKind.GRADE) ?: Effect(EffectKind.GRADE, 0, 0)

/** [a] al posto di quella del suo tipo, o in fondo: l'ordine è quello in cui si sono aggiunte. */
private fun Effect.with(a: Adjustment, strength: Float? = null): Effect {
    val at = grade.indexOfFirst { it.adjustment::class == a::class }
    val item = Graded(a, strength ?: grade.getOrNull(at)?.strength ?: 1f)
    return copy(grade = if (at < 0) grade + item else grade.toMutableList().also { it[at] = item })
}

/** Sotto «Colore»: i filtri, provati sul fotogramma, e le regolazioni. */
@Composable
internal fun GradeChoices(editing: EffectEditing, samples: Samples?) {
    val here = editing.at(EffectKind.GRADE)?.grade.orEmpty()
    val open = editing.current == EffectKind.GRADE
    val shown = shownItem(editing, here)
    fun pick(a: Adjustment) {
        editing.picked = a.javaClass
        editing.change(grade(editing).with(a))
    }
    Subtitle(R.string.photoedit_filters)
    Tiles {
        for (mood in Mood.entries) {
            val on = here.any { (it.adjustment as? Filter)?.mood == mood }
            PictureTile(stringResource(mood.label), on, open && on && shown is Filter, samples?.moods?.get(mood)) { pick(Filter(mood)) }
        }
    }
    Subtitle(R.string.photoedit_adjust)
    Tiles {
        for (kind in KINDS) {
            val there = here.firstOrNull { it.adjustment::class == kind.start::class }?.adjustment
            PictureTile(stringResource(kind.label), there != null, open && there != null && shown?.javaClass == there.javaClass, samples?.frame?.asImageBitmap(), kind.icon) {
                // quella che c'è si riapre com'è, non si azzera
                pick(there ?: kind.start)
            }
        }
    }
}

private fun shownItem(editing: EffectEditing, all: List<Graded>) = (all.firstOrNull { it.adjustment.javaClass == editing.picked } ?: all.firstOrNull())?.adjustment

/** Sotto «Stili»: i disegni che il video non aveva. */
@Composable
internal fun StyleChoices(editing: EffectEditing, samples: Samples?) {
    Text(stringResource(R.string.studio_fx_styles), Modifier.padding(start = 16.dp, top = 8.dp, bottom = 6.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Tiles {
        val here = editing.at(EffectKind.STYLE)
        for (trick in EffectKind.STYLES) {
            val on = here?.style == trick
            PictureTile(stringResource(trick.label), on, editing.current == EffectKind.STYLE && on, samples?.styles?.get(trick)) {
                // intensità e dimensione restano quelle che c'erano
                editing.change((editing.at(EffectKind.STYLE) ?: Effect(EffectKind.STYLE, 0, 0)).copy(style = trick))
            }
        }
    }
}

@Composable
private fun Subtitle(title: Int) = Text(stringResource(title), Modifier.padding(start = 16.dp, top = 8.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Tiles(content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) { content() }

/** I cursori della regolazione scelta, gli stessi dell'editor di foto, e la sua intensità. */
@Composable
internal fun GradeSettings(effect: Effect, editing: EffectEditing, samples: Samples?) {
    val here = remember { BringIntoViewRequester() }
    LaunchedEffect(editing.reveal) {
        if (!editing.reveal) return@LaunchedEffect
        // un fotogramma perché ci sia dove scorrere
        withFrameNanos { }
        here.bringIntoView()
        editing.reveal = false
    }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).bringIntoViewRequester(here)) { GradeItem(effect, editing, samples) }
}

@Composable
private fun GradeItem(effect: Effect, editing: EffectEditing, samples: Samples?) {
    val a = shownItem(editing, effect.grade) ?: return
    val item = effect.grade.first { it.adjustment === a }
    Text(stringResource(if (a is Filter) a.mood.label else kindOf(a).label), Modifier.padding(horizontal = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    // durante un gesto [effect] è la prova in corso: si riparte sempre da quella
    val live = { x: Adjustment -> editing.attempt((editing.at(EffectKind.GRADE) ?: effect).with(x)) }
    val step = { x: Adjustment -> editing.change((editing.at(EffectKind.GRADE) ?: effect).with(x)) }
    val done = { editing.settle(commit = true) }
    key(a.javaClass) {
        if (a !is Filter) AdjustControls(a, { histogram(samples, effect.grade.takeWhile { it !== item }) }, 320.dp, live, step, done)
        PartSlider(stringResource(R.string.photoedit_strength), item.strength, done, 0f, 1f) { v -> editing.attempt((editing.at(EffectKind.GRADE) ?: effect).with(a, v)) }
    }
    SheetRow(Icons.Trash, stringResource(R.string.studio_fx_remove)) {
        val rest = effect.grade.filter { it !== item }
        editing.picked = null
        if (rest.isEmpty()) editing.remove() else editing.change(effect.copy(grade = rest))
    }
}

/** L'istogramma del fotogramma com'è dopo [before], le regolazioni che vengono prima di quella aperta. */
@Composable
private fun histogram(samples: Samples?, before: List<Graded>): List<IntArray>? = produceState<List<IntArray>?>(null, samples?.frame, before) {
    val frame = samples?.frame ?: return@produceState
    value = withContext(Dispatchers.Default) {
        runCatching {
            val pixels = IntArray(frame.width * frame.height).also { frame.getPixels(it, 0, frame.width, 0, 0, frame.width, frame.height) }
            val apply = Grade.chain(before)
            val v = FloatArray(3)
            for ((i, p) in pixels.withIndex()) {
                for (c in 0..2) v[c] = (p shr 16 - c * 8 and 255) / 255f
                apply(v)
                pixels[i] = (p and -0x1000000) or ((v[0] * 255 + .5f).toInt() shl 16) or ((v[1] * 255 + .5f).toInt() shl 8) or (v[2] * 255 + .5f).toInt()
            }
            counts(pixels)
        }.getOrNull()
    }
}.value
