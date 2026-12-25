package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css

// Come Word scrive misure, sì e no, bordi: serve a tutti i pezzi del lettore.

internal const val TWIPS_PER_PIXEL = 15.0
internal const val EMU_PER_PIXEL = 9525.0

/** Il `val` di un elemento dentro questo. */
internal fun XmlNode?.value(name: String): String? = this?.child(name)?.get("val")

internal fun XmlNode?.number(name: String): Int? = this?.child(name)?.integer("val")

internal fun XmlNode.integer(attribute: String): Int? = double(attribute)?.toInt()

/** Una misura in ventesimi di punto, o con la sua unità («12pt»), in pixel. */
internal fun XmlNode?.twips(attribute: String): Double? {
    val s = this?.get(attribute) ?: return null
    return s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { it / TWIPS_PER_PIXEL } ?: length(s)
}

/** Una misura in EMU, in pixel. */
internal fun XmlNode?.emu(attribute: String): Double? = this?.long(attribute)?.let { it / EMU_PER_PIXEL }

/** Una lunghezza con l'unità, in pixel; null se non ce l'ha. */
internal fun length(s: String): Double? {
    val t = s.trim()
    val scale = when (t.takeLast(2).lowercase()) {
        "pt" -> 4 / 3.0
        "in" -> 96.0
        "cm" -> 96 / 2.54
        "mm" -> 96 / 25.4
        "pc", "pi" -> 16.0
        "px" -> 1.0
        else -> return null
    }
    return t.dropLast(2).trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.times(scale)
}

/** Un elemento sì/no: c'è e non dice di no. */
internal fun XmlNode.isOn(): Boolean = get("val").let { it == null || !(it == "0" || it.equals("false", true) || it.equals("off", true)) }

internal fun XmlNode?.isOn(name: String): Boolean = this?.child(name)?.isOn() == true

/** Un bordo come CSS, `none` per quelli nulli; null se non dice niente. */
internal fun XmlNode?.border(): String? {
    val style = this?.get("val") ?: return null
    if (style == "nil" || style == "none") return "none"
    val css = when (style) {
        "double" -> "double"
        "dotted" -> "dotted"
        "dashed", "dashSmallGap" -> "dashed"
        else -> "solid"
    }
    return Css.border((double("sz") ?: 4.0) / 8 * 4 / 3, css, Css.hex(get("color")) ?: "#000000")
}

/** Gli elementi col nome dato, anche se chiusi in un controllo di contenuto o in una revisione. */
internal fun XmlNode.unwrapped(name: String): List<XmlNode> {
    if (children.none { it.name in WRAPPERS }) return children(name)
    return children.flatMap { if (it.name == name) listOf(it) else if (it.name in WRAPPERS) it.unwrapped(name) else emptyList() }
}

/** Contenitori che non cambiano quello che c'è dentro; le revisioni si danno per accettate. */
internal val WRAPPERS = setOf("sdt", "sdtContent", "customXml", "smartTag", "ins", "moveTo", "dir", "bdo")
