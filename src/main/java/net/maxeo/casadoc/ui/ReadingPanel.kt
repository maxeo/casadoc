package net.maxeo.casadoc.ui

import androidx.annotation.StringRes
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.Sleep
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.audio.SpokenDocument
import net.maxeo.casadoc.audio.SpokenFile
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Il testo di un file del visore a pagine, o perché non si legge. */
class OpenedText(val document: SpokenFile?, val problem: String?)

/** Apre il testo di [file]; null finché ci lavora. */
@Composable
fun rememberSpokenFile(file: File, type: String): OpenedText? {
    val opened by produceState<OpenedText?>(null, file) {
        value = withContext(Dispatchers.IO) {
            try {
                OpenedText(SpokenFile(file, type), null)
            } catch (e: UnreadableException) {
                OpenedText(null, e.message)
            } catch (e: IOException) {
                OpenedText(null, tr(R.string.common_file_damaged))
            } catch (e: RuntimeException) {
                OpenedText(null, tr(R.string.common_file_damaged))
            } catch (e: OutOfMemoryError) {
                OpenedText(null, tr(R.string.common_file_too_large))
            } catch (e: StackOverflowError) {
                OpenedText(null, tr(R.string.common_file_damaged))
            }
        }
    }
    return opened
}

/** Il testo di un file del visore a pagine, da leggere, ascoltare e salvare come audio. */
@Composable
fun SpokenFilePanel(file: File, item: ManifestItem, say: (UiText) -> Unit, export: Boolean = false, howTo: MenuAction? = null, onClose: () -> Unit) {
    val opened = rememberSpokenFile(file, item.type)
    opened?.document?.let { SpeechSession(it, item.title, 0, 0.0) }
    val problem = opened?.problem
    ReadingPanel(item.title, opened?.document, 0, say, onClose, export = export, howTo = howTo, instead = if (problem != null) ({ Note(problem) }) else null)
}

/** Dà alla voce [document] finché la schermata c'è, a partire dalla pagina [page], al punto [at] fra 0 e 1, o da dove si era rimasti. */
@Composable
fun SpeechSession(document: SpokenDocument, title: String, page: Int, at: Double) {
    val context = LocalContext.current
    val app = context.applicationContext as CasadocApp
    DisposableEffect(document) {
        app.speech.load(document, title, page, at)
        // se la schermata si ricrea, per esempio per il tema scuro, si continua
        onDispose { if ((context as? Activity)?.isChangingConfigurations != true && !app.lock.covering) app.speech.stop() }
    }
}

/** A che punto del testo della parte [part] si era, da 0 a 1, nella nota di page.js. */
fun partAt(place: String, part: Int): Double {
    val json = if (place.isEmpty()) return 0.0 else JSONObject(place)
    return if (json.optInt("part") == part) json.optDouble("read", json.optDouble("at", 0.0)).coerceIn(0.0, 1.0) else 0.0
}

/** Quello che si copia di un documento: come si chiama la voce del menu, e il testo con quello che si dice dopo averlo copiato. */
class CopyText(@StringRes val label: Int, val text: () -> Pair<String, UiText>)

/** Le scelte sull'ascolto, uguali sul documento e come solo testo: i pulsanti in alto, le voci del menu e i fogli che si aprono. */
class SpeechMenu(private val title: String, private val document: SpokenDocument?, private val speech: SpeechReader, private val say: (UiText) -> Unit, private val copy: CopyText? = null) {
    private enum class Choice { NONE, VOICE, TIMER, PAGES, AUDIO }

    private var choice by mutableStateOf(Choice.NONE)
    private val ready get() = document != null && speech.paragraph >= 0

    @Composable
    fun Buttons() {
        if (!ready) return
        IconAction(Icons.Timer, stringResource(R.string.audio_sleep_timer), tint = if (speech.sleeping == Sleep.OFF) LocalContentColor.current else MaterialTheme.colorScheme.let { if (LocalContentColor.current == Color.White) it.inversePrimary else it.primary }) { choice = Choice.TIMER }
        if (speech.voices.size > 1) IconAction(Icons.Person, stringResource(R.string.audio_choose_voice)) { choice = Choice.VOICE }
    }

    @Composable
    fun actions(): List<MenuAction> {
        val context = LocalContext.current
        val paragraphs = speech.paragraphs.takeIf { document != null }
        return buildList {
            if (ready) add(MenuAction(Icons.Save, stringResource(R.string.audio_save_as)) {
                if (speech.voice != null) choice = Choice.AUDIO else say(speech.missing ?: UiText(R.string.audio_voice_preparing))
            })
            if (copy != null || !paragraphs.isNullOrEmpty()) add(MenuAction(Icons.Copy, stringResource(copy?.label ?: if (document?.sections == 1) R.string.audio_copy_all else R.string.audio_copy_this)) {
                try {
                    val (text, done) = copy?.text?.invoke() ?: (paragraphs.orEmpty().joinToString("\n\n") { it.text } to UiText(R.string.audio_text_copied))
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, text))
                    say(done)
                } catch (e: RuntimeException) {
                    // oltre circa un megabyte gli appunti di Android non lo accettano
                    say(UiText(R.string.audio_text_too_long))
                }
            })
        }
    }

    fun openPages() {
        choice = Choice.PAGES
    }

    /** I fogli aperti; con [onExport] si apre da sé «Salva come audio», e chiuso quello si va via. */
    @Composable
    fun Sheets(onExport: (() -> Unit)? = null) {
        if (onExport != null && ready && speech.voice != null) LaunchedEffect(document) { choice = Choice.AUDIO }
        val close = { if (onExport != null && choice == Choice.AUDIO) onExport() else choice = Choice.NONE }
        if (document != null) when (choice) {
            Choice.TIMER -> SleepSheet(speech.sleeping, if (document.titles.size > 1) stringResource(document.unit.end) else null, close, speech::setTimer)
            Choice.VOICE -> ChoiceDialog(stringResource(R.string.audio_voice), voiceNames(speech), speech.voice?.name.orEmpty(), close) { name ->
                speech.voices.firstOrNull { it.name == name }?.let(speech::choose)
                close()
            }
            Choice.PAGES -> IndexSheet(stringResource(R.string.audio_index), document.titles.indices.map(document::name), speech.paragraphs?.getOrNull(speech.paragraph)?.page ?: 0, close, speech::toPage)
            Choice.AUDIO -> SaveAsAudio(title, document, speech, say, close)
            Choice.NONE -> Unit
        }
        AudioExportProgress((LocalContext.current.applicationContext as CasadocApp).speechExport, say)
    }
}

/**
 * Un testo da leggere, copiare e ascoltare, aperto alla pagina [page]; la voce lo ha già da [SpeechSession]. Finché c'è, si vede [instead].
 * [copy] dà il testo da copiare, altrimenti quello sullo schermo; [above] sta sopra il testo e [abovePage] sopra ogni pagina. Con [onPage] il
 * menu porta a leggerlo sul documento.
 */
@Composable
fun ReadingPanel(title: String, document: SpokenDocument?, page: Int, say: (UiText) -> Unit, onClose: () -> Unit, copy: CopyText? = null, instead: (@Composable () -> Unit)? = null,
                 export: Boolean = false, howTo: MenuAction? = null, onPage: (() -> Unit)? = null, above: @Composable () -> Unit = {}, abovePage: @Composable (Int) -> Unit = {}) {
    val speech = (LocalContext.current.applicationContext as CasadocApp).speech
    val menu = remember(document, title) { SpeechMenu(title, document, speech, say, copy) }
    val paragraphs = if (document == null) null else speech.paragraphs
    PanelScreen(title, onClose, action = {
        menu.Buttons()
        OverflowMenu(stringResource(R.string.common_more), listOfNotNull(onPage?.let { MenuAction(Icons.Document, stringResource(R.string.audio_read_on_page), run = it) }) + menu.actions() + listOfNotNull(howTo))
        // in basso ci arriva il riquadro dei comandi
    }, insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)) {
        when {
            instead != null -> instead()
            document == null || paragraphs == null -> Loading()
            else -> Column {
                if (export) speech.missing?.let { VoiceProblem(it.toString()) }
                above()
                ReadableText(document, paragraphs, page, speech, abovePage, menu::openPages)
            }
        }
    }
    menu.Sheets(if (export) onClose else null)
}

// Android dà alle voci solo una sigla: si distinguono ascoltandole
@Composable
private fun voiceNames(speech: SpeechReader): List<Pair<String, String>> {
    val countries = speech.voices.map { it.locale.country }.distinct().size > 1
    return speech.voices.mapIndexed { i, v -> v.name to if (countries && v.locale.country.isNotEmpty()) stringResource(R.string.audio_voice_country, i + 1, v.locale.getDisplayCountry(Formats.locale)) else stringResource(R.string.audio_voice_number, i + 1) }
}

@Composable
private fun ReadableText(document: SpokenDocument, paragraphs: List<Paragraph>, page: Int, speech: SpeechReader, abovePage: @Composable (Int) -> Unit, onPages: () -> Unit) {
    val state by speech.state.collectAsState()
    Column {
        // un capitolo nuovo è un altro elenco, dall'inizio
        SelectionContainer(Modifier.weight(1f)) { key(paragraphs) { Paragraphs(document, paragraphs, page, state.playing, speech, abovePage) } }
        if (state.key == null) Text(stringResource(R.string.audio_no_words), Modifier.navigationBarsPadding().padding(20.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        else SpeechDock(document, speech, onPages = onPages)
    }
}

/** I comandi dell'ascolto in fondo allo schermo, sotto al testo o al documento. */
@Composable
fun SpeechDock(document: SpokenDocument, speech: SpeechReader, flat: Boolean = false, onPages: () -> Unit) {
    val state by speech.state.collectAsState()
    val raised = LocalRaised.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }
    val pages = document.titles.size
    val unit = document.unit
    val screen = LocalConfiguration.current
    val low = screen.screenHeightDp < 480
    // di traverso su un telefono i comandi stanno su una riga sola: il posto serve a quello che si legge
    val slim = low && screen.screenWidthDp >= 600 && density.fontScale < 1.6f
    PlayerPanel(low, Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }, flat, { Spacer(Modifier.navigationBarsPadding()) }) {
        val position by rememberPosition(speech, state.key)
        val back = @Composable {
            if (pages > 1) IconAction(Icons.PreviousPage, stringResource(unit.previous)) { speech.page(-1) }
            IconAction(Icons.Left, stringResource(R.string.audio_sentence_previous)) { speech.sentence(-1) }
        }
        val forward = @Composable {
            IconAction(Icons.Right, stringResource(R.string.audio_sentence_next)) { speech.sentence(1) }
            if (pages > 1) IconAction(Icons.NextPage, stringResource(unit.next)) { speech.page(1) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            speech.problem?.let { VoiceProblem(it.toString()) }
            if (slim) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                back()
                Box(Modifier.weight(1f)) { PlayerControls(speech, state, position, compact = true) }
                forward()
            } else {
                PlayerControls(speech, state, position, compact = low || screen.screenWidthDp >= 840)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    back()
                    // riletto a ogni passo della posizione: i minuti che mancano scendono
                    val sleeping = position.let { speech.sleeping; speech.timer.label(unit) }
                    val at = speech.paragraphs?.getOrNull(speech.paragraph)?.page ?: 0
                    val where = if (pages > 1) stringResource(unit.of, at + 1, pages) else null
                    // le pagine di un PDF non hanno titoli: si scorrono e basta
                    val listed = pages > 1 && !document.paged
                    Text(listOfNotNull(where, sleeping).joinToString("\n"),
                        Modifier.weight(1f).then(if (listed) Modifier.heightIn(min = 48.dp).clickable(onClickLabel = stringResource(R.string.audio_open_index), role = Role.Button, onClick = onPages).wrapContentHeight() else Modifier),
                        if (listed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                    forward()
                }
            }
        }
    }
}

/** Al posto dei comandi finché non si può ascoltare: che cosa si aspetta, o perché no. */
@Composable
fun WaitingDock(text: String?, content: (@Composable () -> Unit)? = null) = PlayerPanel(false, flat = true, below = { Spacer(Modifier.navigationBarsPadding()) }) {
    if (content != null) content()
    else Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (text == null) CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = tr(R.string.audio_preparing) }, strokeWidth = 3.dp)
        else Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Paragraphs(document: SpokenDocument, paragraphs: List<Paragraph>, page: Int, playing: Boolean, speech: SpeechReader, abovePage: @Composable (Int) -> Unit) {
    val current = if (speech.started) speech.paragraph else -1
    // si apre sul punto da cui si comincia, o sulla pagina che si stava guardando
    val list = rememberLazyListState(remember { if (speech.paragraph > 0) speech.paragraph else paragraphs.indexOfFirst { it.page >= page }.coerceAtLeast(0) })
    var layout by remember { mutableStateOf<Pair<Int, TextLayoutResult>?>(null) }
    val inside by remember {
        derivedStateOf {
            val at = speech.word?.first ?: return@derivedStateOf 0
            val (which, shown) = layout ?: return@derivedStateOf 0
            if (which != speech.paragraph || at > shown.layoutInput.text.length) return@derivedStateOf 0
            // a mezzi schermi, altrimenti il testo si muoverebbe a ogni riga
            val half = (list.layoutInfo.viewportSize.height / 2).coerceAtLeast(1)
            shown.getLineTop(shown.getLineForOffset(at)).toInt() / half * half
        }
    }
    // in pausa, cambiando frase o pagina, si va a vedere dove si è arrivati
    LaunchedEffect(current) {
        if (current >= 0 && !playing && list.layoutInfo.visibleItemsInfo.none { it.index == current }) list.animateScrollToItem(current, -list.layoutInfo.viewportSize.height / 4)
    }
    FollowingList(list, current, playing, speech.paragraph >= 0, inside = inside) { follow ->
        itemsIndexed(paragraphs) { i, p ->
            ListeningRow(MaterialTheme.colorScheme.primary, i == current, speech.paragraph >= 0 && !p.silent, {
                follow()
                speech.playFrom(i)
            }) {
                if (i == 0) OtherPages(document, speech, -1)
                if (p.page != paragraphs.getOrNull(i - 1)?.page) {
                    if (document.titles.size > 1) Text(document.name(p.page), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    abovePage(p.page)
                }
                if (p.silent) Text(p.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else ParagraphText(p.text, speech.word.takeIf { i == current }) { if (i == speech.paragraph) layout = i to it }
            }
        }
        item { OtherPages(document, speech, 1) }
    }
}

/** Di un testo diviso in gruppi di pagine, ai bordi di uno: per passare a quello accanto anche solo leggendo. */
@Composable
private fun OtherPages(document: SpokenDocument, speech: SpeechReader, by: Int) {
    val to = speech.section + by
    if (!document.paged || to !in 0 until document.sections) return
    if (speech.loading) CircularProgressIndicator(Modifier.padding(8.dp).size(28.dp), strokeWidth = 3.dp)
    else TextButton({ speech.toPage(if (by > 0) document.firstPage(to) else document.firstPage(speech.section) - 1) }) { Text(stringResource(if (by > 0) document.unit.next else document.unit.previous)) }
}

@Composable
private fun ParagraphText(text: String, word: IntRange?, onLayout: (TextLayoutResult) -> Unit) {
    val mark = SpanStyle(background = MaterialTheme.colorScheme.tertiary, color = MaterialTheme.colorScheme.onTertiary)
    Text(buildAnnotatedString {
        append(text)
        if (word != null && !word.isEmpty() && word.last < text.length) addStyle(mark, word.first, word.last + 1)
    }, onTextLayout = onLayout, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun VoiceProblem(problem: String) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(problem, Modifier.weight(1f), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        TextButton({ openVoiceSettings(context) }) { Text(stringResource(R.string.audio_voice_settings)) }
    }
}

private fun openVoiceSettings(context: Context) {
    try {
        context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
    } catch (e: ActivityNotFoundException) {
        // qualche telefono non ha quella pagina da sola
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
