package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Tab

/** Che cosa si fa del testo di un gruppo. */
internal enum class Destination { TEXT, SKIP, FONTS, COLORS, STYLES, FIELD_CODE, COLLECT, PICTURE, LIST_LEVEL }

/** Un paragrafo RTF: il formato e quello che si sa solo mettendo insieme più parole. */
internal data class RtfParagraph(
    val format: ParagraphFormat = ParagraphFormat(),
    var style: Int = 0,
    var inTable: Boolean = false,
    var depth: Int = 1,
    var list: Int = 0,
    var listLevel: Int = 0,
    /** Come le scrive `\sl` e `\slmult`. */
    var line: Int = 0,
    var lineMultiple: Boolean = false,
    /** Allineamento e riempitivo della prossima tabulazione. */
    var tabAlign: String = "left",
    var tabLeader: String = "none",
) {
    val tables: Int get() = if (inTable) depth.coerceAtLeast(1) else 0

    fun addTab(position: Double) {
        format.tabs = format.tabs + (position to Tab(position, tabAlign, tabLeader))
        tabAlign = "left"
        tabLeader = "none"
    }

    /** Il formato finito. */
    fun finished(): ParagraphFormat = format.copy().also {
        if (line != 0) {
            it.lineFixed = !lineMultiple
            it.line = Math.abs(line) / if (lineMultiple) 240.0 else 15.0
        }
    }
}

/** Lo stato di un gruppo: chi sta dentro parte da una copia, e uscendo si torna a com'era. */
internal class RtfState(
    var destination: Destination,
    var run: RunFormat,
    var paragraph: RtfParagraph,
    var font: Int?,
    var skipAfterUnicode: Int = 1,
    var deleted: Boolean = false,
    /** Dentro `\*\nesttableprops`: le proprietà delle righe sono quelle di una tabella nella tabella. */
    var nestedRow: Boolean = false,
    var collected: StringBuilder? = null,
) {
    /** Quello che c'è da fare quando il gruppo finisce. */
    var onClose: (() -> Unit)? = null

    /** È cominciato con `\*`: se la parola che segue non si conosce, si salta tutto. */
    var optional = false

    /** Un `\upr`: dei due gruppi che ha dentro vale il secondo, in Unicode. */
    var twoTexts = false

    fun copy() = RtfState(destination, run.copy(), paragraph.copy(format = paragraph.format.copy()), font, skipAfterUnicode, deleted, nestedRow, collected)
}
