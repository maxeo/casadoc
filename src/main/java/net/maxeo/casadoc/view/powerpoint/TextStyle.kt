package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode

/**
 * Le proprietà di testo di un livello di paragrafo, tutte facoltative: i gradi da cui si eredita (presentazione, master, layout,
 * forma, paragrafo, pezzo di testo) si sovrappongono con [plus], e quello che è scritto più in basso vince.
 */
internal class TextStyle(
    val sizePt: Double? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val color: String? = null,
    val font: String? = null,
    val baseline: Double? = null,
    val align: String? = null,
    val marginLeft: Double? = null,
    val indent: Double? = null,
    val line: Spacing? = null,
    val before: Spacing? = null,
    val after: Spacing? = null,
    val bullet: Bullet? = null,
    val bulletFont: String? = null,
    val bulletColor: String? = null,
) {
    /** Uno spazio in proporzione al carattere ([percent], 1 = 100%) o in punti. */
    class Spacing(val percent: Double?, val points: Double?)

    sealed interface Bullet {
        data object None : Bullet
        class Character(val text: String) : Bullet
        data class Number(val type: String, val start: Int) : Bullet
    }

    operator fun plus(over: TextStyle?): TextStyle = if (over == null) this else TextStyle(
        over.sizePt ?: sizePt, over.bold ?: bold, over.italic ?: italic, over.underline ?: underline, over.strike ?: strike,
        over.color ?: color, over.font ?: font, over.baseline ?: baseline, over.align ?: align,
        over.marginLeft ?: marginLeft, over.indent ?: indent, over.line ?: line, over.before ?: before, over.after ?: after,
        over.bullet ?: bullet, over.bulletFont ?: bulletFont, over.bulletColor ?: bulletColor,
    )

    companion object {
        /** Da `a:pPr` o `a:lvlNpPr`, compreso il `defRPr` che ci sta dentro. */
        fun ofParagraph(p: XmlNode?, context: SlideContext): TextStyle? {
            if (p == null || p.children.isEmpty() && p.attributeNames.isEmpty()) return null
            val run = ofRun(p.child("defRPr"), context) ?: TextStyle()
            return TextStyle(
                run.sizePt, run.bold, run.italic, run.underline, run.strike, run.color, run.font, run.baseline,
                align = when (p["algn"]) {
                    "ctr" -> "center"
                    "r" -> "right"
                    "just", "justLow", "dist" -> "justify"
                    "l" -> "left"
                    else -> null
                },
                marginLeft = p.px("marL"),
                indent = p.px("indent"),
                line = spacing(p.child("lnSpc")),
                before = spacing(p.child("spcBef")),
                after = spacing(p.child("spcAft")),
                bullet = p.child("buAutoNum")?.let { Bullet.Number(it["type"] ?: "arabicPeriod", (it.long("startAt") ?: 1).coerceIn(1, 32767).toInt()) }
                    ?: p.child("buChar")?.let { Bullet.Character(it["char"].orEmpty()) }
                    ?: p.child("buNone")?.let { Bullet.None },
                bulletFont = p.child("buFont")?.get("typeface"),
                bulletColor = context.colors.first(p.child("buClr")),
            )
        }

        /** Da `a:rPr`, `a:defRPr` o `a:endParaRPr`. */
        fun ofRun(r: XmlNode?, context: SlideContext): TextStyle? = r?.let {
            TextStyle(
                sizePt = r.long("sz")?.let { it / 100.0 },
                bold = r.bool("b"),
                italic = r.bool("i"),
                underline = r["u"]?.let { it != "none" },
                strike = r["strike"]?.let { it != "noStrike" },
                color = context.colors.first(r.child("solidFill")),
                font = context.fontName(r.child("latin")?.get("typeface")),
                baseline = r.long("baseline")?.let { it / 1000.0 },
            )
        }

        private fun spacing(n: XmlNode?): Spacing? {
            val percent = n?.child("spcPct").fraction("val")
            val points = n?.child("spcPts")?.long("val")?.let { it / 100.0 }
            return if (percent == null && points == null) null else Spacing(percent, points)
        }

        /** Il numero di un elenco nel formato [type] (`arabicPeriod`, `alphaLcParenR`…). */
        fun formatNumber(type: String, n: Int): String {
            val text = when {
                type.startsWith("alphaLc") -> alpha(n, 'a')
                type.startsWith("alphaUc") -> alpha(n, 'A')
                type.startsWith("romanLc") -> roman(n).lowercase()
                type.startsWith("romanUc") -> roman(n)
                else -> n.toString()
            }
            return when {
                type.endsWith("ParenBoth") -> "($text)"
                type.endsWith("ParenR") -> "$text)"
                type.endsWith("Plain") -> text
                else -> "$text."
            }
        }

        // «aaaa…» oltre un certo punto non si legge più: meglio la cifra, e un file malizioso non riempie la memoria
        private fun alpha(n: Int, first: Char) = if (n !in 1..26 * 30) n.toString() else (first + (n - 1) % 26).toString().repeat((n - 1) / 26 + 1)

        private fun roman(n: Int): String {
            if (n !in 1..3999) return n.toString()
            var left = n
            return buildString {
                for ((value, symbol) in ROMAN) while (left >= value) {
                    append(symbol)
                    left -= value
                }
            }
        }

        private val ROMAN = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
    }
}
