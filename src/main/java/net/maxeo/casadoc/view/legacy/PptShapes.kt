package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.powerpoint.ShapeOutline
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import net.maxeo.casadoc.view.powerpoint.model.Crop
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import kotlin.math.abs

/** Le forme di una pagina, nell'ordine in cui si disegnano. */
internal class PptShapes(private val context: PptContext, private val sheet: PptSheet) {
    private val text = PptText(context, sheet)

    /** Le unità di un contenitore in pixel: i figli di un gruppo hanno le loro, che si stirano sul gruppo. */
    private class Space(val left: Double, val top: Double, val scaleX: Double, val scaleY: Double)

    /** Le forme di una slide o, con [fromMaster], di un mastro: dei suoi segnaposto si vedono solo data, numero e piè di pagina, se la slide li vuole. */
    fun read(fromMaster: Boolean = false): List<SlideElement> = read(sheet.shapes, Space(0.0, 0.0, 1 / UNITS_PER_PIXEL, 1 / UNITS_PER_PIXEL), 0, fromMaster)

    private fun read(records: List<PptRecord>, space: Space, depth: Int, fromMaster: Boolean): List<SlideElement> {
        val out = ArrayList<SlideElement>()
        for (r in records) {
            if (r.type != PptRecord.SHAPE && r.type != PptRecord.GROUP) continue
            if (!context.roomForElement()) break
            // una forma rovinata non toglie le altre
            try {
                (if (r.type == PptRecord.GROUP) group(r, space, depth, fromMaster) else shape(r, space, fromMaster))?.let { out += it }
            } catch (e: IndexOutOfBoundsException) {
                context.warnings += tr(R.string.office_slide_shape_damaged)
            }
        }
        return out
    }

    private fun group(r: PptRecord, space: Space, depth: Int, fromMaster: Boolean): SlideElement? {
        val head = r.child(PptRecord.SHAPE) ?: return null
        val shape = PptShape(head, sheet)
        if (!shape.visible) return null
        val frame = frame(shape, space) ?: return null
        if (!context.room(depth < SlideLimits.MAX_DEPTH)) return null
        val inner = head.child(PptRecord.GROUP_SPACE) ?: return null
        val left = inner.i32(0).toDouble()
        val top = inner.i32(4).toDouble()
        val width = inner.i32(8) - left
        val height = inner.i32(12) - top
        val children = read(r.children.drop(1), Space(left, top, if (width > 0) frame.width / width else 1.0, if (height > 0) frame.height / height else 1.0), depth + 1, fromMaster)
        return if (children.isEmpty()) null else GroupElement(frame, children, link(shape))
    }

    private fun shape(r: PptRecord, space: Space, fromMaster: Boolean): SlideElement? {
        val shape = PptShape(r, sheet)
        if (!shape.visible || shape.background || fromMaster && shape.placeholder != 0 && !context.showsField(shape.placeholder)) return null
        val frame = frame(shape, space) ?: return null
        val picture = shape.own(PICTURE)
        val media = shape.client?.child(PptRecord.EXTERNAL_REF)?.i32(0)?.let(context.media::get)
        val link = link(shape)
        if (shape.type == PptGeometry.PICTURE || picture != null) {
            val source = picture?.let(context.pictures::address)
            // un segnaposto per immagini rimasto vuoto non è un'immagine che manca
            if (source == null && media == null && picture == null) return null
            return PictureElement(frame, source, if (source == null) tr(R.string.office_image_unavailable) else "", crop(shape), sheet.colors.line(shape, inherited = false), media, link)
        }
        val outline = PptGeometry.outline(shape, frame.width, frame.height) { context.room(false) }
        val art = shape.type in PptGeometry.WORD_ART
        val fill = if (outline.geometry == Geometry.LINE || art) null else sheet.colors.fill(shape, context.pictures)
        val line = if (art) null else sheet.colors.line(shape)
        val body = if (outline.geometry == Geometry.LINE) null else text.body(shape)?.takeIf { it.hasText }
        if (fill == null && line == null && body == null) return null
        return ShapeElement(frame, outline.geometry, paths(outline, fill), outline.cornerRadius, fill, line, body, (shape[ARROW] ?: 0) != 0, (shape[ARROW + 1] ?: 0) != 0, link)
    }

    // le frecce vanno solo sui tratti che non racchiudono niente
    private fun paths(outline: ShapeOutline, fill: String?) = if (fill != null) outline.paths else outline.paths.map { if (it.filled) ShapePath(it.data, it.width, it.height, false, it.stroked) else it }

    private fun link(shape: PptShape): Link? = shape.client?.child(PptRecord.INTERACTIVE, 0)?.let(context::link)

    private fun crop(shape: PptShape): Crop? {
        fun side(id: Int) = (shape.own(id) ?: 0) / 65536.0
        val sides = listOf(side(0x102), side(0x100), side(0x103), side(0x101))
        return if (sides.all { it == 0.0 }) null else Crop(sides[0], sides[1], sides[2], sides[3])
    }

    private fun frame(shape: PptShape, space: Space): Frame? {
        val child = shape.record.child(PptRecord.CHILD_ANCHOR)
        val client = shape.record.child(PptRecord.CLIENT_ANCHOR)
        val (left, top, right, bottom) = when {
            child != null -> listOf(child.i32(0), child.i32(4), child.i32(8), child.i32(12))
            client == null -> return null
            client.size >= 16 -> listOf(client.i32(4), client.i32(0), client.i32(8), client.i32(12))
            else -> listOf(client.i16(2), client.i16(0), client.i16(4), client.i16(6))
        }.map { it.toDouble() }
        val x = (minOf(left, right) - space.left) * space.scaleX
        val y = (minOf(top, bottom) - space.top) * space.scaleY
        val width = abs(right - left) * space.scaleX
        val height = abs(bottom - top) * space.scaleY
        val rotation = ((shape.own(ROTATION) ?: 0) / 65536.0).mod(360.0)
        // di una forma girata più su un fianco che dritta il file scrive il riquadro già girato
        val aside = rotation >= 45 && rotation < 135 || rotation >= 225 && rotation < 315
        return if (aside) Frame(x + (width - height) / 2, y + (height - width) / 2, height, width, rotation, shape.flipH, shape.flipV) else Frame(x, y, width, height, rotation, shape.flipH, shape.flipV)
    }

    private companion object {
        /** 576 unità per pollice. */
        const val UNITS_PER_PIXEL = 6.0
        const val ROTATION = 4
        const val PICTURE = 0x104
        const val ARROW = 0x1D0
    }
}
