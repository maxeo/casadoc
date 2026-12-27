package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException
import java.io.InputStream
import java.util.zip.InflaterInputStream

/** Photoshop (psd e psb): l'immagine composita; se il file è salvato senza, si uniscono i livelli normali. */
object PsdDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, "8BPS")

    override fun decode(job: Job): Pixels = Psd(job.input).decode(job.max)
}

/** Un canale compresso di [height] righe: dà la riga che si chiede. Chi lo legge deve andare in ordine se è zip. */
internal class PsdPlane(private val f: Input, private val at: Long, private val width: Int, private val height: Int, private val depth: Int, private val compression: Int,
    private val rowAt: LongArray?, private val stream: InputStream?) {
    private val stride = ((width.toLong() * depth + 7) / 8).toInt()
    private val line = ByteArray(stride)
    private var next = 0

    /** Porta la riga [y] in valori 0-255 (o in indici); [ink] falso per la trasparenza, che non ha la curva della luce. */
    fun row(y: Int, into: IntArray, ink: Boolean = true) {
        when (compression) {
            0 -> if (f.read(at + y.toLong() * stride, line) == 0) throw IOException("fine dei dati")
            1 -> try {
                unpack(f, rowAt!![y], line, 0, stride)
            } catch (e: IOException) {
                if (rowAt!![y] >= f.size) throw e
            }
            else -> while (next <= y) {
                if (stream!!.fill(line) == 0) throw IOException("fine dei dati")
                if (compression == 3) undo()
                next++
            }
        }
        fun byte(i: Int) = line[i].toInt() and 0xff
        for (x in 0 until width) into[x] = when (depth) {
            1 -> 255 * (1 - (byte(x / 8) shr (7 - x % 8) and 1))
            8 -> byte(x)
            16 -> byte(x * 2)
            else -> Float.fromBits((byte(x * 4) shl 24) or (byte(x * 4 + 1) shl 16) or (byte(x * 4 + 2) shl 8) or byte(x * 4 + 3)).let { if (ink) Colors.tone(it) else clamp((it * 255).toInt()) }
        }
    }

    private var spare = ByteArray(if (depth == 32) stride else 0)

    /** Lo zip «con predizione»: ogni valore è la differenza da quello prima. */
    private fun undo() {
        when (depth) {
            8 -> for (i in 1 until stride) line[i] = (line[i] + line[i - 1]).toByte()
            16 -> for (i in 2 until stride - 1 step 2) {
                val v = ((line[i].toInt() and 0xff) shl 8) + (line[i + 1].toInt() and 0xff) + ((line[i - 2].toInt() and 0xff) shl 8) + (line[i - 1].toInt() and 0xff)
                line[i] = (v shr 8).toByte()
                line[i + 1] = v.toByte()
            }
            32 -> {
                for (i in 1 until stride) line[i] = (line[i] + line[i - 1]).toByte()
                for (x in 0 until width) for (k in 0..3) spare[x * 4 + k] = line[k * width + x]
                System.arraycopy(spare, 0, line, 0, stride)
            }
        }
    }

    companion object {
        /** Dove cominciano le righe compresse, da una tabella di lunghezze. */
        fun starts(f: Input, table: Long, data: Long, rows: Int, wide: Boolean): LongArray {
            val out = LongArray(rows)
            var at = data
            for (i in 0 until rows) {
                out[i] = at
                at += if (wide) f.u32(table + i * 4L) else f.u16(table + i * 2L).toLong()
            }
            return out
        }
    }
}

/** Come i canali di un PSD fanno un colore: [mode] è quello del file. */
internal class PsdInks(val mode: Int, channels: Int, private val palette: IntArray? = null, private val clear: Int = -1) {
    /** Quanti canali fanno il colore. */
    val count = when (mode) { 3, 9 -> 3; 4 -> 4; 7 -> minOf(3, channels); else -> 1 }.coerceAtMost(channels)

    fun color(v: Array<IntArray>, x: Int): Int = when (mode) {
        2 -> if (v[0][x] == clear) 0 else palette?.get(v[0][x]) ?: gray(v[0][x])
        3 -> if (count < 3) gray(v[0][x]) else rgb(v[0][x], v[1][x], v[2][x])
        4 -> if (count < 4) gray(v[0][x]) else Colors.cmyk(255 - v[0][x], 255 - v[1][x], 255 - v[2][x], 255 - v[3][x])
        7 -> if (count < 3) gray(v[0][x]) else Colors.cmyk(255 - v[0][x], 255 - v[1][x], 255 - v[2][x], 0)
        9 -> if (count < 3) gray(v[0][x]) else Colors.lab(v[0][x] / 2.55f, v[1][x] - 128f, v[2][x] - 128f)
        else -> gray(v[0][x])
    }
}

internal class Psd(private val f: Input) {
    val large = f.u16(4) == 2
    private val channels = f.u16(12)
    val height = f.s32(14)
    val width = f.s32(18)
    val depth = f.u16(22)
    val mode = f.u16(24)
    var hasComposite = true
        private set
    val layers: PsdLayers
    val layersEnd: Long
    val colors: PsdInks

    /** Le risorse: numero → dove comincia e quanto è lunga. */
    val resources = HashMap<Int, Pair<Long, Long>>()

    init {
        Raster.checkSize(width.toLong(), height.toLong())
        if (depth !in setOf(1, 8, 16, 32) || channels !in 1..56) throw IOException("struttura")
        val table = f.u32(26)
        val palette = if (mode == 2 && table >= 768) IntArray(256) { rgb(f.u8(30L + it), f.u8(286L + it), f.u8(542L + it)) } else null
        var at = 30 + table
        val until = at + 4 + f.u32(at)
        at += 4
        var hidden = -1
        while (at + 12 < until) {
            if (!f.has(at, "8BIM")) break
            val id = f.u16(at + 4)
            val name = f.u8(at + 6) + 1
            val data = at + 6 + name + (name and 1) + 4
            val size = f.u32(data - 4)
            resources[id] = data to size
            // 1057: la versione dice se l'immagine composita è vera; 1047: l'indice trasparente
            if (id == 1057 && size >= 5) hasComposite = f.u8(data + 4) != 0
            if (id == 1047 && size >= 2) hidden = f.u16(data)
            at = data + size + (size and 1)
        }
        colors = PsdInks(mode, channels, palette, hidden)
        layersEnd = if (large) until + 8 + f.s64(until) else until + 4 + f.u32(until)
        layers = PsdLayers(f, large, depth, until, layersEnd)
    }

    fun decode(max: Int): Pixels {
        if (mode !in setOf(0, 1, 2, 3, 4, 7, 8, 9)) throw PhotoException(UiText(R.string.photo_photoshop_colors))
        val raster = Raster(width, height, max)
        if (!hasComposite || layersEnd + 2 >= f.size) layers.read().takeIf { it.isNotEmpty() }?.let { return merge(it, raster) }
        return raster.fill { if (composite(row) { y -> put(y) }) throw IOException("canali mancanti") }
    }

    private val inks get() = colors.count
    private fun color(v: Array<IntArray>, x: Int) = colors.color(v, x)

    /** L'immagine intera già composta, una riga per volta in [row]; vero se in fondo mancava qualcosa. */
    fun composite(row: IntArray, put: (Int) -> Unit): Boolean {
        val at = layersEnd + 2
        val compression = f.u16(layersEnd)
        if (compression !in 0..3) throw IOException("compressione")
        val stride = (width.toLong() * depth + 7) / 8
        val planes = List(minOf(channels, inks + 1)) { c ->
            when (compression) {
                0 -> PsdPlane(f, at + c * stride * height, width, height, depth, 0, null, null)
                1 -> null
                else -> PsdPlane(f, at, width, height, depth, compression, null, InflaterInputStream(f.stream(at)).also { skip(it, c * stride * height) })
            }
        }
        val starts = if (compression == 1) PsdPlane.starts(f, at, at + channels.toLong() * height * (if (large) 4 else 2), height * planes.size, large) else null
        val ready = planes.mapIndexed { c, p -> p ?: PsdPlane(f, 0, width, height, depth, 1, starts!!.copyOfRange(c * height, (c + 1) * height), null) }
        // il primo canale in più è la trasparenza solo se il numero dei livelli è negativo
        val alpha = ready.size > inks && layers.count() < 0
        val v = Array(5) { IntArray(width) }
        var lost = false
        for (y in 0 until height) {
            for ((c, p) in ready.withIndex()) try {
                p.row(y, v[c], c < inks)
            } catch (e: IOException) {
                // i canali stanno uno dopo l'altro: in un file interrotto mancano gli ultimi, e si vede quello che c'è
                if (c == 0) throw e
                lost = true
                if (c < inks && mode == 3) v[0].copyInto(v[c]) else v[c].fill(if (mode == 9 && c < inks) 128 else 255)
            }
            for (x in 0 until width) {
                var c = color(v, x)
                if (alpha) {
                    val a = v[inks][x]
                    // la composita è già stesa sul bianco: si toglie, per non lasciare aloni
                    if (a in 1..254) c = rgb(unmatte(c shr 16 and 255, a), unmatte(c shr 8 and 255, a), unmatte(c and 255, a))
                    c = c and 0xffffff or (a shl 24)
                }
                row[x] = c
            }
            put(y)
        }
        return lost
    }

    private fun unmatte(v: Int, a: Int) = clamp((v - 255) * 255 / a + 255)

    private fun skip(s: InputStream, bytes: Long) {
        var left = bytes
        while (left > 0) left -= s.skip(left).also { if (it <= 0) return }
    }

    /** I livelli uno sull'altro dal basso, col solo metodo di fusione normale. */
    private fun merge(layers: List<PsdLayer>, raster: Raster): Pixels {
        val v = Array(5) { IntArray(width) }
        val open = layers.map { it to it.planes(f, large, depth) }.filter { (l, planes) -> (0 until inks).all { it in planes } && l.width in 1..300_000 && l.height > 0 }
        val lines = open.map { (l, _) -> Array(6) { IntArray(l.width) } }
        return raster.fill {
            for (y in 0 until height) {
                row.fill(0)
                for ((n, pair) in open.withIndex()) {
                    val (l, planes) = pair
                    if (y < l.top || y >= l.top + l.height) continue
                    val line = lines[n]
                    // un canale rovinato non deve far perdere gli altri livelli
                    try {
                        for (c in 0 until inks) planes.getValue(c).row(y - l.top, line[c])
                        planes[-1]?.row(y - l.top, line[4], false) ?: line[4].fill(255)
                    } catch (e: IOException) {
                        continue
                    }
                    for (x in maxOf(0, l.left) until minOf(width, l.left + l.width)) {
                        val i = x - l.left
                        val a = line[4][i] * l.opacity / 255
                        if (a == 0) continue
                        for (c in 0 until inks) v[c][x] = line[c][i]
                        row[x] = over(color(v, x), a, row[x])
                    }
                }
                put(y)
            }
        }
    }

    private fun over(top: Int, a: Int, under: Int): Int {
        val b = (under ushr 24) * (255 - a) / 255
        val sum = a + b
        if (b == 0) return top and 0xffffff or (a shl 24)
        fun mix(shift: Int) = ((top shr shift and 255) * a + (under shr shift and 255) * b) / sum
        return argb(sum, mix(16), mix(8), mix(0))
    }
}
