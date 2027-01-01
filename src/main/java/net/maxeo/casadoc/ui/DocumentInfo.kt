package net.maxeo.casadoc.ui

import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.Visit
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.ui.files.InfoLine
import net.maxeo.casadoc.ui.files.exactSize
import net.maxeo.casadoc.ui.files.media
import net.maxeo.casadoc.ui.files.momentText
import java.io.File
import java.time.OffsetDateTime

/** Le informazioni di uno o più documenti della libreria, con in più [facts]; ogni riga si tocca per copiarla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentInfoSheet(model: AppViewModel, documents: List<DocumentSummary>, facts: List<Pair<String, String>> = emptyList(), onDismiss: () -> Unit) {
    val one = documents.singleOrNull()
    val inside by produceState<List<Pair<String, String>>?>(null, documents) {
        value = withContext(Dispatchers.IO) {
            if (one?.file != null) listOf(tr(R.string.common_size) to exactSize(one.size)) + media(one.file)
            else if (one != null) try {
                documentFacts(model.app.library.open(one.id), one.created)
            } catch (e: CasadocException) {
                listOf(tr(R.string.document_problem) to e.message.orEmpty())
            } else listOf(tr(R.string.common_size) to exactSize(documents.sumOf { d -> if (d.file != null) d.size else runCatching { weight(model.app.library.open(d.id).folder) }.getOrDefault(0) }))
        }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.common_info), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (one != null) {
                InfoLine(stringResource(if (one.file != null) R.string.common_name else R.string.common_title), one.title, model::say)
                InfoLine(stringResource(R.string.common_type), listOfNotNull(typeName(one), one.file?.let { FileTypes.mimeOf(it.name) }).joinToString(" · "), model::say)
                one.date?.let { InfoLine(stringResource(R.string.library_document_date), shortDate(it), model::say) }
                InfoLine(stringResource(R.string.common_folder), model.folders.path(one.folder), model::say)
                one.created?.let { InfoLine(stringResource(R.string.common_created), momentText(it), model::say) }
                InfoLine(if (one.touched) stringResource(R.string.document_edited_on_phone) else stringResource(R.string.document_added_on_phone), momentText(one.changed), model::say)
            } else {
                InfoLine(stringResource(R.string.document_chosen), pluralStringResource(R.plurals.library_documents_count, documents.size, documents.size), model::say)
                val recordings = documents.sumOf { it.audioCount }
                if (recordings > 0) InfoLine(stringResource(R.string.common_recordings), stringResource(R.string.document_recordings_total, "$recordings", clock(documents.sumOf { it.audioSeconds })), model::say)
                documents.sumOf { it.attachmentCount }.let { if (it > 0) InfoLine(stringResource(R.string.common_attachments), "$it", model::say) }
            }
            for ((label, text) in inside ?: listOf(stringResource(R.string.common_size) to stringResource(R.string.common_counting))) InfoLine(label, text, model::say)
            for ((label, text) in facts) InfoLine(label, text, model::say)
        }
    }
}

private fun weight(folder: File) = folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/** Quello che si sa di un documento oltre a titolo, tipo e data; [created] è quando è nato nella libreria, già mostrato. */
internal fun documentFacts(d: Document, created: Long? = null): List<Pair<String, String>> = buildList {
    val m = d.manifest
    add(tr(R.string.common_size) to exactSize(weight(d.folder)))
    // la creazione del contenuto, se è un'altra: per un casadoc arrivato da fuori è quando l'hanno scritto
    m.created?.takeIf { c -> created == null || runCatching { OffsetDateTime.parse(c).toInstant().toEpochMilli() / 60_000 != created / 60_000 }.getOrDefault(true) }
        ?.let { add(tr(R.string.document_content_created) to shortInstant(it)) }
    m.modified?.takeIf { it != m.created }?.let { add(tr(R.string.document_content_modified) to shortInstant(it)) }
    d.text?.let { text ->
        val words = Regex("[\\p{L}\\p{N}]+").findAll(text).count()
        if (words > 0) add(tr(R.string.common_text) to Formats.commas(listOf(count(R.plurals.document_words, words), count(R.plurals.document_characters, text.length))))
    }
    d.visit?.let { addAll(visitFacts(it)) }
    fun items(title: String, all: List<ManifestItem>, line: (ManifestItem) -> List<String?>) {
        if (all.isNotEmpty()) add(title to all.joinToString("\n") { x -> tr(R.string.document_item_line, x.title, Formats.commas(line(x).filterNotNull())) })
    }
    items(if (m.audio.size == 1) tr(R.string.common_recording) else tr(R.string.document_recordings_heading, m.audio.size, clock(m.audio.sumOf { it.duration })), m.audio) {
        listOf(clock(it.duration), shortInstant(it.start), FileTypes.extensionOf(it.file), sizeText(d.file(it.file).length()))
    }
    items(if (m.attachments.size == 1) tr(R.string.common_attachment) else tr(R.string.document_attachments_heading, m.attachments.size), m.attachments) {
        listOf(FileTypes.extensionOf(it.file).ifEmpty { it.type }, sizeText(it.size))
    }
    if (m.unknownFeatures.isNotEmpty()) add(tr(R.string.document_read_only) to tr(R.string.document_read_only_text, m.unknownFeatures.joinToString()))
    add(tr(R.string.document_identifier) to d.id)
}

private fun visitFacts(v: Visit) = buildList {
    if (v.people.isNotEmpty()) add(tr(R.string.visit_people) to v.people.joinToString { p -> p.name + (p.role?.let { " ($it)" } ?: "") })
    listOfNotNull(
        v.notes.size.takeIf { it > 0 }?.let { count(R.plurals.visit_notes_count, it) },
        v.todos.size.takeIf { it > 0 }?.let {
            val all = count(R.plurals.visit_todos_count, it)
            val done = v.todos.count { t -> t.done }
            if (done > 0) tr(R.string.visit_todos_done, all, Formats.number(done.toLong())) else all
        },
        v.sections.count { !it.isEmpty }.takeIf { it > 0 }?.let { count(R.plurals.visit_sections_count, it) },
    ).takeIf { it.isNotEmpty() }?.let { add(tr(R.string.visit_from_visit) to Formats.commas(it)) }
    if (v.turns.isNotEmpty()) add(tr(R.string.visit_transcript) to count(R.plurals.visit_turns_count, v.turns.size))
}

private fun count(@PluralsRes id: Int, n: Int) = trCount(id, n, Formats.number(n.toLong()))
