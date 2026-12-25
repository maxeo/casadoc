package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Anchor
import net.maxeo.casadoc.view.powerpoint.model.Insets
import net.maxeo.casadoc.view.powerpoint.model.Paragraph
import net.maxeo.casadoc.view.powerpoint.model.TextBody
import net.maxeo.casadoc.view.powerpoint.model.TextRun
import net.maxeo.casadoc.view.powerpoint.model.TextTurn

/**
 * Costruisce il testo di una forma risolvendo gli stili da cui eredita.
 *
 * [bodies] sono i `bodyPr` da quello della forma a quello del master; [lists] gli elenchi di stili, dal più generale (quello della
 * presentazione) al più specifico; [base] lo stile che viene subito dopo il primo elenco: il colore del riferimento di stile, o la tabella.
 */
internal class TextReader(
    private val context: SlideContext,
    private val owner: String,
    private val bodies: List<XmlNode?>,
    private val lists: List<XmlNode?>,
    private val base: TextStyle? = null,
) {
    private val levels = arrayOfNulls<TextStyle>(9)
    private val counters = IntArray(9)
    private val sequences = arrayOfNulls<TextStyle.Bullet.Number>(9)
    private var scale = 1.0

    fun read(txBody: XmlNode?): TextBody {
        fun <T> own(read: (XmlNode) -> T?): T? = bodies.firstNotNullOfOrNull { it?.let(read) }
        scale = own { it.child("normAutofit") }.fraction("fontScale")?.takeIf { it > 0 } ?: 1.0
        val normal = Insets()
        return TextBody(
            txBody?.children("p").orEmpty().map(::paragraph),
            anchor(own { it["anchor"] }),
            Insets(own { it.px("lIns") } ?: normal.left, own { it.px("tIns") } ?: normal.top, own { it.px("rIns") } ?: normal.right, own { it.px("bIns") } ?: normal.bottom),
            own { it["wrap"] } != "none",
            when (own { it["vert"] }) {
                "vert", "eaVert", "mongolianVert" -> TextTurn.RIGHT
                "vert270" -> TextTurn.LEFT
                else -> TextTurn.NONE
            },
        )
    }

    private fun paragraph(p: XmlNode): Paragraph {
        val pPr = p.child("pPr")
        val level = (pPr?.long("lvl") ?: 0).coerceIn(0, 8).toInt()
        val style = (levels[level] ?: levelStyle(level).also { levels[level] = it }) + TextStyle.ofParagraph(pPr, context)
        val runs = p.children.mapNotNull { c ->
            when (c.name) {
                "r", "fld" -> c.child("t")?.text?.takeIf { it.isNotEmpty() }?.let { run(it, c.child("rPr"), style) }
                "br" -> run("", c.child("rPr"), style)
                else -> null
            }
        }
        // l'altezza della riga la decide il pezzo più grande: se il paragrafo restasse alla misura dello stile, un testo piccolo finirebbe spostato in basso
        val size = runs.maxOfOrNull { it.sizePt } ?: (((style + TextStyle.ofRun(p.child("endParaRPr"), context)).sizePt ?: DEFAULT_SIZE) * scale)
        fun space(s: TextStyle.Spacing?) = s?.points ?: ((s?.percent ?: 0.0) * size * LINE)
        val bullet = bullet(style, level, runs.any { it.text.isNotEmpty() })
        return Paragraph(
            runs,
            style.align ?: "left",
            style.marginLeft ?: 0.0,
            style.indent ?: 0.0,
            space(style.before),
            space(style.after),
            style.line?.let { l -> l.points?.let { "${css(it)}pt" } ?: Html.number(l.percent!! * LINE) },
            bullet,
            if (bullet == null) null else style.bulletColor,
            size,
        )
    }

    private fun levelStyle(level: Int): TextStyle = lists.foldIndexed(TextStyle()) { i, style, list ->
        val own = style + TextStyle.ofParagraph(list?.child("lvl${level + 1}pPr"), context)
        if (i == 0) own + base else own
    }

    private fun run(text: String, rPr: XmlNode?, paragraph: TextStyle): TextRun {
        val s = paragraph + TextStyle.ofRun(rPr, context)
        val click = rPr?.child("hlinkClick")
        val link = context.link(click, owner)
        // un collegamento prende il colore del tema, a meno che dica di tenere quello del testo
        val keepsColor = click?.descendants()?.any { it.name == "hlinkClr" && it["val"] == "tx" } == true
        return TextRun(
            text,
            lineBreak = text.isEmpty(),
            sizePt = (s.sizePt ?: DEFAULT_SIZE) * scale,
            bold = s.bold ?: false,
            italic = s.italic ?: false,
            underline = link != null || s.underline ?: false,
            strike = s.strike ?: false,
            color = (if (link != null && !keepsColor) context.colors.scheme("hlink") else null) ?: s.color ?: context.text,
            font = s.font ?: context.minorFont,
            baseline = s.baseline ?: 0.0,
            link = link,
        )
    }

    private fun bullet(style: TextStyle, level: Int, hasText: Boolean): String? {
        sequences.fill(null, level + 1)
        // un paragrafo vuoto non interrompe la numerazione e non la fa avanzare; uno senza numero la interrompe
        if (!hasText) return null
        val number = style.bullet as? TextStyle.Bullet.Number
        if (number == null) {
            sequences[level] = null
            return (style.bullet as? TextStyle.Bullet.Character)?.text?.takeIf { it.isNotEmpty() }?.let { Bullets.symbol(it, style.bulletFont) }
        }
        // si continua a contare finché tipo e numero di partenza sono gli stessi
        counters[level] = if (sequences[level] == number) counters[level] + 1 else 0
        sequences[level] = number
        return TextStyle.formatNumber(number.type, number.start + counters[level])
    }

    companion object {
        private const val LINE = 1.2
        private const val DEFAULT_SIZE = 18.0

        fun anchor(name: String?) = when (name) {
            "ctr" -> Anchor.CENTER
            "b" -> Anchor.BOTTOM
            else -> Anchor.TOP
        }
    }
}
