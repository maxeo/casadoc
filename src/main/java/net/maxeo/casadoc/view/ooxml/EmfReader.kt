package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.ooxml.MetafileCanvas.Arc
import net.maxeo.casadoc.view.ooxml.MetafileCanvas.Companion.color

/** Legge i comandi di un EMF e li ripete sul foglio. Quelli che non conosce li salta. */
internal class EmfReader(private val data: ByteArray) {
    private val canvas = MetafileCanvas()
    private val objects = HashMap<Int, Any>()

    fun svg(): String? {
        val h = Record(data, 0, data.size)
        // il riquadro è in centesimi di millimetro, il resto in punti del dispositivo di chi l'ha disegnato
        val dotsX = h.i32(72) / h.i32(80).toDouble()
        val dotsY = h.i32(76) / h.i32(84).toDouble()
        val frame = DoubleArray(4) { h.i32(24 + it * 4) / 100.0 }
        val known = dotsX > 0 && dotsY > 0 && dotsX < 1e6 && dotsY < 1e6 && frame[2] > frame[0] && frame[3] > frame[1]
        if (known) {
            canvas.dotsX = dotsX
            canvas.dotsY = dotsY
        }
        val x = if (known) frame[0] * dotsX else h.i32(8).toDouble()
        val y = if (known) frame[1] * dotsY else h.i32(12).toDouble()
        val width = if (known) (frame[2] - frame[0]) * dotsX else h.i32(16) - x + 1
        val height = if (known) (frame[3] - frame[1]) * dotsY else h.i32(20) - y + 1
        canvas.hairline = maxOf(1.0, maxOf(width, height) / 800)

        var at = 0
        var records = 0
        while (at + 8 <= data.size && records++ < MAX_RECORDS && !canvas.full) {
            val type = h.i32(at)
            val size = h.i32(at + 4)
            if (size < 8 || size > data.size - at || type == END) break
            if (type != LINE_TO) canvas.flush()
            // un comando rovinato non toglie gli altri
            try {
                read(type, h.part(at, size))
            } catch (_: IndexOutOfBoundsException) {
            } catch (_: ArithmeticException) {
            }
            at += size
        }
        return canvas.svg(x, y, width, height, if (known) (frame[2] - frame[0]) * 96 / 25.4 else width, if (known) (frame[3] - frame[1]) * 96 / 25.4 else height)
    }

    private fun read(type: Int, r: Record) {
        val c = canvas
        val s = c.s
        fun n(o: Int) = r.i32(o).toDouble()
        when (type) {
            // misure
            9 -> { s.windowWidth = n(8); s.windowHeight = n(12); c.remap() }
            10 -> { s.windowX = n(8); s.windowY = n(12); c.remap() }
            11 -> { s.viewWidth = n(8); s.viewHeight = n(12); c.remap() }
            12 -> { s.viewX = n(8); s.viewY = n(12); c.remap() }
            17 -> { s.mode = r.i32(8); c.remap() }
            31 -> { s.viewWidth *= ratio(r, 8); s.viewHeight *= ratio(r, 16); c.remap() }
            32 -> { s.windowWidth *= ratio(r, 8); s.windowHeight *= ratio(r, 16); c.remap() }
            35 -> { s.world = matrix(r, 8); c.remap() }
            36 -> {
                when (r.i32(32)) {
                    1 -> s.world = Matrix.IDENTITY
                    2 -> s.world = matrix(r, 8).then(s.world)
                    3 -> s.world = s.world.then(matrix(r, 8))
                    4 -> s.world = matrix(r, 8)
                }
                c.remap()
            }
            33 -> c.save()
            34 -> c.restore(r.i32(8))

            // stato e oggetti
            18 -> s.opaque = r.i32(8) == 2
            19 -> s.winding = r.i32(8) == 2
            22 -> s.align = r.i32(8)
            24 -> s.textColor = color(r.i32(8))
            25 -> s.backColor = color(r.i32(8))
            57 -> s.clockwise = r.i32(8) == 2
            37 -> select(r.i32(8))
            38 -> keep(r, Pen(if (r.i32(12) and 15 == 5) null else color(r.i32(24)), n(16), r.i32(12)))
            95 -> keep(r, Pen(if (r.i32(28) and 15 == 5 || r.i32(36) == 1) null else color(r.i32(40)), n(32), r.i32(28)))
            39 -> keep(r, c.brush(r.i32(12), r.i32(16), r.i32(20)))
            93, 94 -> keep(r, c.brush(bitmap(r, 16)))
            40 -> objects.remove(r.i32(8))
            82 -> keep(r, font(r))

            // tracciati
            59 -> c.beginPath()
            60 -> c.endPath()
            61 -> c.closeFigure()
            62 -> c.drawPath(true, false)
            63 -> c.drawPath(true, true)
            64 -> c.drawPath(false, true)
            67 -> c.clipPath(r.i32(8))
            68 -> c.abortPath()

            // linee e forme
            27 -> c.moveTo(n(8), n(12))
            LINE_TO -> c.lineTo(n(8), n(12))
            15 -> c.fill(n(8), n(12), n(8) + 1, n(12) + 1, color(r.i32(16)))
            2, 85 -> c.curves(points(r, type > 80))
            3, 86 -> points(r, type > 80).let { c.polygons(it, intArrayOf(it.size / 2), true) }
            4, 87 -> points(r, type > 80).let { c.polygons(it, intArrayOf(it.size / 2), false) }
            5, 88 -> c.curvesTo(points(r, type > 80))
            6, 89 -> c.linesTo(points(r, type > 80))
            7, 90 -> polygons(r, type > 80, false)
            8, 91 -> polygons(r, type > 80, true)
            56, 92 -> mixed(r, type > 80)
            41 -> {
                val sweep = -Math.toRadians(r.f32(24))
                c.arc(n(8), n(12), n(16), n(16), -Math.toRadians(r.f32(20)), sweep.coerceIn(-100.0, 100.0), Arc.JOINED)
            }
            42 -> c.ellipse(n(8), n(12), n(16), n(20))
            43 -> c.rectangle(n(8), n(12), n(16), n(20))
            44 -> c.roundRectangle(n(8), n(12), n(16), n(20), n(24), n(28))
            45, 46, 47, 55 -> c.arc(n(8), n(12), n(16), n(20), n(24), n(28), n(32), n(36), when (type) { 45 -> Arc.OPEN; 46 -> Arc.CHORD; 47 -> Arc.PIE; else -> Arc.JOINED })
            71 -> c.region(region(r.part(32)), (objects[r.i32(28)] as? Brush)?.fill)
            74 -> c.region(region(r.part(28)), s.brush.fill)
            118 -> gradient(r)

            // ritaglio
            29 -> c.excludeClip(n(8), n(12), n(16), n(20))
            30 -> c.intersectClip(n(8), n(12), n(16), n(20))
            75 -> c.clipRegion(if (r.i32(8) == 0) null else region(r.part(16)), r.i32(12))

            // immagini
            76, 77, 78, 114, 116 -> blit(type, r)
            79 -> bitmap(r, 96)?.let { c.image(it, DoubleArray(6) { i -> n(24 + i * 4) }, n(48), n(52), n(56), n(60)) }
            80 -> bitmap(r, 48)?.let { dib(it, r, n(40), n(44), MetafileCanvas.SRCCOPY) }
            81 -> if (r.i32(52) == 0) pattern(n(24), n(28), n(72), n(76), r.i32(68)) else bitmap(r, 48)?.let { dib(it, r, n(72), n(76), r.i32(68)) }

            // testo
            83, 84 -> text(r, type == 84)
            108 -> {
                val options = r.i32(20)
                val at = if (options and 0x100 != 0) 36 else 52
                val narrow = options and 0x200 != 0
                val part = r.part(at, count(r.i32(16)) * if (narrow) 1 else 2)
                if (options and GLYPHS == 0) c.text(if (narrow) MetafileText.decode(part, s.font) else MetafileText.wide(part), n(8), n(12), 0.0)
            }
        }
    }

    private fun ratio(r: Record, o: Int): Double = r.i32(o).toDouble() / r.i32(o + 4).also { if (it == 0) throw ArithmeticException() }

    private fun matrix(r: Record, o: Int) = Matrix(r.f32(o), r.f32(o + 4), r.f32(o + 8), r.f32(o + 12), r.f32(o + 16), r.f32(o + 20))

    private fun count(n: Int) = if (n in 0..MAX_POINTS) n else throw IndexOutOfBoundsException()

    private fun keep(r: Record, item: Any) {
        objects[r.i32(8)] = item
    }

    private fun select(id: Int) {
        val item = if (id < 0) STOCK[id and 0xFFFF] else objects[id]
        when (item) {
            is Pen -> canvas.s.pen = item
            is Brush -> canvas.s.brush = item
            is Font -> canvas.s.font = item
        }
    }

    private fun font(r: Record): Font {
        val face = MetafileText.wide(r.part(40, 64)).substringBefore('\u0000')
        return Font(r.i32(12).toDouble(), r.i32(28), r.u8(32) != 0, r.u8(33) != 0, r.u8(34) != 0, r.u8(35), face, r.i32(20) / 10.0)
    }

    private fun points(r: Record, small: Boolean, from: Int = 28, count: Int = count(r.i32(24))): DoubleArray {
        r.part(from, count * if (small) 4 else 8)
        return DoubleArray(count * 2) { (if (small) r.i16(from + it * 2) else r.i32(from + it * 4)).toDouble() }
    }

    private fun polygons(r: Record, small: Boolean, closed: Boolean) {
        val lines = count(r.i32(24))
        r.part(32, lines * 4)
        val counts = IntArray(lines) { count(r.i32(32 + it * 4)) }
        val all = points(r, small, 32 + lines * 4, count(r.i32(28)))
        if (counts.sumOf { it.toLong() } * 2 <= all.size) canvas.polygons(all, counts, closed)
    }

    /** PolyDraw: per ogni punto dice se è uno spostamento, una linea o parte di una curva. */
    private fun mixed(r: Record, small: Boolean) {
        val p = points(r, small)
        val kinds = 28 + p.size * if (small) 2 else 4
        var i = 0
        while (i < p.size / 2) {
            val kind = r.u8(kinds + i)
            when (kind and 6) {
                6 -> canvas.moveTo(p[i * 2], p[i * 2 + 1])
                2 -> canvas.lineTo(p[i * 2], p[i * 2 + 1])
                4 -> {
                    if (i + 3 > p.size / 2) return
                    canvas.curvesTo(p.copyOfRange(i * 2, i * 2 + 6))
                    i += 2
                }
            }
            if (r.u8(kinds + i) and 1 != 0) canvas.closeFigure()
            i++
        }
    }

    private fun region(r: Record): Region {
        val boxes = count(r.i32(8))
        val from = r.i32(0)
        r.part(from, boxes * 16)
        return Region(List(boxes) { b -> DoubleArray(4) { r.i32(from + b * 16 + it * 4).toDouble() } })
    }

    private fun gradient(r: Record) {
        val vertices = count(r.i32(24))
        val shapes = count(r.i32(28))
        val mode = r.i32(32)
        val index = 36 + vertices * 16
        fun at(v: Int, o: Int) = 36 + (if (v in 0 until vertices) v else throw IndexOutOfBoundsException()) * 16 + o
        fun shade(vararg v: Int) = "#" + (0..2).joinToString("") { k -> "%02x".format(v.sumOf { r.u16(at(it, 8 + k * 2)) shr 8 } / v.size) }
        for (i in 0 until shapes) {
            if (mode == 2) {
                // un triangolo sfumato: un colore solo, quello di mezzo
                val v = IntArray(3) { r.i32(index + i * 12 + it * 4) }
                val before = canvas.s.brush
                val pen = canvas.s.pen
                canvas.s.brush = Brush(shade(*v))
                canvas.s.pen = Pen(null)
                canvas.polygons(DoubleArray(6) { r.i32(at(v[it / 2], it % 2 * 4)).toDouble() }, intArrayOf(3), true)
                canvas.s.brush = before
                canvas.s.pen = pen
            } else {
                val a = r.i32(index + i * 8)
                val b = r.i32(index + i * 8 + 4)
                canvas.gradient(r.i32(at(a, 0)).toDouble(), r.i32(at(a, 4)).toDouble(), r.i32(at(b, 0)).toDouble(), r.i32(at(b, 4)).toDouble(), shade(a), shade(b), mode == 1)
            }
        }
    }

    /** L'immagine descritta dai quattro numeri a [o]: dove e quanto è lunga l'intestazione, dove e quanti sono i punti. */
    private fun bitmap(r: Record, o: Int, alpha: Boolean = false, clear: Int? = null): MetafileBitmap? =
        if (r.i32(o + 4) == 0) null else MetafileBitmap.read(r.part(r.i32(o), r.i32(o + 4)), r.part(r.i32(o + 8), r.i32(o + 12)), alpha, clear)

    private fun blit(type: Int, r: Record) {
        fun n(o: Int) = r.i32(o).toDouble()
        val mode = r.i32(40)
        if (r.i32(88) == 0) return pattern(n(24), n(28), n(32), n(36), mode)
        val opacity = if (type == 114) (mode shr 16 and 0xFF) / 255.0 else 1.0
        val alpha = type == 114 && mode ushr 24 == 1
        // il colore trasparente di Windows ha il rosso in basso, i punti in alto
        val clear = if (type == 116) Integer.reverseBytes(mode) ushr 8 else null
        val b = bitmap(r, 84, alpha, clear) ?: return
        val stretched = type != 76 && type != 78
        canvas.image(b, n(24), n(28), n(32), n(36), n(44), n(48), if (stretched) n(100) else n(32), if (stretched) n(104) else n(36), if (type == 114 || type == 116 || type == 78) MetafileCanvas.SRCCOPY else mode, opacity)
    }

    /** StretchDIBits conta le righe dal basso, se l'immagine è scritta così. */
    private fun dib(b: MetafileBitmap, r: Record, width: Double, height: Double, rop: Int) {
        val h = r.i32(44).toDouble()
        val y = r.i32(36).toDouble()
        canvas.image(b, r.i32(24).toDouble(), r.i32(28).toDouble(), width, height, r.i32(32).toDouble(), if (b.bottomUp && h > 0) b.height - y - h else y, r.i32(40).toDouble(), h, rop)
    }

    private fun pattern(x: Double, y: Double, w: Double, h: Double, rop: Int) = canvas.fill(x, y, x + w, y + h, canvas.patternFill(rop))

    private fun text(r: Record, wide: Boolean) {
        val count = count(r.i32(44))
        val options = r.i32(52)
        val box = if (options and 6 != 0) DoubleArray(4) { r.i32(56 + it * 4).toDouble() } else null
        // i numeri dei disegni del carattere non dicono che lettere sono
        val text = if (count == 0 || options and GLYPHS != 0) "" else r.part(r.i32(48), if (wide) count * 2 else count).let { if (wide) MetafileText.wide(it) else MetafileText.decode(it, canvas.s.font) }
        val dx = r.i32(72)
        val step = if (options and 0x2000 != 0) 8 else 4
        val advance = if (dx <= 0 || dx + count * step > r.size) 0.0 else (0 until count).sumOf { r.i32(dx + it * step).toDouble() }
        canvas.text(text, r.i32(36).toDouble(), r.i32(40).toDouble(), maxOf(0.0, advance), options, box)
    }

    companion object {
        const val SIGNATURE = 0x464D4520
        private const val END = 14
        private const val LINE_TO = 54
        private const val GLYPHS = 0x10
        private const val MAX_RECORDS = 300_000
        private const val MAX_POINTS = 500_000

        /** Gli oggetti che Windows ha già pronti. */
        private val STOCK = mapOf(
            0 to Brush("#ffffff"), 1 to Brush("#c0c0c0"), 2 to Brush("#808080"), 3 to Brush("#404040"), 4 to Brush("#000000"), 5 to Brush(null), 18 to Brush("#ffffff"),
            6 to Pen("#ffffff"), 7 to Pen("#000000"), 8 to Pen(null), 19 to Pen("#000000"),
        ) + (10..17).associateWith { Font(weight = if (it == 13) 700 else 400) }
    }
}
