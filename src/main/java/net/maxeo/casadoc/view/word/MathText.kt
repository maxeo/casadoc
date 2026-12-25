package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.RunFormat.Script

/** Le equazioni di Word (OMML) scritte su una riga: frazioni con la barra, esponenti in alto, √ e ∑ coi loro argomenti. */
internal object MathText {
    class Piece(val text: String, val script: Script? = null)

    fun read(node: XmlNode): List<Piece> = ArrayList<Piece>().also { write(node, it) }

    private fun write(node: XmlNode, out: MutableList<Piece>) {
        fun part(name: String) = node.child(name)?.let { write(it, out) }
        fun text(s: String) {
            if (s.isNotEmpty()) out += Piece(s)
        }
        fun script(name: String, script: Script) = node.child(name)?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { out += Piece(it, script) }
        fun property(name: String) = node.child(node.name + "Pr").value(name)
        when (node.name) {
            "r" -> text(node.children("t").joinToString("") { it.text })
            "f" -> if (property("type") == "noBar") text("(${plain(node.child("num"))} ${plain(node.child("den"))})") else text(group(node.child("num")) + "/" + group(node.child("den")))
            "sSup", "sSub", "sSubSup" -> {
                part("e")
                script("sub", Script.SUB)
                script("sup", Script.SUPER)
            }
            "sPre" -> {
                script("sub", Script.SUB)
                script("sup", Script.SUPER)
                part("e")
            }
            "rad" -> {
                script("deg", Script.SUPER)
                text("√" + group(node.child("e")))
            }
            "nary" -> {
                text(property("chr") ?: "∫")
                script("sub", Script.SUB)
                script("sup", Script.SUPER)
                text(" ")
                part("e")
            }
            "d" -> {
                text(property("begChr") ?: "(")
                node.children("e").forEachIndexed { i, e ->
                    if (i > 0) text(property("sepChr") ?: "|")
                    write(e, out)
                }
                text(property("endChr") ?: ")")
            }
            "m" -> text(node.children("mr").joinToString("; ", "[", "]") { row -> row.children("e").joinToString(", ", transform = ::plain) })
            "eqArr" -> text(node.children("e").joinToString("; ", transform = ::plain))
            "func" -> {
                part("fName")
                text(" ")
                part("e")
            }
            "limLow", "limUpp" -> {
                part("e")
                script("lim", if (node.name == "limLow") Script.SUB else Script.SUPER)
            }
            "acc" -> {
                part("e")
                text(property("chr") ?: "\u0302")
            }
            else -> if (!node.name.endsWith("Pr")) node.children.forEach { write(it, out) }
        }
    }

    private fun plain(node: XmlNode?): String = if (node == null) "" else read(node).joinToString("") {
        when (it.script) {
            Script.SUPER -> "^" + wrap(it.text)
            Script.SUB -> "_" + wrap(it.text)
            else -> it.text
        }
    }

    private fun group(node: XmlNode?) = wrap(plain(node))

    private fun wrap(s: String) = if (s.length > 1 && s.any { !it.isLetterOrDigit() && it !in ".,′" }) "($s)" else s
}
