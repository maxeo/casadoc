package net.maxeo.casadoc.view.text

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.text.TreeNode.Kind

/** JSON e parenti (json5, jsonc, una riga per oggetto) come albero. */
internal object JsonReader {
    fun open(file: TextFile, name: String, extension: String): PageSource {
        val language = Languages.of(name) ?: Languages.named("json")
        if (file.size > Tree.MAX_BYTES) return TextSource(file, language, warnings = listOf(tr(R.string.text_too_large_for_tree)))
        val text = file.whole()
        return try {
            if (extension == "jsonl" || extension == "ndjson") TreeSource(file, language, Tree(lines(text)), null)
            else {
                val parser = JsonTree(text)
                val root = parser.document()
                val loose = parser.loose.takeIf { extension != "json5" && extension != "jsonc" }
                TreeSource(file, language, Tree(root), loose?.let { tr(R.string.text_json_loose, it) })
            }
        } catch (e: JsonTree.Failure) {
            if (text.isBlank()) TextSource(file, language) else TextSource(file, language, warnings = listOf(tr(R.string.text_json_invalid, e.message!!)))
        }
    }

    // un valore per riga; una riga sbagliata non nasconde le altre
    private fun lines(text: String): TreeNode {
        val items = ArrayList<TreeNode>()
        text.lineSequence().forEachIndexed { i, line ->
            if (line.isNotBlank()) items += try {
                JsonTree(line).document()
            } catch (e: JsonTree.Failure) {
                TreeNode(Kind.ERROR, value = tr(R.string.text_json_bad_line, i + 1, line.trim()))
            }
        }
        return TreeNode(Kind.ARRAY, children = items)
    }
}

/**
 * Legge il JSON in un albero, accettando anche quello che ammette JSON5 (commenti, virgole in più, chiavi senza virgolette, apici):
 * la prima cosa fuori dalle regole resta in [loose]. Le stringhe restano leggibili come sono scritte, con le sequenze risolte.
 */
internal class JsonTree(private val s: String) {
    class Failure(message: String) : Exception(message)

    var loose: String? = null
        private set
    private var at = if (s.startsWith('\uFEFF')) 1 else 0

    fun document(): TreeNode {
        val root = value(null, 0)
        space()
        if (at < s.length) fail(tr(R.string.text_json_after_end))
        return root
    }

    /** Come [document] per un elenco, dando i suoi elementi uno alla volta invece di tenerli. */
    fun items(each: (TreeNode) -> Unit) {
        space()
        if (s.getOrNull(at) != '[') fail(tr(R.string.text_json_unexpected_sign, s.getOrNull(at) ?: ' '))
        items(']') { value(null, 1).also(each).let { SEEN } }
        space()
        if (at < s.length) fail(tr(R.string.text_json_after_end))
    }

    private fun line(): Int {
        var n = 1
        for (i in 0 until minOf(at, s.length)) if (s[i] == '\n') n++
        return n
    }

    private fun fail(what: String): Nothing = throw Failure(tr(R.string.text_json_problem_at_line, what, line()))

    private fun loosen(@StringRes what: Int) {
        if (loose == null) loose = tr(R.string.text_json_loose_at_line, tr(what), line())
    }

    private fun space() {
        while (at < s.length) {
            val c = s[at]
            when {
                c.isWhitespace() || c == '\uFEFF' -> at++
                c == '/' && s.startsWith("//", at) -> {
                    loosen(R.string.text_json_comment)
                    at = s.indexOf('\n', at).let { if (it < 0) s.length else it }
                }
                c == '/' && s.startsWith("/*", at) -> {
                    loosen(R.string.text_json_comment)
                    at = s.indexOf("*/", at + 2).let { if (it < 0) fail(tr(R.string.text_json_comment_open)) else it + 2 }
                }
                else -> return
            }
        }
    }

    private fun value(name: String?, depth: Int): TreeNode {
        if (depth > Tree.MAX_DEPTH) fail(tr(R.string.text_json_too_deep))
        space()
        if (at >= s.length) fail(tr(R.string.text_json_ends_early))
        return when (val c = s[at]) {
            '{' -> TreeNode(Kind.OBJECT, name, children = items('}') {
                val key = if (s[at] == '"' || s[at] == '\'') string() else word().also { loosen(R.string.text_json_bare_key) }
                space()
                if (s.getOrNull(at) != ':') fail(tr(R.string.text_json_colon_missing, key.take(40)))
                at++
                value(key, depth + 1)
            })
            '[' -> TreeNode(Kind.ARRAY, name, children = items(']') { value(null, depth + 1) })
            '"', '\'' -> TreeNode(Kind.TEXT, name, string())
            else -> {
                val word = if (c == '+' || c == '-' || c == '.' || c.isLetterOrDigit()) word() else fail(tr(R.string.text_json_unexpected_sign, c))
                when {
                    word == "true" || word == "false" || word == "null" -> TreeNode(Kind.WORD, name, word)
                    NUMBER.matches(word) -> TreeNode(Kind.NUMBER, name, word)
                    LOOSE_NUMBER.matches(word) -> TreeNode(Kind.NUMBER, name, word).also { loosen(R.string.text_json_odd_number) }
                    else -> fail(tr(R.string.text_json_not_a_value, word.take(40)))
                }
            }
        }
    }

    private inline fun items(end: Char, item: () -> TreeNode): List<TreeNode> {
        at++
        val out = ArrayList<TreeNode>(4)
        while (true) {
            space()
            if (at >= s.length) fail(tr(R.string.text_json_sign_missing, end))
            if (s[at] == end) {
                if (out.isNotEmpty()) loosen(R.string.text_json_extra_comma)
                break
            }
            out += item()
            space()
            when (s.getOrNull(at)) {
                ',' -> at++
                end -> break
                else -> fail(tr(R.string.text_json_comma_missing, end))
            }
        }
        at++
        return out
    }

    private fun word(): String {
        val from = at
        while (at < s.length && (s[at].isLetterOrDigit() || s[at] in "_$+-.")) at++
        if (at == from) fail(tr(R.string.text_json_unexpected_sign, s[at]))
        return s.substring(from, at)
    }

    private fun string(): String {
        val quote = s[at++]
        if (quote == '\'') loosen(R.string.text_json_single_quotes)
        val from = at
        while (at < s.length && s[at] != quote && s[at] != '\\' && s[at] != '\n') at++
        if (at < s.length && s[at] == quote) return s.substring(from, at++)
        val out = StringBuilder(s.substring(from, at))
        while (true) {
            if (at >= s.length || s[at] == '\n') fail(tr(R.string.text_json_text_open))
            val c = s[at++]
            if (c == quote) return out.toString()
            if (c != '\\') {
                out.append(c)
                continue
            }
            when (val e = s.getOrNull(at++) ?: fail(tr(R.string.text_json_text_open))) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b', 'f' -> out.append(' ')
                '\n' -> loosen(R.string.text_json_text_many_lines)
                'u' -> {
                    val code = s.substring(at, minOf(s.length, at + 4)).takeIf { it.length == 4 }?.toIntOrNull(16) ?: fail(tr(R.string.text_json_bad_character))
                    out.append(code.toChar())
                    at += 4
                }
                else -> out.append(e)
            }
        }
    }

    private companion object {
        val SEEN = TreeNode(Kind.WORD)
        val NUMBER = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")
        val LOOSE_NUMBER = Regex("[+-]?(0[xX][0-9a-fA-F]+|Infinity|NaN|[0-9]+([.][0-9]*)?([eE][+-]?[0-9]+)?|[.][0-9]+([eE][+-]?[0-9]+)?)")
    }
}
