package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Stroke

/**
 * Lo stile di una tabella: che aspetto hanno le sue zone (tutta, righe alterne, prima e ultima riga e colonna). Sta in
 * `tableStyles.xml`; quelli di PowerPoint più usati, che il file spesso non contiene, si ricostruiscono dal loro codice.
 */
internal class TableStyle private constructor(private val zones: Map<String, Zone>) {
    /** Un bordo presente in [borders] con valore null dice che lì non c'è; se manca, non dice niente. */
    private class Zone(val fill: String? = null, val textColor: String? = null, val bold: Boolean? = null, val italic: Boolean? = null, val font: String? = null, val borders: Map<String, Stroke?> = emptyMap())

    /** L'aspetto di una cella, sommate le zone che la riguardano. */
    class Look(val fill: String?, val text: TextStyle, val left: Stroke?, val right: Stroke?, val top: Stroke?, val bottom: Stroke?)

    /** [table] è il `tblPr`, che dice quali zone sono accese. */
    fun look(row: Int, column: Int, rows: Int, columns: Int, table: XmlNode?): Look {
        fun on(name: String) = table?.bool(name) == true
        val active = buildList {
            add("wholeTbl")
            val bandRow = if (on("firstRow")) row - 1 else row
            if (on("bandRow") && bandRow >= 0) add(if (bandRow % 2 == 0) "band1H" else "band2H")
            val bandColumn = if (on("firstCol")) column - 1 else column
            if (on("bandCol") && bandColumn >= 0) add(if (bandColumn % 2 == 0) "band1V" else "band2V")
            if (on("firstCol") && column == 0) add("firstCol")
            if (on("lastCol") && column == columns - 1) add("lastCol")
            if (on("firstRow") && row == 0) add("firstRow")
            if (on("lastRow") && row == rows - 1) add("lastRow")
        }.mapNotNull(zones::get)
        fun <T> last(read: (Zone) -> T?): T? = active.asReversed().firstNotNullOfOrNull(read)
        fun edge(outside: Boolean, outer: String, inner: String): Stroke? {
            val name = if (outside) outer else inner
            return active.lastOrNull { name in it.borders }?.borders?.get(name)
        }
        return Look(
            last { it.fill }?.takeIf { it != Fills.NONE },
            TextStyle(bold = last { it.bold }, italic = last { it.italic }, color = last { it.textColor }, font = last { it.font }),
            edge(column == 0, "left", "insideV"),
            edge(column == columns - 1, "right", "insideV"),
            edge(row == 0, "top", "insideH"),
            edge(row == rows - 1, "bottom", "insideH"),
        )
    }

    companion object {
        private val BORDERS = listOf("left", "right", "top", "bottom", "insideH", "insideV")

        /** Lo stile col codice [id]; null se non si conosce. */
        fun find(id: String?, context: SlideContext): TableStyle? {
            if (id.isNullOrBlank()) return null
            val own = context.tableStyles?.children("tblStyle")?.firstOrNull { it["styleId"].equals(id.trim(), ignoreCase = true) }
            return if (own != null) TableStyle(own.children.associate { it.name to zone(it, context) }) else builtIn(id.trim().uppercase(), context)
        }

        private fun zone(n: XmlNode, context: SlideContext): Zone {
            val text = n.child("tcTxStyle")
            val cell = n.child("tcStyle")
            val sides = cell?.child("tcBdr")
            fun reference(r: XmlNode?) = r?.takeIf { (it.long("idx") ?: 0) > 0 }?.let { context.colors.first(it) }
            val fill = cell?.child("fill")
            return Zone(
                when {
                    fill != null -> if (fill.child("noFill") != null) Fills.NONE else context.colors.first(fill.child("solidFill")) ?: Fills.NONE
                    else -> reference(cell?.child("fillRef"))
                },
                context.colors.first(text) ?: context.colors.first(text?.child("fontRef")),
                onOff(text?.get("b")),
                onOff(text?.get("i")),
                context.fontName(text?.path("font", "latin")?.get("typeface")),
                BORDERS.mapNotNull { name -> sides?.child(name)?.let { side -> name to (side.child("ln")?.let { Fills.cellBorder(it, context) } ?: reference(side.child("lnRef"))?.let { Stroke(1.33, it) }) } }.toMap(),
            )
        }

        private fun onOff(value: String?) = when (value) {
            "on" -> true
            "off" -> false
            else -> null
        }

        // ---------------------------------------------------------------- gli stili di PowerPoint

        private fun builtIn(id: String, context: SlideContext): TableStyle? {
            val dark = context.colors.scheme("dk1") ?: "#000000"
            val light = context.colors.scheme("lt1") ?: "#ffffff"
            fun accent(name: String) = context.colors.scheme(name) ?: SlideContext.DEFAULT_ACCENT
            fun grid(color: String) = BORDERS.associateWith { Stroke(1.33, color) }
            MEDIUM_2[id]?.let { name ->
                val accent = accent(name)
                val strong = Zone(accent, light, true)
                val band = Zone(Rgb.parse(accent)!!.lighter(0.4).css())
                return TableStyle(mapOf(
                    "wholeTbl" to Zone(Rgb.parse(accent)!!.lighter(0.2).css(), dark, borders = grid(light)),
                    "band1H" to band,
                    "band1V" to band,
                    "firstCol" to strong,
                    "lastCol" to strong,
                    "firstRow" to Zone(accent, light, true, borders = mapOf("bottom" to Stroke(4.0, light))),
                    "lastRow" to Zone(accent, light, true, borders = mapOf("top" to Stroke(4.0, light))),
                ))
            }
            return when (id) {
                LIGHT_3 -> {
                    val accent = accent("accent1")
                    val band = Zone(Rgb.parse(accent)!!.css(0.2))
                    TableStyle(mapOf(
                        "wholeTbl" to Zone(textColor = dark, borders = grid(accent)),
                        "band1H" to band,
                        "band1V" to band,
                        "firstCol" to Zone(bold = true),
                        "lastCol" to Zone(bold = true),
                        "firstRow" to Zone(textColor = accent, bold = true, borders = mapOf("bottom" to Stroke(2.67, accent))),
                        "lastRow" to Zone(bold = true, borders = mapOf("top" to Stroke(2.67, accent))),
                    ))
                }
                GRID -> TableStyle(mapOf("wholeTbl" to Zone(textColor = dark, borders = grid(dark))))
                PLAIN -> TableStyle(emptyMap())
                else -> null
            }
        }

        private const val LIGHT_3 = "{BC89EF96-8CEA-46FF-86C4-4CE0E7609802}"
        private const val GRID = "{5940675A-B579-460E-94D1-54222C63F5DA}"
        private const val PLAIN = "{2D5ABB26-0587-4C30-8999-92F81FD0307C}"
        private val MEDIUM_2 = mapOf(
            "{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}" to "accent1",
            "{21E4AEA4-8DFA-4A89-87EB-49C32662AFE0}" to "accent2",
            "{F5AB1C69-6EDB-4FF4-983F-18BD219EF322}" to "accent3",
            "{00A15C55-8517-42AA-B614-E9B94910E393}" to "accent4",
            "{7DF18680-E054-41AD-8BC1-D1AEF772440D}" to "accent5",
            "{93296810-A885-4BE3-A3E7-6D5BEEA58F35}" to "accent6",
        )
    }
}
