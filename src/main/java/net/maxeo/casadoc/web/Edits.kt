package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.CsvTable
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.edit.LineEndings
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.edit.TextFiles
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText

/**
 * Testi e tabelle modificati dal browser, scritti con le regole dell'app: gli a capo, la codifica e le caselle non toccate restano com'erano.
 * Fra aprire e salvare non si tiene niente: la pagina rimanda l'impronta di quello che aveva letto, e se intanto il file è cambiato non si scrive
 * sopra a nessuna delle due versioni.
 */
internal object Edits {
    /** [name] si può modificare come testo; una tabella anche a caselle. */
    fun can(name: String, kind: FileKind, size: Long) = size <= EditableText.MAX_BYTES && TextFiles.canEdit(name, "", kind)

    /** Un testo da modificare: com'è nel file, la sua impronta e, se è una tabella che ci sta, le caselle. */
    class Draft(val name: String, val raw: String, val digest: String, val table: CsvTable?)

    fun open(shelf: Shelf, at: String, asText: Boolean): Draft {
        val note = shelf.note(at)
        val name = note?.let { it.title + ".md" } ?: shelf.serve(at).name
        val bytes = shelf.read(at, EditableText.MAX_BYTES)
        if (note == null) check(name, bytes)
        val raw = EditableText.read(bytes).text
        val separator = if (asText || note != null || !TextFiles.isTable(name)) null else CsvTable.separatorOf(shelf.serve(at).source, FileTypes.extensionOf(name))
        return Draft(name, raw, digest(bytes), separator?.let { CsvTable.parse(raw, it) })
    }

    private fun check(name: String, bytes: ByteArray) {
        if (!can(name, FileTypes.kindOf(bytes.copyOf(minOf(bytes.size, FileTypes.HEAD)), name), bytes.size.toLong())) throw FileProblem(UiText(R.string.edit_not_text))
    }

    /** Quello che vuole l'editor per cominciare (web/src/editor.ts). */
    fun start(d: Draft, words: String): JsonObject {
        val text = LineEndings.plain(d.raw)
        val markdown = TextFiles.isMarkdown(d.name)
        val mode = LiveText.modeOf(d.name, text.length, false)
        return JsonObject("start" to JsonObject("text" to JsonText(text), "from" to JsonNumber(0), "to" to JsonNumber(0), "top" to JsonNumber(0), "mode" to JsonText(mode.script), "name" to JsonText(d.name),
            "markdown" to JsonBool(markdown), "formats" to JsonBool(markdown && text.length <= LiveText.MAX_LIVE), "wrap" to JsonBool(true), "focus" to JsonBool(true), "images" to JsonArray(emptyList())), "words" to JsonText(words))
    }

    fun table(t: CsvTable) = JsonObject("separator" to JsonText("${t.separator}"), "rows" to JsonArray((0 until t.rowCount).map { r -> JsonArray((0 until t.columnCount).map { c -> JsonText(t[r, c]) }) }))

    /**
     * Salva quello che dice [b]: il testo, o i passi fatti sulla tabella. Con `both` lo mette in un file nuovo accanto; se no scrive solo se il file è
     * ancora quello di `digest`, e altrimenti risponde `conflict` senza toccare niente. Quello che si riscrive va nel Cestino, se non è già di chi salva:
     * [written] sono le impronte di quello che ha scritto lui.
     */
    fun save(shelf: Shelf, at: String, b: JsonObject, written: MutableSet<String>, passage: Passage): JsonObject {
        val expected = b["digest"].text ?: throw HttpProblem(400)
        val both = (b["both"] as? JsonBool)?.value == true
        val now = shelf.read(at, EditableText.MAX_BYTES)
        if (shelf.note(at) == null) check(shelf.serve(at).name, now)
        val same = digest(now) == expected
        if (!same && !both) return JsonObject("conflict" to JsonBool(true))
        val current = EditableText.read(now)
        // sul telefono è cambiato: gli a capo e le caselle si ritrovano in quello che la pagina aveva letto
        val base = if (same) current.text else b["base"].text ?: throw HttpProblem(400)
        val steps = b["steps"] as? JsonArray
        val text = if (steps == null) LineEndings.restore(base, b["text"].text ?: throw HttpProblem(400)) else {
            val table = CsvTable.parse(base, b["separator"].text?.singleOrNull() ?: throw HttpProblem(400)) ?: throw HttpProblem(400)
            if (steps.items.size > MAX_STEPS) throw FileProblem(UiText(R.string.web_too_many_steps))
            steps.items.fold(table) { t, s ->
                passage.check()
                step(t, (s as? JsonArray)?.items ?: throw HttpProblem(400))
            }.text()
        }
        val (bytes, _) = current.encoding.encode(text)
        if (bytes.size > EditableText.MAX_BYTES) throw FileProblem(EditableText.TOO_LONG)
        val mark = digest(bytes)
        if (both) return shelf.beside(at, bytes).also { written += "${it.at} $mark" }.let { JsonObject("name" to JsonText(it.name), "at" to JsonText(it.at), "digest" to JsonText(mark), "base" to JsonText(text)) }
        if (mark != expected && "$at $expected" !in written) shelf.keep(at, now)
        if (!shelf.write(at, bytes, expected)) return JsonObject("conflict" to JsonBool(true))
        written += "$at $mark"
        return JsonObject("digest" to JsonText(mark), "base" to JsonText(text))
    }

    private fun step(t: CsvTable, s: List<JsonValue>): CsvTable {
        fun number(i: Int, below: Int) = (s.getOrNull(i) as? JsonNumber)?.raw?.toIntOrNull()?.takeIf { it in 0 until below } ?: throw HttpProblem(400)
        val new = when (s.firstOrNull().text) {
            "set" -> t.set(number(1, t.rowCount), number(2, CsvTable.MAX_COLUMNS), s.getOrNull(3).text ?: throw HttpProblem(400))
            "row" -> t.insertRow(number(1, t.rowCount + 1))
            "column" -> t.insertColumn(number(1, t.columnCount + 1))
            "no_row" -> t.deleteRow(number(1, t.rowCount))
            "no_column" -> t.deleteColumn(number(1, t.columnCount))
            else -> throw HttpProblem(400)
        }
        // ogni passo copia la tabella: senza un limite anche qui pochi byte darebbero ore di lavoro
        if (new.columnCount > CsvTable.MAX_COLUMNS || new.cellCount > CsvTable.MAX_CELLS) throw FileProblem(UiText(R.string.edit_table_too_large))
        return new
    }

    /** I passi sulla tabella in un salvataggio solo: la pagina, se ne ha di più, li manda in più volte. */
    private const val MAX_STEPS = 5_000
}
