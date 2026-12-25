package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.DocumentPage

/** La zona di testo che si sta leggendo. */
internal data class Area(
    val page: DocumentPage,
    val columnWidth: Double = page.width - page.marginLeft - page.marginRight,
    /** Una cella, una casella o una nota: le posizioni prese dalla pagina non si possono usare. */
    val nested: Boolean = false,
    /** Il testo è su più colonne: non si sa in quale cade quello che si legge. */
    val inColumns: Boolean = false,
    /**
     * Quanto dista dal bordo di sopra della pagina il riquadro in cui sta il testo; null quando non si sa più, perché il testo ha già
     * riempito una pagina e nel visore continua sullo stesso foglio.
     */
    var top: Double? = null,
    /** Una sezione che continua la pagina di quelle prima: [top] va corretto di quanto sono alte, che si sa solo nel visore (vedi word.js). */
    val shifted: Boolean = false,
) {
    fun inside() = copy(nested = true, top = null)
}

/** Come il testo gira attorno a un disegno ancorato: di fianco, sopra e sotto, o niente (il disegno sta davanti o dietro). */
internal enum class Wrap { SIDE, LINES, NONE }

/** La posizione su un asse: rispetto a che cosa, e un allineamento o una distanza. */
internal class Axis(val from: String, val align: String?, val offset: Double?)

internal class Margins(val top: Double, val right: Double, val bottom: Double, val left: Double)

/** Dove sta un disegno ancorato, DrawingML o VML. */
internal class Placement(val wrap: Wrap, private val x: Axis, private val y: Axis, private val margins: Margins, private val behind: Boolean) {
    /**
     * Se un'immagine sta davanti o dietro al testo. Una grande di cui non si sa più dove cade nella pagina resta nella riga: senza le pagine
     * vere finirebbe sopra il testo, o sopra l'immagine della pagina dopo.
     */
    fun floats(height: Double, area: Area): Boolean = wrap == Wrap.NONE && (behind || area.nested || area.top != null || height < area.page.height / 3)

    /** Un'immagine scorre di lato se il testo le gira attorno, o sta al suo posto fuori dal testo; negli altri casi resta nella riga. */
    fun image(width: Double, height: Double, area: Area): String = when {
        wrap == Wrap.SIDE -> float(width, area).orEmpty()
        floats(height, area) -> absolute(width, height, area)
        else -> ""
    }

    /** Una casella o una forma: di lato, su righe sue, o fuori dal testo nel punto giusto. */
    fun shape(width: Double, height: Double, area: Area): String {
        if (wrap == Wrap.SIDE) float(width, area)?.let { return it }
        if (wrap != Wrap.NONE) return "margin:${Css.px(margins.top)} auto ${Css.px(margins.bottom)} ${if (x.align == "center") "auto" else Css.px(left(width, area) ?: 0.0)};"
        return absolute(width, height, area)
    }

    private fun absolute(width: Double, height: Double, area: Area): String {
        val layer = if (behind) "z-index:-1;" else ""
        val left = left(width, area)?.let { if (area.nested || area.inColumns && x.from in TEXT_COLUMNS) "margin-left:${Css.px(it)};" else "left:${Css.px(it)};" }.orEmpty()
        val top = top(height, area)?.let { if (area.shifted) "top:calc(${Css.px(it)} - var(--above,0px));" else "top:${Css.px(it)};" } ?: y.offset?.takeIf { y.from in TEXT_LINES }?.let { "margin-top:${Css.px(it)};" }.orEmpty()
        return "position:absolute;$left$top$layer"
    }

    // il lato da cui sta: quello scritto o, con una distanza, la metà della colonna in cui cade il centro
    private fun float(width: Double, area: Area): String? {
        val offset = x.offset?.let { if (x.from in LEFT_OF_TEXT) it - area.page.marginLeft else it }
        val side = when {
            x.align == "left" || x.align == "right" -> x.align
            x.align != null || offset == null -> return null
            offset + width / 2 < area.columnWidth / 2 -> "left"
            else -> "right"
        }
        // la distanza dal bordo della colonna diventa il margine dal lato libero, anche negativo se il disegno sporge
        val left = if (offset != null && side == "left") offset else margins.left
        val right = if (offset != null && side == "right") area.columnWidth - offset - width else margins.right
        return "float:$side;margin:${Css.px(margins.top)} ${Css.px(right)} ${Css.px(margins.bottom)} ${Css.px(left)};"
    }

    // rispetto al bordo sinistro del testo
    private fun left(width: Double, area: Area): Double? {
        val p = area.page
        val text = p.width - p.marginLeft - p.marginRight
        val (start, size) = when (x.from) {
            "page" -> -p.marginLeft to p.width
            "leftMargin", "insideMargin", "outsideMargin", "left-margin-area" -> -p.marginLeft to p.marginLeft
            "rightMargin", "right-margin-area" -> text to p.marginRight
            "margin" -> 0.0 to text
            else -> 0.0 to area.columnWidth
        }
        if (area.nested && x.from !in TEXT_COLUMNS) return null
        return start + (along(x, width, size) ?: return null)
    }

    // rispetto al riquadro in cui sta il testo; solo se la posizione è presa dalla pagina e la pagina è ancora quella
    private fun top(height: Double, area: Area): Double? {
        val container = area.top ?: return null
        val p = area.page
        val (start, size) = when (y.from) {
            "page" -> 0.0 to p.height
            "topMargin", "top-margin-area" -> 0.0 to p.marginTop
            "bottomMargin", "bottom-margin-area" -> p.height - p.marginBottom to p.marginBottom
            "margin" -> p.marginTop to p.height - p.marginTop - p.marginBottom
            else -> return null
        }
        return start - container + (along(y, height, size) ?: return null)
    }

    private fun along(axis: Axis, length: Double, size: Double): Double? = when (axis.align) {
        null -> axis.offset
        "center" -> (size - length) / 2
        "right", "bottom", "outside" -> size - length
        else -> 0.0
    }

    private companion object {
        val LEFT_OF_TEXT = setOf("page", "leftMargin", "outsideMargin", "insideMargin", "left-margin-area")
        val TEXT_COLUMNS = setOf("column", "character", "text", "char")
        val TEXT_LINES = setOf("paragraph", "line", "text")
    }
}
