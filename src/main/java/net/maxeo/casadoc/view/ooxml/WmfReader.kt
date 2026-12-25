package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.ooxml.MetafileCanvas.Arc
import net.maxeo.casadoc.view.ooxml.MetafileCanvas.Companion.color

/** Legge i comandi di un WMF, che comincia a [start] (dopo l'eventuale intestazione «placeable»), e li ripete sul foglio. */
internal class WmfReader(data: ByteArray, private val start: Int) {
    private val all = Record(data, 0, data.size)
    private val canvas = MetafileCanvas()
    private val objects = ArrayList<Any?>()

    fun svg(): String? {
        // la misura del disegno è quella della prima finestra, o il riquadro dell'intestazione
        val box = if (start == 0) null else DoubleArray(4) { all.i16(6 + it * 2).toDouble() }.takeIf { it[0] != it[2] && it[1] != it[3] }
        var width = 0.0
        var height = 0.0
        records { function, r ->
            if (function == 0x020C && r.i16(0) != 0 && r.i16(2) != 0) {
                width = r.i16(2).toDouble()
                height = r.i16(0).toDouble()
            }
            width == 0.0
        }
        val s = canvas.s
        s.mode = 8
        if (width == 0.0 && box != null) {
            s.windowX = box[0]
            s.windowY = box[1]
            width = box[2] - box[0]
            height = box[3] - box[1]
        }
        val sized = width != 0.0
        if (sized) {
            s.windowWidth = width
            s.windowHeight = height
            s.viewWidth = Math.abs(width)
            s.viewHeight = Math.abs(height)
            canvas.hairline = maxOf(s.viewWidth, s.viewHeight) / 800
        }
        canvas.remap()
        records { function, r ->
            if (function != LINE_TO) canvas.flush()
            read(function, r)
            !canvas.full
        }
        canvas.flush()

        val x = if (sized) 0.0 else canvas.left
        val y = if (sized) 0.0 else canvas.top
        val w = if (sized) Math.abs(width) else canvas.right - canvas.left
        val h = if (sized) Math.abs(height) else canvas.bottom - canvas.top
        val inch = if (start == 0) 0 else all.u16(14)
        if (box != null && inch > 0) return canvas.svg(x, y, w, h, Math.abs(box[2] - box[0]) * 96 / inch, Math.abs(box[3] - box[1]) * 96 / inch)
        // senza intestazione non si sa quanto è grande: al più mezza pagina
        val scale = minOf(1.0, 500 / maxOf(w, h))
        return canvas.svg(x, y, w, h, w * scale, h * scale)
    }

    /** Dà i comandi uno a uno, finché [each] risponde vero. */
    private fun records(each: (Int, Record) -> Boolean) {
        var at = start + all.u16(start + 2) * 2
        var n = 0
        while (at + 6 <= all.size && n++ < MAX_RECORDS) {
            val words = all.i32(at)
            val function = all.u16(at + 4)
            if (words < 3 || words > (all.size - at) / 2 || function == 0) return
            try {
                if (!each(function, all.part(at + 6, words * 2 - 6))) return
            } catch (_: IndexOutOfBoundsException) {
            } catch (_: ArithmeticException) {
            }
            at += words * 2
        }
    }

    private fun read(function: Int, r: Record) {
        val c = canvas
        val s = c.s
        // i parametri sono scritti dall'ultimo al primo
        fun n(i: Int) = r.i16(i * 2).toDouble()
        when (function) {
            0x020B -> { s.windowX = n(1); s.windowY = n(0); c.remap() }
            0x020C -> { s.windowWidth = n(1); s.windowHeight = n(0); c.remap() }
            0x020F -> { s.windowX += n(1); s.windowY += n(0); c.remap() }
            0x0410 -> {
                if (n(0) == 0.0 || n(2) == 0.0) return
                s.windowHeight *= n(1) / n(0)
                s.windowWidth *= n(3) / n(2)
                c.remap()
            }
            0x001E -> c.save()
            0x0127 -> c.restore(r.i16(0))

            0x0102 -> s.opaque = r.u16(0) == 2
            0x0106 -> s.winding = r.u16(0) == 2
            0x012E -> s.align = r.u16(0)
            0x0201 -> s.backColor = color(r.i32(0))
            0x0209 -> s.textColor = color(r.i32(0))
            0x012D -> select(r.u16(0))
            0x01F0 -> r.u16(0).let { if (it < objects.size) objects[it] = null }
            0x02FA -> create { Pen(if (r.u16(0) and 15 == 5) null else color(r.i32(6)), n(1), r.u16(0)) }
            0x02FB -> create { font(r) }
            0x02FC -> create { c.brush(r.u16(0), r.i32(2), r.u16(6)) }
            0x0142 -> create { c.brush(MetafileBitmap.packed(r.part(4))) }
            0x01F9 -> create { Brush("#808080") }
            0x06FF -> create { region(r) }
            0x00F7 -> create { Unit }

            0x0214 -> c.moveTo(n(1), n(0))
            LINE_TO -> c.lineTo(n(1), n(0))
            0x041F -> c.fill(n(3), n(2), n(3) + 1, n(2) + 1, color(r.i32(0)))
            0x0324 -> points(r, 2, r.u16(0)).let { c.polygons(it, intArrayOf(it.size / 2), true) }
            0x0325 -> points(r, 2, r.u16(0)).let { c.polygons(it, intArrayOf(it.size / 2), false) }
            0x0538 -> {
                val counts = IntArray(r.u16(0)) { r.u16(2 + it * 2) }
                c.polygons(points(r, 2 + counts.size * 2, counts.sum()), counts, true)
            }
            0x0418 -> c.ellipse(n(3), n(2), n(1), n(0))
            0x041B -> c.rectangle(n(3), n(2), n(1), n(0))
            0x061C -> c.roundRectangle(n(5), n(4), n(3), n(2), n(1), n(0))
            0x0817, 0x081A, 0x0830 -> c.arc(n(7), n(6), n(5), n(4), n(3), n(2), n(1), n(0), when (function) { 0x0817 -> Arc.OPEN; 0x081A -> Arc.PIE; else -> Arc.CHORD })
            0x0228 -> (objects.getOrNull(r.u16(0)) as? Region)?.let { c.region(it, (objects.getOrNull(r.u16(2)) as? Brush)?.fill) }
            0x012B -> (objects.getOrNull(r.u16(0)) as? Region)?.let { c.region(it, s.brush.fill) }

            0x0415 -> c.excludeClip(n(3), n(2), n(1), n(0))
            0x0416 -> c.intersectClip(n(3), n(2), n(1), n(0))
            0x012C -> c.clipRegion((objects.getOrNull(r.u16(0)) as? Region)?.let(::mapped), 5)

            0x061D -> pattern(n(5), n(4), n(3), n(2), r.i32(0))
            // senza immagine c'è una parola in più, e si riempie soltanto
            0x0940, 0x0922 -> if (r.size <= 18) pattern(n(8), n(7), n(6), n(5), r.i32(0)) else if (function == 0x0940) image(r, 16, n(7), n(6), n(5), n(4), n(3), n(2), n(5), n(4))
            0x0B41, 0x0B23 -> if (r.size <= 22) pattern(n(10), n(9), n(8), n(7), r.i32(0)) else if (function == 0x0B41) image(r, 20, n(9), n(8), n(7), n(6), n(5), n(4), n(3), n(2))
            0x0F43 -> image(r, 22, n(10), n(9), n(8), n(7), n(6), n(5), n(4), n(3), true)
            0x0D33 -> MetafileBitmap.packed(r.part(18))?.let { c.image(it, n(8), n(7), n(6), n(5), n(4), if (it.bottomUp) it.height - n(3) - n(5) else n(3), n(6), n(5)) }

            0x0521 -> {
                val length = r.u16(0)
                val end = 2 + length + length % 2
                c.text(MetafileText.decode(r.part(2, length), s.font), r.i16(end + 2).toDouble(), r.i16(end).toDouble(), 0.0)
            }
            0x0A32 -> text(r)
        }
    }

    /** Un oggetto nuovo prende il primo posto libero; anche se è rovinato il posto lo occupa, se no gli altri si scambiano. */
    private fun create(make: () -> Any) {
        val item = runCatching(make).getOrDefault(Unit)
        val free = objects.indexOfFirst { it == null }
        if (free >= 0) objects[free] = item else if (objects.size < MAX_OBJECTS) objects += item
    }

    private fun select(id: Int) = when (val item = objects.getOrNull(id)) {
        is Pen -> canvas.s.pen = item
        is Brush -> canvas.s.brush = item
        is Font -> canvas.s.font = item
        is Region -> canvas.clipRegion(mapped(item), 5)
        else -> {}
    }

    private fun font(r: Record): Font {
        val font = Font(r.i16(0).toDouble(), r.i16(8), r.u8(10) != 0, r.u8(11) != 0, r.u8(12) != 0, r.u8(13), "", r.i16(4) / 10.0)
        val face = r.part(18, minOf(32, r.size - 18))
        val name = MetafileText.decode(face, font).substringBefore('\u0000')
        return Font(font.height, font.weight, font.italic, font.underline, font.strike, font.charset, name, font.angle)
    }

    private fun points(r: Record, from: Int, count: Int): DoubleArray {
        r.part(from, count * 4)
        return DoubleArray(count * 2) { r.i16(from + it * 2).toDouble() }
    }

    /** Una regione è fatta di fasce, ognuna coi suoi tratti da sinistra a destra. */
    private fun region(r: Record): Region {
        val boxes = ArrayList<DoubleArray>()
        var at = 22
        repeat(r.u16(10)) {
            val count = r.u16(at)
            for (i in 0 until count / 2) boxes += doubleArrayOf(r.i16(at + 6 + i * 4).toDouble(), r.i16(at + 2).toDouble(), r.i16(at + 8 + i * 4).toDouble(), r.i16(at + 4).toDouble())
            at += 8 + count * 2
        }
        return Region(boxes)
    }

    private fun mapped(region: Region): Region {
        val m = canvas.s.matrix
        return Region(region.boxes.map { (l, t, r, b) -> doubleArrayOf(m.x(l, t), m.y(l, t), m.x(r, b), m.y(r, b)) })
    }

    private fun image(r: Record, at: Int, x: Double, y: Double, w: Double, h: Double, sx: Double, sy: Double, sw: Double, sh: Double, fromBottom: Boolean = false) {
        val b = MetafileBitmap.packed(r.part(at)) ?: return
        canvas.image(b, x, y, w, h, sx, if (fromBottom && b.bottomUp && sh > 0) b.height - sy - sh else sy, sw, sh, r.i32(0))
    }

    private fun pattern(x: Double, y: Double, w: Double, h: Double, rop: Int) = canvas.fill(x, y, x + w, y + h, canvas.patternFill(rop))

    private fun text(r: Record) {
        val length = r.u16(4)
        val options = r.u16(6)
        val box = if (options and 6 != 0) DoubleArray(4) { r.i16(8 + it * 2).toDouble() } else null
        val at = if (box == null) 8 else 16
        val dx = at + length + length % 2
        val advance = if (length == 0 || dx + length * 2 > r.size) 0.0 else (0 until length).sumOf { r.i16(dx + it * 2).toDouble() }
        canvas.text(if (options and 0x10 != 0) "" else MetafileText.decode(r.part(at, length), canvas.s.font), r.i16(2).toDouble(), r.i16(0).toDouble(), maxOf(0.0, advance), options, box)
    }

    private companion object {
        const val LINE_TO = 0x0213
        const val MAX_RECORDS = 300_000
        const val MAX_OBJECTS = 65_536
    }
}
