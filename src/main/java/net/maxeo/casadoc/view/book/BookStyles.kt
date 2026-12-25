package net.maxeo.casadoc.view.book

/**
 * Dei fogli di stile di un libro si tiene solo quello che ha un significato: il corsivo, il grassetto e i testi centrati, che quasi
 * tutti gli epub scrivono con una classe invece che con `<i>`. Caratteri, colori e misure li sceglie chi legge.
 */
class BookStyles {
    private class Look(val on: Int, val off: Int)

    private val rules = HashMap<String, Look>()

    fun add(css: String) {
        val s = withoutComments(css)
        var at = 0
        while (at < s.length) {
            val open = s.indexOf('{', at)
            if (open < 0) return
            val semicolon = s.indexOf(';', at)
            var selector = s.substring(at, open).trim()
            // @import e @charset finiscono col punto e virgola, senza graffe
            if (selector.startsWith("@") && semicolon in at until open) {
                at = semicolon + 1
                continue
            }
            if (selector.startsWith("@")) {
                at = skipBlock(s, open)
                continue
            }
            val close = s.indexOf('}', open).let { if (it < 0) s.length else it }
            val look = look(s.substring(open + 1, close))
            selector = selector.lowercase()
            if (look != null && rules.size < MAX_RULES) for (one in selector.split(',')) {
                val key = one.trim()
                if (key.isNotEmpty() && key.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }) rules.merge(key, look, ::over)
            }
            at = close + 1
        }
    }

    fun addAll(other: BookStyles) = other.rules.forEach { (k, v) -> rules.merge(k, v, ::over) }

    /** Le classi di book.css per un elemento. */
    fun classes(tag: Tag): List<String> {
        var look = rules[tag.name] ?: NOTHING
        for (c in tag["class"].orEmpty().lowercase().split(' ', '\n', '\t').filter { it.isNotEmpty() }.take(8)) {
            rules[".$c"]?.let { look = over(look, it) }
            rules["${tag.name}.$c"]?.let { look = over(look, it) }
        }
        when (tag["align"]?.lowercase()) {
            "center", "middle" -> look = over(look, Look(CENTER, RIGHT))
            "right" -> look = over(look, Look(RIGHT, CENTER))
        }
        tag["style"]?.let { look(it) }?.let { look = over(look, it) }
        return if (look.on == 0) emptyList() else NAMES.filterIndexed { i, _ -> look.on and (1 shl i) != 0 }
    }

    private fun over(a: Look, b: Look) = Look(a.on and b.off.inv() or b.on, a.off and b.on.inv() or b.off)

    private fun look(declarations: String): Look? {
        var on = 0
        var off = 0
        fun set(bit: Int, yes: Boolean) = if (yes) on = on or bit else off = off or bit
        for (d in declarations.split(';')) {
            val value = d.substringAfter(':', "").replace("!important", "").trim().lowercase()
            when (d.substringBefore(':').trim().lowercase()) {
                "font-style" -> set(ITALIC, value == "italic" || value == "oblique")
                "font-weight" -> set(BOLD, value == "bold" || value == "bolder" || (value.toIntOrNull() ?: 0) >= 600)
                "text-align" -> {
                    set(CENTER, value == "center")
                    set(RIGHT, value == "right" || value == "end")
                }
                "font-variant" -> set(SMALL_CAPS, "small-caps" in value)
                "text-decoration", "text-decoration-line" -> {
                    set(UNDERLINE, "underline" in value)
                    set(STRIKE, "line-through" in value)
                }
                "vertical-align" -> {
                    set(SUPER, value == "super")
                    set(SUB, value == "sub")
                }
                "display" -> set(HIDDEN, value == "none")
            }
        }
        off = off and on.inv()
        return if (on or off == 0) null else Look(on, off)
    }

    private fun withoutComments(css: String): String {
        if ("/*" !in css) return css
        val out = StringBuilder(css.length)
        var at = 0
        while (true) {
            val open = css.indexOf("/*", at)
            if (open < 0) return out.append(css, at, css.length).toString()
            out.append(css, at, open)
            at = css.indexOf("*/", open + 2) + 2
            if (at < 2) return out.toString()
        }
    }

    private fun skipBlock(s: String, open: Int): Int {
        var depth = 0
        for (i in open until s.length) {
            if (s[i] == '{') depth++
            if (s[i] == '}' && --depth == 0) return i + 1
        }
        return s.length
    }

    private companion object {
        const val MAX_RULES = 5000
        const val ITALIC = 1
        const val BOLD = 2
        const val CENTER = 4
        const val RIGHT = 8
        const val SMALL_CAPS = 16
        const val UNDERLINE = 32
        const val STRIKE = 64
        const val SUPER = 128
        const val SUB = 256
        const val HIDDEN = 512
        val NAMES = listOf("italic", "bold", "center", "right", "small-caps", "underline", "strike", "super", "sub", "hidden")
        val NOTHING = Look(0, 0)
    }
}
