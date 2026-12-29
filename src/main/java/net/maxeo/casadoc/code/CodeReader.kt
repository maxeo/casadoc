package net.maxeo.casadoc.code

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.ReaderException
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** I codici che si leggono; [weak] quelli senza un controllo forte: dal vivo si accettano solo se visti due volte. */
internal enum class CodeFormat(val label: String, val zxing: BarcodeFormat, val weak: Boolean = false) {
    QR("QR", BarcodeFormat.QR_CODE),
    DATA_MATRIX("Data Matrix", BarcodeFormat.DATA_MATRIX),
    AZTEC("Aztec", BarcodeFormat.AZTEC),
    PDF417("PDF417", BarcodeFormat.PDF_417),
    EAN13("EAN-13", BarcodeFormat.EAN_13),
    EAN8("EAN-8", BarcodeFormat.EAN_8),
    UPCA("UPC-A", BarcodeFormat.UPC_A),
    UPCE("UPC-E", BarcodeFormat.UPC_E, weak = true),
    CODE128("Code 128", BarcodeFormat.CODE_128),
    CODE39("Code 39", BarcodeFormat.CODE_39, weak = true),
    ITF("ITF", BarcodeFormat.ITF, weak = true);

    /** Un numero di prodotto: il testo è il numero e basta. */
    val product get() = this == EAN13 || this == EAN8 || this == UPCA || this == UPCE

    companion object {
        fun of(format: BarcodeFormat) = entries.firstOrNull { it.zxing == format }
    }
}

/** Un codice trovato. [x] e [y] sono il suo centro in parti dell'immagine, da 0 a 1. Il contenuto non va scritto in registri né in file. */
internal data class FoundCode(val text: String, val format: CodeFormat, val x: Float = .5f, val y: Float = .5f) {
    // così non finisce per sbaglio in un messaggio
    override fun toString() = "FoundCode($format)"
}

/** Un'immagine in toni di grigio, un byte per punto, riga dopo riga. */
internal class Gray(val width: Int, val height: Int, val luma: ByteArray) {
    init {
        require(width > 0 && height > 0 && luma.size >= width * height)
    }

    fun at(x: Int, y: Int) = luma[y * width + x].toInt() and 0xff

    /** Ruotata di [quarters] quarti di giro in senso orario. */
    fun turned(quarters: Int): Gray {
        val q = Math.floorMod(quarters, 4)
        if (q == 0) return this
        val w = if (q % 2 == 0) width else height
        val h = if (q % 2 == 0) height else width
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = when (q) {
            1 -> luma[(height - 1 - x) * width + y]
            2 -> luma[(height - 1 - y) * width + width - 1 - x]
            else -> luma[x * width + width - 1 - y]
        }
        return Gray(w, h, out)
    }

    companion object {
        /** Da punti ARGB; quello che è trasparente vale bianco, come si vede su una pagina. */
        fun of(width: Int, height: Int, argb: IntArray): Gray {
            val out = ByteArray(width * height)
            for (i in out.indices) {
                val p = argb[i]
                val alpha = p ushr 24
                val light = ((p shr 16 and 0xff) * 306 + (p shr 8 and 0xff) * 601 + (p and 0xff) * 117) shr 10
                out[i] = ((light * alpha + 255 * (255 - alpha)) / 255).toByte()
            }
            return Gray(width, height, out)
        }
    }
}

/** Da un'immagine ai codici che ci sono: non sa niente di schermate né di fotocamere. */
internal object CodeReader {
    private const val WORKERS = 4L

    private val hints = mapOf<DecodeHintType, Any>(
        DecodeHintType.POSSIBLE_FORMATS to CodeFormat.entries.map { it.zxing },
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to true,
    )
    /**
     * I codici di [image], senza ripetizioni. Con [thorough] (una foto, non un fotogramma) se non se ne trova nessuno si insiste: come si
     * prepara ogni tentativo lo dice [CodePrep]. [turn] è il numero del fotogramma.
     */
    fun read(image: Gray, thorough: Boolean = false, turn: Int = 0): List<FoundCode> {
        if (!thorough) return group(CodePrep.frame(image, turn))
        val groups = CodePrep.photo(image).iterator()
        // il primo da solo: spesso basta lui
        val first = group(groups.next())
        if (first.isNotEmpty()) return first
        return together(groups)
    }

    private fun group(attempts: Sequence<CodePrep.Attempt>) = attempts.flatMap(::pass).distinctBy { it.format to it.text }.toList()

    // I gruppi che restano, qualcuno alla volta: vale il primo in ordine che trova qualcosa, come farli uno dopo l'altro ma senza
    // aspettarli tutti in fila. Con poca memoria libera o un solo processore si va in fila davvero.
    private fun together(groups: Iterator<Sequence<CodePrep.Attempt>>): List<FoundCode> {
        val runtime = Runtime.getRuntime()
        val room = (runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / (48L shl 20)
        val workers = minOf(runtime.availableProcessors() - 1L, room, WORKERS).toInt()
        if (workers < 2) return groups.asSequence().map(::group).firstOrNull { it.isNotEmpty() }.orEmpty()
        val pool = Executors.newFixedThreadPool(workers)
        try {
            while (groups.hasNext()) {
                val batch = ArrayList<Callable<List<FoundCode>>>(workers)
                while (batch.size < workers && groups.hasNext()) groups.next().let { batch += Callable { group(it) } }
                pool.invokeAll(batch).firstNotNullOfOrNull { done -> done.get().ifEmpty { null } }?.let { return it }
            }
            return emptyList()
        } catch (e: ExecutionException) {
            // la memoria finita, per esempio, arriva a chi ha chiesto come se fosse successo a lui
            throw e.cause ?: e
        } finally {
            pool.shutdown()
        }
    }

    private fun pass(attempt: CodePrep.Attempt): List<FoundCode> {
        val image = attempt.image
        val source = Source(image)
        val bitmap = BinaryBitmap(if (attempt.black == CodePrep.Black.LOCAL) HybridBinarizer(source) else GlobalHistogramBinarizer(source))
        val results = ArrayList<Result>()
        // prima i QR, che il lettore generale a volte non separa quando sono più d'uno
        tried { results += QRCodeMultiReader().decodeMultiple(bitmap, hints) }
        tried { results += GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(bitmap, hints) }
        return results.mapNotNull { r ->
            val format = CodeFormat.of(r.barcodeFormat) ?: return@mapNotNull null
            val text = r.text?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val points = r.resultPoints.orEmpty().filterNotNull()
            if (!BarCheck.holds(image, format, text, points)) return@mapNotNull null
            val x = if (points.isEmpty()) .5f else points.map { it.x }.average().toFloat() / image.width
            val y = if (points.isEmpty()) .5f else points.map { it.y }.average().toFloat() / image.height
            val (backX, backY) = attempt.back(x, y)
            FoundCode(text, format, backX.coerceIn(0f, 1f), backY.coerceIn(0f, 1f))
        }
    }

    fun source(image: Gray): LuminanceSource = Source(image)

    // un'immagine difficile può far inciampare il lettore anche fuori dalle sue eccezioni: vale come «niente»
    private inline fun tried(block: () -> Unit) {
        try {
            block()
        } catch (e: ReaderException) {
        } catch (e: IllegalArgumentException) {
        } catch (e: IndexOutOfBoundsException) {
        }
    }

    // ZXing ruota e ritaglia solo se la sorgente lo sa fare
    private class Source(private val image: Gray) : LuminanceSource(image.width, image.height) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = row?.takeIf { it.size >= width } ?: ByteArray(width)
            image.luma.copyInto(out, 0, y * width, (y + 1) * width)
            return out
        }

        override fun getMatrix(): ByteArray = if (image.luma.size == width * height) image.luma else image.luma.copyOf(width * height)

        override fun isCropSupported() = true

        override fun crop(left: Int, top: Int, width: Int, height: Int): LuminanceSource {
            val out = ByteArray(width * height)
            for (y in 0 until height) image.luma.copyInto(out, y * width, (top + y) * image.width + left, (top + y) * image.width + left + width)
            return Source(Gray(width, height, out))
        }

        override fun isRotateSupported() = true

        override fun rotateCounterClockwise(): LuminanceSource = Source(image.turned(3))
    }
}

/**
 * Dal vivo un fotogramma può vedere solo uno di due codici vicini, o leggere male uno di quelli senza controllo: dal primo che si vede si
 * guardano ancora [frames] fotogrammi, e quelli deboli si tengono solo se visti due volte.
 */
internal class Gathering(private val frames: Int = 3) {
    private val seen = LinkedHashMap<Pair<CodeFormat, String>, Pair<FoundCode, Int>>()
    private var left = 0

    /** I codici di un altro fotogramma; dà quelli raccolti quando è ora di mostrarli, con il centro dell'ultima volta. */
    fun add(codes: List<FoundCode>): List<FoundCode>? {
        if (seen.isEmpty()) {
            if (codes.isEmpty()) return null
            left = frames
        } else left--
        for (c in codes) {
            val key = c.format to c.text
            seen[key] = c to (seen[key]?.second ?: 0) + 1
        }
        if (left > 0) return null
        val sure = seen.values.filter { (code, times) -> !code.format.weak || times > 1 }.map { it.first }
        seen.clear()
        return sure.ifEmpty { null }
    }

    fun clear() = seen.clear()
}
