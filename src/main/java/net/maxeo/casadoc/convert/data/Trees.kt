package net.maxeo.casadoc.convert.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNull
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.text.JsonTree
import net.maxeo.casadoc.view.text.TextFile
import net.maxeo.casadoc.view.text.TreeNode
import net.maxeo.casadoc.view.text.XmlReader
import org.xml.sax.SAXParseException
import java.io.File

/**
 * JSON e XML, che sono alberi: per farne tabelle si cercano gli elenchi di oggetti, uno per tabella, e gli oggetti dentro gli oggetti diventano
 * colonne come `address.city`. Un elenco si legge un elemento alla volta, così in memoria resta solo il testo del file.
 */
internal class Trees(private val file: File, private val extension: String, private val progress: Progress) {
    private class Table(val name: String, val items: List<JsonValue>)

    private val fromXml = extension == "xml"

    /** Dà a [sink] le tabelle che ci sono; gli elementi di un elenco vengono riletti, vedi [table]. */
    fun read(sink: TableSink) {
        if (fromXml) return tables(sink, xml())
        val text = text()
        if (extension == "jsonl" || extension == "ndjson") return table(sink, file.nameWithoutExtension) { each ->
            var at = 0L
            text.lineSequence().forEachIndexed { i, line ->
                if (line.isNotBlank()) each(attempt { json(JsonTree(line).document()) } ?: throw UnreadableException(tr(R.string.convert_bad_line, i + 1)))
                at += line.length
                if (i % 100 == 0) progress.step(at, text.length.toLong(), file.name)
            }
        }
        val isList = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith('[')
        if (!isList) return tables(sink, parse { json(JsonTree(text).document()) })
        table(sink, file.nameWithoutExtension) { each ->
            var n = 0L
            parse {
                JsonTree(text).items { item ->
                    each(json(item))
                    if (n++ % 100 == 0L) progress.step(0, 0, file.name)
                }
            }
        }
    }

    /** Il file intero riscritto come JSON giusto. */
    fun writeJson(target: File) {
        val value = when (extension) {
            "xml" -> xml()
            "jsonl", "ndjson" -> JsonArray(text().lineSequence().withIndex().filter { it.value.isNotBlank() }.map { (i, line) ->
                attempt { json(JsonTree(line).document()) } ?: throw UnreadableException(tr(R.string.convert_bad_line, i + 1))
            }.toList())
            else -> parse { json(JsonTree(text()).document()) }
        }
        progress.step(0, 0, file.name)
        target.writeText(Json.write(value))
    }

    private fun text(): String {
        if (file.length() == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        if (file.length() > minOf(MAX_BYTES, Runtime.getRuntime().maxMemory() / 5)) throw UnreadableException(tr(R.string.common_file_too_large))
        return TextFile(file.content()).whole().also { if (it.isBlank()) throw UnreadableException(tr(R.string.common_file_empty)) }
    }

    private inline fun <T> parse(read: () -> T): T = try {
        read()
    } catch (e: JsonTree.Failure) {
        throw UnreadableException(tr(R.string.convert_json_invalid, e.message!!), e)
    }

    private inline fun <T> attempt(read: () -> T): T? = try {
        read()
    } catch (_: JsonTree.Failure) {
        null
    }

    private fun xml(): JsonValue {
        if (file.length() == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        val root = try {
            XmlReader.tree(file)
        } catch (e: UnreadableException) {
            val problem = e.cause as? SAXParseException ?: throw UnreadableException(tr(R.string.common_file_too_large), e)
            throw UnreadableException(if (problem.lineNumber > 0) tr(R.string.convert_xml_bad_line, problem.lineNumber) else tr(R.string.convert_xml_bad), e)
        }
        return JsonObject(root.name.orEmpty() to element(root))
    }

    // gli attributi hanno la @ davanti, come fanno quasi tutti
    private fun element(e: TreeNode): JsonValue {
        val children = e.children.orEmpty()
        val text = children.filter { it.kind == TreeNode.Kind.CONTENT }.joinToString(" ") { it.value }
        if (e.attributes.isEmpty() && children.none { it.kind == TreeNode.Kind.ELEMENT }) return JsonText(text)
        val fields = LinkedHashMap<String, JsonValue>()
        for (i in e.attributes.indices step 2) fields["@" + e.attributes[i]] = JsonText(e.attributes[i + 1])
        children.filter { it.kind == TreeNode.Kind.ELEMENT }.groupBy { it.name.orEmpty() }.forEach { (name, all) ->
            fields[name] = all.map(::element).let { if (it.size == 1) it[0] else JsonArray(it) }
        }
        if (text.isNotEmpty()) fields["#text"] = JsonText(text)
        return JsonObject(fields)
    }

    private fun json(n: TreeNode): JsonValue = when (n.kind) {
        TreeNode.Kind.OBJECT -> JsonObject(n.children.orEmpty().associateTo(LinkedHashMap()) { it.name.orEmpty() to json(it) })
        TreeNode.Kind.ARRAY -> JsonArray(n.children.orEmpty().map(::json))
        TreeNode.Kind.WORD -> if (n.value == "null") JsonNull else JsonBool(n.value == "true")
        TreeNode.Kind.NUMBER -> number(n.value)
        else -> JsonText(n.value)
    }

    // i numeri che ammette solo JSON5 (0xFF, .5, +1) si riscrivono; Infinity e NaN non hanno un modo
    private fun number(s: String): JsonValue {
        if (Numbers.JSON.matches(s)) return JsonNumber(s)
        val plain = s.removePrefix("+")
        val sign = if (plain.startsWith("-")) "-" else ""
        val digits = plain.removePrefix("-")
        if (digits.startsWith("0x", true)) return JsonNumber(sign + java.math.BigInteger(digits.drop(2), 16))
        val fixed = sign + (if (digits.startsWith(".")) "0$digits" else digits).replace(Regex("\\.(?!\\d)"), "").replace(Regex("^0+(?=\\d)"), "")
        return if (Numbers.JSON.matches(fixed)) JsonNumber(fixed) else JsonText(s)
    }

    private fun tables(sink: TableSink, root: JsonValue) {
        val found = ArrayList<Table>()
        if (root is JsonObject) split(root, file.nameWithoutExtension, found) else found += Table(file.nameWithoutExtension, (root as? JsonArray)?.items ?: listOf(root))
        for (t in found) {
            table(sink, t.name) { each -> t.items.forEach(each) }
            progress.step(0, 0, file.name)
        }
    }

    private fun split(o: JsonObject, name: String, out: MutableList<Table>) {
        val rest = LinkedHashMap<String, JsonValue>()
        for ((k, v) in o.fields) when {
            v is JsonArray && v.items.any { it is JsonObject } -> out += Table(k, v.items)
            v is JsonObject && hasList(v) -> split(v, k, out)
            // gli spazi dei nomi non sono dati
            fromXml && (k.startsWith("@xmlns") || k.startsWith("@xsi:")) -> {}
            else -> rest[k] = v
        }
        if (rest.isNotEmpty()) out += Table(name, listOf(JsonObject(rest)))
    }

    private fun hasList(o: JsonObject): Boolean = o.fields.values.any { it is JsonArray && it.items.any { x -> x is JsonObject } || it is JsonObject && hasList(it) }

    /** Una tabella dagli elementi che dà [items], chiamata due volte: per sapere le colonne bisogna averli visti tutti. */
    private fun table(sink: TableSink, name: String, items: ((JsonValue) -> Unit) -> Unit) {
        val columns = LinkedHashMap<String, Int>()
        var onlyLists = true
        items { item ->
            if (item !is JsonArray) onlyLists = false
            flat(item).keys.forEach { columns.getOrPut(it) { columns.size } }
        }
        sink.table(name)
        if (!onlyLists) sink.row(columns.keys.map { if (it.isEmpty()) Value.Empty else Value.Text(it) })
        items { item ->
            if (onlyLists) sink.row((item as JsonArray).items.map(::cell))
            else {
                val row = arrayOfNulls<Value>(columns.size)
                flat(item).forEach { (k, v) -> row[columns.getValue(k)] = cell(v) }
                sink.row(row.map { it ?: Value.Empty })
            }
        }
    }

    private fun flat(item: JsonValue): Map<String, JsonValue> {
        if (item !is JsonObject) return mapOf("value" to item)
        val out = LinkedHashMap<String, JsonValue>()
        fun add(o: JsonObject, prefix: String) {
            for ((k, v) in o.fields) {
                val name = prefix + k
                if (v is JsonObject && v.fields.isNotEmpty()) add(v, "$name.")
                else out[generateSequence(name) { it + "_2" }.first { it !in out }] = v
            }
        }
        add(item, "")
        return out
    }

    private fun cell(v: JsonValue): Value = when (v) {
        JsonNull -> Value.Empty
        is JsonBool -> Value.Bool(v.value)
        is JsonNumber -> if (Numbers.isSure(v.raw)) Value.Number(v.raw, if ('e' in v.raw || 'E' in v.raw) null else Numbers.format(v.raw, false)) else Value.Text(v.raw)
        // nell'XML è tutto testo: un numero scritto da numero lo diventa
        is JsonText -> when {
            v.value.isEmpty() -> Value.Empty
            fromXml && 'e' !in v.value && 'E' !in v.value && v.value != "-0" && Numbers.JSON.matches(v.value) && Numbers.isSure(v.value) -> Value.Number(v.value, Numbers.format(v.value, false))
            else -> Moments.parse(v.value) ?: Value.Text(v.value)
        }
        else -> Value.Text(Json.compact(v))
    }

    companion object {
        private const val MAX_BYTES = 64L shl 20
    }
}
