package net.maxeo.casadoc.convert.book

import net.maxeo.casadoc.view.book.Markup
import net.maxeo.casadoc.view.book.Tag

/** Un elemento di un capitolo già ripulito da BookHtml, o un testo se [text] non è null. */
internal class Node(var name: String, var attributes: Map<String, String> = emptyMap(), val text: String? = null) {
    var children = ArrayList<Node>()

    val classes get() = attributes["class"].orEmpty().split(' ').filter { it.isNotEmpty() }
    val isBlank: Boolean get() = text?.isBlank() ?: false

    /** Tutto il testo che c'è dentro. */
    fun words(): String = text ?: children.joinToString("") { it.words() }

    fun any(test: (Node) -> Boolean): Boolean = test(this) || children.any { it.any(test) }

    companion object {
        private val VOID = setOf("br", "hr", "img")

        /** Le chiusure sono già a posto: basta seguirle. */
        fun parse(html: String): Node {
            val root = Node("body")
            val stack = arrayListOf(root)
            Markup.read(html, object : Markup.Handler {
                override fun open(tag: Tag) {
                    val n = Node(tag.name, tag.attributes)
                    stack.last().children += n
                    if (tag.name !in VOID && !tag.empty) stack += n
                }

                override fun close(name: String, start: Int) {
                    val at = stack.indexOfLast { it.name == name }
                    if (at > 0) while (stack.size > at) stack.removeAt(stack.size - 1)
                }

                override fun text(s: String) {
                    stack.last().children += Node("", text = s)
                }
            })
            return root
        }
    }
}
