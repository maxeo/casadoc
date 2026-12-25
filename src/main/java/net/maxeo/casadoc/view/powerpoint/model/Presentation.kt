package net.maxeo.casadoc.view.powerpoint.model

import net.maxeo.casadoc.view.PageResource
import java.io.Closeable

/** Una presentazione aperta, di qualunque formato: le slide si costruiscono una alla volta, quando servono. Misure in pixel a 96 dpi. */
interface Presentation : Closeable {
    val width: Double
    val height: Double

    /** Il titolo di ogni slide, vuoto se non ne ha. */
    val titles: List<String>

    /** Quello che non si è potuto mostrare, nella lingua dell'app. */
    val warnings: List<String>

    fun slide(index: Int): Slide

    /** Il contenuto di un'immagine indicata negli elementi con `res/nome`. */
    fun resource(name: String): PageResource?
}

/** Una slide pronta da disegnare: gli elementi sono nell'ordine di disegno. I colori e gli sfondi del modello sono valori CSS. */
class Slide(
    val background: String,
    val elements: List<SlideElement>,
    /** Le note del relatore, un paragrafo per riga; vuote se non ci sono. */
    val notes: String = "",
    /** Quello che di questa slide si è dovuto tagliare. */
    val warnings: List<String> = emptyList(),
)
