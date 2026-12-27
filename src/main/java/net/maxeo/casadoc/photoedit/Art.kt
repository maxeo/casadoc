package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine

/** Da che cosa sono nati i punti di un livello: finché si sa, si può cambiare e ridisegnare. I colori sono rosso, verde e blu dal byte più alto. */
sealed interface Art

/** Un livello su cui si disegna a mano. */
data object Ink : Art

enum class Align { START, CENTER, END }

/** I caratteri di Android, che ci sono su ogni telefono. */
enum class Face(val family: String) {
    PLAIN("sans-serif"), LIGHT("sans-serif-light"), NARROW("sans-serif-condensed"), HEAVY("sans-serif-black"), SERIF("serif"), MONO("monospace"), HAND("casual"), CURSIVE("cursive"), CAPITALS("sans-serif-smallcaps"),
}

/** Un testo, alto [size]; contorno e spazio fra le righe sono in proporzione a quello. */
data class Words(
    val text: String, val size: Float, val color: Int = 0xffffff, val face: Face = Face.PLAIN, val bold: Boolean = false, val italic: Boolean = false, val align: Align = Align.CENTER, val spacing: Float = 1.1f,
    val outline: Float = 0f, val outlineColor: Int = 0x000000, val shadow: Boolean = false, val back: Int? = null,
) : Art

enum class FigureKind { LINE, ARROW, RECTANGLE, ELLIPSE }

/** Una forma: una linea va da (0, 0) a ([width], [height]), le altre riempiono quel riquadro. [round] da 0 a 1 sono gli angoli del rettangolo. */
data class Figure(val kind: FigureKind, val width: Float, val height: Float, val color: Int = 0xff3b30, val thick: Float = 8f, val fill: Int? = null, val round: Float = 0f, val shadow: Boolean = false) : Art {
    val open get() = kind == FigureKind.LINE || kind == FigureKind.ARROW
}

/** [by] porta i punti del livello alle misure di [art]. */
data class Made(val art: Art, val by: Affine)
