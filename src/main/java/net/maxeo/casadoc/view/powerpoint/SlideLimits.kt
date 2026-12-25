package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** Quanto si disegna al massimo, uguale per tutti i formati di presentazione: conta gli elementi di una slide e raccoglie gli avvisi. */
internal open class SlideLimits {
    val warnings = LinkedHashSet<String>()
    private var elements = 0
    private var cells = 0

    /** Conta un elemento in più; falso se la slide ne ha già troppi. */
    fun roomForElement() = room(++elements <= MAX_ELEMENTS)

    fun roomForCell() = room(++cells <= MAX_CELLS)

    fun room(enough: Boolean): Boolean {
        if (!enough) warnings += tr(R.string.office_slide_too_complex)
        return enough
    }

    companion object {
        const val MAX_SLIDES = 1000

        /** I gruppi uno dentro l'altro. */
        const val MAX_DEPTH = 40
        private const val MAX_ELEMENTS = 5_000
        private const val MAX_CELLS = 5_000
        private const val MAX_TITLE = 120
        private val SPACES = Regex("\\s+")

        fun tooMany(slides: Int) = if (slides > MAX_SLIDES) listOf(tr(R.string.office_presentation_too_long, slides, MAX_SLIDES)) else emptyList()

        /** Il titolo di una slide su una riga sola e non troppo lungo. */
        fun title(text: String) = text.replace(SPACES, " ").trim().let { if (it.length > MAX_TITLE) it.take(MAX_TITLE) + "…" else it }
    }
}
