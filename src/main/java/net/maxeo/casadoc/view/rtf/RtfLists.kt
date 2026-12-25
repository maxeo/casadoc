package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.word.model.NumberLevel
import net.maxeo.casadoc.view.word.model.Numbering

/** Le tabelle degli elenchi. Servono solo a chi non scrive il numero accanto al paragrafo (`\listtext`), come quasi tutti fanno. */
internal class RtfLists(private val fonts: RtfFonts) {
    private class Level {
        var format = 0
        var start = 1
        var text = ""
        var font = -1
    }

    private val lists = HashMap<Int, List<Level>>()
    private val overrides = HashMap<Int, Int>()
    private val counters = HashMap<Int, Numbering>()

    private var levels = ArrayList<Level>()
    private var id = 0

    fun word(word: String, number: Int?) {
        val level = levels.lastOrNull()
        when (word) {
            "list" -> levels = ArrayList()
            "listlevel" -> if (levels.size < Numbering.LEVELS) levels += Level()
            "levelnfc", "levelnfcn" -> level?.format = number ?: 0
            "levelstartat" -> level?.start = number ?: 1
            "f" -> level?.font = number ?: -1
            "listid" -> {
                id = number ?: 0
                if (levels.isNotEmpty()) lists[id] = levels
                levels = ArrayList()
            }
            "ls" -> number?.let { overrides[it] = id }
        }
    }

    /** Il testo di un livello: il primo carattere dice quanti sono, e quelli da 0 a 8 stanno al posto dei numeri. */
    fun text(raw: String) {
        levels.lastOrNull()?.text = raw.drop(1).take(raw.firstOrNull()?.code ?: 0)
    }

    /** Il numero del prossimo paragrafo dell'elenco [list]; null se l'elenco non c'è. */
    fun next(list: Int, level: Int): String? {
        val id = overrides[list] ?: return null
        val levels = lists[id]?.takeIf { level in it.indices } ?: return null
        return counters.getOrPut(id) { Numbering(levels.map { NumberLevel(it.start, format(it.format), template(it.text), fonts.name(it.font)) }) }.next(level).ifEmpty { null }
    }

    companion object {
        /** Il numero dato da Word a un modo di scrivere i numeri, come nome. */
        fun format(code: Int): String = when (code) {
            1 -> "upperRoman"
            2 -> "lowerRoman"
            3 -> "upperLetter"
            4 -> "lowerLetter"
            22 -> "decimalZero"
            23 -> "bullet"
            255 -> "none"
            else -> "decimal"
        }

        /** «%1.%2» dal testo in cui i numeri dei livelli sono i caratteri da 0 a 8. */
        fun template(text: String): String = buildString { for (c in text) if (c.code < Numbering.LEVELS) append('%').append(c.code + 1) else append(if (c == '%') '％' else c) }
    }
}
