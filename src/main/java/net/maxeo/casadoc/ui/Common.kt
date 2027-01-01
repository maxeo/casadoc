package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.TextStyle
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.inSentence
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.Thumbnails
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

// ---------------------------------------------------------------- date e misure



/** «18 dic 2026», con l'ora se c'è: «18 dic 2026, 10:30». */
fun shortDate(date: String): String = runCatching {
    if (date.length > 10) Formats.shortMoment(LocalDateTime.parse(date)) else Formats.shortDate(LocalDate.parse(date))
}.getOrDefault(date)

/** Un istante ISO 8601 nell'ora scritta nel file: «18 dic, 10:05». */
fun shortInstant(text: String): String = runCatching {
    Formats.shortMoment(runCatching { OffsetDateTime.parse(text).toLocalDateTime() }.getOrNull() ?: LocalDateTime.parse(text))
}.getOrDefault("")

/** Quando è cambiato un documento: «adesso», «10:32», «ieri», «18 dic». */
fun relativeDay(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return when {
        System.currentTimeMillis() - millis < 60_000 -> tr(R.string.common_now)
        at.toLocalDate() == today -> Formats.time(at.toLocalTime())
        at.toLocalDate() == today.minusDays(1) -> tr(R.string.common_yesterday)
        at.year == today.year -> Formats.dayAndMonth(at.toLocalDate())
        else -> Formats.shortDate(at.toLocalDate())
    }
}

fun sizeText(bytes: Long): String = Formats.size(bytes)

// ---------------------------------------------------------------- pezzi comuni

/** Le parole lunghe (il tedesco coi caratteri grandi) vanno a capo col trattino invece di spezzarsi a caso. */
fun TextStyle.hyphenated() = copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph)

@Composable
fun IconAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    IconButton(onClick, modifier.size(48.dp), enabled) { Icon(icon, label, Modifier.size(24.dp), if (enabled) tint else tint.copy(alpha = 0.38f)) }
}

class MenuAction(val icon: ImageVector, val label: String, val danger: Boolean = false, val run: () -> Unit) {
    /** Solo per il ritocco di una foto: come [run], partendo già girata di quei quarti in senso orario. */
    var turned: ((Int) -> Unit)? = null
    /** Comincia un gruppo: sopra ci va una riga (vedi [menuGroups]). */
    var starts = false
        internal set
}

/** Le voci una dopo l'altra, con una riga fra un gruppo e l'altro; quelli vuoti non contano. */
fun menuGroups(vararg groups: List<MenuAction>): List<MenuAction> =
    groups.filter { it.isNotEmpty() }.flatMap { g -> listOf(g[0].let { MenuAction(it.icon, it.label, it.danger, it.run).apply { starts = true; turned = it.turned } }) + g.drop(1) }

/**
 * Un menu a comparsa che si chiude toccando fuori solo quando si alza il dito. Il gesto per vedere le altre app comincia come un
 * tocco fuori, e poi Android se lo prende: chiudendo subito, tornando qui il menu non ci sarebbe più.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun AppMenu(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val close by rememberUpdatedState(onClose)
    DropdownMenu(open, onClose, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        val window = LocalView.current.rootView
        DisposableEffect(window) {
            var outside = false
            window.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> outside = e.x < 0 || e.y < 0 || e.x >= v.width || e.y >= v.height
                    MotionEvent.ACTION_UP -> if (outside) close()
                }
                outside
            }
            onDispose { window.setOnTouchListener(null) }
        }
        content()
    }
}

/** Un ordine da scegliere: [up] e [down] dicono come viene nei due versi. */
class SortChoice(@StringRes val label: Int, @StringRes val up: Int, @StringRes val down: Int, val run: () -> Unit)

/** Una scelta sì o no in fondo al menu di ordinamento. */
class SortSwitch(val label: String, val on: Boolean, val run: () -> Unit)

/** Il menu per ordinare, uguale in tutta l'app: toccando l'ordine già scelto lo si inverte. [shown] serve a chi lo apre anche dai tre puntini. */
@Composable
fun SortMenu(choices: List<SortChoice>, chosen: Int, descending: Boolean, switches: List<SortSwitch> = emptyList(), shown: MutableState<Boolean> = remember { mutableStateOf(false) }) {
    var open by shown
    Box {
        IconAction(Icons.Sort, stringResource(R.string.common_sort_by, choices.getOrNull(chosen)?.let { stringResource(it.label).inSentence() }.orEmpty())) { open = true }
        AppMenu(open, { open = false }) {
            choices.forEachIndexed { i, c ->
                val on = i == chosen
                DropdownMenuItem({
                    Column {
                        Text(stringResource(c.label), style = MaterialTheme.typography.bodyLarge, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (on) Text(stringResource(if (descending) c.down else c.up), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, {
                    open = false
                    c.run()
                }, Modifier.semantics { if (on) stateDescription = tr(R.string.common_sort_chosen) },
                    trailingIcon = { if (on) Icon(if (descending) Icons.Down else Icons.Up, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary) })
            }
            if (switches.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp))
            for (s in switches) DropdownMenuItem({ Text(s.label, style = MaterialTheme.typography.bodyLarge) }, s.run,
                Modifier.semantics { toggleableState = ToggleableState(s.on) }, trailingIcon = { Checkbox(s.on, null) })
        }
    }
}

/** I tre puntini con le loro voci. */
@Composable
fun OverflowMenu(label: String, actions: List<MenuAction>, modifier: Modifier = Modifier) {
    if (actions.isNotEmpty()) RowMenu(label, modifier) { actions }
}

/** I tre puntini di una riga di un elenco: le voci si preparano solo aprendoli. Su un'immagine ([over]) hanno sotto un fondo scuro. */
@Composable
fun RowMenu(label: String, modifier: Modifier = Modifier, over: Boolean = false, actions: () -> List<MenuAction>) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        if (over) IconButton({ open = true }, Modifier.size(48.dp)) {
            Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) { Icon(Icons.More, label, Modifier.size(20.dp), Color.White) }
        } else IconAction(Icons.More, label) { open = true }
        AppMenu(open, { open = false }) {
            actions().forEachIndexed { i, a ->
                if (a.starts && i > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                val color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                DropdownMenuItem(
                    text = { Text(a.label, style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = { Icon(a.icon, null, Modifier.size(22.dp)) },
                    onClick = {
                        open = false
                        a.run()
                    },
                    colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
                )
            }
        }
    }
}

/** Un quadratino colorato con un'icona. */
@Composable
fun IconTile(icon: ImageVector, container: Color, content: Color, size: Dp = 44.dp) {
    Box(Modifier.size(size).background(container, RoundedCornerShape(size / 3.6f)), Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.54f), content) }
}

@Composable
fun kindColors(kind: String): Pair<Color, Color> = when (kind) {
    CasadocFormat.KIND_NOTES -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    CasadocFormat.KIND_VISIT -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    CasadocFormat.KIND_VIDEO -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    else -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
}

fun kindIcon(kind: String) = when (kind) {
    CasadocFormat.KIND_NOTES -> Icons.Document
    CasadocFormat.KIND_VISIT -> Icons.Visit
    CasadocFormat.KIND_VIDEO -> Icons.Film
    else -> Icons.File
}

/** Il tipo di un documento: nel manifesto è una parola fissa, che non si traduce; uno sconosciuto si mostra com'è. */
fun kindName(kind: String) = when (kind) {
    "" -> tr(R.string.library_kind_damaged)
    CasadocFormat.KIND_NOTES -> tr(R.string.library_kind_notes)
    CasadocFormat.KIND_VISIT -> tr(R.string.library_kind_visit)
    CasadocFormat.KIND_VIDEO -> tr(R.string.videodoc_kind)
    else -> kind.replaceFirstChar { it.uppercase() }.replace('-', ' ')
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, count: String? = null) {
    Row(modifier.semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        if (count != null) Text(count, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Una scheda su cui stanno i contenuti. */
@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    if (onClick == null) Surface(modifier, shape, color, content = content) else Surface(onClick, modifier, shape = shape, color = color, content = content)
}

/** Una scheda di un elenco dove tenendo premuto si comincia a scegliere; [selected] null se non si sta scegliendo, [onSelect] null dove non si sceglie. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SelectablePanel(modifier: Modifier, selected: Boolean?, onClick: () -> Unit, onSelect: (() -> Unit)?, content: @Composable () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    val touch = LocalHapticFeedback.current
    Surface(modifier.clip(shape).combinedClickable(onLongClickLabel = if (onSelect != null) stringResource(R.string.common_select) else null, onLongClick = onSelect?.let { select ->
        {
            touch.performHapticFeedback(HapticFeedbackType.LongPress)
            select()
        }
    }, onClick = if (selected == null || onSelect == null) onClick else onSelect).then(if (selected == null) Modifier else Modifier.semantics { this.selected = selected }),
        shape, if (selected == true) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, content = content)
}

/** Un elenco che trascinato verso il basso si ricarica. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(refreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(refreshing, onRefresh, modifier.fillMaxSize(), state, indicator = {
        PullToRefreshDefaults.Indicator(state, refreshing, Modifier.align(Alignment.TopCenter), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.primary)
    }) { content() }
}

/** La barra in alto mentre si sceglie: quanti, tutti, e le azioni. */
@Composable
fun SelectionBar(count: Int, total: Int, onClose: () -> Unit, onAll: () -> Unit, text: String = pluralStringResource(R.plurals.common_selected_count, count, count),
                 all: String = stringResource(R.string.common_select_all), actions: @Composable () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    WrappingBar(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).padding(4.dp), {
        IconAction(Icons.Close, stringResource(R.string.common_clear_selection), onClick = onClose)
        Text(text, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium)
    }) {
        if (count < total) IconAction(Icons.Todo, all, onClick = onAll)
        actions()
    }
}

/**
 * Una riga con [start] a sinistra e i pulsanti [end] a destra. Se accanto ai pulsanti non sta nemmeno la parola più lunga di [start] (schermo
 * stretto, caratteri grandi), i pulsanti vanno sotto.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrappingBar(modifier: Modifier, start: @Composable RowScope.() -> Unit, end: @Composable RowScope.() -> Unit) = FlowRow(modifier, Arrangement.End) {
    Row(Modifier.weight(1f).align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically, content = start)
    Row(Modifier.align(Alignment.CenterVertically), Arrangement.spacedBy(2.dp), Alignment.CenterVertically, end)
}

/** Una striscia che avvisa di qualcosa (sola lettura). */
@Composable
fun Banner(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) {
        Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Una riga toccabile di un foglio dal basso. */
@Composable
fun SheetRow(icon: ImageVector, title: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 24.dp, vertical = 10.dp),
        Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- finestre

@Composable
fun ConfirmDialog(title: String, text: String, action: String, danger: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) = ConfirmDialog(title, text, action, danger, onDismiss, null, onConfirm)

/** [instead] è una scelta più prudente: sta per prima, coi pulsanti uno sotto l'altro. */
@Composable
fun ConfirmDialog(title: String, text: String, action: String, danger: Boolean, onDismiss: () -> Unit, instead: Pair<String, () -> Unit>?, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
    text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
    confirmButton = {
        val confirm = @Composable {
            TextButton({
                onDismiss()
                onConfirm()
            }, colors = if (danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors()) { Text(action) }
        }
        if (instead == null) confirm() else Column(horizontalAlignment = Alignment.End) {
            TextButton({
                onDismiss()
                instead.second()
            }) { Text(instead.first) }
            confirm()
            TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    },
    dismissButton = if (instead != null) null else ({ TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } }),
)

/** Chiede un nome: il testo (di un file, fino a prima dell'estensione) è già selezionato, Invio conferma. */
@Composable
fun NameDialog(title: String, label: String, initial: String, action: String, onDismiss: () -> Unit, chosen: Int = initial.length, onConfirm: (String) -> Unit) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(0, chosen))) }
    val focus = remember { FocusRequester() }
    val valid = value.text.isNotBlank()
    fun confirm() {
        if (!valid) return
        onDismiss()
        onConfirm(value.text.trim())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = {
            OutlinedTextField(value, { if (it.text.length <= CasadocFormat.MAX_TITLE) value = it }, Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { confirm() })
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(::confirm, enabled = valid) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

// ---------------------------------------------------------------- immagini

/** Un'immagine letta da un file: niente ancora, o quello che ne è venuto ([bitmap] null: non si riesce a leggere). */
class Picture(val bitmap: ImageBitmap?)

private val pictures = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}

/** Quelle di [file] non restano in memoria: è entrato in cassaforte. */
fun forgetPictures(file: File) = pictures.snapshot().keys.filter { it.startsWith("${file.path}|") }.forEach { pictures.remove(it) }

/** Legge l'immagine a pezzi più piccoli del vero, al più [side] punti di lato, già raddrizzata; video: un fotogramma. */
@Composable
fun rememberPicture(file: File, side: Int, video: Boolean = false): State<Picture?> = rememberPicture(file.content(), side, video)

/** Come sopra; di un contenuto senza file l'immagine vive quanto chi la mostra. */
@Composable
fun rememberPicture(content: Content, side: Int, video: Boolean = false): State<Picture?> {
    val context = LocalContext.current.applicationContext
    val file = content.file
    val key = if (content.leavesTraces && file != null) "${file.path}|$side|${file.lastModified()}" else null
    return produceState(key?.let(pictures::get)?.let { Picture(it.asImageBitmap()) }, key ?: content) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            val bitmap = try {
                if (file == null) Thumbnails.make(context, content, side)
                else if (video) ThumbnailUtils.createVideoThumbnail(file, Size(side, side), null)
                else Photos.small(file, side)
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
            if (key != null) bitmap?.let { pictures.put(key, it) }
            Picture(bitmap?.asImageBitmap())
        }
    }
}

/** I pulsanti di una barra in basso: icona sopra, etichetta sotto. */
@Composable
fun RowScope.BarButton(icon: ImageVector, label: String, enabled: Boolean = true, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    val shade = if (enabled) color else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Column(
        Modifier.weight(1f).clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 2.dp, vertical = 8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), shade)
        Text(label, style = MaterialTheme.typography.labelMedium.hyphenated(), color = shade, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
