package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.NumberLevel
import net.maxeo.casadoc.view.word.model.Numbering

/** A quale elenco appartiene un paragrafo: si legge sovrapponendo stili e paragrafo. */
internal class ListReference {
    var id: Int? = null
        private set
    var level = 0
        private set

    fun apply(properties: XmlNode?) {
        val p = properties?.child("numPr") ?: return
        level = p.number("ilvl") ?: level
        id = p.number("numId") ?: id
    }
}

internal class ListLevel(node: XmlNode) {
    val indent = node.path("pPr", "ind")
    val run = node.child("rPr")
    val number = (node.value("numFmt") ?: "decimal").let { format ->
        val text = node.value("lvlText").orEmpty().ifEmpty { if (format == "bullet") "" else "%1." }
        NumberLevel(node.number("start") ?: 1, format, text, run?.child("rFonts")?.get("ascii"))
    }
}

/** Gli elenchi puntati e numerati: i livelli e i contatori, che avanzano man mano che si leggono i paragrafi. */
internal class WordNumbering(root: XmlNode?) {
    private class Number(val abstractId: Int, val starts: Map<Int, Int>)

    private val abstracts = HashMap<Int, Array<ListLevel?>>()
    private val numbers = HashMap<Int, Number>()
    private val counters = HashMap<String, Numbering>()

    init {
        for (node in root?.children("abstractNum").orEmpty()) {
            val levels = arrayOfNulls<ListLevel>(LEVELS)
            for (l in node.children("lvl")) l.integer("ilvl")?.takeIf { it in levels.indices }?.let { levels[it] = ListLevel(l) }
            abstracts[node.integer("abstractNumId") ?: continue] = levels
        }
        for (node in root?.children("num").orEmpty()) {
            val starts = HashMap<Int, Int>()
            for (o in node.children("lvlOverride")) starts[o.integer("ilvl") ?: continue] = o.number("startOverride") ?: continue
            numbers[node.integer("numId") ?: continue] = Number(node.number("abstractNumId") ?: continue, starts)
        }
    }

    fun level(list: ListReference): ListLevel? = numbers[list.id]?.let { abstracts[it.abstractId] }?.getOrNull(list.level)

    /** Avanza l'elenco e dà il testo da mettere davanti al paragrafo; null se l'elenco non c'è. */
    fun next(list: ListReference): String? {
        level(list) ?: return null
        val number = numbers.getValue(list.id!!)
        // gli elenchi con la stessa definizione continuano a contare insieme, salvo che ripartano con un valore proprio
        val key = if (number.starts.isNotEmpty()) "n${list.id}" else "a${number.abstractId}"
        return counters.getOrPut(key) { Numbering(abstracts.getValue(number.abstractId).map { it?.number }) }.next(list.level, number.starts[list.level])
    }

    private companion object {
        const val LEVELS = Numbering.LEVELS
    }
}
