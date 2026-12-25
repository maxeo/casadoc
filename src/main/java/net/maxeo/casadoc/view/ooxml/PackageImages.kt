package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException

/** Le immagini di un pacchetto, date alla pagina una per una con `res/nome` solo quando servono. */
class PackageImages(private val pack: OfficePackage) {
    /** L'indirizzo da mettere in `src` per la voce [name]; null se manca o è di un tipo che non si può mostrare. */
    fun address(name: String): String? = if (typeOf(name) == null || !pack.has(name)) null else "res/" + Html.attribute(name.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") })

    /** Il contenuto per [net.maxeo.casadoc.view.PageSource.resource]; gli EMF e i WMF, che nessun browser mostra, diventano SVG. */
    fun resource(name: String): PageResource? {
        val type = typeOf(name) ?: return null
        if (pack.size(name) > MAX_IMAGE) return null
        val bytes = pack.bytes(name) ?: return null
        if (type != "image/emf") return PageResource(type, bytes)
        return PageResource("image/svg+xml", (Metafile.toSvg(bytes) ?: throw UnreadableException(tr(R.string.office_image_unreadable))).toByteArray())
    }

    private fun typeOf(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg", "jpe", "jfif" -> "image/jpeg"
        "gif" -> "image/gif"
        "bmp", "dib" -> "image/bmp"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "emf", "wmf", "emz", "wmz" -> "image/emf"
        else -> null
    }

    private companion object {
        const val MAX_IMAGE = 40L shl 20
    }
}
