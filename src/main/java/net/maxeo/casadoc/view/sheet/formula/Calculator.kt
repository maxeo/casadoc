package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.Workbook

/**
 * Calcola le formule di cui il file non ha salvato il risultato: di solito le scrivono i programmi che creano xlsx senza Excel.
 * Un file fatto male potrebbe chiedere conti senza fine: in tutto si lavora al più [maxTime] nanosecondi, poi le altre restano da calcolare.
 */
class Calculator(internal val workbook: Workbook, private val maxTime: Long = 6_000_000_000) {
    private val results = HashMap<Long, Any?>()
    private val running = HashSet<Long>()
    private val prepared = HashSet<Int>()
    private var depth = 0
    private var ticks = 0
    private var spent = 0L
    private var deadline = 0L

    private object TimeUp : RuntimeException(null, null, false, false) {
        private fun readResolve(): Any = TimeUp
    }

    /** Il risultato della formula in una cella: Double, String, Boolean, [FormulaError] o null se è vuoto. [PENDING] se non la si sa calcolare o non si è fatto in tempo. */
    fun result(sheet: Int, row: Int, column: Int): Any? {
        prepare(sheet)
        return results.getOrDefault(key(sheet, row, column), PENDING)
    }

    // tutte in una volta e in ordine: così una colonna di totali progressivi non scende mai di migliaia di celle. In un thread suo,
    // perché le catene lunghe vogliono uno stack che quelli normali non hanno.
    private fun prepare(index: Int) {
        val sheet = workbook.sheet(index)
        if (!sheet.hasFormulas || !prepared.add(index)) return
        limited {
            val work = Thread(null, {
                try {
                    sheet.forEach { row, column, i -> if (sheet.kind(i) == CellKind.FORMULA) compute(index, row, column, sheet.cell(i).text) }
                } catch (_: TimeUp) {
                } catch (_: StackOverflowError) {
                } catch (_: OutOfMemoryError) {
                } catch (_: Exception) {
                    // un altro foglio che non si legge: quello che non si è calcolato resta PENDING
                }
            }, "formule", STACK)
            work.start()
            work.join()
        }
        running.clear()
        depth = 0
    }

    /** Calcola [expression], scritta in una regola del foglio e non in una cella; [PENDING] se non la si sa calcolare, null anche se non si fa in tempo. */
    internal fun evaluate(expression: Expression, context: Context): Any? = limited {
        try {
            Parser.scalar(expression(context))
        } catch (e: FormulaException) {
            e.error
        } catch (_: Unsupported) {
            PENDING
        } catch (_: TimeUp) {
            null
        } catch (_: StackOverflowError) {
            null
        }
    }

    private fun <T> limited(work: () -> T): T {
        val from = System.nanoTime()
        deadline = from + maxTime - spent
        try {
            return work()
        } finally {
            spent += System.nanoTime() - from
        }
    }

    /** Si chiama a ogni passo di un conto lungo. */
    internal fun tick() {
        if (++ticks and 0xFFF == 0 && System.nanoTime() > deadline) throw TimeUp
    }

    /** Il valore di una cella per chi la usa; null se è vuota. */
    internal fun valueAt(sheet: Int, row: Int, column: Int): Any? {
        tick()
        val cell = workbook.sheet(sheet).cell(row, column) ?: return null
        return when (cell.kind) {
            CellKind.NUMBER -> cell.number
            CellKind.BOOLEAN -> cell.number != 0.0
            CellKind.TEXT -> cell.text
            CellKind.ERROR -> FormulaError(cell.text)
            CellKind.FORMULA -> compute(sheet, row, column, cell.text).also { if (it === PENDING) throw Unsupported }
            CellKind.EMPTY -> null
        }
    }

    /** I valori non vuoti di un intervallo, riga per riga. */
    internal inline fun forEach(range: SheetRange, action: (row: Int, column: Int, value: Any) -> Unit) {
        workbook.sheet(range.sheet).forEach(range.cells) { row, column, _ -> valueAt(range.sheet, row, column)?.let { action(row, column, it) } }
    }

    private fun compute(sheet: Int, row: Int, column: Int, formula: String): Any? {
        val key = key(sheet, row, column)
        if (results.containsKey(key)) return results[key]
        // una formula che usa sé stessa
        if (!running.add(key)) return FormulaError.REF
        val value = try {
            if (++depth > MAX_DEPTH) FormulaError.REF else Parser.compile(formula)(Context(this, sheet, row, column)).let { if (it is SheetRange) FormulaError.VALUE else it }
        } catch (e: FormulaException) {
            e.error
        } catch (_: Unsupported) {
            PENDING
        } finally {
            depth--
            running -= key
        }
        results[key] = value
        return value
    }

    private fun key(sheet: Int, row: Int, column: Int) = sheet.toLong() shl 44 or CellName.key(row, column)

    companion object {
        /** Al posto del risultato di una formula che non si è calcolata. */
        val PENDING = Any()
        private const val MAX_DEPTH = 20_000
        private const val STACK = 64L shl 20
    }
}
