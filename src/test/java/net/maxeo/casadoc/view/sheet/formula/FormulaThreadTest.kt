package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * I conti girano in un thread loro: un foglio che non si legge non deve far uscire eccezioni da lì.
 * Sul telefono un'eccezione che esce da un thread chiude l'app; qui la si raccoglie soltanto.
 */
class FormulaThreadTest {
    @Test fun `un foglio rovinato richiamato da una formula non fa uscire eccezioni dal thread`() {
        val first = SheetBuilder().apply { formula(1, 1, "Rotto!A1") }.build()
        // il secondo foglio si legge solo quando la formula lo chiede, e il suo XML è rovinato
        val workbook = Workbook(listOf("Dati", "Rotto")) { index -> if (index == 0) first else throw UnreadableException("foglio rovinato (prova)") }
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var escaped: Throwable? = null
        var where = ""
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            escaped = error
            where = thread.name
        }
        try {
            Calculator(workbook).result(0, 1, 1)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertNull("dal thread «$where» è uscita un'eccezione non presa: sul telefono l'app si chiude", escaped)
    }
}
