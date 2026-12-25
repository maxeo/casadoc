package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Frame

/**
 * Porta le coordinate scritte nel file in pixel del contenitore. I figli di un gruppo stanno nello spazio `chOff`/`chExt` del
 * gruppo e vanno nel suo rettangolo; i gruppi uno dentro l'altro si compongono da soli, perché ognuno ha il suo spazio.
 */
internal class Placement(private val offsetX: Double = 0.0, private val offsetY: Double = 0.0, private val scaleX: Double = 1.0, private val scaleY: Double = 1.0) {
    /** Da un `xfrm`; null se non dice posizione e misura. */
    fun frame(xfrm: XmlNode?): Frame? {
        val off = xfrm?.child("off") ?: return null
        val ext = xfrm.child("ext") ?: return null
        return Frame(
            ((off.px("x") ?: 0.0) - offsetX) * scaleX,
            ((off.px("y") ?: 0.0) - offsetY) * scaleY,
            maxOf(0.0, (ext.px("cx") ?: 0.0) * scaleX),
            maxOf(0.0, (ext.px("cy") ?: 0.0) * scaleY),
            (xfrm.long("rot") ?: 0) / 60_000.0,
            xfrm.bool("flipH") ?: false,
            xfrm.bool("flipV") ?: false,
        )
    }

    /** Per i figli del gruppo con questo [xfrm]. */
    fun inside(xfrm: XmlNode?): Placement {
        val ext = xfrm?.child("ext")
        val off = xfrm?.child("chOff")
        val own = xfrm?.child("chExt")
        if (ext == null || off == null || own == null) return WHOLE
        fun scale(attribute: String, outer: Double): Double {
            val size = own.px(attribute) ?: 0.0
            return if (size > 0) (ext.px(attribute) ?: 0.0) * outer / size else 1.0
        }
        return Placement(off.px("x") ?: 0.0, off.px("y") ?: 0.0, scale("cx", scaleX), scale("cy", scaleY))
    }

    companion object {
        val WHOLE = Placement()
    }
}
