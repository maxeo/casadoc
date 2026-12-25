package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException

/** Legge jpeg e png che stanno dentro altri formati: sul telefono lo fa Android, nelle prove il PC. Null se non ci si riesce. */
fun interface Embedded {
    fun read(bytes: ByteArray): Pixels?
}

/** Quello che serve a chi decodifica: il file, quanti punti al massimo può dare e chi legge i jpeg e png incorporati. */
class Job(val input: Input, val embedded: Embedded, val max: Int = MAX_PIXELS, val page: Int = 0) {
    /** Un'immagine incorporata che è tutta la foto. */
    fun picture(bytes: ByteArray): Pixels = fit(whole(bytes))

    /** Un'immagine incorporata che ne è un pezzo: alla grandezza sua. */
    fun whole(bytes: ByteArray): Pixels = embedded.read(bytes) ?: throw IOException("immagine incorporata illeggibile")

    fun fit(p: Pixels): Pixels {
        if (p.width.toLong() * p.height <= max) return p
        val small = Raster(p.width, p.height, max).fill {
            for (y in 0 until height) {
                System.arraycopy(p.argb, y * width, row, 0, width)
                put(y)
            }
        }
        return Pixels(small.width, small.height, small.argb, p.sourceWidth, p.sourceHeight, p.partial)
    }

    companion object {
        /** 24 megapixel: più dello schermo di qualunque telefono, 96 MB di memoria. */
        const val MAX_PIXELS = 24_000_000
    }
}

/** Il decodificatore di un formato che Android non legge. */
interface Decoder {
    /** Se il file è di questo formato; [extension] conta solo per i formati senza una firma. */
    fun accepts(input: Input, extension: String): Boolean

    fun pages(input: Input): Int = 1

    fun decode(job: Job): Pixels
}

object Decoders {
    private val all: List<Decoder> = listOf(PsdDecoder, TiffDecoder, DdsDecoder, ExrDecoder, HdrDecoder, SgiDecoder, RasDecoder, PnmDecoder, XpmDecoder, XbmDecoder, IffDecoder, IcoDecoder, MngDecoder,
        Jp2Decoder, PcdDecoder, EpsDecoder, PcxDecoder, TgaDecoder)

    fun find(input: Input, extension: String): Decoder? = all.firstOrNull {
        input.little = false
        try {
            it.accepts(input, extension)
        } catch (e: IOException) {
            false
        }
    }

    /** Decodifica con quanti punti stanno in memoria: se non ci stanno si riprova più piccolo. */
    fun decode(decoder: Decoder, input: Input, embedded: Embedded, max: Int = Job.MAX_PIXELS, page: Int = 0): Pixels {
        var limit = max
        while (true) try {
            input.little = false
            return decoder.decode(Job(input, embedded, limit, page))
        } catch (e: OutOfMemoryError) {
            limit /= 4
            if (limit < 200_000) throw PhotoException(UiText(R.string.photo_too_large_memory))
        } catch (e: PhotoException) {
            throw e
        } catch (e: Exception) {
            throw PhotoException(UiText(R.string.photo_damaged))
        } catch (e: StackOverflowError) {
            throw PhotoException(UiText(R.string.photo_damaged))
        }
    }
}
