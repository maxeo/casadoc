package net.maxeo.casadoc.video

/** I nomi delle copie: «Vacanze (copia)», poi «Vacanze (copia 2)». [first] e [other] li scrivono nella lingua dell'app. */
class CopyName(private val first: (String) -> String, private val other: (String, Int) -> String) {
    /** Il nome per una copia di [name], diverso da quelli [taken]; la copia di una copia continua la numerazione. */
    fun of(name: String, taken: Collection<String>): String {
        val base = original(name)
        return generateSequence(1) { it + 1 }.map { if (it == 1) first(base) else other(base, it) }.first { x -> taken.none { it.equals(x, ignoreCase = true) } }
    }

    private fun original(name: String): String {
        val (before, after) = other("", 2).split("2", limit = 2)
        val end = Regex("(?:${Regex.escape(first(""))}|${Regex.escape(before)}\\d+${Regex.escape(after)})$")
        return name.replace(end, "").ifBlank { name }
    }
}
