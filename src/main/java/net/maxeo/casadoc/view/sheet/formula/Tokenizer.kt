package net.maxeo.casadoc.view.sheet.formula

internal enum class TokenKind { NUMBER, TEXT, BOOLEAN, REFERENCE, FUNCTION, OPERATOR, OPEN, CLOSE, SEPARATOR, END }

/** Un pezzo di formula; per i riferimenti [text] è la parte `A1:B2` e [sheet] il nome del foglio, se c'è. */
internal class Token(val kind: TokenKind, val text: String, val sheet: String? = null)

/** Divide il testo di una formula, senza l'uguale davanti. */
internal class Tokenizer(private val formula: String) {
    private var i = 0

    fun tokens(): List<Token> {
        val out = ArrayList<Token>()
        while (i < formula.length) {
            val c = formula[i]
            val pair = formula.substring(i, minOf(i + 2, formula.length))
            when {
                c.isWhitespace() -> i++
                c == '"' -> out += Token(TokenKind.TEXT, quoted('"') ?: throw FormulaException(FormulaError.VALUE))
                c in '0'..'9' || c == '.' && pair.length == 2 && pair[1] in '0'..'9' -> out += number()
                c == '(' -> out += single(TokenKind.OPEN)
                c == ')' -> out += single(TokenKind.CLOSE)
                c == ',' || c == ';' -> out += single(TokenKind.SEPARATOR)
                pair == "<>" || pair == "<=" || pair == ">=" -> {
                    out += Token(TokenKind.OPERATOR, pair)
                    i += 2
                }
                c in "+-*/^&=<>%" -> out += single(TokenKind.OPERATOR)
                c.isLetter() || c == '_' || c == '$' || c == '\'' -> out += word()
                else -> throw FormulaException(FormulaError.NAME)
            }
        }
        out += Token(TokenKind.END, "")
        return out
    }

    private fun single(kind: TokenKind) = Token(kind, formula[i++].toString())

    /** Il testo fra due [mark], raddoppiati se sono dentro; null se non si chiude. */
    private fun quoted(mark: Char): String? {
        val out = StringBuilder()
        i++
        while (i < formula.length) {
            if (formula[i] == mark) {
                i++
                if (formula.getOrNull(i) != mark) return out.toString()
            }
            out.append(formula[i++])
        }
        return null
    }

    private fun number(): Token {
        val m = NUMBER.find(formula, i)!!
        i = m.range.last + 1
        return Token(TokenKind.NUMBER, m.value)
    }

    private fun word(): Token {
        var sheet: String? = null
        var word = name()
        if (formula.getOrNull(i) == '!') {
            sheet = word
            i++
            word = name()
        }
        if (formula.getOrNull(i) == ':') {
            val back = i++
            val second = name()
            if (second.isEmpty()) i = back else word = "$word:$second"
        }
        return when {
            sheet != null -> Token(TokenKind.REFERENCE, word, sheet)
            // il prefisso che Excel mette alle funzioni più nuove del formato
            formula.getOrNull(i) == '(' -> Token(TokenKind.FUNCTION, word.uppercase().removePrefix("_XLFN."))
            word.equals("TRUE", true) -> Token(TokenKind.BOOLEAN, "1")
            word.equals("FALSE", true) -> Token(TokenKind.BOOLEAN, "0")
            else -> Token(TokenKind.REFERENCE, word)
        }
    }

    private fun name(): String {
        if (formula.getOrNull(i) == '\'') return quoted('\'').orEmpty()
        val from = i
        while (i < formula.length && (formula[i].isLetterOrDigit() || formula[i] in "_.$")) i++
        return formula.substring(from, i)
    }

    private companion object {
        val NUMBER = Regex("""[0-9.]+([eE][+-]?[0-9]+)?""")
    }
}
