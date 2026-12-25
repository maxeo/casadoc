package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode

/** Un segnaposto (`ph`): il posto che il layout e il master preparano per il titolo, il testo, la data… */
internal class Placeholder(val type: String, val index: String?) {
    val isTitle get() = type == "title" || type == "ctrTitle"

    /** Il tipo col quale si cerca: alcuni nomi vogliono dire la stessa cosa. */
    val family get() = when (type) {
        "ctrTitle" -> "title"
        "subTitle", "obj" -> "body"
        else -> type
    }

    companion object {
        /** Il segnaposto della forma [shape]; null se non lo è. */
        fun of(shape: XmlNode): Placeholder? {
            val properties = when (shape.name) {
                "sp" -> "nvSpPr"
                "pic" -> "nvPicPr"
                "graphicFrame" -> "nvGraphicFramePr"
                else -> return null
            }
            return shape.path(properties, "nvPr", "ph")?.let { Placeholder(it["type"] ?: "body", it["idx"]) }
        }
    }
}

/** I segnaposto di un layout o di un master, da cui quelli della slide prendono posizione e stile. */
internal class Placeholders(tree: XmlNode?) {
    private val all = tree.shapes().mapNotNull { s -> Placeholder.of(s)?.let { it to s } }

    fun byIndex(p: Placeholder): XmlNode? = if (p.index == null) null else all.firstOrNull { it.first.index == p.index }?.second

    fun byType(p: Placeholder): XmlNode? = all.firstOrNull { it.first.family == p.family }?.second
}
