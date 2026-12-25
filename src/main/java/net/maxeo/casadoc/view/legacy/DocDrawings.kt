package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.flow.DrawnShape
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Inline

/** I disegni di un documento Word: le immagini nella riga del testo e le forme ancorate, caselle di testo comprese. */
internal class DocDrawings(private val file: DocFile, private val pictures: DocPictures) {
    /** Una forma del file. [text] è il numero della sua casella di testo, da 1. */
    private class Art(val type: Int, val properties: Map<Int, Int>, val anchor: IntArray?, val bounds: IntArray?, val text: Int) {
        val children = ArrayList<Art>()
    }

    private val shapes = HashMap<Int, Art>()

    // le immagini delle forme, contate da 1: dove stanno
    private val stored = ArrayList<Triple<String, Long, Int>?>()

    init {
        file.place(DRAWINGS)?.let { place ->
            val data = file.table
            val end = place.last + 1
            val first = ArtRecord.list(data, place.first, end).firstOrNull()
            if (first != null) {
                for (store in ArtRecord.list(data, first.from, first.to)) if (store.type == STORE) for (entry in ArtRecord.list(data, store.from, store.to)) stored += place(data, entry)
                var at = first.to
                // un gruppo di disegni per il corpo e uno per le intestazioni, ognuno dopo un byte che dice quale
                while (at + 9 <= end) {
                    val drawing = ArtRecord.list(data, at + 1, end).firstOrNull() ?: break
                    for (r in ArtRecord.list(data, drawing.from, drawing.to)) if (r.type == GROUP) group(data, r, 0) else if (r.type == SHAPE) shape(data, r)
                    at = drawing.to
                }
            }
        }
    }

    private fun place(data: ByteArray, entry: ArtRecord): Triple<String, Long, Int>? {
        if (entry.type != DocPictures.ENTRY || entry.to - entry.from < 36) return null
        val inside = entry.from + 36 + data.u8(entry.from + 33)
        if (inside + 8 < entry.to) return Triple(if (file.main.u16(0x0A) and 0x0200 != 0) "1Table" else "0Table", inside.toLong(), entry.to - inside)
        val offset = data.i32(entry.from + 28)
        val size = data.i32(entry.from + 20)
        return if (offset < 0 || size <= 0) null else Triple("WordDocument", offset.toLong(), size)
    }

    // il primo pezzo di un gruppo è il gruppo stesso
    private fun group(data: ByteArray, record: ArtRecord, depth: Int): Art? {
        if (depth > MAX_DEPTH) return null
        var self: Art? = null
        for (r in ArtRecord.list(data, record.from, record.to)) {
            val art = if (r.type == GROUP) group(data, r, depth + 1) else if (r.type == SHAPE) shape(data, r) else null
            if (self == null) self = art else if (art != null) self.children += art
        }
        return self
    }

    private fun shape(data: ByteArray, record: ArtRecord): Art {
        val properties = HashMap<Int, Int>()
        var id = 0
        var type = 0
        var anchor: IntArray? = null
        var bounds: IntArray? = null
        var text = 0
        for (r in ArtRecord.list(data, record.from, record.to)) {
            val length = r.to - r.from
            when (r.type) {
                0xF00A -> if (length >= 8) {
                    id = data.i32(r.from)
                    type = r.instance
                }
                0xF00B, 0xF121, 0xF122 -> for (i in 0 until minOf(r.instance, length / 6)) properties[data.u16(r.from + i * 6) and 0x3FFF] = data.i32(r.from + i * 6 + 2)
                0xF009 -> if (length >= 16) bounds = IntArray(4) { data.i32(r.from + it * 4) }
                0xF00F -> if (length >= 16) anchor = IntArray(4) { data.i32(r.from + it * 4) }
                0xF00D -> if (length >= 4) text = data.i32(r.from) ushr 16
            }
        }
        return Art(type, properties, anchor, bounds, text).also { if (id != 0) shapes[id] = it }
    }

    /** La forma ancorata al carattere [position] della parte del testo di cui [header] dice se è quella delle intestazioni. */
    fun anchored(position: Int, header: Boolean, area: Area, text: (Int) -> List<Block>): Inline? {
        val anchors = (if (header) headerAnchors else bodyAnchors) ?: return null
        val i = anchors.find(position).takeIf { it >= 0 && anchors.position(it) == position } ?: return null
        val at = anchors.at(i)
        val data = anchors.data
        val art = shapes[data.i32(at)] ?: return null
        val flags = data.u16(at + 20)
        val shape = drawn(art, text, 0)
        val box = (0 until 4).map { data.i32(at + 4 + it * 4) / DocStyles.TWIPS }
        shape.left = box[0]
        shape.top = box[1]
        shape.right = box[2]
        shape.bottom = box[3]
        shape.wrap = flags shr 5 and 0xF
        // le versioni nuove lo dicono meglio fra le proprietà della forma, contando da 1
        shape.horizontal = listOf("margin", "page", "column", "character").getOrElse((art.properties[0x390] ?: 0) - 1) { listOf("margin", "page", "column").getOrElse(flags shr 1 and 3) { "column" } }
        shape.vertical = listOf("margin", "page", "paragraph", "line").getOrElse((art.properties[0x392] ?: 0) - 1) { listOf("margin", "page", "paragraph").getOrElse(flags shr 3 and 3) { "paragraph" } }
        shape.behind = flags and 0x4000 != 0
        return shape.inline(area)
    }

    private val bodyAnchors by lazy { file.positions(BODY_ANCHORS, 26) }
    private val headerAnchors by lazy { file.positions(HEADER_ANCHORS, 26) }

    private fun drawn(art: Art, text: (Int) -> List<Block>, depth: Int): DrawnShape {
        val shape = DrawnShape(art.children.isNotEmpty() || art.bounds != null)
        shape.properties["shapeType"] = art.type.toString()
        for ((id, name) in NAMES) art.properties[id]?.let { shape.properties[name] = it.toString() }
        // i sì e i no stanno in un bit, e un altro dice se valgono
        fun flag(id: Int, bit: Int, name: String) = art.properties[id]?.let { if (it and (bit shl 16) != 0) shape.properties[name] = if (it and bit != 0) "1" else "0" }
        flag(0x1BF, 0x10, "fFilled")
        flag(0x1FF, 0x08, "fLine")
        val picture = art.properties[0x104]
        if (picture != null && picture > 0) shape.picture = stored.getOrNull(picture - 1)?.let { (stream, offset, size) -> pictures.address(stream, offset, size) } to crop(art)
        else if (art.type == PICTURE) shape.picture = null to ""
        if (art.text > 0 && depth <= MAX_DEPTH) shape.text = text(art.text)
        listOf("groupLeft", "groupTop", "groupRight", "groupBottom").forEachIndexed { i, name -> art.bounds?.let { shape.properties[name] = it[i].toString() } }
        listOf("relLeft", "relTop", "relRight", "relBottom").forEachIndexed { i, name -> art.anchor?.let { shape.properties[name] = it[i].toString() } }
        if (depth <= MAX_DEPTH) art.children.mapTo(shape.children) { drawn(it, text, depth + 1) }
        return shape
    }

    // il pezzo tagliato via da ogni lato, in sessantacinquemillesimi
    private fun crop(art: Art): String {
        val sides = listOf(0x100, 0x103, 0x101, 0x102).map { maxOf(0.0, (art.properties[it] ?: 0) / 65536.0 * 100) }
        return if (sides.all { it == 0.0 } || sides[0] + sides[2] >= 100 || sides[1] + sides[3] >= 100) "" else sides.joinToString(" ", "object-view-box:inset(", ");") { Css.number(it) + "%" }
    }

    /** L'immagine nella riga del testo che sta in `Data` da [offset]; null se lì c'è altro. */
    fun inline(offset: Int): Inline? {
        val head = pictures.read("Data", offset.toLong(), 68) ?: return null
        if (head.size < 68) return null
        val length = head.i32(0)
        val start = head.u16(4)
        if (length <= start || start < 44) return null
        fun size(goal: Int, scale: Int, before: Int, after: Int) =
            ((head.u16(goal) - head.u16(before).toShort() - head.u16(after).toShort()) / DocStyles.TWIPS * head.u16(scale) / 1000).takeIf { it > 0 }?.coerceAtMost(5000.0) ?: DEFAULT_SIZE
        val linked = head.u16(6) == LINKED
        // fra l'intestazione e il disegno di un'immagine collegata c'è il nome del file
        val skip = start + if (linked) 1 + (pictures.read("Data", offset.toLong() + start, 1)?.firstOrNull()?.toInt()?.and(0xFF) ?: 0) else 0
        val address = if (linked || head.u16(6) == SHAPE_FILE) pictures.address("Data", offset.toLong() + skip, length - skip) else null
        return Image(address, size(0x1C, 0x20, 0x24, 0x28), size(0x1E, 0x22, 0x26, 0x2A))
    }

    private companion object {
        const val DRAWINGS = 50
        const val BODY_ANCHORS = 40
        const val HEADER_ANCHORS = 41
        const val STORE = 0xF001
        const val GROUP = 0xF003
        const val SHAPE = 0xF004
        const val PICTURE = 75
        const val LINKED = 0x66
        const val SHAPE_FILE = 0x64
        const val MAX_DEPTH = 8
        const val DEFAULT_SIZE = 96.0
        val NAMES = mapOf(
            0x4 to "rotation", 0x81 to "dxTextLeft", 0x82 to "dyTextTop", 0x83 to "dxTextRight", 0x84 to "dyTextBottom", 0x87 to "anchorText", 0x181 to "fillColor", 0x1C0 to "lineColor", 0x1CB to "lineWidth", 0x1CE to "lineDashing",
            0x384 to "dxWrapDistLeft", 0x385 to "dyWrapDistTop", 0x386 to "dxWrapDistRight", 0x387 to "dyWrapDistBottom", 0x38F to "posh", 0x391 to "posv",
        )
    }
}
