package net.maxeo.casadoc.view.word.flow

import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.Axis
import net.maxeo.casadoc.view.word.Margins
import net.maxeo.casadoc.view.word.Placement
import net.maxeo.casadoc.view.word.ShapeLook
import net.maxeo.casadoc.view.word.Spot
import net.maxeo.casadoc.view.word.Wrap
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline
import net.maxeo.casadoc.view.word.model.Shape

/**
 * Una forma, un'immagine fuori dal testo o un gruppo di rtf e doc, che le descrivono con le stesse proprietà ([properties], coi nomi che
 * hanno nell'rtf). Prima si raccolgono, alla fine si sa come si vede. Le misure del riquadro sono in pixel.
 */
internal class DrawnShape(val group: Boolean) {
    var left = 0.0
    var top = 0.0
    var right = 0.0
    var bottom = 0.0

    /** Come le gira attorno il testo, col numero che gli dà Word: 1 sopra e sotto, 2, 4 e 5 di fianco, 3 per niente. */
    var wrap = 3
    var horizontal = "column"
    var vertical = "paragraph"
    var behind = false

    val properties = HashMap<String, String>()
    var text: List<Block> = emptyList()

    /** L'immagine: l'indirizzo, che può mancare, e il CSS del ritaglio. */
    var picture: Pair<String?, String>? = null
    val children = ArrayList<DrawnShape>()

    fun number(name: String): Double? = properties[name]?.trim()?.toDoubleOrNull()

    /** La forma finita; null se non c'è niente da mostrare. */
    fun inline(area: Area): Inline? = inline(Spot(size(left, right), size(top, bottom), placement(), angle = angle()), area, 0)

    private fun size(from: Double, to: Double) = Math.abs(to - from).coerceAtMost(5000.0)

    // in sessantacinquemillesimi di grado
    private fun angle() = (number("rotation") ?: 0.0) / 65536

    private fun placement(): Placement {
        val kind = when (wrap) {
            1 -> Wrap.LINES
            2, 4, 5 -> Wrap.SIDE
            else -> Wrap.NONE
        }
        fun align(name: String, first: String, last: String) = when (number(name)?.toInt()) {
            1, 4 -> first
            2 -> "center"
            3, 5 -> last
            else -> null
        }
        fun distance(name: String, usual: Double) = (number(name) ?: usual) / EMU
        val margins = Margins(distance("dyWrapDistTop", 0.0), distance("dxWrapDistRight", SIDE_GAP), distance("dyWrapDistBottom", 0.0), distance("dxWrapDistLeft", SIDE_GAP))
        return Placement(kind, Axis(horizontal, align("posh", "left", "right"), left), Axis(vertical, align("posv", "top", "bottom"), top), margins, behind)
    }

    private fun inline(spot: Spot, area: Area, depth: Int): Inline? {
        if (group) return group(spot, area, depth)
        picture?.let { (address, crop) -> return Image(address, spot.width, spot.height, properties["wzDescription"].orEmpty(), spot.image(area) + crop, floating = spot.floats(area)) }
        val type = number("shapeType")?.toInt() ?: 1
        val line = if (properties["fLine"] == "0") null else Css.border((number("lineWidth") ?: EMU) / EMU, if ((number("lineDashing") ?: 0.0) > 0) "dashed" else "solid", color("lineColor") ?: "#000000")
        val fill = if (properties["fFilled"] == "0") null else color("fillColor") ?: "#ffffff"
        val look = when {
            type == LINE || type == CONNECTOR -> "${if (spot.height <= spot.width) "border-top" else "border-left"}:${line?.takeIf { minOf(spot.width, spot.height) <= 3 } ?: return null};"
            text.isEmpty() && type !in DRAWN -> return null
            else -> fill?.let { "background-color:$it;" }.orEmpty() + line?.let { "border:$it;" }.orEmpty() + when (type) {
                ROUNDED -> "border-radius:${Css.px(minOf(spot.width, spot.height) / 6)};"
                OVAL -> "border-radius:50%;"
                else -> ""
            }
        }
        if (text.isEmpty() && look.isEmpty()) return null
        val middle = when (number("anchorText")?.toInt()) {
            1, 4 -> "middle"
            2, 5 -> "bottom"
            else -> null
        }
        fun inset(name: String, usual: Double) = (number(name) ?: usual) / EMU
        val margins = Margins(inset("dyTextTop", 45720.0), inset("dxTextRight", 91440.0), inset("dyTextBottom", 45720.0), inset("dxTextLeft", 91440.0))
        return Shape(spot.shape(area, middle != null) + look + if (text.isEmpty()) "" else ShapeLook.text(margins, middle), text, floating = spot.floating)
    }

    private fun group(spot: Spot, area: Area, depth: Int): Inline? {
        if (depth > MAX_GROUPS) return null
        val x = number("groupLeft") ?: 0.0
        val y = number("groupTop") ?: 0.0
        fun scale(size: Double, from: Double, to: Double?) = if (to == null || to <= from) 1.0 / 15 else size / (to - from)
        val across = scale(spot.width, x, number("groupRight"))
        val down = scale(spot.height, y, number("groupBottom"))
        val shapes = children.mapNotNull { c ->
            val (l, r) = listOf("relLeft", "relRight").map { ((c.number(it) ?: x) - x) * across }
            val (t, b) = listOf("relTop", "relBottom").map { ((c.number(it) ?: y) - y) * down }
            c.inline(Spot(size(l, r), size(t, b), inGroup = l to t, angle = c.angle()), area, depth + 1)
        }
        return if (shapes.isEmpty()) null else Shape(spot.shape(area), shapes = shapes, floating = spot.floating)
    }

    // scritto come un numero solo, col rosso nel byte più basso
    private fun color(name: String): String? = number(name)?.toInt()?.takeIf { it in 0..0xFFFFFF }?.let { "#%02x%02x%02x".format(it and 0xFF, it shr 8 and 0xFF, it shr 16 and 0xFF) }

    private companion object {
        const val EMU = 9525.0
        const val SIDE_GAP = 114300.0
        const val MAX_GROUPS = 8
        const val ROUNDED = 2
        const val OVAL = 3
        const val LINE = 20
        const val CONNECTOR = 32

        // le altre forme non si sanno disegnare: se hanno del testo si vede solo quello
        val DRAWN = setOf(1, ROUNDED, OVAL, 202)
    }
}
