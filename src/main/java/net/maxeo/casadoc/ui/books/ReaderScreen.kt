package net.maxeo.casadoc.ui.books

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import kotlin.math.ceil
import net.maxeo.casadoc.audio.AudioPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.Sleep
import net.maxeo.casadoc.books.BookListening
import net.maxeo.casadoc.books.ChapterMatch
import net.maxeo.casadoc.books.TextChapter
import net.maxeo.casadoc.books.BookSession
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.books.Look
import net.maxeo.casadoc.books.Narrator
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.PlayButton
import net.maxeo.casadoc.ui.SeekBar
import net.maxeo.casadoc.ui.SkipButton
import net.maxeo.casadoc.ui.SpeedButton
import net.maxeo.casadoc.ui.ViewerPage
import net.maxeo.casadoc.ui.OldWebView
import net.maxeo.casadoc.ui.WebEngine
import net.maxeo.casadoc.format.clock

/** Lo sfondo del testo: quello del tema dell'app, seppia o nero. */
enum class Paper(val label: Int) { THEME(R.string.books_paper_theme), SEPIA(R.string.books_paper_sepia), BLACK(R.string.books_paper_black) }

/** Le grandezze del testo, in pixel della pagina: il carattere grande del telefono le ingrandisce ancora. */
val TEXT_SIZES = listOf(15, 17, 20, 23, 27)

/** Il lettore: in alto capitolo e libro, segnalibro, carattere e indice; in mezzo il testo (o la copertina); in basso l'ascolto. */
@Composable
fun ReaderScreen(model: AppViewModel, books: Books, session: BookSession, onLinkAudio: () -> Unit) {
    val context = LocalContext.current
    val listening = books.listening
    val prefs = remember { context.getSharedPreferences("books", Context.MODE_PRIVATE) }
    var size by rememberSaveable { mutableIntStateOf(prefs.getInt(SIZE, 17).takeIf { it in TEXT_SIZES } ?: 17) }
    var paper by rememberSaveable { mutableStateOf(Paper.entries.firstOrNull { it.name == prefs.getString(PAPER, null) } ?: Paper.THEME) }
    var sheet by rememberSaveable { mutableStateOf<ReaderSheet?>(null) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val look = Look(size, when (paper) {
        Paper.THEME -> if (dark) "dark" else "light"
        Paper.SEPIA -> "sepia"
        Paper.BLACK -> "black"
    })
    session.look = look
    LaunchedEffect(look) { session.applyLook(look) }
    LightSystemIcons(false)
    BackHandler { if (sheet != null) sheet = null else model.closeBook() }
    val info = session.info
    LaunchedEffect(info) {
        if (info != null && books.listenOnOpen) {
            books.listened()
            listening.start(session, listening.preferred(session))
        }
        if (info != null && info.text && books.narratorOnOpen) {
            books.narratorOnOpen = false
            sheet = ReaderSheet.NARRATOR
        }
    }
    val audio = session.audio
    LaunchedEffect(audio) {
        if (audio == null || !session.askMatch || info == null) return@LaunchedEffect
        session.askMatch = false
        val sure = withContext(Dispatchers.Default) { ChapterMatch.match(info.chapters.mapIndexed { i, t -> TextChapter(t, info.sizes[i]) }, audio.parts()).sure }
        if (sure) model.say(UiText(R.string.books_audio_linked)) else sheet = ReaderSheet.MATCH
    }
    val colors = MaterialTheme.colorScheme
    val paperColor = when (look.theme) {
        "sepia" -> Color(0xFFF6ECD9)
        "black" -> Color.Black
        "dark" -> Color(0xFF17181A)
        else -> Color.White
    }
    Column(Modifier.fillMaxSize().background(colors.background).clickable(remember { MutableInteractionSource() }, null) { }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
        TopBar(model, session, info != null, model::closeBook) { sheet = it }
        Box(Modifier.weight(1f).fillMaxWidth().background(paperColor), Alignment.Center) {
            val problem = session.problem
            when {
                problem != null -> Note(problem)
                info == null -> Loading()
                info.text -> TextPage(model, session, listening, paperColor)
                else -> BookCover(info.title, info.author, books.shelf.coverOf(info.key).takeIf { it.isFile }?.path, Modifier.widthIn(max = 220.dp).padding(24.dp), large = true)
            }
        }
        if (info != null) Dock(session, listening, onLinkAudio) { sheet = it }
        else Box(Modifier.navigationBarsPadding())
    }
    if (info != null) sheet?.let { shown ->
        ReaderSheets(model, books, session, shown, size, paper, {
            size = it
            prefs.edit().putInt(SIZE, it).apply()
        }, {
            paper = it
            prefs.edit().putString(PAPER, it.name).apply()
        }, onLinkAudio, { sheet = it }) { sheet = null }
    }
}

@Composable
private fun TopBar(model: AppViewModel, session: BookSession, ready: Boolean, onBack: () -> Unit, onSheet: (ReaderSheet) -> Unit) {
    val info = session.info
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Back, stringResource(R.string.common_back), onClick = onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            val chapter = info?.let { it.entry(session.place.chapter)?.title ?: it.name(session.place.chapter) }
            Text(chapter ?: session.shownTitle, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chapter != null) Text(info.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ready && info != null) {
            val marked = session.marked
            IconAction(if (marked) BookIcons.Marked else BookIcons.Mark, stringResource(if (marked) R.string.books_bookmark_remove else R.string.books_bookmark_add),
                tint = if (marked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) {
                model.say(UiText(if (session.toggleBookmark()) R.string.books_bookmark_added else R.string.books_bookmark_removed))
            }
            if (info.text) IconAction(Icons.Letter, stringResource(R.string.books_look)) { onSheet(ReaderSheet.LOOK) }
            IconAction(Icons.List, stringResource(R.string.audio_index)) { onSheet(ReaderSheet.CONTENTS) }
            // collegare l'audiolibro serve di rado: sta nel menu, e porta a «Chi legge» come «cambia»
            if (info.text) OverflowMenu(stringResource(R.string.common_more), listOf(
                MenuAction(BookIcons.Ear, stringResource(if (session.record.audio == null) R.string.books_link_audio else R.string.books_change_audio)) { onSheet(ReaderSheet.NARRATOR) },
            ))
        }
    }
}

/** Il testo impaginato del libro, nella pagina del visore guidata da book.js. */
@Composable
private fun TextPage(model: AppViewModel, session: BookSession, listening: BookListening, paper: Color) {
    val context = LocalContext.current
    if (remember { WebEngine.tooOld(context) }) return OldWebView(if (paper.luminance() < 0.5f) Color.White else Color.Black)
    var attempt by remember { mutableIntStateOf(0) }
    val page = remember(session, attempt) { ViewerPage(context, session.file.content(), "", model, "", reader = session.bridge) }
    DisposableEffect(page) {
        session.run = page::run
        onDispose {
            if (session.run != null) session.run = null
            page.close()
        }
    }
    LaunchedEffect(page.opened) { if (page.opened != null) listening.redraw() }
    LaunchedEffect(page.lost) { if (page.lost) attempt++ }
    val problem = page.problem ?: page.opened?.error
    if (problem != null) Column(Modifier.padding(32.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Text(problem, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (page.problem != null) Button({ attempt++ }) { Text(stringResource(R.string.common_retry)) }
    } else key(page) {
        AndroidView({ page.view.apply { setBackgroundColor(paper.toArgb()) } }, Modifier.fillMaxSize(), update = { it.setBackgroundColor(paper.toArgb()) })
    }
}

/** In basso: a riposo «Ascolta da qui»; mentre si ascolta, la barra del tempo e i comandi. */
@Composable
private fun Dock(session: BookSession, listening: BookListening, onLinkAudio: () -> Unit, onSheet: (ReaderSheet) -> Unit) {
    val info = session.info ?: return
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(color = colors.outlineVariant)
            if (session.missing.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.books_audio_missing), Modifier.weight(1f), colors.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onLinkAudio, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.books_relink)) }
            }
            if (listening.session !== session || !listening.active) Rest(session, listening)
            else Active(session, listening, onSheet)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Rest(session: BookSession, listening: BookListening) {
    val info = session.info ?: return
    // coi caratteri grandi su uno schermo stretto il pulsante va sotto, se no alla scritta non resta posto
    FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp, Alignment.End)) {
        val done = stringResource(R.string.books_of_book, bookPercent(info.progress(session.place)))
        // quanto manca alla fine del capitolo, in minuti di lettura dal testo che c'è già
        val chapter = session.place.chapter
        val words by produceState<Int?>(null, chapter) {
            value = withContext(Dispatchers.IO) { runCatching { session.spoken?.text(chapter)?.paragraphs?.sumOf { WORD.findAll(it.text).count() } }.getOrNull() }
        }
        val minutes = words?.takeIf { it > 0 && !session.place.byTime }?.let { maxOf(1, ceil(it * (1 - session.place.at) / WORDS_PER_MINUTE).toInt()) }
        val left = minutes?.let { pluralStringResource(R.plurals.books_minutes_left, it, it) }
        Text(if (left != null) "$done\n$left" else done, Modifier.weight(1f).widthIn(min = 96.dp).align(Alignment.CenterVertically), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Button({ listening.start(session, listening.preferred(session)) }, Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically), contentPadding = PaddingValues(horizontal = 20.dp)) {
            Icon(BookIcons.Ear, null, Modifier.size(18.dp))
            Text(stringResource(R.string.books_listen_from_here), Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun Active(session: BookSession, listening: BookListening, onSheet: (ReaderSheet) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var dragging by remember { mutableStateOf<Double?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SeekBar(listening.position, listening.duration, listening::seek, Modifier.fillMaxWidth()) { dragging = it }
        Row(Modifier.fillMaxWidth()) {
            val at = dragging ?: listening.position
            Text(clock(at), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text("−" + clock((listening.duration - at).coerceAtLeast(0.0)), Modifier.weight(1f), colors.onSurfaceVariant, textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium)
        }
        // in orizzontale sul telefono lo spazio in altezza è poco: chi legge va sulla riga dei comandi, e la nota dei capitoli si tace
        val low = LocalConfiguration.current.screenHeightDp < 480
        val narrator: @Composable () -> Unit = {
            if (session.info?.text == true) TextButton({ onSheet(ReaderSheet.NARRATOR) }, Modifier.heightIn(min = 48.dp)) {
                Icon(if (listening.narrator == Narrator.AUDIO) BookIcons.Ear else Icons.Wave, null, Modifier.size(16.dp), colors.onSurfaceVariant)
                Text(stringResource(R.string.books_narrator_change, stringResource(if (listening.narrator == Narrator.AUDIO) R.string.books_audiobook else R.string.books_phone_voice)),
                    Modifier.padding(start = 6.dp), colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            SpeedButton(listening.speed, listening::chooseSpeed)
            SkipButton(false) { listening.skip(-AudioPlayer.SKIP) }
            PlayButton(listening.playing, if (low) 48.dp else 58.dp, waiting = listening.waiting, onClick = listening::toggle)
            SkipButton(true) { listening.skip(AudioPlayer.SKIP) }
            IconAction(Icons.Timer, stringResource(R.string.audio_sleep_timer), tint = if (listening.sleep == Sleep.OFF) colors.onSurface else colors.primary) { onSheet(ReaderSheet.TIMER) }
            if (low) narrator()
        }
        if (listening.byChapter && !low) Text(stringResource(R.string.books_by_chapter), color = colors.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
        if (!low) narrator()
    }
}

private const val WORDS_PER_MINUTE = 220.0
private val WORD = Regex("\\S+")
private const val SIZE = "size"
private const val PAPER = "paper"
