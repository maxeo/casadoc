package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.XmlNode

/** I colori e il carattere del documento che contiene il grafico: il grafico da solo conosce solo i nomi del tema. */
interface ChartColors {
    /** Un riempimento o un colore DrawingML (`solidFill`, `srgbClr`, `schemeClr`…) come colore CSS; null se non si ricava. */
    fun resolve(fill: XmlNode?): String?

    /** Il colore automatico di una serie, o di una fetta di torta. */
    fun series(index: Int): String

    /** Il colore del testo che non ne ha uno suo. */
    val text: String

    /** Il carattere del documento, null se non si sa. */
    val font: String?
}

/** I grafici dei documenti Office (`c:chartSpace`) come SVG che bastano a sé stessi: colori e caratteri sono dentro. */
object Charts {
    /** Null se il grafico non è di un tipo che si sa disegnare, o è vuoto. I dati sono quelli salvati nel grafico: il foglio incorporato non si apre. */
    fun svg(chartSpace: XmlNode, width: Double, height: Double, colors: ChartColors): String? {
        val chart = ChartReader(colors).read(chartSpace) ?: return null
        return ChartPainter(chart, size(width), size(height), colors).draw()
    }

    private fun size(length: Double) = if (length.isFinite()) length.coerceIn(10.0, 20000.0) else 10.0
}
