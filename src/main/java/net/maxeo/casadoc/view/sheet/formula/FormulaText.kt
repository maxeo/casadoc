package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.Sheet

/** Le formule come testo, senza calcolarle. */
internal object FormulaText {
    // testi e nomi fra virgolette, nomi fra parentesi quadre, riferimenti (non le funzioni come LOG10 né i nomi più lunghi), righe intere
    private val PIECE = Regex(""""[^"]*"|'[^']*'|\[[^\[\]]*\]|(?<![A-Za-z0-9_.\\])(\$?)([A-Za-z]{1,3})(\$?)([1-9][0-9]{0,6})(?![A-Za-z0-9_.(!])|(?<![A-Za-z0-9_.$\\])(\$?)([A-Za-z]{1,3}):(\$?)([A-Za-z]{1,3})(?![A-Za-z0-9_.(!$])|(?<![A-Za-z0-9_.$\\])(\$?)([0-9]+):(\$?)([0-9]+)(?![A-Za-z0-9_.(])""")

    /** La formula di un gruppo scritta una volta sola, come sarebbe [rows] righe più in basso e [columns] colonne più a destra. */
    fun shift(formula: String, rows: Int, columns: Int): String {
        if (rows == 0 && columns == 0) return formula
        // oltre il bordo si ricomincia dall'altra parte, come fa Excel
        fun row(fixed: String, n: String) = if (fixed.isNotEmpty()) "$$n" else "${Math.floorMod(n.toInt() + rows - 1, Sheet.MAX_ROWS) + 1}"
        fun column(fixed: String, name: String): String {
            val n = CellName.column(CellName.parse(name + "1"))
            return if (fixed.isNotEmpty()) "$$name" else CellName.ofColumn(Math.floorMod(n + columns - 1, Sheet.MAX_COLUMNS) + 1)
        }
        return PIECE.replace(formula) { m ->
            val g = m.groupValues
            when {
                g[4].isNotEmpty() -> if (CellName.parse(g[2] + g[4]) < 0) m.value else column(g[1], g[2]) + row(g[3], g[4])
                g[6].isNotEmpty() -> if (CellName.parse(g[6] + "1") < 0 || CellName.parse(g[8] + "1") < 0) m.value else column(g[5], g[6]) + ":" + column(g[7], g[8])
                g[10].isNotEmpty() -> row(g[9], g[10]) + ":" + row(g[11], g[12])
                else -> m.value
            }
        }
    }

    /** Le celle che una formula legge, col nome del foglio se è scritto; null se non si può sapere guardandola, per esempio con INDIRETTO o un nome. */
    fun references(formula: String): List<Pair<String?, CellRange>>? {
        val tokens = try {
            Tokenizer(formula).tokens()
        } catch (_: FormulaException) {
            return null
        } catch (_: Unsupported) {
            return null
        }
        return tokens.mapNotNull { t ->
            if (t.kind == TokenKind.FUNCTION && t.text in FREE) return null
            if (t.kind == TokenKind.REFERENCE) t.sheet to (range(t.text) ?: return null) else null
        }
    }

    private fun range(text: String): CellRange? {
        CellRange.parse(text)?.let { return it }
        val (a, b) = text.replace("$", "").split(':').takeIf { it.size == 2 } ?: return null
        val rows = a.toIntOrNull() to b.toIntOrNull()
        if (rows.first != null && rows.second != null) return CellRange(minOf(rows.first!!, rows.second!!), 1, maxOf(rows.first!!, rows.second!!), Sheet.MAX_COLUMNS)
        val (x, y) = CellName.parse(a + "1") to CellName.parse(b + "1")
        if (x < 0 || y < 0 || !a.all { it.isLetter() } || !b.all { it.isLetter() }) return null
        return CellRange(1, minOf(CellName.column(x), CellName.column(y)), Sheet.MAX_ROWS, maxOf(CellName.column(x), CellName.column(y)))
    }

    // decidono da sé che cosa leggere
    private val FREE = setOf("INDIRECT", "OFFSET", "CELL", "INFO", "GETPIVOTDATA", "SUMIF", "AVERAGEIF")
}
