package net.maxeo.casadoc.code

import net.maxeo.casadoc.view.card.barcode.Barcode

/**
 * Quello che si legge sotto le barre, per scriverlo a mano se il lettore non ce la fa. Misure in quadretti, dal bordo sinistro del disegno;
 * sta sotto le barre e non le tocca, quindi per chi legge il codice non cambia niente.
 */
internal object CodeCaption {
    /** [center] è a metà della scritta. */
    class Word(val text: String, val center: Float)

    const val SIZE = 9f
    /** Dal fondo delle barre alla riga su cui poggia la scritta. */
    const val BASELINE = 10
    /** Di quanto si allunga il disegno. */
    const val ROOM = 6

    /** I codici fatti di sole barre: sotto quelli a quadretti non si scrive niente. */
    fun fits(code: Barcode) = code in CodeMaking.BARS

    /** Le scritte di [content] sotto barre larghe [width], senza i bordi. I numeri dei prodotti si dividono come sulle confezioni. */
    fun words(code: Barcode, content: String, width: Int): List<Word> {
        val q = code.quiet
        return when (code) {
            Barcode.EAN13 -> listOf(Word(content.take(1), q - 5f), Word(content.substring(1, 7), q + 24f), Word(content.drop(7), q + 71f))
            Barcode.EAN8 -> listOf(Word(content.take(4), q + 17f), Word(content.drop(4), q + 50f))
            Barcode.UPCA -> listOf(Word(content.take(1), q - 5f), Word(content.substring(1, 6), q + 27.5f), Word(content.substring(6, 11), q + 67.5f), Word(content.drop(11), q + 100f))
            Barcode.UPCE -> listOf(Word(content.take(1), q - 5f), Word(content.substring(1, 7), q + 24f), Word(content.drop(7), q + 56f))
            // a capo e tabulazioni non si vedono
            else -> listOf(Word(content.map { if (it < ' ' || it == '\u007f') ' ' else it }.joinToString(""), q + width / 2f))
        }
    }
}
