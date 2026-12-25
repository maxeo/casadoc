package net.maxeo.casadoc.files

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.File

/** Un'operazione che non si può fare, col perché da mostrare. */
class FileProblem(override val text: UiText) : Exception(), ShownProblem {
    override val message get() = text.toString()
}

/** I nomi dei file: quali vanno bene e come se ne trova uno libero. */
object FileNames {
    private const val FORBIDDEN = "/\\:*?\"<>|"
    // il limite dei dischi di Android, in byte UTF-8
    private const val MAX_BYTES = 255

    /** Perché [name] non va bene, o null se va bene. Le schede SD vietano più segni della memoria interna: qui valgono per tutte. */
    fun problem(name: String): UiText? = when {
        name.isBlank() || name == "." || name == ".." -> UiText(R.string.files_name_empty)
        name.any { it in FORBIDDEN || it.isISOControl() } -> UiText(R.string.files_name_forbidden)
        name.endsWith(' ') || name.endsWith('.') -> UiText(R.string.files_name_bad_end)
        name.toByteArray().size > MAX_BYTES -> UiText(R.string.files_name_too_long)
        else -> null
    }

    /** Il nome diviso prima dell'estensione: «foto» e «.jpg», «dati» e «.tar.gz», «.nomedia» e niente. */
    fun split(name: String, folder: Boolean): Pair<String, String> {
        if (folder) return name to ""
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name to ""
        val at = if (name.substring(0, dot).lowercase().endsWith(".tar") && dot > 4) dot - 4 else dot
        return name.substring(0, at) to name.substring(at)
    }

    /** Un nome libero in [folder]: [name], o con « (2)», « (3)»… prima dell'estensione. */
    fun free(folder: File, name: String, isFolder: Boolean): File {
        val first = File(folder, name)
        if (!first.present()) return first
        val (base, extension) = split(name, isFolder)
        for (n in 2..Int.MAX_VALUE) {
            val end = " ($n)$extension"
            var start = base
            while ((start + end).toByteArray().size > MAX_BYTES && start.isNotEmpty()) start = start.dropLast(if (start.last().isLowSurrogate()) 2 else 1)
            val f = File(folder, start + end)
            if (!f.present()) return f
        }
        error("nessun nome libero")
    }
}
