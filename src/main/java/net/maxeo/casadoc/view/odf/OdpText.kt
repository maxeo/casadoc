package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.anyProperty
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.Bullets
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import net.maxeo.casadoc.view.powerpoint.TextStyle
import net.maxeo.casadoc.view.powerpoint.css
import net.maxeo.casadoc.view.powerpoint.model.Anchor
import net.maxeo.casadoc.view.powerpoint.model.Insets
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Paragraph
import net.maxeo.casadoc.view.powerpoint.model.TextBody
import net.maxeo.casadoc.view.powerpoint.model.TextRun
import net.maxeo.casadoc.view.powerpoint.model.TextTurn

/** Il testo di forme e celle: ogni proprietà si cerca dal pezzo di testo al paragrafo, alla forma, agli stili da cui ereditano. */
internal class OdpText(private val context: OdpContext, private val styles: OdpStyles) {
    /** Il testo dentro [n]. In un riquadro [outline] ogni livello di elenco ha uno stile suo, col numero in fondo al nome. */
    fun body(n: XmlNode, look: List<XmlNode>, outline: Boolean): TextBody {
        val scale = OdfUnits.percent(look.property(GRAPHIC, "fit-to-size-font-scale"))?.takeIf { it > 0 } ?: 1.0
        val paragraphs = Walker(look, outline, scale).apply { blocks(n, 0, null) }.out
        fun padding(side: String, normal: Double) = OdfUnits.px(look.anyProperty("padding-$side") ?: look.anyProperty("padding")) ?: normal
        val normal = Insets()
        return TextBody(
            paragraphs,
            when (look.property(GRAPHIC, "textarea-vertical-align") ?: look.anyProperty("vertical-align")) {
                "middle" -> Anchor.CENTER
                "bottom" -> Anchor.BOTTOM
                else -> Anchor.TOP
            },
            Insets(padding("left", normal.left), padding("top", normal.top), padding("right", normal.right), padding("bottom", normal.bottom)),
            look.property(GRAPHIC, "wrap-option") != "no-wrap" && look.property(GRAPHIC, "auto-grow-width") != "true",
            when (look.anyProperty("writing-mode")) {
                "tb-rl", "tb-lr" -> TextTurn.RIGHT
                "bt-lr" -> TextTurn.LEFT
                else -> TextTurn.NONE
            },
        )
    }

    /** Il livello di un elenco e il segno che gli tocca. */
    private class Level(val style: XmlNode?, val depth: Int)

    private inner class Walker(private val look: List<XmlNode>, private val outline: Boolean, private val scale: Double) {
        val out = ArrayList<Paragraph>()
        private val counters = IntArray(MAX_LEVELS + 1)
        private val sequences = arrayOfNulls<String>(MAX_LEVELS + 1)
        private val looks = HashMap<Int, List<XmlNode>>()

        fun blocks(n: XmlNode, depth: Int, listStyle: String?) {
            for (c in n.children) when (c.name) {
                "p", "h" -> out += paragraph(c, if (depth == 0) null else Level(null, depth), false, null)
                "list" -> list(c, depth + 1, listStyle)
                "section" -> blocks(c, depth, listStyle)
            }
        }

        private fun list(n: XmlNode, depth: Int, outer: String?) {
            if (!context.room(depth <= SlideLimits.MAX_DEPTH)) return
            val name = n["style-name"] ?: outer
            val at = depth.coerceAtMost(MAX_LEVELS)
            val levels = styles.find("list-style", name) ?: lookAt(at).firstNotNullOfOrNull { s -> s.child(GRAPHIC)?.child("list-style") }
            val style = levels?.children?.firstOrNull { it.name.startsWith("list-level-style") && it["level"] == "$at" }
            for (item in n.children) {
                if (item.name != "list-item" && item.name != "list-header") continue
                var first = item.name == "list-item"
                for (c in item.children) when (c.name) {
                    "p", "h" -> {
                        out += paragraph(c, Level(style, at), first, item.long("start-value"))
                        first = false
                    }
                    "list" -> list(c, depth + 1, name)
                }
            }
        }

        private fun lookAt(level: Int): List<XmlNode> = if (!outline || level < 2) look else looks.getOrPut(level) {
            // «Default-outline1» vale per il primo livello, gli altri hanno i loro
            val base = look.firstNotNullOfOrNull { it["name"]?.takeIf { n -> n.endsWith("outline1") } } ?: return@getOrPut look
            look.takeWhile { it["name"] != base } + styles.chain("presentation", base.dropLast(1) + level) + styles.default("graphic")
        }

        private fun paragraph(p: XmlNode, level: Level?, marked: Boolean, restart: Long?): Paragraph {
            val own = styles.chain("paragraph", p["style-name"])
            val chain = own + lookAt(level?.depth ?: 0) + styles.default("paragraph")
            fun property(attribute: String) = chain.property(PARAGRAPH, attribute)
            val runs = Runs(chain, scale).apply { read(p, emptyList(), null) }.out
            val hasText = runs.any { it.text.isNotEmpty() }
            val size = runs.maxOfOrNull { it.sizePt } ?: (size(chain) * scale)

            val properties = level?.style?.child("list-level-properties")
            val label = properties?.child("list-level-label-alignment")
            val space = OdfUnits.px(properties?.get("min-label-width")) ?: 0.0
            var left = OdfUnits.px(property("margin-left")) ?: 0.0
            var indent = OdfUnits.px(property("text-indent")) ?: 0.0
            // i rientri scritti nel paragrafo valgono più di quelli dell'elenco
            val written = listOf("margin-left", "text-indent").any { (OdfUnits.px(own.property(PARAGRAPH, it)) ?: 0.0) != 0.0 }
            if (properties != null && !written) {
                left = if (label != null) OdfUnits.px(label["margin-left"]) ?: 0.0 else (OdfUnits.px(properties["space-before"]) ?: 0.0) + space
                indent = if (label != null) OdfUnits.px(label["text-indent"]) ?: 0.0 else -space
            }
            val bullet = if (level == null) null else bullet(level, marked && hasText, hasText, restart)
            if (level != null && !marked && indent < 0) indent = 0.0
            val line = property("line-height")
            return Paragraph(
                runs,
                when (property("text-align")) {
                    "center" -> "center"
                    "end", "right" -> "right"
                    "justify" -> "justify"
                    else -> "left"
                },
                left,
                indent,
                OdfUnits.pt(property("margin-top")) ?: 0.0,
                OdfUnits.pt(property("margin-bottom")) ?: 0.0,
                OdfUnits.percent(line)?.takeIf { it != 1.0 }?.let { Html.number(it * LINE) } ?: OdfUnits.pt(line)?.let { "${css(it)}pt" },
                bullet,
                if (bullet == null) null else level?.style?.child(TEXT)?.takeIf { it["use-window-font-color"] != "true" }?.let { OdfUnits.color(it["color"]) },
                size,
            )
        }

        private fun bullet(level: Level, marked: Boolean, hasText: Boolean, restart: Long?): String? {
            sequences.fill(null, level.depth + 1)
            // i paragrafi vuoti e quelli dopo il primo di una voce non hanno segno e non interrompono la numerazione
            if (!marked) return null
            val style = level.style
            val format = style?.get("num-format").orEmpty()
            if (style?.name != "list-level-style-number" || format.isEmpty()) {
                sequences[level.depth] = null
                val properties = style?.child(TEXT)
                val font = properties?.get("font-family") ?: properties?.get("font-name")?.let(styles::font)
                return when (style?.name) {
                    "list-level-style-bullet" -> style["bullet-char"]?.takeIf { it.isNotBlank() }?.let { Bullets.symbol(it, font?.let(OdpNames::clean)) }
                    "list-level-style-image" -> "•"
                    else -> null
                }
            }
            val start = (style.long("start-value") ?: 1).coerceIn(0, 32767).toInt()
            val key = "$format|${style["num-prefix"]}|${style["num-suffix"]}|$start"
            counters[level.depth] = if (restart != null) restart.coerceIn(0, 32767).toInt() else if (sequences[level.depth] == key) counters[level.depth] + 1 else start
            sequences[level.depth] = key
            val number = TextStyle.formatNumber(
                when (format) {
                    "a" -> "alphaLcPlain"
                    "A" -> "alphaUcPlain"
                    "i" -> "romanLcPlain"
                    "I" -> "romanUcPlain"
                    else -> "arabicPlain"
                }, counters[level.depth]
            )
            return style["num-prefix"].orEmpty() + number + style["num-suffix"].orEmpty()
        }
    }

    private fun size(chain: List<XmlNode>): Double {
        var factor = 1.0
        for (s in chain) {
            val written = s.child(TEXT)?.get("font-size") ?: continue
            // una percentuale vale su quello che si eredita
            val percent = OdfUnits.percent(written) ?: return ((OdfUnits.pt(written) ?: continue) * factor).coerceIn(1.0, 1000.0)
            factor *= percent
        }
        return DEFAULT_SIZE * factor
    }

    /** I pezzi di un paragrafo; [paragraph] sono gli stili da cui ereditano. */
    private inner class Runs(private val paragraph: List<XmlNode>, private val scale: Double) {
        val out = ArrayList<TextRun>()
        private var afterSpace = true

        fun read(n: XmlNode, spans: List<XmlNode>, link: Link?) {
            add(n.lead, spans, link)
            for (c in n.children) {
                when (c.name) {
                    "span" -> read(c, styles.chain("text", c["style-name"]) + spans, link)
                    "a" -> read(c, styles.chain("text", c["style-name"]) + spans, c["href"]?.let(context.target) ?: link)
                    "s" -> exact(" ".repeat((c.long("c") ?: 1).coerceIn(1, 1000).toInt()), spans, link)
                    "tab" -> exact("\t", spans, link)
                    "line-break" -> out += run("", spans, link)
                    "page-number" -> exact("${context.index + 1}", spans, link)
                    "footer", "header", "date-time" -> exact(context.declared(c.name), spans, link)
                    // note, commenti e forme in mezzo al testo
                    "note", "annotation", "annotation-end", "frame", "custom-shape", "event-listeners" -> {}
                    else -> read(c, spans, link)
                }
                add(c.tail, spans, link)
            }
        }

        // gli spazi di fila e gli a capo del file valgono uno spazio solo
        private fun add(text: String, spans: List<XmlNode>, link: Link?) {
            if (text.isEmpty()) return
            val s = StringBuilder(text.length)
            for (c in text) if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                if (!afterSpace) s.append(' ')
                afterSpace = true
            } else {
                s.append(c)
                afterSpace = false
            }
            if (s.isNotEmpty()) out += run(s.toString(), spans, link)
        }

        private fun exact(text: String, spans: List<XmlNode>, link: Link?) {
            if (text.isNotEmpty()) out += run(text, spans, link)
            afterSpace = false
        }

        private fun run(text: String, spans: List<XmlNode>, link: Link?): TextRun {
            val chain = spans + paragraph
            fun property(attribute: String) = chain.property(TEXT, attribute)
            fun drawn(attribute: String) = property(attribute).let { it != null && it != "none" }
            // «super 58%», «-25% 66%»
            val position = property("text-position")?.trim()?.split(' ')?.first()
            return TextRun(
                if (property("text-transform") == "uppercase") text.uppercase() else text,
                lineBreak = text.isEmpty(),
                sizePt = size(chain) * scale,
                bold = property("font-weight").let { it == "bold" || (it?.toIntOrNull() ?: 0) >= 600 },
                italic = property("font-style").let { it == "italic" || it == "oblique" },
                underline = link != null || drawn("text-underline-style"),
                strike = drawn("text-line-through-style"),
                color = color(chain),
                // vale il più vicino dei due modi di dirlo
                // «+mn-lt» è un carattere del tema di PowerPoint, che qui non c'è
                font = chain.firstNotNullOfOrNull { s -> s.child(TEXT)?.let { t -> t["font-family"] ?: t["font-name"]?.let(styles::font) }?.takeIf { !it.startsWith("+") } }?.let(OdpNames::clean),
                baseline = when (position) {
                    "super" -> 33.0
                    "sub" -> -33.0
                    else -> (OdfUnits.percent(position) ?: 0.0) * 100
                },
                link = link,
            )
        }

        private fun color(chain: List<XmlNode>): String {
            for (s in chain) s.child(TEXT)?.let { t ->
                if (t["use-window-font-color"] == "true") return "#000000"
                OdfUnits.color(t["color"], 1 - (OdfUnits.percent(t["text-transparency"]) ?: 0.0))?.let { return it }
            }
            return "#000000"
        }
    }

    companion object {
        private const val GRAPHIC = "graphic-properties"
        private const val PARAGRAPH = "paragraph-properties"
        private const val TEXT = "text-properties"
        private const val MAX_LEVELS = 10
        private const val LINE = 1.2
        private const val DEFAULT_SIZE = 18.0

        /** Il testo di un paragrafo senza stili: per le note e i grafici. */
        fun plain(p: XmlNode): String = buildString {
            append(p.lead)
            for (c in p.children) {
                when (c.name) {
                    "s" -> append(" ".repeat((c.long("c") ?: 1).coerceIn(1, 1000).toInt()))
                    "tab" -> append('\t')
                    "line-break" -> append('\n')
                    else -> append(plain(c))
                }
                append(c.tail)
            }
        }
    }
}
