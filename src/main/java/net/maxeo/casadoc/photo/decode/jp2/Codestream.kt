package net.maxeo.casadoc.photo.decode.jp2

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photo.decode.Raster
import java.io.IOException

/** Come è codificata una componente (COD, COC). */
internal class Coding(val levels: Int, val blockX: Int, val blockY: Int, val style: Int, val exact: Boolean, val zones: IntArray?) {
    init {
        if (levels > 32 || blockX > 10 || blockY > 10 || blockX + blockY > 12) throw IOException("codifica")
        if (style and 0x40 != 0) throw PhotoException(UiText(R.string.photo_jp2_new))
    }
}

/** I passi di quantizzazione (QCD, QCC). */
internal class Steps(val kind: Int, val guard: Int, val values: IntArray)

internal class Component(val precision: Int, val signed: Boolean, val dx: Int, val dy: Int)

/** Un cambio d'ordine dei pacchetti (POC): quali livelli, componenti e strati, e in che ordine. */
internal class Course(val level: Int, val component: Int, val layers: Int, val levelEnd: Int, val componentEnd: Int, val order: Int)

/** Le regole per l'immagine intera o per una piastrella, che può cambiarle. */
internal class Rules(components: Int) {
    var scod = 0
    var order = 0
    var layers = 1
    var mixed = false
    var coding: Coding? = null
    var steps: Steps? = null
    val codings = arrayOfNulls<Coding>(components)
    val stepping = arrayOfNulls<Steps>(components)
    val shifts = IntArray(components)
    val courses = ArrayList<Course>()

    fun copy(components: Int) = Rules(components).also {
        it.scod = scod
        it.order = order
        it.layers = layers
        it.mixed = mixed
        it.coding = coding
        it.steps = steps
        codings.copyInto(it.codings)
        stepping.copyInto(it.stepping)
        shifts.copyInto(it.shifts)
        it.courses += courses
    }
}

/** Il flusso JPEG 2000: l'intestazione, e dove stanno i dati di ogni piastrella. */
internal class Codestream(private val f: Input, start: Long) {
    val x0: Long
    val y0: Long
    val x1: Long
    val y1: Long
    val tileWidth: Long
    val tileHeight: Long
    val tileX: Long
    val tileY: Long
    val components: List<Component>
    val across: Int
    val down: Int
    private val main: Rules
    private val rules = HashMap<Int, Rules>()
    private val pieces = HashMap<Int, ArrayList<Pair<Long, Long>>>()

    init {
        f.little = false
        if (!f.has(start, 0xff, 0x4f, 0xff, 0x51)) throw IOException("inizio")
        val s = start + 6
        x1 = f.u32(s + 2)
        y1 = f.u32(s + 6)
        x0 = f.u32(s + 10)
        y0 = f.u32(s + 14)
        tileWidth = f.u32(s + 18)
        tileHeight = f.u32(s + 22)
        tileX = f.u32(s + 26)
        tileY = f.u32(s + 30)
        Raster.checkSize(x1 - x0, y1 - y0)
        val n = f.u16(s + 34)
        if (n !in 1..64 || tileWidth <= 0 || tileHeight <= 0 || tileX > x0 || tileY > y0 || tileX + tileWidth <= x0 || tileY + tileHeight <= y0 || x1 >= Int.MAX_VALUE || y1 >= Int.MAX_VALUE) throw IOException("misure")
        components = List(n) { i -> (s + 36 + i * 3).let { Component((f.u8(it) and 127) + 1, f.u8(it) > 127, f.u8(it + 1), f.u8(it + 2)) } }
        if (components.any { it.dx == 0 || it.dy == 0 || it.precision > 24 }) throw IOException("componenti")
        across = ((x1 - tileX + tileWidth - 1) / tileWidth).toInt()
        down = ((y1 - tileY + tileHeight - 1) / tileHeight).toInt()
        if (across.toLong() * down > 65535) throw IOException("piastrelle")
        main = Rules(n)
        var at = start + 4 + f.u16(start + 4)
        try {
            at = markers(at, main)
            while (f.u16(at) == 0xff90) {
                val tile = f.u16(at + 4)
                val length = f.u32(at + 6)
                val first = f.u8(at + 10) == 0
                val end = if (length == 0L) f.size else minOf(f.size, at + length)
                val own = if (first) main.copy(n).also { rules[tile] = it } else rules.getOrPut(tile) { main.copy(n) }
                // un ordine scritto per la piastrella sostituisce quello generale
                val before = own.courses.size
                val data = markers(at + 12, own, before) + 2
                if (tile < across * down) pieces.getOrPut(tile) { ArrayList() } += data to maxOf(0, end - data)
                at = end
            }
        } catch (e: IOException) {
            // un file interrotto: si mostrano le piastrelle che ci sono
            if (e is PhotoException || pieces.isEmpty()) throw e
        }
    }

    fun rules(tile: Int) = rules[tile]

    fun checkTime() = f.checkTime()

    /** I dati di una piastrella tutti insieme. */
    fun data(tile: Int): ByteArray {
        f.checkTime()
        val parts = pieces[tile] ?: return ByteArray(0)
        if (parts.sumOf { it.second } > Input.MAX_PIECE) throw IOException("piastrella troppo grande")
        val out = ByteArray(parts.sumOf { minOf(it.second, maxOf(0, f.size - it.first)) }.toInt())
        var at = 0
        for ((from, length) in parts) f.bytes(minOf(from, f.size), length).let {
            it.copyInto(out, at)
            at += it.size
        }
        return out
    }

    /** Legge i segni fino all'inizio di una piastrella o dei suoi dati, e dice dov'è. */
    private fun markers(from: Long, r: Rules, inherited: Int = 0): Long {
        var at = from
        val wide = if (components.size > 256) 2 else 1
        while (true) {
            val marker = f.u16(at)
            if (marker == 0xff90 || marker == 0xff93 || marker == 0xffd9) return at
            val size = f.u16(at + 2)
            val d = at + 4
            val end = at + 2 + size
            if (size < 2 || marker < 0xff00) throw IOException("segno")
            when (marker) {
                0xff52 -> {
                    r.scod = f.u8(d)
                    r.order = f.u8(d + 1)
                    r.layers = f.u16(d + 2)
                    r.mixed = f.u8(d + 4) != 0
                    r.coding = coding(d + 5, r.scod and 1 == 1)
                    // quella della piastrella vale anche sopra le eccezioni dell'immagine
                    if (inherited >= 0 && r !== main) r.codings.fill(null)
                }
                0xff53 -> component(d).let { if (it < components.size) r.codings[it] = coding(d + wide + 1, f.u8(d + wide) and 1 == 1) }
                0xff5c -> {
                    r.steps = steps(d, end)
                    if (r !== main) r.stepping.fill(null)
                }
                0xff5d -> component(d).let { if (it < components.size) r.stepping[it] = steps(d + wide, end) }
                0xff5e -> component(d).let { if (it < components.size) r.shifts[it] = f.u8(d + wide + 1) }
                0xff5f -> {
                    if (r !== main && inherited > 0 && r.courses.size == inherited && r.courses.firstOrNull() === main.courses.firstOrNull()) r.courses.clear()
                    val row = 5 + 2 * wide
                    for (i in 0 until (size - 2) / row) {
                        val p = d + i * row
                        val q = p + 1 + wide
                        r.courses += Course(f.u8(p), component(p + 1), f.u16(q), f.u8(q + 2), component(q + 3).let { if (it == 0) 256 else it }, f.u8(q + 3 + wide))
                    }
                }
                0xff60, 0xff61 -> throw PhotoException(UiText(R.string.photo_jp2_unsupported))
            }
            at = end
        }
    }

    private fun component(at: Long) = if (components.size > 256) f.u16(at) else f.u8(at)

    private fun coding(at: Long, zones: Boolean): Coding {
        val levels = f.u8(at)
        if (levels > 32) throw IOException("livelli")
        return Coding(levels, f.u8(at + 1) + 2, f.u8(at + 2) + 2, f.u8(at + 3), f.u8(at + 4) == 1, if (zones) IntArray(levels + 1) { f.u8(at + 5 + it) } else null)
    }

    private fun steps(at: Long, end: Long): Steps {
        val kind = f.u8(at) and 31
        val from = at + 1
        return Steps(kind, f.u8(at) shr 5, if (kind == 0) IntArray((end - from).toInt().coerceIn(0, 100)) { f.u8(from + it) shr 3 shl 11 } else IntArray(((end - from) / 2).toInt().coerceIn(0, 100)) { f.u16(from + it * 2L) })
    }
}
