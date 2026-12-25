package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.Html

/** Scrive l'SVG. Ogni testo, colore e carattere del file passa da qui e non può diventare codice. */
internal class ChartSvg(width: Double, height: Double) {
    private val out = StringBuilder(4096)

    init {
        out.append("""<svg class="chart" xmlns="http://www.w3.org/2000/svg" width="${n(width)}" height="${n(height)}" viewBox="0 0 ${n(width)} ${n(height)}" overflow="hidden">""")
    }

    fun end(): String = out.append("</svg>").toString()

    /** Quello che si disegna in [content] non esce da [box]. Un `svg` dentro l'altro, così non servono identificatori unici nella pagina. */
    fun clip(box: Box, content: () -> Unit) {
        val (x, y) = n(box.x) to n(box.y)
        val (w, h) = n(box.width) to n(box.height)
        out.append("""<svg x="$x" y="$y" width="$w" height="$h" viewBox="$x $y $w $h" overflow="hidden">""")
        content()
        out.append("</svg>")
    }

    fun rect(x: Double, y: Double, width: Double, height: Double, fill: String, stroke: String? = null, strokeWidth: Double = 1.0) {
        out.append("""<rect x="${n(x)}" y="${n(y)}" width="${n(width)}" height="${n(height)}" fill="${paint(fill, NONE)}"""").stroke(stroke, strokeWidth, Dash.SOLID).append("/>")
    }

    fun line(x1: Double, y1: Double, x2: Double, y2: Double, line: ChartLine) {
        out.append("""<line x1="${n(x1)}" y1="${n(y1)}" x2="${n(x2)}" y2="${n(y2)}"""").stroke(line.color, line.width, line.dash).append("/>")
    }

    fun path(data: String, fill: String, stroke: String? = null, strokeWidth: Double = 1.0, dash: Dash = Dash.SOLID, opacity: Double = 1.0) {
        out.append("""<path d="$data" fill="${paint(fill, NONE)}"""").stroke(stroke, strokeWidth, dash)
        if (stroke != null) out.append(""" stroke-linejoin="round" stroke-linecap="round"""")
        if (opacity < 1) out.append(""" fill-opacity="${n(opacity)}"""")
        out.append("/>")
    }

    fun circle(x: Double, y: Double, radius: Double, fill: String, stroke: String? = null, strokeWidth: Double = 1.0, opacity: Double = 1.0) {
        out.append("""<circle cx="${n(x)}" cy="${n(y)}" r="${n(radius)}" fill="${paint(fill, NONE)}"""").stroke(stroke, strokeWidth, Dash.SOLID)
        if (opacity < 1) out.append(""" fill-opacity="${n(opacity)}"""")
        out.append("/>")
    }

    /** Un testo anche su più righe; [y] è la linea di base della prima. */
    fun text(x: Double, y: Double, text: String, format: TextFormat, anchor: String = "middle", rotation: Double = 0.0) {
        if (text.isEmpty()) return
        out.append("""<text x="${n(x)}" y="${n(y)}" text-anchor="$anchor" font-size="${n(format.size)}" fill="${paint(format.color, "#595959")}" style="font-family:${Html.attribute(format.family)};""")
        if (format.bold) out.append("font-weight:700;")
        if (format.italic) out.append("font-style:italic;")
        out.append('"')
        if (rotation != 0.0) out.append(""" transform="rotate(${n(rotation)} ${n(x)} ${n(y)})"""")
        out.append('>')
        text.split('\n').forEachIndexed { i, line ->
            out.append(if (i == 0) "<tspan>" else """<tspan x="${n(x)}" dy="${n(format.lineHeight)}">""").append(Html.text(line)).append("</tspan>")
        }
        out.append("</text>")
    }

    private fun StringBuilder.stroke(color: String?, width: Double, dash: Dash): StringBuilder {
        if (color == null || color == NONE) return append(""" stroke="none"""")
        append(""" stroke="${paint(color, "#000000")}" stroke-width="${n(width)}"""")
        when (dash) {
            Dash.SOLID -> Unit
            Dash.DASHED -> append(""" stroke-dasharray="${n(width * 4)} ${n(width * 3)}"""")
            Dash.DOTTED -> append(""" stroke-dasharray="${n(width)} ${n(width * 2)}"""")
        }
        return this
    }

    companion object {
        fun n(value: Double): String = Html.number(value)

        /** Il colore, se ha solo i caratteri di un colore CSS; altrimenti quello di riserva. */
        private fun paint(color: String, fallback: String) = if (color.isNotBlank() && color.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "#(),.% -" }) color else fallback
    }
}

/** Lo stile di un testo già completo, in pixel. Senza misurare i caratteri: in media sono larghi la metà del corpo. */
internal class TextFormat(val size: Double, val color: String, val bold: Boolean, val italic: Boolean, val family: String) {
    val lineHeight get() = size * 1.2
    private val charWidth get() = size * if (bold) 0.55 else 0.5

    fun width(text: String): Double = (if ('\n' in text) text.split('\n').maxOf { it.length } else text.length) * charWidth

    fun height(text: String): Double = lineHeight * (text.count { it == '\n' } + 1)

    /** Va a capo fra le parole per stare in [maxWidth], al massimo su [maxLines] righe. */
    fun wrap(text: String, maxWidth: Double, maxLines: Int): String {
        if (width(text) <= maxWidth) return text
        val lines = ArrayList<String>()
        var current = ""
        for (word in text.split(' ', '\n').filter { it.isNotEmpty() }) {
            val longer = if (current.isEmpty()) word else "$current $word"
            if (current.isNotEmpty() && width(longer) > maxWidth) {
                lines += current
                current = word
            } else current = longer
            if (lines.size > maxLines) break
        }
        if (current.isNotEmpty()) lines += current
        val shown = if (lines.size > maxLines) lines.take(maxLines - 1) + (lines[maxLines - 1] + "…") else lines
        return shown.joinToString("\n") { fit(it, maxWidth) }
    }

    /** Accorcia con i puntini quello che non sta in [maxWidth]. */
    fun fit(text: String, maxWidth: Double): String {
        if (width(text) <= maxWidth) return text
        val limit = ((maxWidth / charWidth).toInt() - 1).coerceAtLeast(1)
        return if (limit >= text.length) text else text.take(limit).trimEnd { it.isHighSurrogate() } + "…"
    }
}
