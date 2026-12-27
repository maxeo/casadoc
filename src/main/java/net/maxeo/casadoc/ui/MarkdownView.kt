package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.format.Markdown.Block
import net.maxeo.casadoc.format.Markdown.Inline
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document

/** I blocchi di un testo pronti da mostrare: i paragrafi smisurati si spezzano, così ogni riga della lista resta leggera. */
fun displayBlocks(text: String): List<Block> = Markdown.parse(text).flatMap { b ->
    if (b is Block.Paragraph && b.text.length > CHUNK) chunks(b.text).map { b.copy(text = it) } else listOf(b)
}

private const val CHUNK = 3000

private fun chunks(text: String): List<String> {
    val out = ArrayList<String>()
    var at = 0
    while (at < text.length) {
        var end = minOf(at + CHUNK, text.length)
        if (end < text.length) end = text.lastIndexOf(' ', end).takeIf { it > at + CHUNK / 2 } ?: if (text[end].isLowSurrogate()) end - 1 else end
        out += text.substring(at, end)
        at = end
    }
    return out
}

/** Le immagini di un testo: i loro nomi, e dove leggerle. */
class TextImages(val names: Set<String>, val of: (String) -> Content?)

/** Le righe della lista con il testo impaginato; [document] null per un testo senza immagini, [onCheck] null se le caselle si guardano soltanto. */
fun LazyListScope.markdown(document: Document?, blocks: List<Block>, modifier: Modifier, onCheck: ((Block.Checkbox, Boolean) -> Unit)?) =
    markdownWith(document?.let { d -> TextImages(d.images) { d.file("images/$it").content() } }, blocks, modifier, onCheck)

/** Come sopra, con le immagini da dovunque. */
fun LazyListScope.markdownWith(images: TextImages?, blocks: List<Block>, modifier: Modifier, onCheck: ((Block.Checkbox, Boolean) -> Unit)?) {
    itemsIndexed(blocks, contentType = { _, b -> b::class }) { i, b ->
        val gap = if (i == 0) 0.dp else gap(blocks[i - 1], b)
        // la barra della citazione comincia col suo testo, e resta continua fra i blocchi della stessa citazione
        val inside = i > 0 && blocks[i - 1].quote == b.quote
        val bar = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        Box(modifier.padding(top = if (inside) 0.dp else gap + if (b.quote > 0) 4.dp else 0.dp).quoted(b.quote, bar).padding(top = if (inside) gap else 0.dp)) {
            BlockView(images, b, onCheck)
        }
    }
}

private fun isItem(b: Block) = b is Block.Bullet || b is Block.Numbered || b is Block.Checkbox

private fun gap(before: Block, b: Block) = when {
    b is Block.Heading -> if (b.level == 1) 26.dp else 22.dp
    before is Block.Heading -> 8.dp
    isItem(b) && before::class == b::class && before.quote == b.quote -> if (b is Block.Checkbox) 0.dp else 6.dp
    b is Block.Rule || before is Block.Rule -> 18.dp
    else -> 13.dp
}

// le citazioni: una barra per livello, continua fra un blocco e l'altro
private fun Modifier.quoted(depth: Int, color: Color) = if (depth == 0) this else drawBehind {
    for (i in 0 until depth) drawRoundRect(color, Offset(i * 16.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(2.dp.toPx()))
}.padding(start = 16.dp * depth)

@Composable
private fun BlockView(d: TextImages?, b: Block, onCheck: ((Block.Checkbox, Boolean) -> Unit)?) {
    val type = MaterialTheme.typography
    when (b) {
        is Block.Heading -> RichText(d, b.text, when (b.level) { 1 -> type.headlineSmall; 2 -> type.titleLarge; else -> type.titleMedium }, Modifier.semantics { heading() })
        is Block.Paragraph -> RichText(d, b.text, type.bodyLarge)
        is Block.Rule -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        is Block.Bullet -> Row(Modifier.padding(start = 4.dp)) {
            val dot = MaterialTheme.colorScheme.primary
            // il pallino sta a metà della prima riga, anche col carattere grande
            Text("•", Modifier.widthIn(min = 20.dp), dot, style = type.bodyLarge, fontWeight = FontWeight.Bold)
            RichText(d, b.text, type.bodyLarge)
        }
        is Block.Numbered -> Row(Modifier.padding(start = 4.dp)) {
            Text("${b.number}.", Modifier.widthIn(min = 28.dp).padding(end = 8.dp), MaterialTheme.colorScheme.primary, style = type.bodyLarge, fontWeight = FontWeight.SemiBold)
            RichText(d, b.text, type.bodyLarge)
        }
        is Block.Checkbox -> {
            val toggle = if (onCheck == null) Modifier.semantics { contentDescription = tr(if (b.done) R.string.common_done else R.string.visit_todos) }
            else Modifier.clip(RoundedCornerShape(10.dp)).toggleable(b.done, role = Role.Checkbox) { onCheck(b, it) }
            Row(Modifier.fillMaxWidth().then(toggle).heightIn(min = 48.dp).padding(vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                CheckMark(b.done)
                RichText(d, b.text, if (b.done) type.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.LineThrough) else type.bodyLarge)
            }
        }
    }
}

@Composable
fun CheckMark(done: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.size(24.dp).then(if (done) Modifier.background(color, shape) else Modifier.border(2.dp, MaterialTheme.colorScheme.outline, shape)), Alignment.Center) {
        if (done) Icon(Icons.Check, null, Modifier.size(17.dp), MaterialTheme.colorScheme.onPrimary)
    }
}

/** Il testo di un blocco con grassetto, corsivo, collegamenti e immagini. */
@Composable
private fun RichText(d: TextImages?, text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val marker = SpanStyle(MaterialTheme.colorScheme.onTertiaryContainer, background = MaterialTheme.colorScheme.tertiaryContainer)
    val parts = remember(text, d?.names, linkColor, marker) {
        val out = ArrayList<Any>()   // AnnotatedString o Inline.Image
        for (piece in if (text.length > CHUNK) chunks(text) else listOf(text)) {
            var run = ArrayList<Inline.Text>()
            for (x in Markdown.inline(piece, d?.names.orEmpty())) {
                if (x is Inline.Text) {
                    run += x
                    continue
                }
                if (run.any { it.text.isNotBlank() }) out += annotated(run, linkColor, marker, context)
                run = ArrayList()
                out += x
            }
            if (run.any { it.text.isNotBlank() }) out += annotated(run, linkColor, marker, context)
        }
        out
    }
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        for (p in parts) if (p is AnnotatedString) Text(p, style = style) else if (p is Inline.Image) d?.of(p.name)?.let { TextImage(it, p.alt) }
    }
}

private fun annotated(parts: List<Inline.Text>, linkColor: Color, marker: SpanStyle, context: Context) = buildAnnotatedString {
    for (x in parts) {
        val lines = listOfNotNull(TextDecoration.Underline.takeIf { x.underline || x.link != null }, TextDecoration.LineThrough.takeIf { x.strike })
        val style = (if (x.highlight) marker else SpanStyle()).merge(SpanStyle(fontWeight = if (x.bold) FontWeight.Bold else null, fontStyle = if (x.italic) FontStyle.Italic else null,
            textDecoration = if (lines.isEmpty()) null else TextDecoration.combine(lines)))
        val link = x.link
        if (link == null) withStyle(style) { append(x.text) }
        else withLink(LinkAnnotation.Clickable(link, TextLinkStyles(style.copy(color = linkColor))) { openLink(context, link) }) { append(x.text) }
    }
}

/** Fuori dall'app, nel browser o nella posta: solo gli indirizzi ammessi dal formato. */
private fun openLink(context: Context, address: String) {
    if (!Markdown.allowedLink(address)) return
    val uri = Uri.parse(address).normalizeScheme()
    val intent = if (uri.scheme == "mailto") Intent(Intent.ACTION_SENDTO, uri) else Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, tr(R.string.common_no_app_for_link_short), android.widget.Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun TextImage(file: Content, alt: String) {
    val picture by rememberPicture(file, 1600)
    val shape = MaterialTheme.shapes.medium
    val p = picture
    when {
        p == null -> Box(Modifier.fillMaxWidth().height(180.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, shape))
        p.bitmap == null -> Text(alt.ifEmpty { stringResource(R.string.document_image_unreadable) }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val ratio = p.bitmap.width.toFloat() / p.bitmap.height
            Image(p.bitmap, alt.ifEmpty { null }, Modifier.fillMaxWidth().heightIn(max = 560.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 0.8f).clip(shape),
                contentScale = ContentScale.Fit)
            if (alt.isNotEmpty()) Text(alt, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurfaceVariant, style = LocalTextStyle.current.merge(MaterialTheme.typography.bodyMedium),
                textAlign = TextAlign.Center)
        }
    }
}
