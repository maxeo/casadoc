package net.maxeo.casadoc.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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

private enum class Choice { NONE, VOICE, TIMER, PAGES, AUDIO }

/** Il testo di un file del visore a pagine, o perché non si legge. */
private class OpenedText(val document: SpokenFile?, val problem: String?)

/** Il testo di un file del visore a pagine, da leggere e ascoltare a partire da quello che si guardava: la parte [part], al punto [at]. */
@Composable
fun SpokenFilePanel(file: File, item: ManifestItem, part: Int, at: Double, say: (UiText) -> Unit, export: Boolean = false, howTo: MenuAction? = null, onClose: () -> Unit) {
    val opened by produceState<OpenedText?>(null, file) {
        value = withContext(Dispatchers.IO) {
            try {
                OpenedText(SpokenFile(file, item.type), null)
            } catch (e: UnreadableException) {
                OpenedText(null, e.message)
            } catch (e: IOException) {
                OpenedText(null, tr(R.string.common_file_damaged))
            } catch (e: RuntimeException) {
                OpenedText(null, tr(R.string.common_file_damaged))
            } catch (e: OutOfMemoryError) {
                OpenedText(null, tr(R.string.common_file_too_large))
            }
        }
    }
    val problem = opened?.problem
    ReadingPanel(item.title, opened?.document, part, at, say, onClose, export = export, howTo = howTo, instead = if (problem != null) ({ Note(problem) }) else null)
}

/** A che punto del testo della parte [part] si era, da 0 a 1, nella nota di page.js. */
fun partAt(place: String, part: Int): Double {
    val json = if (place.isEmpty()) return 0.0 else JSONObject(place)
    return if (json.optInt("part") == part) json.optDouble("read", json.optDouble("at", 0.0)).coerceIn(0.0, 1.0) else 0.0
}

/**
 * Un testo da leggere, copiare e ascoltare, aperto alla pagina [page], al punto [at] fra 0 e 1. Finché c'è, si vede [instead]. [copy] dà il testo
 * da copiare, altrimenti quello sullo schermo; [above] sta sopra il testo e [abovePage] sopra ogni pagina.
 */
@Composable
fun ReadingPanel(title: String, document: SpokenDocument?, page: Int, at: Double, say: (UiText) -> Unit, onClose: () -> Unit, copy: (() -> String)? = null, instead: (@Composable () -> Unit)? = null,
                 export: Boolean = false, howTo: MenuAction? = null, above: @Composable () -> Unit = {}, abovePage: @Composable (Int) -> Unit = {}) {
    val context = LocalContext.current
    val app = context.applicationContext as CasadocApp
    val speech = app.speech
    var choice by remember { mutableStateOf(Choice.NONE) }
    if (document != null) DisposableEffect(document) {
        speech.load(document, title, page, at)
        // se la schermata si ricrea, per esempio per il tema scuro, si continua
        onDispose { if ((context as? Activity)?.isChangingConfigurations != true && !app.lock.covering) speech.stop() }
    }
    val paragraphs = if (document == null) null else speech.paragraphs
    PanelScreen(title, onClose, action = {
        if (document != null && speech.paragraph >= 0) {
            val tint = if (speech.sleeping == Sleep.OFF) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary
            IconAction(Icons.Timer, stringResource(R.string.audio_sleep_timer), tint = tint) { choice = Choice.TIMER }
            if (speech.voices.size > 1) IconAction(Icons.Person, stringResource(R.string.audio_choose_voice)) { choice = Choice.VOICE }
        }
        fun copyText() {
            try {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, copy?.invoke() ?: paragraphs.orEmpty().joinToString("\n\n") { it.text }))
                say(UiText(R.string.audio_text_copied))
            } catch (e: RuntimeException) {
                // oltre circa un megabyte gli appunti di Android non lo accettano
                say(UiText(R.string.audio_text_too_long))
            }
        }
        OverflowMenu(stringResource(R.string.common_more), buildList {
            if (document != null && speech.paragraph >= 0) add(MenuAction(Icons.Save, stringResource(R.string.audio_save_as)) {
                if (speech.voice != null) choice = Choice.AUDIO else say(speech.missing ?: UiText(R.string.audio_voice_preparing))
            })
            if (copy != null || !paragraphs.isNullOrEmpty()) add(MenuAction(Icons.Copy, if (copy != null || document?.sections == 1) stringResource(R.string.audio_copy_all) else stringResource(R.string.audio_copy_this), run = ::copyText))
            howTo?.let(::add)
        })
        // in basso ci arriva il riquadro dei comandi
    }, insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)) {
        when {
            instead != null -> instead()
            document == null || paragraphs == null -> Loading()
            else -> Column {
                if (export) speech.missing?.let { VoiceProblem(it.toString()) }
                above()
                ReadableText(document, paragraphs, page, speech, abovePage) { choice = Choice.PAGES }
            }
        }
    }
    if (export && document != null && speech.voice != null && speech.paragraph >= 0) {
        androidx.compose.runtime.LaunchedEffect(document) { choice = Choice.AUDIO }
    }
    val close = { if (export && choice == Choice.AUDIO) onClose() else choice = Choice.NONE }
    if (document != null) when (choice) {
        Choice.TIMER -> ChoiceDialog(stringResource(R.string.audio_stop_reading), Sleep.entries.filter { it != Sleep.PAGE || document.titles.size > 1 }.map { it.name to stringResource(if (it == Sleep.PAGE) document.unit.end else it.label) }, speech.sleeping.name, close) {
            speech.setTimer(Sleep.valueOf(it))
            close()
        }
        Choice.VOICE -> ChoiceDialog(stringResource(R.string.audio_voice), voiceNames(speech), speech.voice?.name.orEmpty(), close) { name ->
            speech.voices.firstOrNull { it.name == name }?.let(speech::choose)
            close()
        }
        Choice.PAGES -> IndexSheet(stringResource(R.string.audio_index), document.titles.indices.map(document::name), paragraphs?.getOrNull(speech.paragraph)?.page ?: 0, close, speech::toPage)
        Choice.AUDIO -> SaveAsAudio(title, document, speech, say, close)
        Choice.NONE -> Unit
    }
    AudioExportProgress(app.speechExport, say)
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
    val pages = document.titles.size
    val raised = LocalRaised.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }

    BoxWithConstraints {
        val low = maxHeight < 420.dp
        val roomy = maxWidth >= 840.dp
        Column {
            // un capitolo nuovo è un altro elenco, dall'inizio
            SelectionContainer(Modifier.weight(1f)) { key(paragraphs) { Paragraphs(document, paragraphs, page, state.playing, speech, abovePage) } }
            if (state.key == null) Text(stringResource(R.string.audio_no_words), Modifier.navigationBarsPadding().padding(20.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            else PlayerPanel(low, Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }, { Spacer(Modifier.navigationBarsPadding()) }) {
                val position by rememberPosition(speech, state.key)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    speech.problem?.let { VoiceProblem(it.toString()) }
                    PlayerControls(speech, state, position, compact = low || roomy)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        val unit = document.unit
                        if (pages > 1) IconAction(Icons.PreviousPage, stringResource(unit.previous)) { speech.page(-1) }
                        IconAction(Icons.Left, stringResource(R.string.audio_sentence_previous)) { speech.sentence(-1) }
                        // riletto a ogni passo della posizione: i minuti che mancano scendono
                        val sleeping = position.let { speech.sleeping; speech.timer.label(unit) }
                        val at = paragraphs.getOrNull(speech.paragraph)?.page ?: 0
                        val where = if (pages > 1) stringResource(unit.of, at + 1, pages) else null
                        // le pagine di un PDF non hanno titoli: si scorrono e basta
                        val listed = pages > 1 && document.sections > 1
                        Text(listOfNotNull(where, sleeping).joinToString("\n"),
                            Modifier.weight(1f).then(if (listed) Modifier.heightIn(min = 48.dp).clickable(onClickLabel = stringResource(R.string.audio_open_index), role = Role.Button, onClick = onPages).wrapContentHeight() else Modifier),
                            if (listed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                        IconAction(Icons.Right, stringResource(R.string.audio_sentence_next)) { speech.sentence(1) }
                        if (pages > 1) IconAction(Icons.NextPage, stringResource(unit.next)) { speech.page(1) }
                    }
                }
            }
        }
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
                if (p.page != paragraphs.getOrNull(i - 1)?.page) {
                    if (document.titles.size > 1) Text(document.name(p.page), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    abovePage(p.page)
                }
                if (p.silent) Text(p.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else ParagraphText(p.text, speech.word.takeIf { i == current }) { if (i == speech.paragraph) layout = i to it }
            }
        }
    }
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
