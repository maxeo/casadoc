package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.IOUtils
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

/** Quanto ridurre: punti per pollice che restano alle immagini, e qualità del JPEG. */
enum class ShrinkLevel(val density: Int, val quality: Int) { LIGHT(220, 85), MEDIUM(150, 75), STRONG(100, 60) }

/**
 * Riduce le immagini di un PDF a quanto serve per come sono grandi sulla pagina, senza toccare altro. Solo quelle che si sanno rifare
 * uguali: grigio o RGB a 8 bit, JPEG o senza perdita. Maschere, 1 bit, CMYK, tavolozze e JPEG 2000 restano com'erano.
 */
internal class ImageShrinker(private val pdf: PDDocument, private val level: ShrinkLevel, private val codec: ImageCodec) {
    fun run(track: Track) {
        val sizes = Drawings.Sizes()
        val count = pdf.numberOfPages
        pdf.pages.forEachIndexed { i, page ->
            track.at(0.3 * i / count)
            sizes.add(page)
            // la miniatura: chi legge se la rifà
            page.cosObject.removeItem(COSName.THUMB)
        }
        val streams = pdf.document.objects.mapNotNull { it.`object` as? COSStream }
        val masks = identitySet<COSStream>()
        for (s in streams) for (k in listOf(COSName.MASK, COSName.SMASK)) (s.getDictionaryObject(k) as? COSStream)?.let(masks::add)
        streams.forEachIndexed { i, s ->
            track.at(0.3 + 0.7 * i / streams.size)
            if (s.getCOSName(COSName.SUBTYPE) == COSName.IMAGE && s !in masks) try {
                shrink(s, sizes[s].takeIf { sizes.complete })
            } catch (e: IOException) {
                // un'immagine rovinata resta com'è: magari un altro lettore la vede
            } catch (e: OutOfMemoryError) {
                // e così una troppo grande
            }
        }
    }

    private fun shrink(image: COSStream, inches: FloatArray?) {
        val width = image.getInt(COSName.WIDTH)
        val height = image.getInt(COSName.HEIGHT)
        if (width < 16 || height < 16 || !plain(image)) return
        val channels = channels(image.getDictionaryObject(COSName.COLORSPACE, COSName.CS)) ?: return
        val filters = when (val f = image.filters) {
            null -> emptyList()
            is COSName -> listOf(f)
            is COSArray -> (0 until f.size()).map { f.getObject(it) as? COSName ?: return }
            else -> return
        }
        val jpeg = filters.lastOrNull() in JPEG
        if (!(if (jpeg) filters.dropLast(1) else filters).all { it in LOSSLESS }) return
        val before = image.length
        // il grigio lo riscriviamo a colori: con un profilo suo cambierebbe tono
        if (channels == 1 && image.getDictionaryObject(COSName.COLORSPACE, COSName.CS) !in GRAY) return

        // quanto rimpicciolire: se è già poco più fitta di così non vale la pena di sfocarla
        val wanted = inches?.let { maxOf(it[0] * level.density / width, it[1] * level.density / height) } ?: 1f
        val scale = if (wanted > 0f && wanted < 0.8f) wanted else 1f
        val w = (width * scale).roundToInt().coerceAtLeast(8)
        val h = (height * scale).roundToInt().coerceAtLeast(8)
        val made = (if (jpeg) {
            if (parameters(image, filters.size - 1)?.containsKey(key("ColorTransform")) == true) return
            val head = PDStream(image).createInputStream(JPEG_NAMES).use { JpegHead.of(IOUtils.toByteArray(it)) } ?: return
            if (head.width != width || head.height != height || head.channels != channels) return
            codec.redo(head.bytes, w, h, level.quality)
        } else {
            if (w.toLong() * h > MAX_PIXELS) return
            val pixels = image.createInputStream().use { RowReducer(width, height, w, h, channels).read(it) } ?: return
            codec.encode(pixels, w, h, level.quality)
        }) ?: return
        // rifare un JPEG gli toglie un po' di qualità: per risparmiare quasi niente no
        if (made.size >= before * 0.9) return
        image.createRawOutputStream().use { it.write(made) }
        image.setItem(COSName.FILTER, COSName.DCT_DECODE)
        for (k in listOf(COSName.DECODE_PARMS, COSName.F_DECODE_PARMS, key("DP"), COSName.F, COSName.CS, COSName.DECODE)) image.removeItem(k)
        image.setInt(COSName.WIDTH, w)
        image.setInt(COSName.HEIGHT, h)
        image.setInt(COSName.BITS_PER_COMPONENT, 8)
        if (channels == 1) image.setItem(COSName.COLORSPACE, COSName.DEVICERGB)
    }

    private fun plain(image: COSStream): Boolean {
        if (image.getBoolean(COSName.IMAGE_MASK, COSName.IM, false) || image.getInt(COSName.BITS_PER_COMPONENT, COSName.BPC, 0) != 8) return false
        // una serie di colori trasparenti: il JPEG li cambierebbe
        if (image.getDictionaryObject(COSName.MASK) is COSArray) return false
        // colori già mescolati con lo sfondo: vanno insieme alla maschera, punto per punto
        if ((image.getDictionaryObject(COSName.SMASK) as? COSDictionary)?.containsKey(COSName.MATTE) == true) return false
        val decode = image.array(COSName.DECODE) ?: return true
        return decode.toFloatArray().withIndex().all { (i, x) -> x == (i % 2).toFloat() }
    }

    private fun parameters(image: COSStream, index: Int): COSDictionary? = when (val p = image.getDictionaryObject(COSName.DECODE_PARMS, key("DP"))) {
        is COSDictionary -> p
        is COSArray -> if (index < p.size()) p.getObject(index) as? COSDictionary else null
        else -> null
    }

    // quanti colori per punto, se è uno degli spazi che si sanno trattare
    private fun channels(space: COSBase?): Int? = when {
        space == COSName.DEVICERGB || space == COSName.RGB -> 3
        space in GRAY -> 1
        space is COSArray && space.size() > 1 -> when (space.getObject(0)) {
            COSName.CALRGB -> 3
            COSName.ICCBASED -> (space.getObject(1) as? COSStream)?.takeIf { it.getInt(COSName.N) == 3 && profile(it) == "RGB " }?.let { 3 }
            else -> null
        }
        else -> null
    }

    // lo spazio dei colori di un profilo ICC sta ai byte 16-19
    private fun profile(s: COSStream): String? = s.createInputStream().use { input ->
        val head = ByteArray(20)
        if (IOUtils.populateBuffer(input, head) < 20L) null else String(head, 16, 4, Charsets.US_ASCII)
    }

    private companion object {
        /** I punti che si tengono in memoria mentre se ne fa un JPEG. */
        const val MAX_PIXELS = 16_000_000L
        val JPEG = setOf(COSName.DCT_DECODE, COSName.DCT_DECODE_ABBREVIATION)
        val JPEG_NAMES = JPEG.map { it.name }
        val LOSSLESS = setOf(COSName.FLATE_DECODE, COSName.FLATE_DECODE_ABBREVIATION, COSName.LZW_DECODE, COSName.LZW_DECODE_ABBREVIATION, COSName.RUN_LENGTH_DECODE,
            COSName.RUN_LENGTH_DECODE_ABBREVIATION, COSName.ASCII85_DECODE, COSName.ASCII85_DECODE_ABBREVIATION, COSName.ASCII_HEX_DECODE, COSName.ASCII_HEX_DECODE_ABBREVIATION)
        val GRAY = setOf<COSBase?>(COSName.DEVICEGRAY, COSName.G)
    }
}

/** Rimpicciolisce mentre legge, una riga per volta, facendo la media dei punti che finiscono nello stesso. */
internal class RowReducer(private val width: Int, private val height: Int, private val w: Int, private val h: Int, private val channels: Int) {
    /** I punti 0xRRGGBB; null se i dati finiscono prima. */
    fun read(input: InputStream): IntArray? {
        val out = IntArray(w * h)
        val row = ByteArray(width * channels)
        val sums = LongArray(w * 3)
        val counts = IntArray(w)
        val column = IntArray(width) { (it.toLong() * w / width).toInt() }
        var line = 0
        fun flush() {
            for (x in 0 until w) {
                val n = counts[x].coerceAtLeast(1)
                out[line * w + x] = ((sums[x * 3] / n).toInt() shl 16) or ((sums[x * 3 + 1] / n).toInt() shl 8) or (sums[x * 3 + 2] / n).toInt()
            }
            sums.fill(0)
            counts.fill(0)
        }
        for (y in 0 until height) {
            if (IOUtils.populateBuffer(input, row) < row.size) return null
            val to = (y.toLong() * h / height).toInt()
            if (to != line) {
                flush()
                line = to
            }
            for (x in 0 until width) {
                val c = column[x]
                for (k in 0 until 3) sums[c * 3 + k] += (row[x * channels + if (channels == 3) k else 0].toInt() and 0xff).toLong()
                counts[c]++
            }
        }
        flush()
        return out
    }
}

/** Le misure di un JPEG, e i suoi [bytes] senza il profilo dei colori: in un PDF conta quello del PDF, e Android invece seguirebbe l'altro. */
internal class JpegHead(val width: Int, val height: Int, val channels: Int, val bytes: ByteArray) {
    companion object {
        fun of(x: ByteArray): JpegHead? {
            fun u8(i: Int) = x[i].toInt() and 0xff
            fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
            if (x.size < 4 || u16(0) != 0xffd8) return null
            val profiles = ArrayList<IntRange>()
            var at = 2
            while (at + 9 < x.size) {
                if (u8(at) != 0xff) return null
                val marker = u8(at + 1)
                if (marker == 0xff) {
                    at++
                    continue
                }
                if (marker == 0xda || marker == 0xd9) return null
                val end = at + 2 + u16(at + 2)
                if (end > x.size) return null
                if (marker == 0xe2) profiles += at until end
                if (marker in 0xc0..0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
                    if (marker > 0xc2 || u8(at + 4) != 8) return null
                    // senza la fine è tagliato: rifarlo cambierebbe quello che si vede al posto della parte che manca
                    if ((x.size - 2 downTo end).none { u16(it) == 0xffd9 }) return null
                    val out = java.io.ByteArrayOutputStream(x.size)
                    var from = 0
                    for (p in profiles) {
                        out.write(x, from, p.first - from)
                        from = p.last + 1
                    }
                    out.write(x, from, x.size - from)
                    return JpegHead(u16(at + 7), u16(at + 5), u8(at + 9), out.toByteArray())
                }
                at = end
            }
            return null
        }
    }
}
