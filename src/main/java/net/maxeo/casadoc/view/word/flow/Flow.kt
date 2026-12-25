package net.maxeo.casadoc.view.word.flow

import net.maxeo.casadoc.view.word.model.Block

/**
 * Raccoglie paragrafi e tabelle dei formati che scrivono tutto di seguito (rtf e doc): lì una tabella è una fila di paragrafi con dei segni
 * che dicono dove finiscono celle e righe, e la descrizione della riga arriva alla sua fine.
 */
internal class Flow {
    private class Open {
        val rows = ArrayList<FlowRow>()
        var cells = ArrayList<List<Block>>()
        var blocks = ArrayList<Block>()
    }

    private val blocks = ArrayList<Block>()

    // le tabelle aperte, una dentro l'altra
    private val open = ArrayList<Open>()

    val isEmpty: Boolean get() = blocks.isEmpty() && open.isEmpty()

    /** Aggiunge un pezzo che sta dentro [depth] tabelle. */
    fun add(block: Block, depth: Int) {
        level(depth)
        (open.lastOrNull()?.blocks ?: blocks) += block
    }

    fun endCell(depth: Int) {
        level(depth.coerceAtLeast(1))
        val table = open.last()
        if (table.cells.size < MAX_CELLS) table.cells += table.blocks
        table.blocks = ArrayList()
    }

    /** Finisce una riga: quello che è rimasto fuori dalle celle va nell'ultima. */
    fun endRow(depth: Int, format: RowFormat) {
        level(depth.coerceAtLeast(1))
        val table = open.last()
        if (table.blocks.isNotEmpty()) endCell(depth)
        if (table.cells.isNotEmpty() && table.rows.size < MAX_ROWS) table.rows += FlowRow(format, table.cells)
        table.cells = ArrayList()
    }

    /** Chiude quello che è rimasto aperto e dà tutto. */
    fun finish(): List<Block> {
        level(0)
        return blocks.toList().also { blocks.clear() }
    }

    private fun level(depth: Int) {
        val wanted = depth.coerceIn(0, MAX_DEPTH)
        while (open.size > wanted) {
            val table = open.removeAt(open.size - 1)
            val into = open.lastOrNull()?.blocks ?: blocks
            if (table.rows.isNotEmpty()) into += FlowTable(table.rows).build()
            // una riga mai finita: il testo si tiene lo stesso
            table.cells.forEach(into::addAll)
            into += table.blocks
        }
        while (open.size < wanted) open += Open()
    }

    private companion object {
        const val MAX_DEPTH = 6
        const val MAX_CELLS = 200
        const val MAX_ROWS = 20_000
    }
}

internal class FlowRow(val format: RowFormat, val cells: List<List<Block>>)
