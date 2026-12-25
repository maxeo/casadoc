package net.maxeo.casadoc.view.word.model

/** Un documento di testo letto e pronto da mostrare. Le misure sono in pixel, a 96 per pollice. */
class TextDocument(
    /** La distanza fra le tabulazioni predefinite. */
    var defaultTab: Double = 48.0,
) {
    val pages = ArrayList<DocumentPage>()

    /** Le note di chiusura, mostrate in fondo. */
    val endnotes = ArrayList<Note>()
    val fonts = ArrayList<FontFace>()

    /** La larghezza della pagina più larga. */
    val width: Double get() = pages.maxOfOrNull { it.width } ?: 794.0
}

/** Un carattere che il file porta con sé; [address] è quello da dare alla pagina, per esempio `res/nome`. */
class FontFace(val name: String, val bold: Boolean, val italic: Boolean, val address: String)

/**
 * Un foglio: comincia con una sezione che va a pagina nuova e raccoglie quelle continue che la seguono. Il testo non si impagina:
 * scorre in un foglio solo, alto quanto serve, con l'intestazione sopra e il piè di pagina sotto.
 */
class DocumentPage(
    val width: Double = 794.0,
    val height: Double = 1123.0,
    val marginTop: Double = 96.0,
    val marginRight: Double = 96.0,
    val marginBottom: Double = 96.0,
    val marginLeft: Double = 96.0,
    /** Quanto l'intestazione dista dal bordo di sopra, e il piè di pagina da quello di sotto. */
    val headerDistance: Double = 48.0,
    val footerDistance: Double = 48.0,
    /** Il colore del foglio, se non è bianco. */
    val background: String? = null,
) {
    /** Il numero di pagina già scritto come va mostrato. */
    var number = "1"
    var header: List<Block> = emptyList()
    var footer: List<Block> = emptyList()
    val sections = ArrayList<DocumentSection>()
    val footnotes = ArrayList<Note>()
}

class DocumentSection(val columns: Int = 1, val columnGap: Double = 48.0, val columnLine: Boolean = false, val blocks: List<Block> = emptyList())

/** Una nota a piè di pagina o di chiusura, col suo numero già nel testo. */
class Note(val blocks: List<Block>)
