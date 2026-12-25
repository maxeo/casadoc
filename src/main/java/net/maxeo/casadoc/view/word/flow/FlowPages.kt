package net.maxeo.casadoc.view.word.flow

import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.DocumentSection
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.TextDocument
import kotlin.math.abs
import kotlin.math.max

/** Le proprietà di una sezione, coi valori che hanno se il file non dice altro. Le misure sono in pixel. */
internal data class SectionFormat(
    var width: Double = 816.0,
    var height: Double = 1056.0,
    var top: Double = 96.0,
    var right: Double = 120.0,
    var bottom: Double = 96.0,
    var left: Double = 120.0,
    var header: Double = 48.0,
    var footer: Double = 48.0,
    var columns: Int = 1,
    var gap: Double = 48.0,
    var line: Boolean = false,
    /** Comincia nella stessa pagina di quella prima. */
    var continuous: Boolean = false,
    /** La prima pagina ha intestazione e piè di pagina suoi. */
    var titlePage: Boolean = false,
    /** Il numero da cui ripartono le pagine, e come si scrive. */
    var start: Int? = null,
    var numbers: String = "decimal",
) {
    fun page(): DocumentPage {
        val w = width.coerceIn(133.0, 4000.0)
        fun side(x: Double) = x.coerceIn(0.0, 1333.0)
        // un file rovinato può avere margini che non lasciano posto al testo
        val narrow = side(left) + side(right) > w * 0.6
        return DocumentPage(
            width = w,
            height = height.coerceIn(133.0, 4000.0),
            // sopra e sotto un margine negativo vuol dire «fisso anche se l'intestazione è più alta»
            marginTop = side(abs(top)),
            marginRight = if (narrow) w * 0.3 else side(right),
            marginBottom = side(abs(bottom)),
            marginLeft = if (narrow) w * 0.3 else side(left),
            headerDistance = side(header),
            footerDistance = side(footer),
        )
    }

    fun section(blocks: List<Block>) = DocumentSection(columns.coerceIn(1, MAX_COLUMNS), gap.coerceIn(0.0, 667.0), line, blocks)

    /** La zona del testo; [first] se è l'inizio di un foglio. */
    fun area(first: Boolean): Area {
        val page = page()
        val count = columns.coerceIn(1, MAX_COLUMNS)
        val text = page.width - page.marginLeft - page.marginRight
        return Area(page, max(24.0, (text - gap.coerceIn(0.0, 667.0) * (count - 1)) / count), inColumns = count > 1, top = max(page.marginTop, page.headerDistance).takeIf { first }, shifted = continuous)
    }

    private companion object {
        const val MAX_COLUMNS = 6
    }
}

/** Mette le sezioni nei fogli, come fa il lettore dei docx: quella che continua sta nel foglio di prima, se ha la stessa misura. */
internal class FlowPages(private val document: TextDocument) {
    private var page: DocumentPage? = null
    private var number = 1

    fun add(format: SectionFormat, blocks: List<Block>, notes: List<Note>, edges: (first: Boolean) -> Pair<List<Block>, List<Block>>) {
        val next = format.page()
        val old = page
        val current = if (old != null && format.continuous && abs(old.width - next.width) < 1 && abs(old.height - next.height) < 1) old else {
            format.start?.let { number = it.coerceIn(0, 100_000) }
            next.number = Lists.number(number++, format.numbers)
            val (header, footer) = edges(format.titlePage)
            next.header = header
            next.footer = footer
            document.pages += next
            page = next
            next
        }
        current.sections += format.section(blocks)
        current.footnotes += notes
        for (p in blocks) if (p is Paragraph) number += (if (p.pageBreak) 1 else 0) + p.inlines.count { it is Break && it.kind == Break.Kind.PAGE }
    }

    companion object {
        /** Quanti paragrafi si pensa che stiano di sicuro nella prima pagina di una sezione. */
        const val FIRST_PAGE = 30
    }
}
