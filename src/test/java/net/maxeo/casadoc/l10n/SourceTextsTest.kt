package net.maxeo.casadoc.l10n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * I testi per chi usa l'app stanno nelle risorse, non nel sorgente. Qui si cercano i letterali che sembrano italiano: una frase, una voce
 * che c'è già fra i testi, una parola attaccata a un numero, qualunque parola data a `Text(`. Chi ne trova uno lo sposta in `strings_<area>.xml`.
 */
class SourceTextsTest {
    @Test fun noTextsInKotlin() {
        val files = SOURCES.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.size > 200)
        val found = files.flatMap { f ->
            val path = f.relativeTo(SOURCES).invariantSeparatorsPath
            suspects(f.readText()).map { "$path: $it" }.filter { line -> ALLOWED.none { line.startsWith(it.key) && it.value in line } }
        }
        assertTrue(found.joinToString("\n", "Testi scritti nel sorgente:\n"), found.isEmpty())
    }

    @Test fun noTextsInJavaScript() {
        val found = File("src/main/assets/viewer").listFiles()!!.filter { it.extension == "js" }.flatMap { f ->
            f.readLines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") || "Error(" in it || "console." in it }
                .flatMap { line -> JS_LITERAL.findAll(line.replace(Regex("""\s//\s.*"""), "")).map { it.value.drop(1).dropLast(1) }.filter { isPhrase(it) || it in labels }.map { "${f.name}: $it" } }
        }
        assertTrue(found.joinToString("\n", "Testi scritti nei moduli dei visori:\n"), found.isEmpty())
    }

    @Test fun findsWhatItShould() {
        fun count(code: String) = suspects(code).size
        assertEquals(1, count("""val x = "Il file è rovinato""""))
        assertEquals(1, count("""Text("ciao")"""))
        assertEquals(1, count("val x = \"\${n} registrazioni\""))
        assertEquals(1, count("val x = \"<p>\${tr(\"Non si apre questo file\")}</p>\""))
        assertEquals(0, count("""throw IOException("Il file è rovinato") // «Il file»"""))
        assertEquals(0, count("""val x = json["creato"]; check(ok) { "manca una riga" }"""))
    }

    private val labels: Set<String> by lazy {
        fun of(folder: String) = TextFolders.read(File(TextFolders.res, folder)).flatMap { it.forms.values }.toSet()
        (of("values-it") - of("values")).filter { Regex("[A-ZÈ][a-zà-ù]{3,}.*").matches(it) }.map { it.replace("\\'", "'") }.toSet()
    }

    private fun isPhrase(text: String) = WORD.findAll(text).count() > 1 && (ACCENT.containsMatchIn(text) || ITALIAN.containsMatchIn(text))

    private fun suspects(code: String): List<String> {
        val literals = literals(code)
        val ends = literals.associate { it.end - 1 to it.start }
        return literals.filter { l ->
            // «${…}» e «$nome» non sono parole; quello che c'è dentro si guarda a parte
            val text = l.text.replace('’', '\'')
            val before = code.substring(maxOf(0, l.start - 40), l.start)
            val suspect = isPhrase(text) || text in labels || COUNTED.matches(l.raw) || Regex("""\bText\($""").containsMatchIn(before) && Regex("[a-zà-ù]{3}").containsMatchIn(text)
            suspect && enclosing(code, l.start, ends).none { INTERNAL.matches(it) } && !DOCUMENT_NAME.containsMatchIn(before)
        }.map { "«${it.raw.take(120)}», riga ${code.substring(0, it.start).count { c -> c == '\n' } + 1}" }
    }

    /** Un letterale: [raw] com'è scritto, [text] senza quello che ci si inserisce. */
    private class Literal(val start: Int, val end: Int, val raw: String, val text: String)

    /** Tutti i letterali, anche quelli dentro `${…}`, saltando commenti e caratteri. */
    private fun literals(code: String): List<Literal> {
        val out = ArrayList<Literal>()
        var i = 0
        fun string() {
            val start = i
            val quote = if (code.startsWith("\"\"\"", i)) "\"\"\"" else "\""
            i += quote.length
            val text = StringBuilder()
            while (i < code.length && !code.startsWith(quote, i)) when {
                quote.length == 1 && code[i] == '\\' -> { text.append(if (code[i + 1] in "nt") ' ' else code[i + 1]); i += 2 }
                code.startsWith("\${", i) -> {
                    i += 2
                    text.append(' ')
                    var depth = 0
                    while (code[i] != '}' || depth > 0) when (code[i]) {
                        '"' -> string()
                        '\'' -> i = character(code, i)
                        '{' -> { depth++; i++ }
                        '}' -> { depth--; i++ }
                        else -> i++
                    }
                    i++
                }
                code[i] == '$' && code[i + 1].isLetter() -> { i++; while (code[i].isLetterOrDigit() || code[i] == '_') i++; text.append(' ') }
                else -> text.append(code[i++])
            }
            i = minOf(i + quote.length, code.length)
            // un letterale triplo può finire con altre virgolette
            while (quote.length == 3 && i < code.length && code[i] == '"') i++
            out += Literal(start, i, code.substring(start, i).trim('"').replace("\n", "\\n"), text.toString().trim())
        }
        while (i < code.length) when {
            code.startsWith("//", i) -> i = code.indexOf('\n', i).let { if (it < 0) code.length else it }
            code.startsWith("/*", i) -> i = code.indexOf("*/", i).let { if (it < 0) code.length else it + 2 }
            code[i] == '\'' -> i = character(code, i)
            code[i] == '"' -> string()
            else -> i++
        }
        return out.sortedBy { it.start }
    }

    private fun character(code: String, at: Int): Int = Regex("""'(\\u[0-9a-fA-F]{4}|\\.|[^\\'])'""").matchAt(code, at)?.let { it.range.last + 1 } ?: (at + 1)

    /** I nomi delle due chiamate più vicine aperte intorno a [at]: `check` per «check(x) { "…" }». */
    private fun enclosing(code: String, at: Int, literals: Map<Int, Int>): List<String> {
        val names = ArrayList<String>()
        var depth = 0
        var i = at - 1
        while (i >= 0 && names.size < 2) {
            literals[i]?.let { i = it - 1; return@let } ?: run {
                when (code[i]) {
                    ')', ']', '}' -> depth++
                    '(', '[', '{' -> if (depth > 0) depth-- else names += CALL.find(code.substring(maxOf(0, i - 200), i))?.groupValues?.get(1).orEmpty()
                }
                i--
            }
        }
        return names
    }

    private companion object {
        val SOURCES = File("src/main/java/net/maxeo/casadoc")
        val WORD = Regex("[A-Za-zÀ-ÿ']+")
        val ACCENT = Regex("[àèéìòù]")
        /** Parole che in un'altra lingua, o in un nome, non si trovano. */
        val ITALIAN = Regex("""(?<![\w-])(il|gli|una|di|del|dello|della|dei|degli|delle|dal|dalla|alla|nel|nella|nei|per|che|non|sono|questo|questa|troppo|ogni|tutti|tutto|senza|anche|nessun|nessuna|(dell|nell|all|dall|sull|l|un)'\w+)(?![\w-])""", RegexOption.IGNORE_CASE)
        /** «1 allegato», «${n} allegati»: vuole un plurale. Non le unità di misura e gli attributi HTML. */
        val COUNTED = Regex("""(\d+|\$\{[^}]*\}|\$\w+|) (?!(mm|cm|km|ms|min|kB|MB|GB|px|bit|Hz|kHz|kbps|fps|dpi|open|checked|end)\b)[a-zà-ù]{3,}""")
        val CALL = Regex("""([\w.]+)\s*(?:<[^<>()]*>)?\s*(?:\([^{}]*\))?\s*$""")

        /** Dove il testo è per chi sviluppa: errori interni, registro, avvisi del compilatore, espressioni regolari. */
        val INTERNAL = Regex("""(.*\.)?(\w*(Exception|Error)|Unsupported|ParserException\.\w+|error|check|require|checkNotNull|requireNotNull|Deprecated|Suppress|Log\.\w+|newWakeLock|Regex)""")
        /** Nomi di campi cercati nel documento, come «Causale» nelle fatture elettroniche. */
        val DOCUMENT_NAME = Regex("""(\.|\b)(value|child|children)\((listOf\()?("\w+", )*$""")

        /** Quello che resta, file per file, e perché. */
        val ALLOWED = mapOf(
            "view/legacy/DocReader.kt" to "ÐÏ",                       // la firma dei file di Office vecchi, letta come testo
            "view/text/Languages.kt" to "del ",                       // le parole dei linguaggi di programmazione
            "ui/edit/TextPage.kt" to "«Fatto»",                       // una chiave: la frase cercata da web/src/casadoc-editor.ts
            "view/text/MarkdownInline.kt" to "<del>",                 // un tag HTML
            "studio/RichLook.kt" to "vec2",                           // il codice per la scheda grafica
            "photoedit/gl/Shaders.kt" to "uniform",                   // lo stesso
            "view/odf/OdsFormats.kt" to "«Magenta»",                  // il nome di un colore nei file
        )
        val JS_LITERAL = Regex("""'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|`(?:\\.|[^`\\])*`""")
    }
}
