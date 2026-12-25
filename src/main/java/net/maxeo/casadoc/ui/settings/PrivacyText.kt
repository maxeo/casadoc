package net.maxeo.casadoc.ui.settings

/**
 * L'informativa sulla privacy dentro l'app. Il testo è quello di store/privacy, copiato nelle risorse alla compilazione: qui si toglie il titolo,
 * che sta già nella barra in alto, e le tabelle, che il visore non ha, diventano un elenco.
 */
object PrivacyText {
    fun prepare(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").lines().toMutableList()
        val first = lines.indexOfFirst { it.isNotBlank() }
        if (first >= 0 && lines[first].startsWith("# ")) lines.removeAt(first)
        val out = ArrayList<String>()
        var i = 0
        while (i < lines.size) {
            if (isRow(lines[i]) && i + 1 < lines.size && isRule(lines[i + 1])) {
                val head = cells(lines[i])
                i += 2
                while (i < lines.size && isRow(lines[i])) {
                    val c = cells(lines[i++])
                    // «- **File e cartelle** · A che serve: … · Quando: …»
                    out += "- **${c.firstOrNull().orEmpty()}**" + c.drop(1).mapIndexed { n, x -> " · ${head.getOrElse(n + 1) { "" }}: $x" }.joinToString("")
                }
                continue
            }
            out += lines[i++]
        }
        return out.joinToString("\n").trim()
    }

    private fun isRow(line: String) = line.trimStart().startsWith("|")

    private fun isRule(line: String) = isRow(line) && line.all { it in "|-: \t" }

    private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
}
