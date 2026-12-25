package net.maxeo.casadoc.view.powerpoint.model

enum class Anchor { TOP, CENTER, BOTTOM }

/** Il verso del testo: dritto, girato a destra (si legge dall'alto in basso) o a sinistra. */
enum class TextTurn { NONE, RIGHT, LEFT }

/** I margini interni, in pixel. */
class Insets(val left: Double = 9.6, val top: Double = 4.8, val right: Double = 9.6, val bottom: Double = 4.8)

/** Il testo di una forma o di una cella. */
class TextBody(
    val paragraphs: List<Paragraph> = emptyList(),
    val anchor: Anchor = Anchor.TOP,
    val insets: Insets = Insets(),
    /** Falso se il testo non va mai a capo da solo. */
    val wrap: Boolean = true,
    val turn: TextTurn = TextTurn.NONE,
) {
    val hasText get() = paragraphs.any { it.runs.isNotEmpty() }
}

/** Un paragrafo con le proprietà già risolte attraverso tutti gli stili da cui eredita. */
class Paragraph(
    val runs: List<TextRun>,
    /** Allineamento CSS. */
    val align: String = "left",
    /** In pixel, come [indent] (il rientro della prima riga, negativo negli elenchi). */
    val marginLeft: Double = 0.0,
    val indent: Double = 0.0,
    val spaceBeforePt: Double = 0.0,
    val spaceAfterPt: Double = 0.0,
    /** Interlinea CSS; null per quella normale. */
    val lineHeight: String? = null,
    val bullet: String? = null,
    /** Null per il colore del testo. */
    val bulletColor: String? = null,
    val sizePt: Double = 18.0,
)

/** Un pezzo di testo tutto uguale, o un'interruzione di riga ([lineBreak]). */
class TextRun(
    val text: String,
    val lineBreak: Boolean = false,
    val sizePt: Double = 18.0,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val color: String = "#000000",
    val font: String? = null,
    /** Spostamento verticale in percento della dimensione: positivo per l'apice, negativo per il pedice. */
    val baseline: Double = 0.0,
    val link: Link? = null,
)
