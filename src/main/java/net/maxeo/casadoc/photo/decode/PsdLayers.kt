package net.maxeo.casadoc.photo.decode

import java.util.zip.InflaterInputStream

/** Un livello di Photoshop; [channels]: numero del canale (-1 la trasparenza) → dove comincia. */
internal class PsdLayer(val top: Int, val left: Int, val height: Int, val width: Int, val opacity: Int, val channels: Map<Int, Pair<Long, Long>>) {
    /** [all]: anche le maschere. */
    fun planes(f: Input, large: Boolean, depth: Int, all: Boolean = false): Map<Int, PsdPlane> = channels.filter { it.value.second > 2 && (all || it.key >= -1) }.mapValues { (_, place) ->
        val at = place.first
        val kind = f.u16(at)
        val table = at + 2
        PsdPlane(f, table, width, height, depth, kind,
            if (kind == 1) PsdPlane.starts(f, table, table + height.toLong() * (if (large) 4 else 2), height, large) else null,
            if (kind > 1) InflaterInputStream(f.stream(table, place.second - 2)) else null)
    }
}

/** L'elenco dei livelli da mostrare, dal più basso: quelli nascosti, vuoti o in gruppi chiusi non ci sono. */
internal class PsdLayers(private val f: Input, private val large: Boolean, private val depth: Int, private val at: Long, private val end: Long) {
    private class Read(val layer: PsdLayer, val visible: Boolean, val divider: Int)

    private fun long(at: Long) = if (large) f.s64(at) else f.u32(at)
    private val wide = if (large) 8 else 4

    fun read(): List<PsdLayer> = start()?.let(::records).orEmpty()

    /** Quanti livelli dice il file; negativo se il primo canale in più dell'immagine composita è la trasparenza. */
    fun count(): Int = start()?.let(f::s16) ?: 0

    /** Dove comincia l'elenco dei livelli. */
    fun start(): Long? {
        if (end - at <= wide * 2) return null
        val size = long(at + wide)
        if (size >= 2) return at + wide * 2
        if (depth <= 8) return null
        // a 16 e 32 bit i livelli stanno in un blocco a parte, dopo la maschera globale
        var p = at + wide * 2 + size
        p += 4 + f.u32(p)
        while (p + 12 <= end) {
            if (!f.has(p, "8BIM") && !f.has(p, "8B64")) {
                p++
                continue
            }
            val key = f.text(p + 4, 4)
            val long = large && key in LONG
            val length = if (long) f.s64(p + 8) else f.u32(p + 8)
            val data = p + if (long) 16 else 12
            if (key == "Lr16" || key == "Lr32") return data
            if (length < 0) break
            p = data + length
        }
        return null
    }

    private fun records(from: Long): List<PsdLayer> {
        val count = kotlin.math.abs(f.s16(from))
        var p = from + 2
        val pending = ArrayList<Triple<IntArray, List<Pair<Int, Long>>, Triple<Int, Boolean, Int>>>()
        repeat(minOf(count, 2000)) {
            val box = IntArray(4) { f.s32(p + it * 4) }
            val n = f.u16(p + 16)
            p += 18
            val channels = List(minOf(n, 60)) { i -> f.s16(p + i * (2L + wide)) to long(p + i * (2L + wide) + 2) }
            p += n * (2L + wide)
            val opacity = f.u8(p + 8)
            val hidden = f.u8(p + 10) and 2 != 0
            val extra = p + 16
            val extraEnd = extra + f.u32(p + 12)
            var q = extra + 4 + f.u32(extra)
            q += 4 + f.u32(q)
            val name = f.u8(q) + 1
            q += (name + 3) / 4 * 4
            var divider = 0
            while (q + 12 <= extraEnd) {
                val key = f.text(q + 4, 4)
                val long = large && key in LONG
                val length = if (long) f.s64(q + 8) else f.u32(q + 8)
                val data = q + if (long) 16 else 12
                if (key == "lsct" || key == "lsdk") divider = f.s32(data)
                if (length < 0) break
                q = data + length + (length and 1)
            }
            pending += Triple(box, channels, Triple(opacity, !hidden, divider))
            p = extraEnd
        }
        val read = pending.map { (box, channels, state) ->
            val places = HashMap<Int, Pair<Long, Long>>()
            for ((id, length) in channels) {
                places[id] = p to length
                p += length
            }
            val (top, left, bottom, right) = box.toList()
            Read(PsdLayer(top, left, bottom - top, right - left, state.first, places), state.second, state.third)
        }
        // dall'alto in basso: l'intestazione di un gruppo (1 o 2) viene prima di quello che contiene, il 3 lo chiude
        val shown = ArrayList<PsdLayer>()
        val groups = ArrayDeque<Boolean>()
        for (r in read.asReversed()) when (r.divider) {
            1, 2 -> groups.addLast(r.visible && groups.lastOrNull() != false)
            3 -> groups.removeLastOrNull()
            else -> if (r.visible && groups.lastOrNull() != false && r.layer.width > 0 && r.layer.height > 0) shown += r.layer
        }
        return shown.asReversed()
    }

    companion object {
        /** I blocchi che nei PSB hanno la lunghezza in otto byte. */
        val LONG = setOf("LMsk", "Lr16", "Lr32", "Layr", "Mt16", "Mt32", "Mtrn", "Alph", "FMsk", "lnk2", "FEid", "FXid", "PxSD")
    }
}
