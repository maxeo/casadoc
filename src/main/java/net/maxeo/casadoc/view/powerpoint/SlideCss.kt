package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.powerpoint.model.Anchor
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Insets
import net.maxeo.casadoc.view.powerpoint.model.Paragraph
import net.maxeo.casadoc.view.powerpoint.model.Stroke
import net.maxeo.casadoc.view.powerpoint.model.TableCell
import net.maxeo.casadoc.view.powerpoint.model.TextBody
import net.maxeo.casadoc.view.powerpoint.model.TextRun
import net.maxeo.casadoc.view.powerpoint.model.TextTurn

/** Una misura in uno stile o in un tracciato: due decimali bastano. */
internal fun css(n: Double): String = Html.number(Math.round(n * 100) / 100.0)

/** Gli stili degli elementi di una slide. */
internal object SlideCss {
    private val COLOR = Regex("#[0-9a-fA-F]{3,8}|rgba?\\([0-9., %]*\\)")

    fun box(f: Frame, width: Double = f.width, height: Double = f.height) =
        "left:${css(f.x)}px;top:${css(f.y)}px;width:${css(width)}px;height:${css(height)}px;" + rotation(f)

    fun rotation(f: Frame) = if (f.rotation == 0.0) "" else "transform:rotate(${css(f.rotation)}deg);"

    fun flip(f: Frame) = listOfNotNull("scaleX(-1)".takeIf { f.flipH }, "scaleY(-1)".takeIf { f.flipV }).joinToString(" ").let { if (it.isEmpty()) "" else "transform:$it;" }

    fun background(fill: String?) = if (fill == null) "" else "background:$fill;"

    /** Il colore per un tracciato SVG: di una sfumatura si prende il primo. */
    fun svgFill(fill: String?) = fill?.let(COLOR::find)?.value ?: "none"

    fun border(line: Stroke?, side: String = "") = if (line == null) "" else "border$side:${css(line.width)}px ${line.dash.css} ${line.color};"

    fun textBox(t: TextBody) = padding(if (t.turn == TextTurn.LEFT) Insets(t.insets.right, t.insets.bottom, t.insets.left, t.insets.top) else t.insets) + "justify-content:" + when (t.anchor) {
        Anchor.TOP -> "flex-start;"
        Anchor.CENTER -> "center;"
        Anchor.BOTTOM -> "flex-end;"
    } + when (t.turn) {
        TextTurn.NONE -> ""
        TextTurn.RIGHT -> "writing-mode:vertical-rl;"
        // il CSS non ha il verso opposto ovunque: si capovolge il riquadro, e coi margini scambiati torna tutto al suo posto
        TextTurn.LEFT -> "writing-mode:vertical-rl;transform:rotate(180deg);"
    }

    fun cell(c: TableCell): String {
        val align = when (c.text.anchor) {
            Anchor.TOP -> "top"
            Anchor.CENTER -> "middle"
            Anchor.BOTTOM -> "bottom"
        }
        val sides = listOf("-left" to c.left, "-right" to c.right, "-top" to c.top, "-bottom" to c.bottom)
        return background(c.fill) + padding(c.text.insets) + "vertical-align:$align;" + sides.joinToString("") { (side, line) -> if (line == null) "border$side:none;" else border(line, side) }
    }

    private fun padding(i: Insets) = "padding:${css(i.top)}px ${css(i.right)}px ${css(i.bottom)}px ${css(i.left)}px;"

    fun paragraph(p: Paragraph, wrap: Boolean) = buildString {
        append("text-align:${p.align};padding-left:${css(maxOf(0.0, p.marginLeft))}px;text-indent:${css(p.indent)}px;font-size:${css(p.sizePt)}pt;")
        if (p.spaceBeforePt > 0) append("margin-top:${css(p.spaceBeforePt)}pt;")
        if (p.spaceAfterPt > 0) append("margin-bottom:${css(p.spaceAfterPt)}pt;")
        if (p.lineHeight != null) append("line-height:${p.lineHeight};")
        append(if (wrap) "white-space:pre-wrap;" else "white-space:pre;")
    }

    /** Il punto elenco occupa il posto del rientro negativo, così il testo resta allineato. */
    fun bullet(p: Paragraph) =
        "display:inline-block;min-width:${if (p.indent < 0) "${css(-p.indent)}px" else "1em"};text-indent:0;" + (p.bulletColor?.let { "color:$it;" } ?: "")

    fun run(r: TextRun) = buildString {
        append("font-size:${css(if (r.baseline != 0.0) r.sizePt * 0.65 else r.sizePt)}pt;color:${r.color};")
        if (r.bold) append("font-weight:700;")
        if (r.italic) append("font-style:italic;")
        val decoration = listOfNotNull("underline".takeIf { r.underline }, "line-through".takeIf { r.strike })
        if (decoration.isNotEmpty()) append("text-decoration:${decoration.joinToString(" ")};")
        if (r.font != null) append("font-family:${FontFaces.family(r.font)},sans-serif;")
        if (r.baseline != 0.0) append(if (r.baseline > 0) "vertical-align:super;" else "vertical-align:sub;")
    }
}
