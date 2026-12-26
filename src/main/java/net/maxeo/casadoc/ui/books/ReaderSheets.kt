package net.maxeo.casadoc.ui.books

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.BookPlace
import net.maxeo.casadoc.books.BookSession
import net.maxeo.casadoc.books.BookSleep
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.books.Narrator
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.ui.ChoiceSheet
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetTitle

/** I fogli del lettore. */
enum class ReaderSheet { CONTENTS, LOOK, TIMER, NARRATOR, MATCH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSheets(model: AppViewModel, books: Books, session: BookSession, sheet: ReaderSheet, size: Int, paper: Paper, onSize: (Int) -> Unit, onPaper: (Paper) -> Unit,
                 onLinkAudio: () -> Unit, onSheet: (ReaderSheet) -> Unit, onClose: () -> Unit) {
    val listening = books.listening
    when (sheet) {
        ReaderSheet.TIMER -> ChoiceSheet(stringResource(R.string.books_sleep), BookSleep.entries, listening.sleep, onClose, listening::chooseSleep) {
            Text(stringResource(it.label), style = MaterialTheme.typography.bodyLarge)
        }
        else -> ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = sheet != ReaderSheet.LOOK), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            when (sheet) {
                ReaderSheet.CONTENTS -> Contents(session, books, onClose)
                ReaderSheet.LOOK -> LookChoice(size, paper, onSize, onPaper)
                ReaderSheet.NARRATOR -> NarratorChoice(session, books, onLinkAudio, onSheet, onClose)
                ReaderSheet.MATCH -> Matching(model, session, books, onClose)
                ReaderSheet.TIMER -> Unit
            }
        }
    }
}

/** L'indice, coi capitoli finiti, e i segnalibri. */
@Composable
private fun Contents(session: BookSession, books: Books, onClose: () -> Unit) {
    val info = session.info ?: return
    val here = info.entry(session.place.chapter)
    val list = rememberLazyListState(maxOf(0, info.contents.indexOf(here) - 3))
    val listening = books.listening
    fun go(place: BookPlace) {
        onClose()
        // mentre si ascolta, chi legge va lì; altrimenti ci va la pagina
        if (listening.session === session && listening.active) listening.start(session, listening.narrator!!, place) else session.go(place)
    }
    SheetTitle(stringResource(R.string.audio_index))
    LazyColumn(Modifier.navigationBarsPadding(), list) {
        itemsIndexed(info.contents) { _, entry ->
            val current = entry === here
            val done = entry.chapter < session.place.chapter
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                if (listening.session === session && listening.active || entry.anchor.isEmpty()) go(BookPlace(entry.chapter))
                else {
                    onClose()
                    session.goTo(entry)
                }
            }.heightIn(min = 52.dp).padding(start = 24.dp + 16.dp * minOf(entry.level, 4), end = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(entry.title, Modifier.weight(1f), if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (current) FontWeight.Bold else null, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (current) Text(stringResource(R.string.books_you_are_here), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                else if (done) Icon(Icons.Check, stringResource(R.string.books_chapter_done), Modifier.size(20.dp), MaterialTheme.colorScheme.secondary)
            }
        }
        item {
            Text(stringResource(R.string.books_bookmarks), Modifier.padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
            if (session.record.bookmarks.isEmpty()) Text(stringResource(R.string.books_no_bookmarks), Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        itemsIndexed(session.record.bookmarks) { _, mark ->
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { go(mark.place) }.heightIn(min = 52.dp).padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(info.entry(mark.place.chapter)?.title ?: info.name(mark.place.chapter), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (mark.text.isNotBlank()) Text("«${mark.text.take(60)}…»", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconAction(Icons.Close, stringResource(R.string.books_bookmark_remove)) { session.removeBookmark(mark) }
            }
        }
        item { Box(Modifier.padding(bottom = 16.dp)) }
    }
}

/** Grandezza del testo e sfondo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LookChoice(size: Int, paper: Paper, onSize: (Int) -> Unit, onPaper: (Paper) -> Unit) = Column(Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.books_look), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.books_text_size), style = MaterialTheme.typography.titleSmall)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        TEXT_SIZES.forEachIndexed { i, n ->
            val label = stringResource(R.string.books_text_size_step, i + 1)
            SegmentedButton(n == size, { onSize(n) }, SegmentedButtonDefaults.itemShape(i, TEXT_SIZES.size), Modifier.semantics { contentDescription = label }, icon = {}) {
                Text("A", fontSize = (11 + i * 3).sp)
            }
        }
    }
    Text(stringResource(R.string.books_paper), style = MaterialTheme.typography.titleSmall)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Paper.entries.forEachIndexed { i, p ->
            SegmentedButton(p == paper, { onPaper(p) }, SegmentedButtonDefaults.itemShape(i, Paper.entries.size), icon = {}) { Text(stringResource(p.label), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Chi legge: l'audiolibro o la voce del telefono, e il collegamento all'audiolibro. */
@Composable
private fun NarratorChoice(session: BookSession, books: Books, onLinkAudio: () -> Unit, onSheet: (ReaderSheet) -> Unit, onClose: () -> Unit) {
    val listening = books.listening
    val link = session.record.audio
    SheetTitle(stringResource(R.string.books_who_reads))
    Column(Modifier.selectableGroup().navigationBarsPadding().padding(bottom = 16.dp)) {
        val audioDetail = when {
            link == null && session.narrated -> stringResource(R.string.books_audio_inside)
            link == null -> stringResource(R.string.books_no_audiobook)
            session.missing.isNotEmpty() -> stringResource(R.string.books_audio_missing)
            link.files.size == 1 -> stringResource(R.string.books_one_file)
            else -> pluralStringResource(R.plurals.books_files_linked, link.files.size, link.files.size)
        }
        Option(stringResource(R.string.books_audiobook), audioDetail, listening.narrator == Narrator.AUDIO, enabled = (link != null || session.narrated) && session.missing.isEmpty()) {
            onClose()
            listening.switch(session, Narrator.AUDIO)
        }
        Option(stringResource(R.string.books_phone_voice), stringResource(R.string.books_phone_voice_detail), listening.narrator == Narrator.VOICE) {
            onClose()
            listening.switch(session, Narrator.VOICE)
        }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
            onClose()
            onLinkAudio()
        }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(Icons.Link, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (link == null) R.string.books_link_audio else R.string.books_change_audio), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.books_link_audio_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (link != null && session.audio != null) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onSheet(ReaderSheet.MATCH) }
            .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(Icons.List, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.books_matching), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Option(title: String, detail: String, chosen: Boolean, enabled: Boolean = true, onChoose: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(chosen, enabled, Role.RadioButton, onChoose).heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        RadioButton(chosen, null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** L'abbinamento fra le parti dell'audiolibro e i capitoli, da correggere a mano. */
@Composable
private fun Matching(model: AppViewModel, session: BookSession, books: Books, onClose: () -> Unit) {
    val info = session.info ?: return
    val audio = session.audio ?: return
    val link = session.record.audio ?: return
    val chosen = remember(audio) { mutableStateListOf(*books.listening.chapters(session, audio).toTypedArray()) }
    var editing by remember { mutableStateOf(-1) }
    SheetTitle(stringResource(R.string.books_matching))
    Text(stringResource(R.string.books_matching_detail), Modifier.padding(horizontal = 24.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    LazyColumn(Modifier.heightIn(max = 480.dp)) {
        itemsIndexed(audio.sections) { i, section ->
            val chapter = chosen.getOrElse(i) { -1 }
            val label = if (chapter < 0) stringResource(R.string.books_no_chapter) else info.name(chapter)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { editing = i }.semantics { stateDescription = label }
                .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(section.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(clock(section.length), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(label, Modifier.weight(1f), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), Arrangement.End) {
        Button({
            session.link(link.copy(chapters = chosen.toList()))
            books.listening.remap()
            model.say(net.maxeo.casadoc.l10n.UiText(R.string.books_matching_saved))
            onClose()
        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_save)) }
    }
    if (editing >= 0) {
        val at = editing
        val choices = listOf(-1) + info.chapters.indices
        ChoiceSheet(audio.sections[at].title, choices, chosen.getOrElse(at) { -1 }, { editing = -1 }, { chosen[at] = it }) {
            Text(if (it < 0) stringResource(R.string.books_no_chapter) else info.name(it), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
