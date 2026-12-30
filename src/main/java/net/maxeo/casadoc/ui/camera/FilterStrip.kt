package net.maxeo.casadoc.ui.camera

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.CameraFilter
import net.maxeo.casadoc.camera.ColorTable
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.ui.photoedit.label
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import kotlin.math.roundToInt

private val EffectKind.label get() = when (this) {
    EffectKind.GRAY -> R.string.cam_gray
    EffectKind.SEPIA -> R.string.books_paper_sepia
    EffectKind.BRIGHTER -> R.string.cam_brighter
    EffectKind.VIVID -> R.string.cam_vivid
    EffectKind.FILM -> R.string.cam_film
    EffectKind.BLUR -> R.string.cam_blur
    // con la fotocamera gli altri non ci sono
    else -> R.string.cam_none
}

internal fun CameraFilter?.label(fallback: Int) = this?.let { it.mood?.label ?: it.kind.label } ?: fallback

@Composable
internal fun filterName(filter: CameraFilter?, fallback: Int) = stringResource(filter.label(fallback))

/** Apre e chiude la striscia; sotto il nome c'è il filtro di adesso. */
@Composable
internal fun filterCommand(c: CameraController) = Command(Spark, stringResource(R.string.cam_effects), filterName(c.filter, R.string.cam_none), c.filter?.visible == true, c.free,
    onClick = c::toggleFilters)

/** L'immagine di partenza, piccola, e com'è con ogni filtro; gli effetti sono una matrice e li fa chi disegna. */
internal class FilterSamples(val frame: ImageBitmap, val moods: Map<Mood, ImageBitmap>)

/** Con i punti leggibili: una foto appena aperta può stare nella memoria della scheda grafica, e da lì non si leggono. */
internal fun Bitmap.readable(): Bitmap = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this

/** I cubi dei filtri per le immagini piccole: radi, perché lì non si vede, e fatti una volta. */
private class SmallTables {
    private val all by lazy {
        Mood.entries.associateWith { mood ->
            val top = SIDE - 1f
            ColorTable(IntArray(SIDE * SIDE * SIDE) { i ->
                val c = mood.apply(floatArrayOf(i % SIDE / top, i / SIDE % SIDE / top, i / SIDE / SIDE / top))
                ((c[0] * 255).roundToInt() shl 16) or ((c[1] * 255).roundToInt() shl 8) or (c[2] * 255).roundToInt()
            }, SIDE)
        }
    }

    fun samples(frame: Bitmap): FilterSamples {
        val (w, h) = frame.width to frame.height
        val pixels = IntArray(w * h).also { frame.getPixels(it, 0, w, 0, 0, w, h) }
        return FilterSamples(frame.asImageBitmap(), all.mapValues { (_, table) ->
            Bitmap.createBitmap(pixels.copyOf().also { table.apply(it) }, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        })
    }

    private companion object {
        const val SIDE = 17
    }
}

/** La striscia sull'immagine di adesso, rifatta poche volte al secondo finché si vede. */
@Composable
internal fun LiveStrip(c: CameraController, wide: Boolean, modifier: Modifier = Modifier, view: () -> Preview?) {
    val tables = remember { SmallTables() }
    val source by rememberUpdatedState(view)
    val owner = LocalLifecycleOwner.current
    val samples by produceState<FilterSamples?>(null, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                source()?.frame(FRAME)?.let { value = withContext(Dispatchers.Default) { tables.samples(it) } }
                delay(EVERY)
            }
        }
    }
    FilterStrip(c.filter, !c.photo, samples, c.free, wide, modifier, c::choose, c::strength)
}

/** La striscia su una foto già scattata. */
@Composable
internal fun StillStrip(filter: CameraFilter?, photo: Bitmap?, wide: Boolean, choose: (CameraFilter?) -> Unit) {
    val samples by produceState<FilterSamples?>(null, photo) {
        value = photo?.let { p ->
            withContext(Dispatchers.Default) {
                val whole = p.readable()
                val by = FRAME.toFloat() / minOf(whole.width, whole.height)
                SmallTables().samples(Bitmap.createScaledBitmap(whole, (whole.width * by).roundToInt().coerceAtLeast(1), (whole.height * by).roundToInt().coerceAtLeast(1), true))
            }
        }
    }
    FilterStrip(filter, false, samples, true, wide, Modifier, choose) { choose(filter?.copy(strength = it)) }
}

/** Prima gli effetti che c'erano già, poi i filtri dell'editor di foto: qualcuno si chiama uguale, e sta sotto il suo titolo. */
@Composable
private fun FilterStrip(
    chosen: CameraFilter?, video: Boolean, samples: FilterSamples?, enabled: Boolean, wide: Boolean, modifier: Modifier, choose: (CameraFilter?) -> Unit, strength: (Float) -> Unit,
) {
    val effects = remember(video) {
        EffectKind.CAMERA.filter { if (it == EffectKind.BLUR) video && Build.VERSION.SDK_INT >= 31 else video || it != EffectKind.FILM }.map { CameraFilter(it) }
    }
    val moods = remember { Mood.entries.map { CameraFilter(it) } }
    val all = remember(effects) { listOf<Any?>(null, R.string.cam_effects) + effects + R.string.photoedit_filters + moods }
    // aprendola si vede subito quello scelto, e se è fra i primi anche «Nessuno»
    val list = rememberLazyListState(all.indexOfFirst { it is CameraFilter && it.same(chosen) }.let { if (it > 3) it - 1 else 0 })
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val tiles: @Composable (Modifier) -> Unit = { m ->
        LazyRow(m.selectableGroup(), list, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Top) {
            items(all, { (it as? CameraFilter)?.encode() ?: it.toString() }) { item ->
                if (item is Int) Box(Modifier.width(60.dp * scale).heightIn(min = 64.dp).semantics(mergeDescendants = true) { heading() }, Alignment.Center) {
                    Fitted(stringResource(item), Color.White.copy(alpha = .8f), FontWeight.SemiBold)
                } else {
                    val filter = item as CameraFilter?
                    val on = if (filter == null) chosen == null else filter.same(chosen)
                    // cambiando filtro l'intensità resta quella scelta, come nell'editor di foto
                    Tile(filter, on, enabled, samples, Modifier.width(66.dp * scale)) { choose(filter?.copy(strength = chosen?.strength?.takeIf { it > 0 } ?: 1f)) }
                }
            }
        }
    }
    if (wide) Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        tiles(Modifier.weight(1f))
        if (chosen != null) Strength(chosen.strength, enabled, Modifier.width(180.dp), true, strength)
    } else Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        tiles(Modifier.fillMaxWidth())
        if (chosen != null) Strength(chosen.strength, enabled, Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 8.dp), false, strength)
    }
}

@Composable
private fun Tile(filter: CameraFilter?, on: Boolean, enabled: Boolean, samples: FilterSamples?, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.clip(RoundedCornerShape(12.dp)).selectable(on, enabled, Role.RadioButton, onClick = choose).padding(3.dp).alpha(if (enabled) 1f else .5f),
        Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(58.dp).clip(shape).background(Color.White.copy(alpha = .15f)).border(if (on) 3.dp else 1.dp, if (on) Glow else Color.White.copy(alpha = .35f), shape)) {
            val image = if (filter?.mood == null) samples?.frame else samples?.moods?.get(filter.mood)
            if (image != null) Image(image, null, Modifier.fillMaxSize().padding(if (on) 3.dp else 1.dp).clip(RoundedCornerShape(8.dp))
                .then(if (filter?.kind == EffectKind.BLUR) Modifier.blur(EffectColors.BLUR_RADIUS.dp) else Modifier), contentScale = ContentScale.Crop,
                colorFilter = filter?.takeIf { it.mood == null }?.let { remember(it.kind) { ColorFilter.colorMatrix(ColorMatrix(EffectColors.matrix(it.kind))) } })
        }
        Fitted(filterName(filter, R.string.cam_none), if (on) Glow else Color.White, if (on) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun Strength(value: Float, enabled: Boolean, modifier: Modifier, stacked: Boolean, change: (Float) -> Unit) {
    val name = stringResource(R.string.photoedit_strength)
    val shown = Formats.number((value * 100).roundToInt().toLong())
    val slider: @Composable (Modifier) -> Unit = { m ->
        Slider(value, { change((it * 100).roundToInt() / 100f) }, m.semantics { contentDescription = name; stateDescription = shown }, enabled,
            colors = SliderDefaults.colors(Color.White, Color.White, inactiveTrackColor = Color.White.copy(alpha = .3f),
                disabledThumbColor = Color.White.copy(alpha = .5f), disabledActiveTrackColor = Color.White.copy(alpha = .5f), disabledInactiveTrackColor = Color.White.copy(alpha = .2f)))
    }
    val label: @Composable () -> Unit = { Text(stringResource(R.string.cam_said, name, shown), color = Color.White, fontSize = 13.sp) }
    if (stacked) Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        label()
        slider(Modifier.fillMaxWidth())
    } else Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        label()
        slider(Modifier.weight(1f))
    }
}

/** Il lato corto delle immagini della striscia, e ogni quanti millisecondi si rifanno. */
private const val FRAME = 112
private const val EVERY = 400L
