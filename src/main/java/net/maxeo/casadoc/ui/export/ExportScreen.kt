package net.maxeo.casadoc.ui.export

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.export.Details
import net.maxeo.casadoc.export.ExportChoice
import net.maxeo.casadoc.export.ExportFailed
import net.maxeo.casadoc.export.ExportFormat
import net.maxeo.casadoc.export.ExportText
import net.maxeo.casadoc.export.Exporter
import net.maxeo.casadoc.export.FormatOptions
import net.maxeo.casadoc.export.Metadata
import net.maxeo.casadoc.export.Preset
import net.maxeo.casadoc.export.Resample
import net.maxeo.casadoc.export.SizeProblem
import net.maxeo.casadoc.export.Sizing
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.photoedit.ColorDialog
import net.maxeo.casadoc.ui.retouch.SwitchRow
import kotlin.math.roundToInt

private val ExportFormat.label get() = when (this) {
    ExportFormat.WEBP -> "WebP"
    else -> name
}

private val ExportFormat.detail get() = when (this) {
    ExportFormat.JPG -> R.string.export_jpg
    ExportFormat.PNG -> R.string.export_png
    ExportFormat.WEBP -> R.string.export_webp
    ExportFormat.AVIF -> R.string.export_avif
    ExportFormat.HEIC -> R.string.export_heic
    ExportFormat.GIF -> R.string.export_gif
    ExportFormat.PDF -> R.string.export_pdf
    ExportFormat.TIFF -> R.string.export_tiff
    ExportFormat.BMP -> R.string.export_bmp
    ExportFormat.TGA -> R.string.export_tga
}

private val Preset.Ready.label get() = when (this) {
    Preset.Ready.WEB -> R.string.export_preset_web
    Preset.Ready.SEND -> R.string.export_preset_send
    Preset.Ready.PRINT -> R.string.export_preset_print
}

/** Quello che si vede nell'anteprima: il risultato, e finché si tiene premuto l'immagine senza compressione da confrontare. */
private class Shown(val result: ImageBitmap?, val before: ImageBitmap? = null)

/** «Salva con nome»: l'anteprima del file che uscirà, i formati, le loro opzioni, le misure e i dati della foto. */
@Composable
fun ExportScreen(state: ExportState, warning: String?, onClose: () -> Unit, onSave: (ExportChoice) -> Unit) {
    var zoom by rememberSaveable { mutableStateOf(false) }
    var x by rememberSaveable { mutableStateOf(0.5f) }
    var y by rememberSaveable { mutableStateOf(0.5f) }
    var shown by remember { mutableStateOf<Shown?>(null) }
    var weighed by remember { mutableStateOf<Weighed?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf<ImageBitmap?>(null) }
    // il disegno e la scrittura vanno uno alla volta: mai due immagini intere in memoria
    val one = remember { Mutex() }
    val o = state.options
    val format = state.picture
    val size = state.sizing
    val flat = !state.withLayers
    val good = flat && state.problem == null

    LaunchedEffect(flat, good, format, o, size.width, size.height, zoom, x, y) {
        if (!good) {
            shown = null
            return@LaunchedEffect
        }
        delay(250)
        shown = one.withLock {
            withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                val step = { context.ensureActive() }
                attempt {
                    val quality = weighed?.quality?.takeIf { o.maxBytes != null && format.quality }
                    val result = state.preview(format, if (quality != null) o.copy(quality = quality) else o, size.width, size.height, zoom, x, y, step)
                    Shown(result?.asImageBitmap())
                }
            }
        }
    }
    // il confronto è un secondo disegno: si fa solo quando lo si chiede
    LaunchedEffect(comparing, good, format, o, size.width, size.height, zoom, x, y) {
        before = null
        if (!comparing || !good) return@LaunchedEffect
        before = one.withLock {
            withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                val plain = FormatOptions(transparent = format.transparency && o.transparent, background = o.background)
                attempt { state.preview(ExportFormat.PNG, plain, size.width, size.height, zoom, x, y) { context.ensureActive() }?.asImageBitmap() }
            }
        }
    }
    LaunchedEffect(flat, good, format, o, size.width, size.height) {
        weighed = null
        if (!good) return@LaunchedEffect
        delay(400)
        weighed = one.withLock {
            withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                attempt { state.weight(format, o, size.width, size.height) { context.ensureActive() } }
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val wide = maxWidth > maxHeight && maxWidth >= 600.dp
            // con la tastiera aperta o lo schermo basso l'anteprima si fa da parte, e il campo resta in vista
            val tall = maxHeight >= 480.dp
            val high = maxHeight
            val preview: @Composable (Modifier) -> Unit = { m ->
                Preview(if (flat) shown?.let { Shown(it.result, before) } else null, flat, zoom, m, { zoom = it }, { comparing = it }) { dx, dy ->
                    x = (x - dx).coerceIn(0f, 1f)
                    y = (y - dy).coerceIn(0f, 1f)
                }
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_close), onClick = onClose)
                    Text(stringResource(R.string.photoedit_save_as), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                if (wide) Row(Modifier.weight(1f)) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(380.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight().verticalScroll(rememberScrollState())) { Choices(state, weighed) }
                } else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    if (tall && flat) preview(Modifier.fillMaxWidth().height(high * 0.34f))
                    Choices(state, weighed)
                }
                Bottom(state, weighed, warning, onSave)
            }
        }
    }
}

/** Il risultato di [work], o niente se non si riesce: chi annulla invece annulla. */
private fun <T> attempt(work: () -> T): T? = try {
    work()
} catch (e: CancellationException) {
    throw e
} catch (e: ExportFailed) {
    null
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}

/** Due dita o un doppio tocco: a grandezza vera; tenendo premuto si vede l'immagine senza compressione. */
@Composable
private fun Preview(shown: Shown?, flat: Boolean, zoom: Boolean, modifier: Modifier, onZoom: (Boolean) -> Unit, onHold: (Boolean) -> Unit, onPan: (Float, Float) -> Unit) {
    var held by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.export_preview)
    Box(
        modifier.background(Color.Black).clipToBounds().semantics { contentDescription = hint }.pointerInput(zoom) {
            var last = 0L
            awaitEachGesture {
                val down = awaitFirstDown()
                if (down.uptimeMillis - last < viewConfiguration.doubleTapTimeoutMillis) {
                    onZoom(!zoom)
                    last = 0
                    return@awaitEachGesture
                }
                var moved = false
                var apart = 0f
                var total = androidx.compose.ui.geometry.Offset.Zero
                val still = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val e = awaitPointerEvent()
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size > 1) {
                            val now = (pressed[0].position - pressed[1].position).getDistance()
                            if (apart == 0f) apart = now else if (now > apart * 1.3f) onZoom(true) else if (now < apart * 0.7f) onZoom(false)
                            moved = true
                            e.changes.forEach { it.consume() }
                        } else {
                            total += pressed[0].positionChange()
                            if (total.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (zoom && moved) e.changes.forEach { it.consume() }
                        }
                    }
                }
                if (still == null && !moved) {
                    held = true
                    onHold(true)
                }
                // trascinando a grandezza vera si va in giro: l'immagine si ridisegna quando il dito si alza
                var by = total
                while (true) {
                    val e = awaitPointerEvent()
                    if (e.changes.none { it.pressed }) break
                    by += e.changes[0].positionChange()
                    if (zoom) e.changes.forEach { it.consume() }
                }
                if (zoom && by.getDistance() > viewConfiguration.touchSlop) {
                    onPan(by.x / size.width, by.y / size.height)
                    moved = true
                }
                last = if (!held && !moved) down.uptimeMillis else 0
                if (held) onHold(false)
                held = false
            }
        },
        Alignment.Center,
    ) {
        // finché il confronto si disegna resta il risultato
        val compared = shown?.before.takeIf { held }
        val picture = compared ?: shown?.result
        val density = LocalDensity.current
        if (picture != null) Image(
            picture, null,
            if (zoom) Modifier.size(with(density) { picture.width.toDp() }, with(density) { picture.height.toDp() }) else Modifier.fillMaxSize(),
            contentScale = if (zoom) ContentScale.None else ContentScale.Fit, filterQuality = if (zoom) FilterQuality.None else FilterQuality.Medium,
        ) else if (flat) CircularProgressIndicator(color = Color.White)
        if (picture != null) Text(
            stringResource(if (compared != null) R.string.export_original else if (zoom) R.string.export_real_size else R.string.export_preview_hint),
            Modifier.align(Alignment.BottomCenter).padding(8.dp).background(Color(0xb0000000), MaterialTheme.shapes.small).padding(horizontal = 10.dp, vertical = 4.dp),
            Color.White, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) = FilterChip(on, onClick, { Text(text) }, Modifier.heightIn(min = 48.dp))

/** Riquadri tutti larghi uguali, tre per riga; due dove lo spazio è poco o i caratteri sono grandi. */
@Composable
private fun <T> Tiles(items: List<T>, tile: @Composable (T, Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    val columns = if (maxWidth / LocalDensity.current.fontScale < 300.dp) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in items.chunked(columns)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            for (item in line) tile(item, Modifier.weight(1f).fillMaxHeight())
            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Tile(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) =
    FilterChip(on, onClick, { Text(text, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }, modifier.heightIn(min = 48.dp))

@Composable
private fun Line(text: String, error: Boolean = false) =
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Label(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.bodyLarge)

/** Un numero da scrivere: il campo tiene quello che si sta scrivendo finché il valore non cambia da fuori. */
@Composable
private fun Number(label: String, value: Int, modifier: Modifier, error: Boolean = false, onChange: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (value > 0) value.toString() else "") }
    if ((text.toIntOrNull() ?: 0) != value) text = if (value > 0) value.toString() else ""
    OutlinedTextField(
        text, { new ->
            val digits = new.filter(Char::isDigit).take(6)
            text = digits
            onChange(digits.toIntOrNull() ?: 0)
        },
        modifier, label = { Text(label) }, singleLine = true, isError = error, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = MaterialTheme.shapes.small,
    )
}

@Composable
private fun Amount(label: String, value: Int, range: IntRange, shown: String = Formats.number(value.toLong()), onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(shown, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(value.toFloat(), { onChange(it.roundToInt()) }, Modifier.padding(horizontal = 16.dp).semantics {
        contentDescription = label
        stateDescription = shown
    }, valueRange = range.first.toFloat()..range.last.toFloat())
}

/** Bianco, nero o un colore scelto. */
@Composable
private fun ColorChoice(title: String, now: Int, onPick: (Int) -> Unit) {
    var own by rememberSaveable { mutableStateOf(false) }
    Label(title)
    Chips {
        Chip(stringResource(R.string.photoedit_color_white), now == FormatOptions.WHITE) { onPick(FormatOptions.WHITE) }
        Chip(stringResource(R.string.photoedit_color_black), now == 0) { onPick(0) }
        Chip(if (now != 0 && now != FormatOptions.WHITE) "#%06X".format(now) else stringResource(R.string.photoedit_color_other), now != 0 && now != FormatOptions.WHITE) { own = true }
    }
    if (own) ColorDialog(now, { own = false }) {
        own = false
        onPick(it)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Density(dpi: Int?, width: Int, height: Int, onPick: (Int?) -> Unit) {
    var own by rememberSaveable { mutableStateOf(dpi != null && dpi !in DPI) }
    Label(stringResource(R.string.export_dpi))
    val choices = listOf(null) + DPI + OWN
    val selected = if (own) OWN else dpi
    val text = @Composable { d: Int? ->
        when (d) {
            null -> stringResource(R.string.export_dpi_none)
            OWN -> stringResource(R.string.photoedit_color_other)
            else -> Formats.number(d.toLong())
        }
    }
    val pick = { d: Int? ->
        own = d == OWN
        if (d != OWN) onPick(d)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        // una fila sola di parti uguali; dove non ci stanno, i riquadri dei formati
        if (maxWidth / LocalDensity.current.fontScale >= 340.dp) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            choices.forEachIndexed { i, d ->
                SegmentedButton(
                    selected == d, { pick(d) }, SegmentedButtonDefaults.itemShape(i, choices.size), Modifier.fillMaxHeight().heightIn(min = 48.dp), icon = {},
                ) { Text(text(d), maxLines = 1) }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (line in choices.chunked(3)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                for (d in line) Tile(text(d), selected == d, Modifier.weight(1f).fillMaxHeight()) { pick(d) }
                repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    if (own) Number(stringResource(R.string.export_dpi_own), dpi ?: 0, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { onPick(it.takeIf { v -> v in 1..ExportText.MAX_DPI }) }
    if (dpi != null && width > 0 && height > 0) Line(stringResource(R.string.export_print_size, centimeters(width, dpi), centimeters(height, dpi)))
}

private val DPI = listOf(72, 150, 300)
/** Sta per «Altro»: il numero si scrive a mano. */
private const val OWN = 0

private fun centimeters(points: Int, dpi: Int) = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(Sizing.centimeters(points, dpi))

@Composable
private fun Choices(state: ExportState, weighed: Weighed?) {
    val o = state.options
    val f = state.picture
    var others by rememberSaveable { mutableStateOf(!state.picture.common) }
    var more by rememberSaveable { mutableStateOf(false) }
    var keeping by rememberSaveable { mutableStateOf(state.withLayers) }

    Presets(state)
    SectionTitle(stringResource(R.string.photoedit_finished), Modifier.padding(horizontal = 16.dp))
    Tiles(state.formats.filter { it.common || others }) { format, cell -> Tile(format.label, !state.withLayers && f == format, cell) { state.pick(format) } }
    if (!state.withLayers) Line(stringResource(f.detail))
    TextButton({ others = !others }, Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(if (others) R.string.export_fewer_formats else R.string.export_more_formats)) }
    if (state.layered.isNotEmpty()) {
        // i formati per continuare servono a pochi: finché non se ne usa uno stanno chiusi
        if (!keeping) TextButton({ keeping = true }, Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
            Icon(Icons.Down, null)
            Text(stringResource(R.string.photoedit_keep_layers), Modifier.padding(start = 8.dp))
        } else {
            SectionTitle(stringResource(R.string.photoedit_with_layers), Modifier.padding(horizontal = 16.dp))
            Tiles(state.layered) { l, cell -> Tile(stringResource(l.label), state.withLayers && state.layers == l.id, cell) { state.pick(l.id) } }
            state.layered.find { it.id == state.layers }?.takeIf { state.withLayers }?.let { Line(stringResource(it.detail)) }
        }
    }

    SectionTitle(stringResource(R.string.export_name), Modifier.padding(horizontal = 16.dp))
    LaunchedEffect(state, state.withLayers, state.layers, f, state.typed) { withContext(Dispatchers.IO) { attempt { state.name() } } }
    val name = state.typed ?: state.proposed
    OutlinedTextField(name, { state.typed = it.take(120).takeIf { new -> new != state.proposed } }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = MaterialTheme.shapes.small)
    if (state.real.isNotEmpty() && state.real != name) Line(stringResource(R.string.export_name_real, state.real))

    if (state.withLayers) {
        if (state.layered.find { it.id == state.layers }?.density == true) {
            SectionTitle(stringResource(R.string.export_options), Modifier.padding(horizontal = 16.dp))
            Density(state.layeredDpi, state.source.width, state.source.height, state::density)
        }
        return
    }

    Sizes(state)

    SectionTitle(stringResource(R.string.export_options), Modifier.padding(horizontal = 16.dp))
    val lossless = f == ExportFormat.WEBP && o.lossless
    if (f == ExportFormat.WEBP) SwitchRow(stringResource(R.string.export_lossless), stringResource(R.string.export_lossless_detail), o.lossless, Modifier.padding(horizontal = 16.dp)) { state.change(o.copy(lossless = it)) }
    if (f.quality && !lossless) Quality(state, weighed)
    if (f.transparency && state.source.clear) SwitchRow(stringResource(R.string.export_transparency), null, o.transparent, Modifier.padding(horizontal = 16.dp)) { state.change(o.copy(transparent = it)) }
    if (state.source.clear && (!f.transparency || !o.transparent)) ColorChoice(stringResource(R.string.export_background), o.background) { state.change(o.copy(background = it)) }
    if (f == ExportFormat.PNG) SwitchRow(stringResource(R.string.export_few_colors), stringResource(R.string.export_few_colors_detail), o.fewColors, Modifier.padding(horizontal = 16.dp)) { state.change(o.copy(fewColors = it)) }
    val indexed = f == ExportFormat.GIF || f == ExportFormat.PNG && o.fewColors
    if (indexed) {
        Amount(stringResource(R.string.export_colors), o.colors, 2..256) { state.change(o.copy(colors = it)) }
        Chips { for (n in listOf(256, 128, 64, 32, 16)) Chip(Formats.number(n.toLong()), o.colors == n) { state.change(o.copy(colors = n)) } }
        Amount(stringResource(R.string.export_dither), o.dither, 0..100, "${o.dither}%") { state.change(o.copy(dither = it)) }
    }
    if (f == ExportFormat.TIFF) SwitchRow(stringResource(R.string.export_compress), null, o.compress, Modifier.padding(horizontal = 16.dp)) { state.change(o.copy(compress = it)) }
    if (f == ExportFormat.PDF) {
        Label(stringResource(R.string.export_page))
        Chips {
            Chip(stringResource(R.string.export_page_picture), !o.sheet) { state.change(o.copy(sheet = false)) }
            Chip(stringResource(R.string.export_page_a4), o.sheet) { state.change(o.copy(sheet = true)) }
        }
    }

    // le cose che servono di rado stanno chiuse
    TextButton({ more = !more }, Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Down, null)
        Text(stringResource(R.string.export_more_options), Modifier.padding(start = 8.dp))
    }
    if (more) {
        if (indexed && state.source.clear && o.transparent) ColorChoice(stringResource(R.string.export_edge), o.edge) { state.change(o.copy(edge = it)) }
        if (f == ExportFormat.JPG) Amount(stringResource(R.string.export_blur), (o.blur * 10).roundToInt(), 0..20, java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(o.blur.toDouble())) {
            state.change(o.copy(blur = it / 10f))
        }
        if (!state.sizing.same) {
            Label(stringResource(R.string.export_resample))
            Chips {
                for ((how, label) in listOf(Resample.SOFT to R.string.export_resample_soft, Resample.SHARP to R.string.export_resample_sharp, Resample.DOTS to R.string.export_resample_dots)) {
                    Chip(stringResource(label), o.resample == how) { state.change(o.copy(resample = how)) }
                }
            }
        }
        if (f.density || f == ExportFormat.PDF && !o.sheet) Density(o.dpi, state.sizing.width, state.sizing.height) { state.change(o.copy(dpi = it)) }
    }

    DetailsSection(state)
}

@Composable
private fun Quality(state: ExportState, weighed: Weighed?) {
    val o = state.options
    val byWeight = o.maxBytes != null
    Chips {
        Chip(stringResource(R.string.photoedit_quality), !byWeight) { state.change(o.copy(maxBytes = null)) }
        Chip(stringResource(R.string.export_max_weight), byWeight) { if (!byWeight) state.change(o.copy(maxBytes = 1_000_000)) }
    }
    if (!byWeight) {
        Amount(stringResource(R.string.photoedit_quality), o.quality, 1..100) { state.change(o.copy(quality = it)) }
        Chips {
            for ((q, label) in listOf(60 to R.string.export_low, 80 to R.string.export_medium, 92 to R.string.export_high, 100 to R.string.export_best)) Chip(stringResource(label), o.quality == q) { state.change(o.copy(quality = q)) }
        }
        return
    }
    val most = o.maxBytes ?: return
    var mega by rememberSaveable { mutableStateOf(most >= 1_000_000 && most % 100_000 == 0L) }
    var text by rememberSaveable { mutableStateOf(if (mega) (most / 1_000_000.0).toString().removeSuffix(".0") else (most / 1000).toString()) }
    fun apply(written: String, inMega: Boolean) {
        val n = written.replace(',', '.').toDoubleOrNull() ?: return
        val bytes = (n * if (inMega) 1_000_000 else 1000).toLong()
        if (bytes > 0) state.change(o.copy(maxBytes = bytes))
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it.take(8); apply(text, mega) }, Modifier.weight(1f), label = { Text(stringResource(R.string.export_max_weight)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), shape = MaterialTheme.shapes.small)
        Chip("kB", !mega) { mega = false; apply(text, false) }
        Chip("MB", mega) { mega = true; apply(text, true) }
    }
    if (weighed?.unreachable == true) {
        Line(stringResource(R.string.export_unreachable), error = true)
        OutlinedButton({ state.sizing = state.sizing.lock(true).percent((state.sizing.percent * 0.7f).roundToInt().coerceAtLeast(1)) }, Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.export_make_smaller))
        }
    } else Line(stringResource(R.string.export_max_weight_detail))
}

@Composable
private fun Sizes(state: ExportState) {
    val s = state.sizing
    val problem = state.problem
    SectionTitle(stringResource(R.string.export_size), Modifier.padding(horizontal = 16.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Number(stringResource(R.string.photoedit_width), s.width, Modifier.weight(1f), problem != null) { state.sizing = state.sizing.width(it) }
        val label = stringResource(R.string.export_keep_shape)
        val value = stringResource(if (s.locked) R.string.export_on else R.string.export_off)
        IconAction(if (s.locked) Icons.Lock else Icons.Unlock, label, Modifier.semantics { stateDescription = value }, tint = if (s.locked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) {
            state.sizing = state.sizing.lock(!state.sizing.locked)
        }
        Number(stringResource(R.string.photoedit_height), s.height, Modifier.weight(1f), problem != null) { state.sizing = state.sizing.height(it) }
    }
    Number(stringResource(R.string.export_percent), if (s.width > 0) s.percent else 0, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { state.sizing = state.sizing.percent(it) }
    Chips {
        Chip(stringResource(R.string.photoedit_side_same), s.same) { state.sizing = s.original() }
        for (side in Sizing.sides(s.ofWidth, s.ofHeight)) Chip(Formats.number(side.toLong()), s == s.copy(locked = true).longSide(side)) { state.sizing = s.copy(locked = true).longSide(side) }
        for (p in listOf(50, 25)) Chip("$p%", !s.same && s == s.copy(locked = true).percent(p)) { state.sizing = s.copy(locked = true).percent(p) }
    }
    when (problem) {
        SizeProblem.EMPTY -> Line(stringResource(R.string.export_size_empty), true)
        SizeProblem.FORMAT -> Line(stringResource(R.string.export_size_format, state.picture.longest), true)
        SizeProblem.MEMORY -> Line(stringResource(R.string.export_size_memory), true)
        null -> {
            if (!s.locked) Line(stringResource(R.string.export_stretched))
            if (s.enlarged) Line(stringResource(R.string.export_enlarged))
        }
    }
}

@Composable
private fun DetailsSection(state: ExportState) {
    val o = state.options
    val exif = state.exif ?: return
    if (!Exporter.keepsDetails(state.picture)) return
    val place = remember(exif) { Metadata.hasPlace(exif) }
    val author = remember(exif) { Metadata.hasAuthor(exif) }
    SectionTitle(stringResource(R.string.export_details), Modifier.padding(horizontal = 16.dp))
    Chips {
        for ((d, label) in listOf(Details.ALL to R.string.export_details_all, Details.AUTHOR to R.string.export_details_author, Details.NONE to R.string.export_details_none)) {
            if (d != Details.AUTHOR || author) Chip(stringResource(label), o.details == d) { state.change(o.copy(details = d)) }
        }
    }
    if (place && o.details == Details.ALL) SwitchRow(stringResource(R.string.retouch_keep_place), stringResource(R.string.retouch_keep_place_detail), o.place, Modifier.padding(horizontal = 16.dp)) { state.change(o.copy(place = it)) }
}

/** Le scelte con un nome: le tre pronte e le proprie. */
@Composable
private fun Presets(state: ExportState) {
    var open by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Preset?>(null) }
    TextButton({ open = !open }, Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) {
        Icon(Icons.Down, null)
        Text(stringResource(R.string.export_my_settings), Modifier.padding(start = 8.dp))
    }
    if (!open) return
    Chips {
        for (p in Preset.READY) Chip(stringResource(p.ready!!.label), false) { state.take(p) }
    }
    for (p in state.presets) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        TextButton({ state.take(p) }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(p.name, Modifier.fillMaxWidth()) }
        IconAction(Icons.Edit, stringResource(R.string.export_preset_rename, p.name)) { renaming = p }
        IconAction(Icons.Trash, stringResource(R.string.export_preset_delete, p.name)) { state.forget(p) }
    }
    if (!state.withLayers) OutlinedButton({ naming = true }, Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.export_preset_save)) }
    HorizontalDivider(Modifier.padding(top = 8.dp))
    if (naming) NameDialog(stringResource(R.string.export_preset_save), stringResource(R.string.export_preset_name), "", stringResource(R.string.common_save), { naming = false }) { state.keep(it) }
    renaming?.let { p -> NameDialog(stringResource(R.string.export_preset_save), stringResource(R.string.export_preset_name), p.name, stringResource(R.string.common_save), { renaming = null }) { state.rename(p, it) } }
}

/** Sempre in vista: che cosa uscirà, quanto peserà e il tasto Salva. */
@Composable
private fun Bottom(state: ExportState, weighed: Weighed?, warning: String?, onSave: (ExportChoice) -> Unit) = Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val note = if (state.withLayers) stringResource(R.string.photoedit_layers_note) else warning
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val s = state.sizing
            val text = when {
                state.withLayers -> stringResource(R.string.retouch_size, state.source.width, state.source.height)
                state.problem != null -> ""
                else -> listOf(
                    stringResource(R.string.retouch_size, s.width, s.height),
                    weighed?.let { if (it.exact) Formats.size(it.bytes) else stringResource(R.string.photoedit_about, Formats.size(it.bytes)) } ?: stringResource(R.string.photoedit_weighing),
                ).joinToString(" · ")
            }
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Button({ onSave(state.choose()) }, Modifier.heightIn(min = 48.dp), enabled = state.problem == null && !(weighed?.unreachable == true && !state.withLayers)) { Text(stringResource(R.string.common_save)) }
        }
    }
}
