package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNull
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.l10n.Formats
import java.io.File
import java.io.Writer

/**
 * CSV come lo aprono i fogli di calcolo nella lingua dell'app: dove i decimali hanno la virgola le celle le separa il punto e virgola. Ogni
 * tabella è un file di [folder], che prende il suo nome.
 */
internal class CsvSink(private val folder: File) : TableSink {
    private val decimal = Formats.symbols.decimalSeparator
    private val separator = if (decimal == ',') ';' else ','
    private var out: Writer? = null

    override fun table(name: String) {
        out?.close()
        val base = name.map { if (FileNames.problem("a$it") == null || it == ' ' || it == '.') it else '_' }.joinToString("").take(80).trim(' ', '.').ifEmpty { "1" }
        // il segno iniziale è l'unico modo perché Excel legga gli accenti
        out = FileNames.free(folder, "$base.csv", false).bufferedWriter().also { it.write("\uFEFF") }
    }

    override fun row(cells: List<Value>) {
        val out = out!!
        cells.forEachIndexed { i, v ->
            if (i > 0) out.write(separator.code)
            cell(when (v) {
                Value.Empty -> ""
                is Value.Text -> v.text
                is Value.Number -> v.written ?: v.raw.replace('.', decimal)
                is Value.Bool -> v.value.toString()
                is Value.Moment -> v.iso
            }, out)
        }
        out.write("\r\n")
    }

    private fun cell(text: String, out: Writer) {
        val quoted = text.any { it == separator || it == '"' || it == '\n' || it == '\r' } || text.startsWith(' ') || text.endsWith(' ')
        out.write(if (quoted) "\"" + text.replace("\"", "\"\"") + "\"" else text)
    }

    override fun close() {
        out?.close()
    }
}

/**
 * Le tabelle come JSON: un elenco di oggetti se la prima riga ha i titoli delle colonne, se no un elenco di elenchi. Con [many] tabelle, un
 * oggetto che ha per nomi i loro.
 */
internal class JsonSink(file: File, private val many: Boolean) : TableSink {
    private val out = file.bufferedWriter()
    private val names = HashSet<String>()
    private var first: List<Value>? = null
    private var titles: List<String>? = null
    private var rows = 0

    init {
        if (many) out.write("{")
    }

    override fun table(name: String) {
        end()
        if (many) {
            out.write(if (names.isEmpty()) "\n" else ",\n")
            out.write(Json.compact(JsonText(generateSequence(name) { "${it}_2" }.first { names.add(it) })))
            out.write(": ")
        }
        out.write("[")
        rows = 0
        titles = null
        first = null
        open = true
    }

    private var open = false

    override fun row(cells: List<Value>) {
        if (cells.all { it == Value.Empty }) return
        val top = first
        if (top == null) {
            first = cells
            return
        }
        // la prima riga si scrive solo quando se ne vede un'altra: da sola non è un titolo
        if (rows == 0 && titles == null) {
            titles = titles(top)
            if (titles == null) write(top)
        }
        write(cells)
    }

    private fun titles(row: List<Value>): List<String>? {
        if (row.any { it !is Value.Text && it != Value.Empty }) return null
        val used = HashSet<String>()
        return row.mapIndexed { i, v -> generateSequence((v as? Value.Text)?.text ?: "column${i + 1}") { "${it}_2" }.first { used.add(it) } }
    }

    private fun write(cells: List<Value>) {
        out.write(if (rows++ == 0) "\n" else ",\n")
        val names = titles
        out.write(Json.compact(
            if (names == null) JsonArray(cells.map(::json))
            else JsonObject(LinkedHashMap<String, JsonValue>().apply {
                for (i in 0 until maxOf(names.size, cells.size)) put(names.getOrNull(i) ?: "column${i + 1}", json(cells.getOrElse(i) { Value.Empty }))
            }),
        ))
    }

    private fun json(v: Value): JsonValue = when (v) {
        Value.Empty -> JsonNull
        is Value.Text -> JsonText(v.text)
        is Value.Number -> v.written?.let(::JsonText) ?: JsonNumber(v.raw)
        is Value.Bool -> JsonBool(v.value)
        is Value.Moment -> JsonText(v.iso)
    }

    private fun end() {
        if (!open) return
        if (rows == 0) first?.let(::write)
        out.write(if (rows == 0) "]" else "\n]")
        open = false
    }

    override fun close() {
        out.use {
            end()
            it.write(if (many) "\n}\n" else "\n")
        }
    }
}
