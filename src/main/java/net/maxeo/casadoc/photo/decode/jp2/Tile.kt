package net.maxeo.casadoc.photo.decode.jp2

import java.io.IOException
import java.util.stream.IntStream

/** Una piastrella: ne legge i pacchetti e ne ricostruisce le componenti, ridotte di [drop] livelli. */
internal class Tile(private val stream: Codestream, private val index: Int, private val drop: Int) {
    private val rules = stream.rules(index) ?: throw IOException("piastrella mancante")
    val x0 = maxOf(stream.x0, stream.tileX + index % stream.across * stream.tileWidth)
    val y0 = maxOf(stream.y0, stream.tileY + index / stream.across * stream.tileHeight)
    val x1 = minOf(stream.x1, stream.tileX + (index % stream.across + 1) * stream.tileWidth)
    val y1 = minOf(stream.y1, stream.tileY + (index / stream.across + 1) * stream.tileHeight)
    private val codings = stream.components.indices.map { rules.codings[it] ?: rules.coding ?: throw IOException("codifica mancante") }
    private val components = stream.components.indices.map { levels(it) }

    private fun up(v: Long, by: Long) = Math.floorDiv(v + by - 1, by)

    private fun levels(c: Int): List<Level> {
        val component = stream.components[c]
        val coding = codings[c]
        val steps = rules.stepping[c] ?: rules.steps ?: throw IOException("passi mancanti")
        val tx0 = up(x0, component.dx.toLong())
        val ty0 = up(y0, component.dy.toLong())
        val tx1 = up(x1, component.dx.toLong())
        val ty1 = up(y1, component.dy.toLong())
        return (0..coding.levels).map { r ->
            val scale = coding.levels - r
            val rx0 = up(tx0, 1L shl scale)
            val ry0 = up(ty0, 1L shl scale)
            val rx1 = up(tx1, 1L shl scale)
            val ry1 = up(ty1, 1L shl scale)
            val px = coding.zones?.get(r)?.and(15) ?: 15
            val py = coding.zones?.get(r)?.shr(4) ?: 15
            if (r > 0 && (px == 0 || py == 0)) throw IOException("zone")
            val firstX = rx0 shr px
            val firstY = ry0 shr py
            val zonesX = if (rx1 > rx0) (up(rx1, 1L shl px) - firstX).toInt() else 0
            val zonesY = if (ry1 > ry0) (up(ry1, 1L shl py) - firstY).toInt() else 0
            if (zonesX.toLong() * zonesY > 1_000_000) throw IOException("zone")
            val bands = (if (r == 0) listOf(0) else listOf(1, 2, 3)).map { kind ->
                val nb = if (r == 0) scale else scale + 1
                fun edge(v: Long, high: Int) = up(v - if (high == 1) 1L shl (nb - 1) else 0, 1L shl nb)
                val hx = kind and 1
                val hy = kind shr 1
                val bx0 = edge(tx0, hx)
                val by0 = edge(ty0, hy)
                val bx1 = edge(tx1, hx)
                val by1 = edge(ty1, hy)
                // nelle bande alte una zona copre metà punti
                val half = if (r == 0) 0 else 1
                val cw = minOf(coding.blockX, px - half)
                val ch = minOf(coding.blockY, py - half)
                val number = if (r == 0) 0 else 3 * (r - 1) + kind
                val raw = if (steps.kind == 1) steps.values.getOrElse(0) { 0 }.let { v -> (v shr 11).let { maxOf(0, if (r == 0) it else it - r + 1) } shl 11 or (v and 0x7ff) }
                else steps.values.getOrNull(number) ?: throw IOException("passi")
                val exponent = raw shr 11
                val gain = if (kind == 0) 0 else if (kind == 3) 2 else 1
                val step = if (coding.exact) 1f else Math.scalb(1f + (raw and 0x7ff) / 2048f, component.precision + gain - exponent)
                val zones = List(zonesX * zonesY) { z ->
                    val zx0 = maxOf(bx0, (firstX + z % zonesX) shl (px - half))
                    val zy0 = maxOf(by0, (firstY + z / zonesX) shl (py - half))
                    val zx1 = minOf(bx1, (firstX + z % zonesX + 1) shl (px - half))
                    val zy1 = minOf(by1, (firstY + z / zonesX + 1) shl (py - half))
                    if (zx1 <= zx0 || zy1 <= zy0) Zone(0, 0, emptyList()) else {
                        val cx0 = zx0 shr cw
                        val cy0 = zy0 shr ch
                        val columns = (up(zx1, 1L shl cw) - cx0).toInt()
                        val rows = (up(zy1, 1L shl ch) - cy0).toInt()
                        Zone(columns, rows, List(columns * rows) { i ->
                            val x = maxOf(zx0, (cx0 + i % columns) shl cw)
                            val y = maxOf(zy0, (cy0 + i / columns) shl ch)
                            CodeBlock((x - bx0).toInt(), (y - by0).toInt(), (minOf(zx1, (cx0 + i % columns + 1) shl cw) - x).toInt(), (minOf(zy1, (cy0 + i / columns + 1) shl ch) - y).toInt(), kind)
                        })
                    }
                }
                val lowX = up(tx0, 1L shl nb).let { up(tx1, 1L shl nb) - it }.toInt()
                val lowY = up(ty0, 1L shl nb).let { up(ty1, 1L shl nb) - it }.toInt()
                Band(kind, if (hx == 1) lowX else 0, if (hy == 1) lowY else 0, steps.guard + exponent - 1 + rules.shifts[c], step, zones)
            }
            Level((rx1 - rx0).toInt(), (ry1 - ry0).toInt(), (rx0 and 1).toInt(), (ry0 and 1).toInt(), zonesX, zonesY, bands,
                LongArray(zonesX) { maxOf(x0, (firstX + it shl px shl scale) * component.dx) }, LongArray(zonesY) { maxOf(y0, (firstY + it shl py shl scale) * component.dy) })
        }
    }

    // ---------------------------------------------------------------- pacchetti

    private class Packet(val component: Int, val level: Int, val zone: Int, val layer: Int, val x: Long, val y: Long)

    private fun packets(course: Course): Sequence<Packet> {
        val some = ArrayList<Packet>()
        for (c in course.component until minOf(course.componentEnd, components.size)) for ((r, l) in components[c].withIndex()) if (r in course.level until course.levelEnd) {
            for (z in 0 until l.zonesX * l.zonesY) some += Packet(c, r, z, 0, l.refX[z % l.zonesX], l.refY[z / l.zonesX])
        }
        val layers = minOf(course.layers, rules.layers)
        fun every(list: List<Packet>) = list.asSequence().flatMap { p -> (0 until layers).asSequence().map { Packet(p.component, p.level, p.zone, it, 0, 0) } }
        return when (course.order) {
            0 -> some.sortedWith(compareBy({ it.level }, { it.component }, { it.zone })).let { s -> (0 until layers).asSequence().flatMap { l -> s.asSequence().map { Packet(it.component, it.level, it.zone, l, 0, 0) } } }
            1 -> some.sortedWith(compareBy({ it.level }, { it.component }, { it.zone })).groupBy { it.level }.asSequence().flatMap { (_, s) ->
                (0 until layers).asSequence().flatMap { l -> s.asSequence().map { Packet(it.component, it.level, it.zone, l, 0, 0) } }
            }
            2 -> every(some.sortedWith(compareBy({ it.level }, { it.y }, { it.x }, { it.component }, { it.zone })))
            3 -> every(some.sortedWith(compareBy({ it.y }, { it.x }, { it.component }, { it.level }, { it.zone })))
            4 -> every(some.sortedWith(compareBy({ it.component }, { it.y }, { it.x }, { it.level }, { it.zone })))
            else -> throw IOException("ordine")
        }
    }

    private fun readPackets() {
        val data = stream.data(index)
        var at = 0
        var seen = 0
        val courses = rules.courses.ifEmpty { listOf(Course(0, 0, rules.layers, 33, components.size, rules.order)) }
        try {
            for (course in courses) for (p in packets(course)) {
                if (++seen and 0xfff == 0) stream.checkTime()
                val level = components[p.component][p.level]
                if (p.layer < level.layers[p.zone]) continue
                level.layers[p.zone] = p.layer + 1
                if (at >= data.size) return
                at = packet(data, at, level, p.zone, p.layer, codings[p.component].style, p.level <= codings[p.component].levels - drop)
            }
        } catch (e: IOException) {
            // interrotto: si ricostruisce con quello che è arrivato
        }
    }

    private fun packet(data: ByteArray, from: Int, level: Level, zone: Int, layer: Int, style: Int, wanted: Boolean): Int {
        var at = from
        fun marker(v: Int) = at + 1 < data.size && data[at] == 0xff.toByte() && data[at + 1] == v.toByte()
        if (marker(0x91)) at += 6
        val bits = PacketBits(data, at, data.size)
        val bodies = ArrayList<Pair<Segment, Int>>()
        if (bits.bit() == 1) for (band in level.bands) {
            val z = band.zones[zone]
            for ((i, b) in z.blocks.withIndex()) {
                val x = i % z.columns
                val y = i / z.columns
                if (!(if (b.included) bits.bit() == 1 else z.inclusion!!.below(x, y, layer + 1, bits))) continue
                if (!b.included) {
                    b.included = true
                    b.planes = band.planes - z.empty!!.value(x, y, bits)
                }
                var passes = when {
                    bits.bit() == 0 -> 1
                    bits.bit() == 0 -> 2
                    else -> bits.bits(2).let { a -> if (a < 3) 3 + a else bits.bits(5).let { c -> if (c < 31) 6 + c else 37 + bits.bits(7) } }
                }
                while (bits.bit() == 1) if (++b.lengthBits > 32) throw IOException("lunghezza")
                while (passes > 0) {
                    var s = b.segments.lastOrNull()
                    if (s == null || s.passes >= s.limit) {
                        // i passi «pigri»: dieci insieme, poi due scritti in chiaro e uno no
                        val limit = if (style and 4 != 0) 1 else if (style and 1 != 0) (if (s == null) 10 else if (s.limit == 2) 1 else 2) else Int.MAX_VALUE
                        s = Segment(limit)
                        b.segments += s
                    }
                    val n = minOf(passes, s.limit - s.passes)
                    val length = bits.bits(minOf(31, b.lengthBits + 31 - Integer.numberOfLeadingZeros(n)))
                    s.passes += n
                    passes -= n
                    bodies += s to length
                }
            }
        }
        bits.align()
        at = bits.at
        if (marker(0x92)) at += 2
        for ((s, length) in bodies) {
            if (length < 0) throw IOException("lunghezza")
            if (wanted) s.add(data, minOf(at, data.size), minOf(length, maxOf(0, data.size - at)))
            at += length
            if (at < 0) throw IOException("lunghezza")
        }
        return at
    }

    // ---------------------------------------------------------------- dai coefficienti ai punti

    /** Le componenti, coi colori ancora mescolati se [mixed]. */
    fun decode(): List<Plane> {
        readPackets()
        val planes = components.mapIndexed { c, all ->
            val coding = codings[c]
            val keep = all.take(maxOf(1, all.size - drop))
            val top = keep.last()
            val plane = Plane(top.width, top.height, coding.exact)
            val blocks = keep.flatMap { l -> l.bands.flatMap { b -> b.zones.flatMap { z -> z.blocks.filter { it.segments.isNotEmpty() }.map { b to it } } } }
            val workers = ThreadLocal.withInitial { BlockCoder() }
            IntStream.range(0, blocks.size).parallel().forEach { i -> blocks[i].let { (b, block) -> place(workers.get()!!, b, block, plane, coding, rules.shifts[c]) } }
            for (l in keep.drop(1)) if (l.width > 0 && l.height > 0) plane.join(l.width, l.height, l.oddX, l.oddY)
            plane
        }
        if (rules.mixed && planes.size >= 3 && planes.take(3).all { it.width == planes[0].width && it.height == planes[0].height && it.exact == planes[0].exact }) unmix(planes)
        return planes
    }

    private fun place(coder: BlockCoder, band: Band, block: CodeBlock, plane: Plane, coding: Coding, shift: Int) {
        // più di 30 piani non stanno in un intero; meno di uno vuol dire tutto zero
        if (block.planes !in 1..30) return
        coder.decode(block, coding.style)
        for (y in 0 until block.height) {
            val at = (band.top + block.y + y) * plane.width + band.left + block.x
            for (x in 0 until block.width) {
                var v = coder.value(x, y)
                // la zona d'interesse è scritta più in alto delle altre
                if (shift > 0 && kotlin.math.abs(v) ushr 1 >= 1 shl shift) v = if (v < 0) -(-v shr shift) else v shr shift
                if (plane.exact) plane.ints[at + x] = v / 2 else plane.floats[at + x] = v * 0.5f * band.step
            }
        }
    }

    private fun unmix(p: List<Plane>) {
        if (p[0].exact) {
            val (a, b, c) = p.map { it.ints }
            for (i in a.indices) {
                val g = a[i] - ((b[i] + c[i]) shr 2)
                a[i] = c[i] + g
                c[i] = b[i] + g
                b[i] = g
            }
        } else {
            val (a, b, c) = p.map { it.floats }
            for (i in a.indices) {
                val y = a[i]
                val cb = b[i]
                val cr = c[i]
                a[i] = y + 1.402f * cr
                b[i] = y - 0.344136f * cb - 0.714136f * cr
                c[i] = y + 1.772f * cb
            }
        }
    }

    /** Quanti livelli si possono saltare. */
    companion object {
        fun reducible(stream: Codestream): Int = (0 until stream.across * stream.down).minOfOrNull { t ->
            stream.rules(t)?.let { r -> stream.components.indices.minOf { (r.codings[it] ?: r.coding)?.levels ?: 0 } } ?: 32
        } ?: 0
    }
}
