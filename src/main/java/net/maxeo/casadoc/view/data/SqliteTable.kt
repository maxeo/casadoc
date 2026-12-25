package net.maxeo.casadoc.view.data

/** Una colonna del CREATE TABLE. [default] è il valore delle righe scritte prima che la colonna fosse aggiunta. */
internal class SqliteColumn(
    val name: String,
    val default: Any?,
    /** Si calcola quando serve: nelle righe non c'è. */
    val virtual: Boolean,
)

/** Quello che dice il comando di creazione di una tabella. */
internal class SqliteTable(val columns: List<SqliteColumn>, private val withoutRowId: Boolean, private val key: List<Int>, private val rowIdColumn: Int) {
    /** A quale colonna va ogni valore di una riga: nelle tabelle WITHOUT ROWID prima vengono quelle della chiave. */
    private val order: List<Int> = columns.indices.filter { !columns[it].virtual }.let { stored -> if (withoutRowId) key.distinct() + (stored - key.toSet()) else stored }

    /** I valori di una riga nell'ordine delle colonne. */
    fun arrange(rowId: Long, values: List<Any?>): Array<Any?> {
        val out = arrayOfNulls<Any?>(columns.size)
        order.forEachIndexed { i, column -> out[column] = if (i < values.size) values[i] else columns[column].default }
        // INTEGER PRIMARY KEY è il numero della riga, e nella riga non si ripete
        if (rowIdColumn >= 0 && out[rowIdColumn] == null) out[rowIdColumn] = rowId
        return out
    }

    companion object {
        private class Word(val text: String, val quoted: Boolean) {
            fun isKey(vararg keys: String) = !quoted && keys.any { it.equals(text, true) }
        }

        private val CONSTRAINTS = arrayOf("CONSTRAINT", "PRIMARY", "NOT", "NULL", "UNIQUE", "CHECK", "DEFAULT", "COLLATE", "REFERENCES", "GENERATED", "AS")

        /** null se il comando non si capisce. */
        fun parse(sql: String): SqliteTable? {
            val words = words(sql)
            val open = words.indexOfFirst { it.isKey("(") }
            if (open < 0) return null
            val parts = ArrayList<List<Word>>()
            var part = ArrayList<Word>()
            var depth = 0
            var i = open
            while (++i < words.size) {
                val w = words[i]
                if (w.isKey(")") && depth == 0) break
                if (w.isKey("(")) depth++
                if (w.isKey(")")) depth--
                if (w.isKey(",") && depth == 0) {
                    parts += part
                    part = ArrayList()
                } else part += w
            }
            parts += part
            val withoutRowId = words.drop(i + 1).zipWithNext().any { (a, b) -> a.isKey("WITHOUT") && b.isKey("ROWID") }

            val columns = ArrayList<SqliteColumn>()
            val types = ArrayList<String>()
            val names = HashMap<String, Int>()
            val key = ArrayList<Int>()
            var rowId = -1
            var declared = false
            for (p in parts) {
                val head = p.firstOrNull() ?: continue
                if (head.isKey("CONSTRAINT", "PRIMARY", "UNIQUE", "CHECK", "FOREIGN")) {
                    val at = p.indices.firstOrNull { p[it].isKey("PRIMARY") && p.getOrNull(it + 1)?.isKey("KEY") == true } ?: continue
                    var expected = true
                    for (w in p.drop(at + 3).takeWhile { !it.isKey(")") }) {
                        if (expected) names[w.text.lowercase()]?.let(key::add)
                        expected = w.isKey(",")
                    }
                    continue
                }
                val rest = p.drop(1)
                // solo fuori dalle parentesi: dentro un CHECK ci può essere di tutto
                val outside = ArrayList<Int>()
                var level = 0
                rest.forEachIndexed { n, w ->
                    if (w.isKey(")")) level--
                    if (level == 0) outside += n
                    if (w.isKey("(")) level++
                }
                val type = rest.takeWhile { !it.isKey(*CONSTRAINTS) }.joinToString(" ") { it.text }
                val primary = outside.firstOrNull { rest[it].isKey("PRIMARY") }
                if (primary != null) {
                    key += columns.size
                    declared = true
                    // per un vecchio errore di SQLite, che è rimasto, con DESC non è il numero della riga
                    if (type.equals("INTEGER", true) && rest.getOrNull(primary + 2)?.isKey("DESC") != true) rowId = columns.size
                }
                val generated = outside.any { rest[it].isKey("AS") }
                names[head.text.lowercase()] = columns.size
                columns += SqliteColumn(
                    head.text, outside.firstOrNull { rest[it].isKey("DEFAULT") }?.let { literal(rest.drop(it + 1)) },
                    virtual = generated && outside.none { rest[it].isKey("STORED") },
                )
                types += type
            }
            if (columns.isEmpty()) return null
            if (rowId < 0 && key.size == 1 && !declared && types[key[0]].equals("INTEGER", true)) rowId = key[0]
            return SqliteTable(columns, withoutRowId, key, if (withoutRowId) -1 else rowId)
        }

        private fun literal(words: List<Word>): Any? {
            var at = words
            if (at.firstOrNull()?.isKey("(") == true) at = at.drop(1)
            val minus = at.firstOrNull()?.isKey("-") == true
            if (minus || at.firstOrNull()?.isKey("+") == true) at = at.drop(1)
            val w = at.firstOrNull() ?: return null
            if (w.quoted) return w.text
            return when {
                w.isKey("NULL") -> null
                w.isKey("TRUE") -> 1L
                w.isKey("FALSE") -> 0L
                else -> w.text.toLongOrNull()?.let { if (minus) -it else it } ?: w.text.toDoubleOrNull()?.let { if (minus) -it else it } ?: w.text
            }
        }

        private fun words(sql: String): List<Word> {
            val out = ArrayList<Word>()
            var i = 0
            while (i < sql.length) {
                val c = sql[i]
                when {
                    c.isWhitespace() -> i++
                    sql.startsWith("--", i) -> i = sql.indexOf('\n', i).let { if (it < 0) sql.length else it + 1 }
                    sql.startsWith("/*", i) -> i = sql.indexOf("*/", i + 2).let { if (it < 0) sql.length else it + 2 }
                    c == '"' || c == '\'' || c == '`' || c == '[' -> {
                        val close = if (c == '[') ']' else c
                        val text = StringBuilder()
                        i++
                        while (i < sql.length) {
                            if (sql[i] == close) {
                                if (close == ']' || sql.getOrNull(i + 1) != close) break
                                i++
                            }
                            text.append(sql[i++])
                        }
                        i++
                        out += Word(text.toString(), true)
                    }
                    isWord(c) -> {
                        val from = i
                        while (i < sql.length && isWord(sql[i])) i++
                        out += Word(sql.substring(from, i), false)
                    }
                    else -> {
                        out += Word(c.toString(), false)
                        i++
                    }
                }
            }
            return out
        }

        private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$' || c == '.' || c.code > 127
    }
}
