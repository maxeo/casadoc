package net.maxeo.casadoc.widget

import kotlin.math.ceil

/** Come stanno i pulsanti di «Nuovo» in un widget largo [width] e alto [height] dp: quanti per riga, quante righe, e se ci sta il nome sotto. */
data class NewGrid(val columns: Int, val lines: Int, val labels: Boolean) {
    companion object {
        const val PADDING = 16
        private const val CELL = 52
        private const val LABELLED = 58

        /** [text] è la grandezza del testo scelta nel telefono: 1 è quella normale. */
        fun of(width: Int, height: Int, count: Int, text: Float = 1f): NewGrid {
            val w = width - PADDING
            val h = height - PADDING
            // con i nomi, se ci stanno tutti
            val wide = LABELLED * maxOf(1f, text)
            val tall = 48 + 8 + 16 * text
            for (columns in minOf(count, (w / wide).toInt()) downTo 1) {
                val lines = ceil(count / columns.toFloat()).toInt()
                if (lines * tall <= h) return NewGrid(columns, lines, true)
            }
            val columns = (w / CELL).coerceIn(1, count)
            return NewGrid(columns, ceil(count / columns.toFloat()).toInt().coerceAtMost((h / CELL).coerceAtLeast(1)), false)
        }
    }
}
