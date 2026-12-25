package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.format.NumberFormat

/** I dati salvati dentro il grafico (`strCache`, `numCache`, valori scritti a mano). Conta i punti letti, perché un file non riempia la memoria. */
internal class ChartData(private val date1904: Boolean) {
    private var left = MAX_TOTAL
    var truncated = false
        private set

    /** Il testo di un solo valore: nomi delle serie e titoli presi dal foglio. */
    fun single(data: XmlNode?): String? = texts(data, null).firstOrNull()

    /** I valori come testo, null dove mancano. I numeri si scrivono con [format], se c'è, o col formato dei dati. */
    fun texts(data: XmlNode?, format: String?): List<String?> {
        if (data == null) return emptyList()
        data.child("v")?.let { return listOf(it.text) }
        val holder = REFERENCES.firstNotNullOfOrNull(data::child) ?: data
        val found = CACHES.firstNotNullOfOrNull(holder::child) ?: return emptyList()
        val cache = if (found.name == "multiLvlStrCache") found.child("lvl") ?: return emptyList() else found
        val count = found.child("ptCount") ?: cache.child("ptCount")
        val numeric = found.name == "numCache" || found.name == "numLit"
        val code = format ?: cache.child("formatCode")?.text
        return points(cache, count) { text -> if (numeric) text.trim().toDoubleOrNull()?.takeIf(::usable)?.let { NumberFormat.format(it, code, date1904).text } ?: text else text }
    }

    /** I valori come numeri, null dove mancano o non sono numeri. */
    fun numbers(data: XmlNode?): List<Double?> {
        val cache = numericCache(data) ?: return emptyList()
        return points(cache, cache.child("ptCount")) { it.trim().toDoubleOrNull()?.takeIf(::usable) }
    }

    fun format(data: XmlNode?): String? = numericCache(data)?.child("formatCode")?.text

    private fun numericCache(data: XmlNode?): XmlNode? {
        val holder = data?.child("numRef") ?: data?.child("strRef") ?: data ?: return null
        return listOf("numCache", "numLit", "strCache", "strLit").firstNotNullOfOrNull(holder::child)
    }

    private fun <T> points(cache: XmlNode, declared: XmlNode?, convert: (String) -> T?): List<T?> {
        val nodes = cache.children("pt")
        val wanted = declared?.long("val") ?: (nodes.maxOfOrNull { it.long("idx") ?: -1 } ?: -1).coerceAtMost(Int.MAX_VALUE.toLong()) + 1
        val count = wanted.coerceIn(0, minOf(MAX_POINTS, left).toLong()).toInt()
        if (wanted > count) truncated = true
        left -= count
        val result = arrayOfNulls<Any>(count)
        for (p in nodes) {
            val i = p.long("idx") ?: continue
            if (i in 0 until count) result[i.toInt()] = p.child("v")?.text?.let(convert)
        }
        @Suppress("UNCHECKED_CAST")
        return result.asList() as List<T?>
    }

    companion object {
        const val MAX_POINTS = 5000
        private const val MAX_TOTAL = 100_000
        private val REFERENCES = listOf("strRef", "numRef", "multiLvlStrRef")
        private val CACHES = listOf("strCache", "numCache", "multiLvlStrCache", "strLit", "numLit")
    }
}
