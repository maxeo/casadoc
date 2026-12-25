package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.decode.Tiff.Folder
import java.io.IOException
import java.io.InputStream
import java.util.zip.InflaterInputStream

/** Tiff a strisce e a piastrelle, di ogni compressione comune; le pagine sono le cartelle, tranne le copie ridotte. */
object TiffDecoder : Decoder {
    private const val WIDTH = 256
    private const val HEIGHT = 257
    private const val BITS = 258
    private const val COMPRESSION = 259
    private const val PHOTOMETRIC = 262
    private const val FILL_ORDER = 266
    private const val STRIPS = 273
    private const val ORIENTATION = 274
    private const val SAMPLES = 277
    private const val ROWS_PER_STRIP = 278
    private const val STRIP_SIZES = 279
    private const val PLANAR = 284
    private const val T4_OPTIONS = 292
    private const val PREDICTOR = 317
    private const val COLOR_MAP = 320
    private const val TILE_WIDTH = 322
    private const val TILE_HEIGHT = 323
    private const val TILES = 324
    private const val TILE_SIZES = 325
    private const val EXTRA = 338
    private const val SAMPLE_FORMAT = 339
    private const val JPEG_TABLES = 347
    private const val OLD_JPEG = 513
    private const val OLD_JPEG_SIZE = 514
    private const val SUBSAMPLING = 530

    override fun accepts(input: Input, extension: String) = Tiff.open(input) != null

    private fun folders(input: Input): List<Folder> {
        val all = Tiff.open(input)?.folders().orEmpty().filter { WIDTH in it.fields && HEIGHT in it.fields }
        return all.filter { it.int(254) and 5 == 0 && it.int(255) != 2 }.ifEmpty { all }
    }

    override fun pages(input: Input) = folders(input).size.coerceAtLeast(1)

    override fun decode(job: Job): Pixels {
        val folder = folders(job.input).getOrNull(job.page) ?: throw IOException("nessuna pagina")
        return TiffPage(job, folder).decode().oriented(folder.int(ORIENTATION, 1))
    }

    private class TiffPage(private val job: Job, private val folder: Folder) {
        private val f = job.input
        private val width = folder.int(WIDTH)
        private val height = folder.int(HEIGHT)
        private val compression = folder.int(COMPRESSION, 1)
        private val samples = folder.int(SAMPLES, 1)
        private val bits = folder.int(BITS, 1)
        private val photometric = folder.int(PHOTOMETRIC, if (samples >= 3) 2 else 1)
        private val planar = folder.int(PLANAR, 1) == 2 && samples > 1
        private val floating = folder.int(SAMPLE_FORMAT, 1) == 3
        private val signed = folder.int(SAMPLE_FORMAT, 1) == 2
        private val predictor = folder.int(PREDICTOR, 1)
        private val tiled = TILES in folder.fields || TILE_WIDTH in folder.fields
        private val chunkWidth = if (tiled) folder.int(TILE_WIDTH) else width
        private val chunkHeight = if (tiled) folder.int(TILE_HEIGHT) else folder.int(ROWS_PER_STRIP, height).let { if (it <= 0) height else minOf(it, height) }
        private val offsets = folder.numbers(if (TILES in folder.fields) TILES else STRIPS)
        private val sizes = folder.numbers(if (TILE_SIZES in folder.fields) TILE_SIZES else STRIP_SIZES)

        /** Quanti campioni stanno insieme in un pezzo. */
        private val together = if (planar) 1 else samples
        // il colore a mezza risoluzione dei tiff YCbCr non compressi in jpeg
        private val sub = if (photometric == 6 && !planar && compression != 7) folder.numbers(SUBSAMPLING) ?: longArrayOf(2, 2) else longArrayOf(1, 1)
        private val subX = sub.getOrElse(0) { 1 }.toInt()
        private val subY = sub.getOrElse(1) { 1 }.toInt()
        private val rowBytes = if (subX > 1 || subY > 1) (chunkWidth + subX - 1) / subX * (subX * subY + 2) else ((chunkWidth.toLong() * bits * together + 7) / 8).toInt()

        fun decode(): Pixels {
            Raster.checkSize(width.toLong(), height.toLong())
            if (compression == 6) return oldJpeg()
            if (compression !in KNOWN) throw PhotoException(UiText(R.string.photo_tiff_compression, compression))
            if (photometric !in 0..6 && photometric !in 8..10 && photometric != 34892) throw PhotoException(UiText(R.string.photo_tiff_colors))
            if (offsets == null || samples !in 1..512 || bits !in 1..64 || floating && bits != 16 && bits != 32 || chunkWidth !in 1..300_000 || chunkHeight !in 1..300_000 || subX !in 1..4 || subY !in 1..4) throw IOException("struttura")
            val across = (width + chunkWidth - 1) / chunkWidth
            if (compression in PICTURES && offsets.size == 1 && chunkWidth >= width && chunkHeight >= height) return job.fit(cut(picture(0)))
            val raster = Raster(width, height, job.max)
            val planes = if (planar) samples else 1
            val down = (height + chunkHeight - 1) / chunkHeight
            val line = IntArray(chunkWidth)
            return raster.fill {
                for (cy in 0 until down) {
                    val rows = minOf(chunkHeight, height - cy * chunkHeight)
                    val chunks = List(across) { cx -> open(cy * across + cx, planes, across * down) }
                    for (y in 0 until rows) {
                        for ((cx, chunk) in chunks.withIndex()) {
                            chunk.next(line)
                            System.arraycopy(line, 0, row, cx * chunkWidth, minOf(chunkWidth, width - cx * chunkWidth))
                        }
                        put(cy * chunkHeight + y)
                    }
                }
            }
        }

        private fun cut(p: Pixels): Pixels {
            // un jpeg può essere più alto dell'immagine: si arrotonda a 8 o 16 righe
            if (p.sourceWidth != p.width || p.width <= width && p.height <= height) return p
            val w = minOf(width, p.width)
            val h = minOf(height, p.height)
            return Pixels(w, h, IntArray(w * h) { p.argb[it / w * p.width + it % w] })
        }

        private fun open(index: Int, planes: Int, perPlane: Int): Chunk {
            val here = offsets!!.getOrElse(index) { 0L }
            if (compression in PICTURES) return if (here == 0L) EmptyChunk() else PictureChunk(picture(index))
            return if (here == 0L) EmptyChunk() else StreamChunk(List(planes) { stream(index + it * perPlane) })
        }

        private fun piece(index: Int): ByteArray = f.bytes(folder.tiff.base + offsets!![index], sizes?.getOrNull(index) ?: (f.size - offsets[index]))

        private fun stream(index: Int): InputStream {
            val at = folder.tiff.base + (offsets!!.getOrNull(index) ?: throw IOException("pezzo mancante"))
            val size = sizes?.getOrNull(index)?.takeIf { it > 0 } ?: (f.size - at)
            // le piastrelle si leggono tutte insieme a righe: meglio averle in memoria che saltare di continuo nel file
            var s = if (tiled && size < 8_000_000) f.bytes(at, size).inputStream() else f.stream(at, size)
            if (folder.int(FILL_ORDER, 1) == 2 && compression <= 5) s = ReversedStream(s)
            return when (compression) {
                2, 3, 4 -> FaxStream(s, chunkWidth, compression, folder.int(T4_OPTIONS) and 1 == 1)
                5 -> LzwStream(s)
                8, 32946 -> InflaterInputStream(s)
                32773 -> PackBitsStream(s)
                else -> s
            }
        }

        // ---------------------------------------------------------------- jpeg e webp

        private fun picture(index: Int): Pixels {
            val data = piece(index)
            if (compression != 7) return job.whole(data)
            val tables = folder.bytes(JPEG_TABLES)?.takeIf { it.size > 4 }
            // senza il segno di Adobe chi legge il jpeg crederebbe sempre YCbCr
            val adobe = if (samples >= 3) byteArrayOf(0xff.toByte(), 0xee.toByte(), 0, 14, 65, 100, 111, 98, 101, 0, 100, 0, 0, 0, 0, if (photometric == 6) 1 else 0) else ByteArray(0)
            return job.whole(data.copyOfRange(0, 2) + adobe + (tables?.copyOfRange(2, tables.size - 2) ?: ByteArray(0)) + data.copyOfRange(2, data.size))
        }

        private fun oldJpeg(): Pixels {
            val at = folder.number(OLD_JPEG, -1)
            if (at <= 0 || !f.has(folder.tiff.base + at, 0xff, 0xd8)) throw PhotoException(UiText(R.string.photo_tiff_old_jpeg))
            return job.fit(cut(job.whole(f.bytes(folder.tiff.base + at, folder.number(OLD_JPEG_SIZE, f.size - at)))))
        }

        // ---------------------------------------------------------------- pezzi, riga per riga

        private abstract inner class Chunk {
            abstract fun next(into: IntArray)
        }

        private inner class EmptyChunk : Chunk() {
            override fun next(into: IntArray) = into.fill(0)
        }

        private inner class PictureChunk(private val p: Pixels) : Chunk() {
            private var y = 0
            override fun next(into: IntArray) {
                into.fill(0)
                if (y < p.height) System.arraycopy(p.argb, y++ * p.width, into, 0, minOf(into.size, p.width))
            }
        }

        private inner class StreamChunk(private val planes: List<InputStream>) : Chunk() {
            private val lines = Array(planes.size) { ByteArray(rowBytes) }
            private val values = Array(minOf(samples, 5)) { IntArray(chunkWidth) }
            private var y = 0

            override fun next(into: IntArray) {
                if (subX > 1 || subY > 1) return halved(into)
                for ((i, s) in planes.withIndex()) {
                    // finita a metà: quello che manca resta vuoto, ma se manca tutto ci si ferma
                    if (s.fill(lines[i]) == 0) throw IOException("fine dei dati")
                    if (predictor == 2) sum(lines[i]) else if (predictor == 3) lines[i] = floats(lines[i])
                }
                for (c in values.indices) if (planar) take(lines[c], 0, values[c]) else take(lines[0], c, values[c])
                colors(values, into)
            }

            private fun halved(into: IntArray) {
                if (y % subY == 0 && planes[0].fill(lines[0]) == 0) throw IOException("fine dei dati")
                val unit = subX * subY + 2
                for (x in into.indices) {
                    val at = x / subX * unit
                    fun v(i: Int) = lines[0][at + i].toInt() and 0xff
                    into[x] = Colors.ycc(v(y % subY * subX + x % subX), v(unit - 2), v(unit - 1))
                }
                y++
            }
        }

        /** Predittore 2: ogni valore è la differenza da quello prima. */
        private fun sum(line: ByteArray) {
            val step = together * bits / 8
            val little = folder.tiff.little
            when (bits) {
                8 -> for (i in step until line.size) line[i] = (line[i] + line[i - step]).toByte()
                16, 32, 64 -> for (i in step..line.size - bits / 8 step bits / 8) {
                    var carry = 0
                    for (k in 0 until bits / 8) {
                        val j = i + if (little) k else bits / 8 - 1 - k
                        val v = (line[j].toInt() and 0xff) + (line[j - step].toInt() and 0xff) + carry
                        line[j] = v.toByte()
                        carry = v shr 8
                    }
                }
            }
        }

        /** Predittore 3, per i numeri con la virgola: i byte alti di tutta la riga, poi quelli dopo. */
        private fun floats(line: ByteArray): ByteArray {
            for (i in together until line.size) line[i] = (line[i] + line[i - together]).toByte()
            val size = bits / 8
            val count = line.size / size
            val little = folder.tiff.little
            return ByteArray(line.size) { line[(if (little) size - 1 - it % size else it % size) * count + it / size] }
        }

        /** I valori del campione [c] di una riga; portati a 0-255, tranne gli indici di tavolozza. */
        private fun take(line: ByteArray, c: Int, into: IntArray) {
            val little = folder.tiff.little
            val size = bits / 8
            fun byte(i: Int) = line[i].toInt() and 0xff
            val top = (1L shl minOf(bits, 24)) - 1
            for (x in into.indices) {
                val index = x.toLong() * together + c
                val i = (index * bits / 8).toInt()
                into[x] = when {
                    floating -> {
                        val v = if (bits == 16) Colors.half(if (little) byte(i) or (byte(i + 1) shl 8) else (byte(i) shl 8) or byte(i + 1))
                        else Float.fromBits(if (little) byte(i) or (byte(i + 1) shl 8) or (byte(i + 2) shl 16) or (byte(i + 3) shl 24) else (byte(i) shl 24) or (byte(i + 1) shl 16) or (byte(i + 2) shl 8) or byte(i + 3))
                        Colors.tone(v)
                    }
                    bits == 8 -> byte(i)
                    bits % 8 == 0 && photometric != 3 -> byte(if (little) i + size - 1 else i)
                    bits == 16 -> if (little) byte(i) or (byte(i + 1) shl 8) else (byte(i) shl 8) or byte(i + 1)
                    else -> {
                        var v = 0L
                        for (k in 0..2) v = (v shl 8) or (if (i + k < line.size) byte(i + k) else 0).toLong()
                        val n = (v shr (24 - (index * bits % 8).toInt() - minOf(bits, 16)) and top).toInt()
                        if (photometric == 3) n else (n * 255L / top).toInt()
                    }
                }
                if (signed && bits % 8 == 0 && photometric < 8) into[x] = into[x] xor 0x80
            }
        }

        private val palette: IntArray? = folder.numbers(COLOR_MAP)?.let { m ->
            val n = m.size / 3
            // qualche programma ci scrive valori a 8 bit
            val shift = if (m.any { it > 255 }) 8 else 0
            IntArray(n) { rgb((m[it] shr shift).toInt() and 255, (m[it + n] shr shift).toInt() and 255, (m[it + 2 * n] shr shift).toInt() and 255) }
        }

        private val base = when (photometric) { 2, 6, 8, 9, 10, 34892 -> minOf(3, samples); 5 -> 4; else -> 1 }
        private val extra = folder.int(EXTRA, 0)
        private val alphaAt = if (samples > base && extra in 1..2 && base < 5) base else -1

        private fun colors(v: Array<IntArray>, into: IntArray) {
            for (x in into.indices) {
                val a = v[0][x]
                var c = when {
                    photometric == 0 -> gray(255 - a)
                    photometric == 3 -> palette?.getOrElse(a) { OPAQUE } ?: gray(a)
                    photometric == 5 && samples >= 4 -> Colors.cmyk(a, v[1][x], v[2][x], v[3][x])
                    base < 3 -> gray(a)
                    photometric == 6 -> Colors.ycc(a, v[1][x], v[2][x])
                    photometric == 8 -> Colors.lab(a / 2.55f, v[1][x].toByte().toFloat(), v[2][x].toByte().toFloat())
                    photometric > 8 && photometric < 11 -> Colors.lab(a / 2.55f, v[1][x] - 128f, v[2][x] - 128f)
                    else -> rgb(a, v[1][x], v[2][x])
                }
                if (alphaAt >= 0) {
                    val alpha = v[alphaAt][x]
                    // premoltiplicato: si torna al colore vero
                    if (extra == 1 && alpha in 1..254) c = rgb(minOf(255, (c shr 16 and 255) * 255 / alpha), minOf(255, (c shr 8 and 255) * 255 / alpha), minOf(255, (c and 255) * 255 / alpha))
                    c = c and 0xffffff or (alpha shl 24)
                }
                into[x] = c
            }
        }
    }

    // 7 jpeg, 50001 webp: li legge Android
    private val PICTURES = setOf(7, 50001, 34927)
    private val KNOWN = setOf(1, 2, 3, 4, 5, 7, 8, 32946, 32773, 50001, 34927)
}
