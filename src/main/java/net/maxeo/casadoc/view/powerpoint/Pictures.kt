package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Crop
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Media
import net.maxeo.casadoc.view.powerpoint.model.PictureElement

internal object Pictures {
    private val MISSING get() = tr(R.string.office_image_unavailable)
    private const val MAX_BYTES = 40L shl 20

    /** L'indirizzo di un'immagine o, se non si può mostrare, il perché. */
    class Source(val address: String?, val reason: String = "")

    /** L'immagine [picture] (`pic`) della parte [owner], da mettere in [frame]. */
    fun build(picture: XmlNode, frame: Frame, link: Link?, context: SlideContext, owner: String): PictureElement {
        val properties = picture.child("nvPicPr")
        val source = source(picture.path("blipFill", "blip"), context, owner)
        val rect = picture.path("blipFill", "srcRect")
        return PictureElement(
            frame,
            source.address,
            if (source.address == null) source.reason else properties?.child("cNvPr")?.get("descr").orEmpty(),
            rect?.let { Crop(it.fraction("l") ?: 0.0, it.fraction("t") ?: 0.0, it.fraction("r") ?: 0.0, it.fraction("b") ?: 0.0) },
            Fills.line(listOf(picture.path("spPr", "ln")), null, context),
            properties?.child("nvPr")?.children?.firstNotNullOfOrNull { MEDIA[it.name] },
            link,
        )
    }

    /**
     * L'immagine di un `blip`. Se ne ha anche una versione vettoriale si prende quella, come fa PowerPoint: l'altra è un ripiego
     * a cui può mancare il testo. L'SVG sta sempre in un `img`, dove non esegue niente.
     */
    fun source(blip: XmlNode?, context: SlideContext, owner: String): Source {
        blip?.descendants()?.firstOrNull { it.name == "svgBlip" }?.let { svg -> load(svg["r:embed"], context, owner).takeIf { it.address != null } }?.let { return it }
        return load(blip?.get("r:embed"), context, owner)
    }

    private fun load(id: String?, context: SlideContext, owner: String): Source {
        val target = context.pack.relationship(owner, id)?.takeIf { !it.external && context.pack.has(it.target) }?.target ?: return Source(null, MISSING)
        if (context.pack.size(target) > MAX_BYTES) return Source(null, tr(R.string.office_image_too_large))
        return context.images.address(target)?.let { Source(it) } ?: Source(null, tr(R.string.office_image_unsupported))
    }

    private val MEDIA = mapOf("videoFile" to Media.VIDEO, "quickTimeFile" to Media.VIDEO, "audioFile" to Media.AUDIO, "wavAudioFile" to Media.AUDIO, "audioCd" to Media.AUDIO)
}
