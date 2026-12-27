package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.io.File
import java.io.IOException

/** Documenti XPS e OpenXPS: pagine già impaginate, che diventano un SVG ciascuna. */
object XpsReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val pack = OfficePackage.open(file)
        try {
            return XpsSource(XpsParts(pack))
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }
}

private class XpsSource(private val parts: XpsParts) : PageSource() {
    private class Page(val name: String, val width: Double, val height: Double)

    private val fonts = XpsFonts(parts)
    private val images = XpsImages(parts)
    private val pages = pages()

    override val info = PageInfo(
        Layout.SLIDES, "xps", pages.indices.map { tr(R.string.common_page_number, it + 1) }, pages[0].width, pages[0].height,
        warnings = listOfNotNull(
            tr(R.string.office_xps_too_long, MAX_PAGES).takeIf { pages.size == MAX_PAGES },
            tr(R.string.office_xps_images_unsupported).takeIf { parts.names.any(images::isUnsupported) },
        ),
    )

    override fun html(part: Int): String = try {
        val page = pages[part]
        val root = parts.xml(page.name) ?: throw UnreadableException(tr(R.string.office_page_missing))
        XpsPage(parts, fonts, images, page.name, part).render(root, page.width, page.height)
    } catch (e: UnreadableException) {
        BROKEN
    } catch (e: IOException) {
        BROKEN
    }

    override fun resource(name: String): PageResource? = when {
        name.startsWith("font/") -> fonts.resource(name.removePrefix("font/"))
        name.startsWith("image/") -> images.resource(name.removePrefix("image/"))
        else -> null
    }

    override fun close() = parts.close()

    // sequenza di documenti, ognuno una lista di pagine
    private fun pages(): List<Page> {
        val sequence = parts.start() ?: throw UnreadableException(tr(R.string.office_not_xps))
        val documents = if (sequence.endsWith(".fdseq", true)) parts.xml(sequence)?.children("DocumentReference").orEmpty().map { parts.resolve(sequence, it["Source"].orEmpty()) } else listOf(sequence)
        val out = ArrayList<Page>()
        for (d in documents) for (p in parts.xml(d)?.children("PageContent").orEmpty()) {
            if (out.size == MAX_PAGES) return out
            val name = parts.resolve(d, p["Source"].orEmpty())
            if (!parts.has(name)) continue
            // le misure qui sono facoltative: se mancano si guarda la prima pagina, e le altre si suppongono uguali
            val root = if (p.double("Width") == null && out.isEmpty()) parts.xml(name) else null
            out += Page(name, size(p.double("Width") ?: root?.double("Width") ?: out.firstOrNull()?.width), size(p.double("Height") ?: root?.double("Height") ?: out.firstOrNull()?.height))
        }
        return out.ifEmpty { throw UnreadableException(tr(R.string.office_no_pages)) }
    }

    private fun size(n: Double?) = n?.takeIf { it in 1.0..20_000.0 } ?: 816.0

    private companion object {
        const val MAX_PAGES = 5000
        val BROKEN get() = "<p class=\"note\">${tr(R.string.office_page_damaged)}</p>"
    }
}
