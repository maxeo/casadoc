package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.word.flow.CellFormat
import net.maxeo.casadoc.view.word.flow.RowFormat

/** La descrizione di una riga di tabella, che sta nel formato del paragrafo che la chiude. */
internal object DocRows {
    fun read(changes: DocChanges): RowFormat {
        val row = RowFormat()
        val cells = row.cells
        var gap = 0.0
        DocSprm.each(changes.data, changes.from, changes.to) { s ->
            fun range(action: (CellFormat) -> Unit) {
                for (i in s.u8(0) until minOf(s.u8(1), cells.size)) action(cells[i])
            }
            when (s.code) {
                DocSprm.TABLE -> define(row, s)
                0x5400, 0x548A -> row.align = when (s.word) {
                    1 -> "center"
                    2 -> "right"
                    else -> "left"
                }
                0x9601 -> {
                    val move = s.short / DocStyles.TWIPS - gap - row.left
                    row.left += move
                    cells.forEach { it.right += move }
                }
                0x9602 -> {
                    gap = s.short / DocStyles.TWIPS
                    row.margins["left"] = gap
                    row.margins["right"] = gap
                }
                0x9407 -> row.height = Math.abs(s.short) / DocStyles.TWIPS
                0xD605 -> bytes(s).let { b -> TABLE_SIDES.forEachIndexed { i, side -> DocLook.border(b, i * 4)?.let { row.borders[side] = it } } }
                0xD613 -> bytes(s).let { b -> TABLE_SIDES.forEachIndexed { i, side -> DocLook.wideBorder(b, i * 8)?.let { row.borders[side] = it } } }
                0xD609 -> for (i in cells.indices) if (i * 2 + 1 < s.size) cells[i].shade = DocLook.oldShade(s.u16(i * 2))
                0xD612, 0xD616, 0xD60C -> {
                    val b = bytes(s)
                    val first = when (s.code) {
                        0xD612 -> 0
                        0xD616 -> 22
                        else -> 44
                    }
                    for (i in 0 until b.size / 10) cells.getOrNull(first + i)?.shade = DocLook.shade(b, i * 10)
                }
                // i colori dei bordi, quando non sono di quelli dell'elenco fisso
                0xD61A, 0xD61B, 0xD61C, 0xD61D -> for (i in 0 until s.size / 4) {
                    val side = CELL_SIDES[s.code - 0xD61A]
                    val color = DocLook.rgb(s.i32(i * 4)) ?: continue
                    cells.getOrNull(i)?.borders?.let { b -> b[side]?.takeIf { it != "none" }?.let { b[side] = it.substringBeforeLast(' ') + " " + color } }
                }
                0xD620, 0xD62F -> range { cell ->
                    val border = if (s.code == 0xD620) DocLook.border(bytes(s), 3) else DocLook.wideBorder(bytes(s), 3)
                    CELL_SIDES.forEachIndexed { i, side -> if (s.u8(2) and (1 shl i) != 0 && border != null) cell.borders[side] = border }
                }
                0xD632 -> if (s.u8(3) == 3) range { cell -> CELL_SIDES.forEachIndexed { i, side -> if (s.u8(2) and (1 shl i) != 0) cell.margins[side] = s.u16(4) / DocStyles.TWIPS } }
                0xD634 -> if (s.u8(3) == 3) CELL_SIDES.forEachIndexed { i, side -> if (s.u8(2) and (1 shl i) != 0) row.margins[side] = s.u16(4) / DocStyles.TWIPS }
                0xD62C -> range { it.align = align(s.u8(2)) }
                0xD62B -> cells.getOrNull(s.u8(0))?.down = merge(s.u8(1))
                0x5624 -> for (i in s.u8(0) until minOf(s.u8(1), cells.size)) cells[i].across = if (i == s.u8(0)) CellFormat.Merge.FIRST else CellFormat.Merge.NEXT
            }
        }
        return row
    }

    private fun bytes(s: DocSprm) = ByteArray(s.size) { s.u8(it).toByte() }

    private fun merge(value: Int) = when (value) {
        1 -> CellFormat.Merge.NEXT
        2, 3 -> CellFormat.Merge.FIRST
        else -> CellFormat.Merge.NONE
    }

    private fun align(value: Int) = when (value) {
        1 -> "middle"
        2 -> "bottom"
        else -> "top"
    }

    // quante celle, i loro lati e, per ognuna, unioni, allineamento e bordi (20 byte)
    private fun define(row: RowFormat, s: DocSprm) {
        val count = s.u8(0).coerceAtMost(64)
        val edges = List(count + 1) { s.i16(1 + it * 2) / DocStyles.TWIPS }
        row.left = edges[0]
        row.cells.clear()
        val data = bytes(s)
        for (i in 0 until count) {
            val cell = CellFormat(edges[i + 1])
            val at = 1 + (count + 1) * 2 + i * 20
            if (at + 20 <= data.size) {
                val flags = data.u16(at)
                cell.across = when (flags and 3) {
                    1 -> CellFormat.Merge.NEXT
                    2, 3 -> CellFormat.Merge.FIRST
                    else -> CellFormat.Merge.NONE
                }
                cell.down = merge(flags shr 5 and 3)
                cell.align = align(flags shr 7 and 3)
                CELL_SIDES.forEachIndexed { n, side -> DocLook.border(data, at + 4 + n * 4)?.takeIf { it != "none" }?.let { cell.borders[side] = it } }
            }
            row.cells += cell
        }
    }

    private val CELL_SIDES = listOf("top", "left", "bottom", "right")
    private val TABLE_SIDES = listOf("top", "left", "bottom", "right", "insideH", "insideV")
}
