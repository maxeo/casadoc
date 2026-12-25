package net.maxeo.casadoc.view.sheet

import java.util.Arrays

enum class CellKind { EMPTY, TEXT, NUMBER, BOOLEAN, ERROR, FORMULA }

/**
 * Una cella tirata fuori dal foglio per disegnarla. [number] vale per numeri, date e logici (1 o 0); [text] è il testo, il codice
 * dell'errore o la formula di cui il file non ha salvato il risultato. Il testo da mostrare lo fa [SheetPage].
 */
class Cell(val kind: CellKind, val number: Double, val text: String, val style: CellStyle)

/** Larghezza in pixel di un gruppo di colonne; 0 se sono nascoste. */
class ColumnSize(val first: Int, val last: Int, val width: Double)

/**
 * Un foglio: solo le celle che hanno qualcosa, riga per riga, in vettori paralleli (13 byte a cella) perché milioni di celle
 * stiano nella memoria di un telefono. Si costruisce con [SheetBuilder]; una cella si trova col suo indice, dato da [find].
 */
class Sheet internal constructor(
    private val styles: List<CellStyle>,
    private val rows: IntArray,
    private val starts: IntArray,
    private val columns: CharArray,
    private val kinds: ByteArray,
    private val styleIds: CharArray,
    private val values: DoubleArray,
    private val texts: List<String>,
    /** L'ultima riga e l'ultima colonna usate; 0 se il foglio è vuoto. */
    val lastRow: Int,
    val lastColumn: Int,
    val hasFormulas: Boolean,
    val defaultRowHeight: Double,
    val defaultColumnWidth: Double,
    /** Le righe alte in modo diverso dalle altre, in ordine, e la loro altezza in pixel (0 = nascosta). */
    internal val sizedRows: IntArray,
    internal val rowHeights: IntArray,
    internal val columnSizes: List<ColumnSize>,
    val merges: List<CellRange>,
    val tables: List<Table>,
    val conditions: List<Condition>,
    /** Indirizzi e note delle celle, con la chiave di [CellName.key]. */
    val links: Map<Long, String>,
    val notes: Map<Long, String>,
    /** Se la lettura si è fermata per il limite di celle. */
    val truncated: Boolean,
    // vedi SheetBuilder
    private val rowShift: Int,
    private val repeatsHeader: Boolean,
) {
    /** Il numero con cui si mostra la riga [row]. */
    fun rowNumber(row: Int) = if (repeatsHeader && row == 1) 1 else row + rowShift

    /** La riga che si mostra col numero [number]; 0 se non è in questo foglio. */
    fun rowNumbered(number: Int) = when {
        repeatsHeader && number == 1 -> 1
        number - rowShift > (if (repeatsHeader) 1 else 0) -> number - rowShift
        else -> 0
    }

    val cellCount get() = starts[rows.size]

    /** L'indice della cella; negativo se non c'è. */
    fun find(row: Int, column: Int): Int {
        val r = Arrays.binarySearch(rows, row)
        return if (r < 0) -1 else Arrays.binarySearch(columns, starts[r], starts[r + 1], column.toChar())
    }

    fun kind(index: Int) = KINDS[kinds[index].toInt()]

    fun cell(index: Int): Cell {
        val kind = kind(index)
        val texty = kind == CellKind.TEXT || kind == CellKind.ERROR || kind == CellKind.FORMULA
        return Cell(kind, if (texty) 0.0 else values[index], if (texty) texts[values[index].toInt()] else "", styles[styleIds[index].code])
    }

    fun cell(row: Int, column: Int): Cell? = find(row, column).let { if (it < 0) null else cell(it) }

    /** Le celle di [range], riga per riga. */
    inline fun forEach(range: CellRange = CellRange(1, 1, Int.MAX_VALUE, MAX_COLUMNS), action: (row: Int, column: Int, index: Int) -> Unit) {
        var r = firstRowIndex(range.firstRow)
        while (r < rowCount && rowAt(r) <= range.lastRow) {
            for (i in startOf(r) until startOf(r + 1)) {
                val column = columnAt(i)
                if (column > range.lastColumn) break
                if (column >= range.firstColumn) action(rowAt(r), column, i)
            }
            r++
        }
    }

    // i vettori restano privati anche se forEach è inline
    @PublishedApi internal val rowCount get() = rows.size

    @PublishedApi internal fun rowAt(r: Int) = rows[r]

    @PublishedApi internal fun startOf(r: Int) = starts[r]

    @PublishedApi internal fun columnAt(index: Int) = columns[index].code

    @PublishedApi internal fun firstRowIndex(row: Int) = Arrays.binarySearch(rows, row).let { if (it < 0) it.inv() else it }

    companion object {
        const val MAX_ROWS = 1_048_576
        const val MAX_COLUMNS = 16_384

        /** Oltre, un lettore si ferma e lo dice. */
        const val MAX_CELLS = 2_000_000
        const val DEFAULT_ROW_HEIGHT = 20.0
        const val DEFAULT_COLUMN_WIDTH = 64.0
        private val KINDS = CellKind.values()
    }
}
