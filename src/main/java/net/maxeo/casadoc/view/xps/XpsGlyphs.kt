package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Html.number
import net.maxeo.casadoc.view.ooxml.XmlNode

/**
 * Le righe di testo. Ogni lettera ha il suo posto preciso; dove si può resta il carattere vero, così il testo si cerca e si copia,
 * altrimenti (legature, scritture che cambiano forma) si usa il codice privato del disegno (vedi [XpsFont]).
 */
internal class XpsGlyphs(private val fonts: XpsFonts, private val used: MutableSet<Int>) {
    private class Letter(val text: String, val real: Boolean, val x: Double, val y: Double, val width: Double)

    fun draw(n: XmlNode, fontName: String?, paint: Paint, out: StringBuilder) {
        val size = n.double("FontRenderingEmSize")?.takeIf { it > 0 } ?: return
        val x = n.double("OriginX") ?: 0.0
        val y = n.double("OriginY") ?: 0.0
        // «{}» in testa protegge un testo che comincia con una graffa
        val text = n["UnicodeString"].orEmpty().removePrefix("{}")
        val font = fontName?.let(fonts::font)
        val style = n["StyleSimulations"].orEmpty()
        val attributes = StringBuilder(" font-size=\"").append(number(size)).append('"')
        if ("Bold" in style) attributes.append(" stroke=\"").append(paint.color).append("\" stroke-width=\"").append(number(size * 0.03)).append('"')
        if (font == null) {
            // senza il suo carattere almeno si legge
            if (text.isNotBlank()) out.append("<text class=\"plain\" x=\"").append(number(x)).append("\" y=\"").append(number(y)).append('"').append(attributes).append('>').append(Html.text(clean(text))).append("</text>")
            return
        }
        val number = fonts.number(fontName)
        used += number
        attributes.append(" font-family=\"xps").append(number).append('"')
        val sideways = n.bool("IsSideways") == true
        val letters = letters(n["Indices"].orEmpty(), text, font, size, (n["BidiLevel"]?.trim()?.toIntOrNull() ?: 0) % 2 == 1, sideways)
        if (sideways) {
            // in piedi: ogni lettera è girata e parte dal centro del suo bordo alto
            for (l in letters) out.append("<text").append(attributes).append(" transform=\"translate(${number(x + l.x)} ${number(y + l.y)}) rotate(-90) translate(${number(-l.width / 2)} ${number(font.ascent * size)})\">").append(l.text).append("</text>")
            return
        }
        // il corsivo finto inclina attorno alla riga
        val origin = if ("Italic" in style) y else 0.0
        if ("Italic" in style) attributes.append(" transform=\"translate(0 ").append(number(y)).append(") skewX(-20)\"")
        var i = 0
        while (i < letters.size) {
            // insieme le lettere vere alla stessa altezza; quelle private una per una
            var end = i + 1
            if (letters[i].real) while (end < letters.size && letters[end].real && letters[end].y == letters[i].y) end++
            out.append("<text").append(attributes).append(" y=\"").append(number(y - origin + letters[i].y)).append("\" x=\"")
            for (k in i until end) out.append(if (k == i) "" else " ").append(number(x + letters[k].x))
            out.append("\">")
            for (k in i until end) out.append(Html.text(letters[k].text))
            out.append("</text>")
            i = end
        }
    }

    // una voce per disegno, separate da «;»: [(caratteri:disegni)][numero][,avanzamento[,spostamento orizzontale[,verticale]]]
    private fun letters(indices: String, text: String, font: XpsFont, size: Double, rightToLeft: Boolean, sideways: Boolean): List<Letter> {
        val entries = if (indices.isBlank()) emptyList() else indices.split(';')
        val out = ArrayList<Letter>()
        var pen = 0.0
        var char = 0
        var clusterGlyphs = 0
        var simple = true
        var i = 0
        while ((i < entries.size || char < text.length) && out.size < MAX_LETTERS) {
            var entry = entries.getOrNull(i)?.trim().orEmpty()
            var cluster = ""
            if (clusterGlyphs == 0) {
                var chars = if (char + 1 < text.length && text[char].isHighSurrogate() && text[char + 1].isLowSurrogate()) 2 else 1
                clusterGlyphs = 1
                simple = true
                if (entry.startsWith("(")) {
                    val map = entry.substring(1).substringBefore(')').split(':')
                    val count = map[0].trim().toIntOrNull()?.coerceIn(1, 1000) ?: 1
                    clusterGlyphs = map.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(1, 1000) ?: 1
                    simple = count == chars && clusterGlyphs == 1
                    chars = count
                }
                cluster = text.substring(minOf(char, text.length), minOf(char + chars, text.length))
                char += chars
            }
            entry = entry.substringAfter(')')
            clusterGlyphs--
            i++

            val fields = entry.split(',')
            val mapped = if (cluster.isEmpty()) 0 else font.glyph(cluster.codePointAt(0))
            val glyph = (fields[0].trim().toIntOrNull() ?: mapped).coerceIn(0, font.glyphs - 1)
            val natural = if (sideways) font.ascent + font.descent else font.advance(glyph)
            val advance = (fields.getOrNull(1)?.trim()?.toDoubleOrNull()?.div(100) ?: natural) * size
            val dx = (fields.getOrNull(2)?.trim()?.toDoubleOrNull() ?: 0.0) * size / 100
            val dy = (fields.getOrNull(3)?.trim()?.toDoubleOrNull() ?: 0.0) * size / 100
            val width = font.advance(glyph) * size
            val x = if (rightToLeft) -pen - advance - dx else pen + dx
            val real = simple && !rightToLeft && !sideways && mapped == glyph && cluster.length == 1 && isPlain(cluster[0])
            out += Letter(if (real) cluster else String(Character.toChars(XpsFont.PRIVATE + glyph)), real, x, -dy, width)
            pen += advance
        }
        return out
    }

    // le lettere che un browser disegna una per una, senza unirle né girarle
    private fun isPlain(c: Char) = c in ' '..'~' || c in '\u00a1'..'\u02ff' && c != '\u00ad' || c in '\u0370'..'\u052f' || c in '\u1e00'..'\u1fff' || c in '\u2010'..'\u2027' || c in '\u2030'..'\u205e' || c in '\u20a0'..'\u2bff' || c in '\u3041'..'\u9fff'

    private fun clean(s: String) = s.filter { it >= ' ' }

    private companion object {
        const val MAX_LETTERS = 200_000
    }
}
