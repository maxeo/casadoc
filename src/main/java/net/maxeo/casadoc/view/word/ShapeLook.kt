package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Shape

/** Dove va un disegno e quanto è grande: ancorato nel testo, in riga, o dentro un gruppo. */
internal class Spot(val width: Double, val height: Double, val placement: Placement? = null, private val inGroup: Pair<Double, Double>? = null, val angle: Double = 0.0) {
    val floating: Boolean get() = placement?.wrap == Wrap.NONE

    fun shape(area: Area, centered: Boolean = false): String = buildString {
        when {
            inGroup != null -> append("position:absolute;left:${Css.px(inGroup.first)};top:${Css.px(inGroup.second)};")
            placement != null -> append(placement.shape(width, height, area))
            else -> append(if (centered) "display:inline-flex;" else "display:inline-block;")
        }
        append("width:${Css.px(width)};min-height:${Css.px(height)};")
        if (angle != 0.0) append("transform:rotate(${Css.number(angle)}deg);")
    }

    /** Se un'immagine messa qui sta fuori dal testo, davanti o dietro. */
    fun floats(area: Area): Boolean = placement?.floats(height, area) == true

    fun image(area: Area): String = if (inGroup != null) "position:absolute;left:${Css.px(inGroup.first)};top:${Css.px(inGroup.second)};" else placement?.image(width, height, area).orEmpty()
}

/** Come si vede una forma: riempimento e contorno già in CSS. */
internal class ShapeLook(private val fill: String?, private val line: String?, private val kind: Kind) {
    enum class Kind { RECTANGLE, ROUNDED, OVAL, LINE, OTHER }

    /** La forma col suo testo; null se non c'è niente da mostrare o non si sa disegnare. */
    fun shape(context: WordContext, spot: Spot, text: XmlNode?, textCss: String): Inline? {
        val blocks = text?.let { read(context, it, spot) }.orEmpty()
        if (blocks.isEmpty()) {
            if (fill == null && line == null) return null
            if (kind == Kind.OTHER || kind == Kind.LINE && minOf(spot.width, spot.height) > THIN) {
                context.warn(tr(R.string.office_shapes_not_shown))
                return null
            }
        }
        val look = buildString {
            if (kind == Kind.LINE) append(if (spot.height <= spot.width) "border-top:" else "border-left:").append(line ?: return null).append(';')
            else {
                fill?.let { append("background-color:").append(it).append(';') }
                line?.let { append("border:").append(it).append(';') }
                if (kind == Kind.OVAL) append("border-radius:50%;")
                if (kind == Kind.ROUNDED) append("border-radius:").append(Css.px(minOf(spot.width, spot.height) / 6)).append(';')
            }
        }
        return Shape(spot.shape(context.area, "flex" in textCss) + look + if (blocks.isEmpty()) "" else textCss, blocks, floating = spot.floating)
    }

    companion object {
        private const val THIN = 3.0
        private const val MAX_DEPTH = 4

        /** Il testo di una casella; una casella dentro l'altra si legge fino a un certo punto. */
        private fun read(context: WordContext, text: XmlNode, spot: Spot): List<Block> {
            if (context.shapeDepth >= MAX_DEPTH) return emptyList()
            context.shapeDepth++
            try {
                return context.fields.isolated { context.inArea(context.area.inside().copy(columnWidth = maxOf(24.0, spot.width))) { context.blocks.read(text) } }
            } finally {
                context.shapeDepth--
            }
        }

        /** Il CSS del testo di una casella: i margini interni e a che altezza sta. */
        fun text(margins: Margins, vertical: String?): String {
            val align = when (vertical) {
                "ctr", "middle" -> "display:flex;flex-direction:column;justify-content:center;"
                "b", "bottom" -> "display:flex;flex-direction:column;justify-content:flex-end;"
                else -> ""
            }
            return "padding:${Css.px(margins.top)} ${Css.px(margins.right)} ${Css.px(margins.bottom)} ${Css.px(margins.left)};$align"
        }
    }
}
