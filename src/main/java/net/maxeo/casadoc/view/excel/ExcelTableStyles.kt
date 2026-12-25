package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.sheet.StylePart
import net.maxeo.casadoc.view.sheet.TableStyle

/** Gli stili di tabella che Excel ha di suo e che nel file sono solo un nome: `TableStyleLight1`-`21`, `Medium1`-`28`, `Dark1`-`11`. */
internal object ExcelTableStyles {
    private const val WHITE = "FFFFFF"
    private const val BLACK = "000000"
    private val NAME = Regex("TableStyle(Light|Medium|Dark)([0-9]{1,2})", RegexOption.IGNORE_CASE)
    private val BOLD = StylePart(bold = true)

    fun builtIn(name: String, colors: ExcelColors): TableStyle? {
        val (family, digits) = NAME.matchEntire(name)?.destructured ?: return null
        val n = digits.toInt()
        // a gruppi di sette: il primo senza colore (nero e grigi), gli altri coi sei colori del tema
        val group = (n - 1) / 7
        val position = (n - 1) % 7
        fun color(position: Int) = if (position == 0) BLACK else colors.accent(position)
        return when (family.lowercase()) {
            "light" -> if (n in 1..21) light(group, color(position), position == 0) else null
            "medium" -> if (n in 1..28) medium(group, color(position), position == 0) else null
            else -> when (n) {
                in 1..7 -> dark(color(position), position == 0)
                8 -> darkHeader(BLACK, true)
                // questi tre hanno due colori del tema: si usa il primo
                in 9..11 -> darkHeader(color((n - 9) * 2 + 1), false)
                else -> null
            }
        }
    }

    private fun light(group: Int, color: String, black: Boolean): TableStyle {
        val line = line(color)
        val stripe = StylePart(fill = pale(color, black))
        val total = StylePart(bold = true, top = double(color))
        return when (group) {
            // righe tenui, linee sopra e sotto, testo nel colore scurito
            0 -> TableStyle(
                StylePart(top = line, bottom = line, fontColor = if (black) null else ExcelColors.tint(color, -0.25)),
                StylePart(bold = true, bottom = line), total, BOLD, BOLD, firstRowStripe = stripe, firstColumnStripe = stripe,
            )
            // intestazione piena, contorno e linee fra le righe
            1 -> TableStyle(
                StylePart(top = line, bottom = line, left = line, right = line),
                full(color), total, BOLD, BOLD, firstRowStripe = StylePart(top = line, bottom = line), firstColumnStripe = StylePart(left = line, right = line),
            )
            // griglia completa e righe tenui
            else -> TableStyle(
                StylePart(top = line, bottom = line, left = line, right = line, insideHorizontal = line, insideVertical = line),
                StylePart(bold = true, bottom = line(color, 2)), total, BOLD, BOLD, firstRowStripe = stripe, firstColumnStripe = stripe,
            )
        }
    }

    private fun medium(group: Int, color: String, black: Boolean): TableStyle {
        val soft = line(color, 1, 0.4)
        val pale = pale(color, black)
        val strong = StylePart(fill = ExcelColors.tint(color, if (black) 0.65 else 0.6))
        return when (group) {
            // intestazione piena, righe tenui, linee chiare: Medium2 è quello che Excel mette da solo
            0 -> TableStyle(
                StylePart(top = soft, bottom = soft, left = soft, right = soft, insideHorizontal = soft),
                full(color), StylePart(bold = true, top = double(color)), BOLD, BOLD, firstRowStripe = StylePart(fill = pale), firstColumnStripe = StylePart(fill = pale),
            )
            // tutta colorata con le linee bianche
            1 -> TableStyle(
                StylePart(fill = pale, insideHorizontal = line(WHITE), insideVertical = line(WHITE)),
                full(color, bottom = line(WHITE, 2)), full(color, top = line(WHITE, 2)), full(color), full(color), firstRowStripe = strong, firstColumnStripe = strong,
            )
            // contorno nero, intestazione piena, righe grigie
            2 -> TableStyle(
                StylePart(top = line(BLACK, 2), bottom = line(BLACK, 2), insideHorizontal = line(BLACK)),
                full(color, bottom = line(BLACK, 2)), StylePart(bold = true, top = double(BLACK)), BOLD, BOLD,
                firstRowStripe = StylePart(fill = "#D9D9D9"), firstColumnStripe = StylePart(fill = "#D9D9D9"),
            )
            // tutta tenue con la griglia
            else -> TableStyle(
                StylePart(fill = pale, top = soft, bottom = soft, left = soft, right = soft, insideHorizontal = soft, insideVertical = soft),
                BOLD, StylePart(bold = true, top = line(color, 2)), BOLD, BOLD, firstRowStripe = strong, firstColumnStripe = strong,
            )
        }
    }

    private fun dark(color: String, black: Boolean): TableStyle {
        val stripe = if (black) "#404040" else ExcelColors.tint(color, -0.5)
        val side = StylePart(bold = true, fill = stripe)
        return TableStyle(
            StylePart(fill = if (black) "#737373" else ExcelColors.tint(color, -0.25), fontColor = "#$WHITE"),
            StylePart(bold = true, fill = "#$BLACK", bottom = line(WHITE, 2)), StylePart(bold = true, fill = stripe, top = line(WHITE, 2)), side, side,
            firstRowStripe = StylePart(fill = stripe), firstColumnStripe = StylePart(fill = stripe),
        )
    }

    private fun darkHeader(color: String, black: Boolean): TableStyle {
        val stripe = StylePart(fill = ExcelColors.tint(color, if (black) 0.65 else 0.4))
        return TableStyle(
            StylePart(fill = ExcelColors.tint(color, if (black) 0.85 else 0.6)),
            full(BLACK), StylePart(bold = true, top = double(BLACK)), BOLD, BOLD, firstRowStripe = stripe, firstColumnStripe = stripe,
        )
    }

    private fun full(color: String, top: String? = null, bottom: String? = null) = StylePart(bold = true, fill = "#$color", fontColor = "#$WHITE", top = top, bottom = bottom)

    private fun pale(color: String, black: Boolean) = ExcelColors.tint(color, if (black) 0.85 else 0.8)

    private fun line(color: String, width: Int = 1, tint: Double = 0.0) = "${width}px solid ${ExcelColors.tint(color, tint)}"

    private fun double(color: String) = "3px double #$color"
}
