package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Insets
import net.maxeo.casadoc.view.powerpoint.model.Stroke
import net.maxeo.casadoc.view.powerpoint.model.TableCell
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import net.maxeo.casadoc.view.powerpoint.model.TableRow
import net.maxeo.casadoc.view.powerpoint.model.TextBody

internal object Tables {
    fun build(table: XmlNode, frame: Frame, context: SlideContext, owner: String): TableElement {
        val properties = table.child("tblPr")
        val style = TableStyle.find(properties?.child("tableStyleId")?.text, context)
        val rows = table.children("tr")
        return TableElement(frame, table.child("tblGrid")?.children("gridCol").orEmpty().map { it.px("w") ?: 0.0 }, rows.mapIndexed { r, row ->
            val cells = row.children("tc")
            TableRow(row.px("h") ?: 0.0, cells.mapIndexedNotNull { c, cell ->
                if (cell.bool("hMerge") == true || cell.bool("vMerge") == true || !context.roomForCell()) return@mapIndexedNotNull null
                val look = style?.look(r, c, rows.size, cells.size, properties)
                // senza uno stile conosciuto, la riga d'intestazione resta almeno in grassetto
                val base = look?.text ?: if (r == 0 && properties?.bool("firstRow") == true) TextStyle(bold = true) else null
                cell(cell, look, base, context, owner)
            })
        })
    }

    private fun cell(cell: XmlNode, look: TableStyle.Look?, base: TextStyle?, context: SlideContext, owner: String): TableCell {
        val own = cell.child("tcPr")
        // il bordo scritto nella cella vale anche quando dice «nessuno»
        fun border(name: String, fromStyle: Stroke?) = own?.child(name).let { if (it == null) fromStyle else Fills.cellBorder(it, context) }
        val text = TextReader(context, owner, emptyList(), listOf(context.defaultTextStyle), base).read(cell.child("txBody"))
        return TableCell(
            TextBody(text.paragraphs, TextReader.anchor(own?.get("anchor")), Insets(own.px("marL") ?: 9.6, own.px("marT") ?: 4.8, own.px("marR") ?: 9.6, own.px("marB") ?: 4.8)),
            span(cell, "gridSpan"),
            span(cell, "rowSpan"),
            (Fills.fill(own, context, owner) ?: look?.fill)?.takeIf { it != Fills.NONE },
            border("lnL", look?.left),
            border("lnR", look?.right),
            border("lnT", look?.top),
            border("lnB", look?.bottom),
        )
    }

    private fun span(cell: XmlNode, name: String) = (cell.long(name) ?: 1).coerceIn(1, 1000).toInt()
}
