package net.maxeo.casadoc.ui.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.studio.LookPictures
import net.maxeo.casadoc.studio.PairStill
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.TitleArt
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.Captions
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Title as Written
import net.maxeo.casadoc.video.TitleAlign
import net.maxeo.casadoc.video.TitleBack
import net.maxeo.casadoc.video.TitleStyle
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.at
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TYPED = 200
private const val PREVIEW = 640

private val COLORS = listOf(
    0xFFFFFF to R.string.title_white, 0x000000 to R.string.title_black, 0xFFD400 to R.string.title_yellow, 0xE53935 to R.string.title_red,
    0x43A047 to R.string.title_green, 0x1E88E5 to R.string.title_blue, 0xEC407A to R.string.title_pink, 0x26C6DA to R.string.title_cyan,
)

/** Il foglio di una scritta, nuova ([id] null) o da correggere: parole, durata e stile, con l'anteprima sul fotogramma vero. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextSheet(id: String?, s: EditorSession, size: Pair<Int, Int>, sources: Sources, say: (UiText) -> Unit, close: () -> Unit) {
    val title = s.project.titles.find { it.id == id }
    val caption = title?.caption == true
    var text by remember { mutableStateOf(title?.text.orEmpty()) }
    // null finché non se ne sceglie una: correggendo solo le parole la durata resta la sua
    var length by remember { mutableStateOf(if (title == null) 3 else null) }
    val shown = length ?: title?.let { ((it.end - it.start) / 1_000_000.0).roundToInt() }
    var style by remember { mutableStateOf(title?.style ?: TitleStyle()) }
    val hint = stringResource(R.string.studio_text_hint)

    Title(stringResource(R.string.studio_text))
    TitlePreview(s.project, title?.start ?: s.position, size, sources,
        (title ?: Written("", "", 0, 1)).copy(text = text.ifBlank { hint }, style = style.orNull()))
    OutlinedTextField(text, { text = it.take(maxOf(TYPED, title?.text?.length ?: 0)) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        label = { Text(stringResource(R.string.studio_text)) }, placeholder = { Text(hint) }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
    Label(R.string.studio_text_stays)
    val choices = listOf(2, 3, 5)
    Segments(choices.map { stringResource(R.string.studio_seconds, it.toString()) }, choices.indexOf(shown)) { length = choices[it] }

    if (caption) Note(stringResource(R.string.studio_captions_all))
    Label(R.string.title_size)
    Choices(listOf(stringResource(R.string.title_small), stringResource(R.string.title_medium), stringResource(R.string.title_large)),
        TitleStyle.SIZES.indexOfFirst { abs(it - style.size) < .01f }) { style = style.copy(size = TitleStyle.SIZES[it]) }
    val sizeName = stringResource(R.string.title_size)
    Slider(style.size, { style = style.copy(size = (it * 20).roundToInt() / 20f) }, Modifier.padding(horizontal = 24.dp).semantics { contentDescription = sizeName },
        valueRange = TitleStyle.SIZE)
    Label(R.string.title_color)
    FlowRow(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 20.dp), Arrangement.spacedBy(4.dp)) {
        for ((color, name) in COLORS) {
            val on = style.color == color
            val said = stringResource(name)
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { style = style.copy(color = color) }
                .semantics { contentDescription = said }.padding(6.dp)
                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .padding(5.dp).background(Color(0xFF000000 or color.toLong()), CircleShape))
        }
    }
    Label(R.string.title_back)
    Choices(listOf(stringResource(R.string.title_back_none), stringResource(R.string.title_back_shadow), stringResource(R.string.title_back_box)),
        style.back.ordinal) { style = style.copy(back = TitleBack.entries[it]) }
    Label(R.string.title_align)
    Choices(listOf(stringResource(R.string.title_left), stringResource(R.string.title_center), stringResource(R.string.title_right)),
        style.align.ordinal) { style = style.copy(align = TitleAlign.entries[it]) }
    Switch(stringResource(R.string.title_bold), null, style.bold) { style = style.copy(bold = it) }
    Note(stringResource(R.string.studio_text_drag))

    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
        val red = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        if (caption) TextButton({
            s.step(Captions.remove(s.project))
            say(UiText(R.string.studio_captions_removed))
            close()
        }, Modifier.heightIn(min = 48.dp), colors = red) { Text(stringResource(R.string.studio_captions_remove)) }
        if (title != null) TextButton({
            s.step(Edits.removeTitle(s.project, title.id))
            close()
        }, Modifier.heightIn(min = 48.dp), colors = red) { Text(stringResource(R.string.studio_text_remove)) }
        Button({
            val clean = text.trim()
            if (clean.isEmpty()) return@Button say(UiText(R.string.studio_write_first))
            val us = length?.let { it * 1_000_000L }
            val written = if (title != null) Edits.editTitle(s.project, title.id, clean, us)
            else Edits.addTitle(s.project, VideoProjects.newId(), clean, s.position, us ?: 3_000_000L)
            val made = title?.id ?: written.titles.last().id
            // lo stile di un sottotitolo vale per tutti
            s.step(if (caption) Captions.style(written, style.orNull()) else written.copy(titles = written.titles.map { if (it.id == made) it.copy(style = style.orNull()) else it }))
            close()
        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(if (title != null) R.string.common_done else R.string.studio_add)) }
    }
}

/** Una scelta fra poche parole, che vanno a capo intere: coi caratteri grandi nei pulsanti affiancati si spezzerebbero. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(labels: List<String>, chosen: Int, onChoose: (Int) -> Unit) =
    FlowRow(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label -> FilterChip(i == chosen, { onChoose(i) }, { Text(label) }, Modifier.heightIn(min = 48.dp)) }
    }

@Composable
private fun Label(text: Int) = Text(stringResource(text), Modifier.padding(start = 24.dp, top = 14.dp), style = MaterialTheme.typography.titleSmall)

/** La scritta sul fotogramma del montaggio a [at], disegnata come la disegna il video. */
@Composable
private fun TitlePreview(p: VideoProject, at: Long, size: Pair<Int, Int>, sources: Sources, title: Written) {
    val (w, h) = remember(size) {
        val scale = minOf(1f, PREVIEW.toFloat() / maxOf(size.first, size.second, 1))
        (size.first * scale).roundToInt().coerceAtLeast(1) to (size.second * scale).roundToInt().coerceAtLeast(1)
    }
    val frame by produceState<Bitmap?>(null, at, w, h) { value = withContext(Dispatchers.IO) { runCatching { frameAt(p, at, w, h, sources) }.getOrNull() } }
    val picture = remember(frame, title) {
        val b = frame?.copy(Bitmap.Config.ARGB_8888, true) ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }
        val art = TitleArt.draw(title, w, h)
        Canvas(b).drawBitmap(art, title.x * w - art.width / 2f, title.y * h - art.height / 2f, null)
        b.asImageBitmap()
    }
    val said = stringResource(R.string.title_preview)
    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), Alignment.Center) {
        Image(picture, said, Modifier.heightIn(max = 200.dp).aspectRatio(w.toFloat() / h).background(Color.Black))
    }
}

private fun frameAt(p: VideoProject, at: Long, w: Int, h: Int, sources: Sources): Bitmap? {
    val i = Edits.clipAt(p, at)
    val clip = p.clips.getOrNull(i) ?: return null
    val time = Edits.fileTime(p, i, at)
    val on = clip.effects.at(time)
    val still = PairStill(w, h, { file, t, pose -> Sources.frame(file, t, w, h, pose) }, sources::aspect, sources::length, p.hiddenFirst, p.fill).of(clip, time, on)
    // i soli colori il fermo non li mette
    return if (still == null || on.isEmpty() || ClipLooks.baked(clip, on)) still else LookPictures.render(still, on, w.toFloat() / h, time)
}
