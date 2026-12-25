package net.maxeo.casadoc.view.word.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** Un pezzo di documento. Gli stili sono CSS già pronto: li scrivono [ParagraphFormat], [RunFormat] e [Css]. */
sealed class Block

class Paragraph(
    /** Lo stile del paragrafo, compreso il formato di base del testo. */
    val css: String = "",
    /** Il livello del titolo, da 1 a 9; 0 se non è un titolo. */
    val level: Int = 0,
    val marker: Marker? = null,
    /** Comincia una pagina nuova. */
    val pageBreak: Boolean = false,
    /** Le tabulazioni proprie, in ordine di posizione. */
    val tabs: List<Tab> = emptyList(),
    /** I segnalibri che stanno qui: ci si arriva con un collegamento `#nome`. */
    val bookmarks: List<String> = emptyList(),
    val inlines: List<Inline> = emptyList(),
    /** Quale elemento è nel corpo del documento, per correggerlo; -1 se sta altrove. */
    val source: Int = -1,
) : Block()

/** Il numero o il pallino di un elenco. */
class Marker(val text: String, val width: Double, val css: String = "")

/** Una tabulazione: [align] è left, right, center o decimal; [leader] none, dot, hyphen, underscore, heavy o middleDot. */
data class Tab(val position: Double, val align: String = "left", val leader: String = "none")

class Table(val css: String, val columns: List<Double>, val rows: List<TableRow>) : Block()

class TableRow(val height: Double?, val cells: List<TableCell>)

class TableCell(val columns: Int = 1, val css: String = "", val blocks: List<Block> = emptyList()) {
    /** Le righe occupate: cresce man mano che si leggono quelle sotto. */
    var rows = 1
}

sealed class Inline {
    /** Fuori dal testo, in posizione assoluta: non dà altezza alla riga in cui si trova. */
    open val floating: Boolean get() = false
}

/** Testo tutto con lo stesso formato; [css] è vuoto se è quello del paragrafo. [link] è un indirizzo, o `#nome` di un segnalibro. */
class TextRun(val text: String, val css: String = "", val link: String? = null) : Inline()

data object TabStop : Inline()

class Break(val kind: Kind) : Inline() {
    enum class Kind { LINE, COLUMN, PAGE }
}

/** Il numero della pagina in cui si trova. */
class PageNumber(val css: String = "") : Inline()

/** Un'immagine. Se [address] manca si vede un riquadro col motivo, [reason]. */
class Image(
    val address: String?,
    val width: Double,
    val height: Double,
    val alt: String = "",
    val css: String = "",
    val reason: String = tr(R.string.office_image_unavailable),
    override val floating: Boolean = false,
) : Inline()

/** Una casella di testo, una forma o un gruppo di forme ([shapes], messe in posizione dal loro [css]). */
class Shape(
    val css: String,
    val blocks: List<Block> = emptyList(),
    val shapes: List<Inline> = emptyList(),
    override val floating: Boolean = false,
) : Inline()
