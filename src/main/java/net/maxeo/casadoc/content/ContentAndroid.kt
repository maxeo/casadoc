@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.content

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessRead
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.card.Envelope
import net.maxeo.casadoc.view.card.SourceBytes
import java.io.Closeable
import java.io.File
import java.io.IOException

// Come le parti di Android e le librerie leggono un contenuto: dal percorso se è un file, se no dal suo canale.

/** Un descrittore in sola lettura, da chiudere. [context] serve solo per un contenuto senza file, che lo dà un processo di Android chiedendo i byte qui. */
fun Content.descriptor(context: Context?): ParcelFileDescriptor {
    file?.let { return ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
    val input = input()
    // un thread per descrittore: uno lento non ferma gli altri, e se ne va con lui
    val thread = HandlerThread("content").apply { start() }
    try {
        return context!!.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
            override fun onGetSize() = input.length()

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                input.seek(offset)
                maxOf(0, input.read(data, 0, size))
            } catch (e: Exception) {
                throw ErrnoException("read", OsConstants.EIO, e)
            }

            override fun onRelease() {
                runCatching { input.close() }
                thread.quitSafely()
            }
        }, Handler(thread.looper))
    } catch (e: Throwable) {
        input.close()
        thread.quitSafely()
        throw e
    }
}

/** Quello che Android disegna: ogni volta che la si usa si apre un descrittore, che chiude lui. */
fun Content.image(context: Context?): ImageDecoder.Source =
    file?.let(ImageDecoder::createSource) ?: ImageDecoder.createSource { AssetFileDescriptor(descriptor(context), 0, AssetFileDescriptor.UNKNOWN_LENGTH) }

/** I dati Exif si leggono tutti alla creazione: dopo non resta aperto niente. */
fun Content.exif(context: Context?): ExifInterface = file?.let { ExifInterface(it) } ?: descriptor(context).use { ExifInterface(it.fileDescriptor) }

class ContentMediaSource(content: Content) : MediaDataSource() {
    private val input = content.input()

    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        input.seek(position)
        return input.read(buffer, offset, size)
    }

    override fun getSize() = input.length()

    @Synchronized override fun close() = input.close()
}

private inline fun Content.toMedia(path: (String) -> Unit, source: (MediaDataSource) -> Unit): Closeable {
    file?.let {
        path(it.path)
        return Closeable { }
    }
    val own = ContentMediaSource(this)
    try {
        source(own)
    } catch (e: Throwable) {
        own.close()
        throw e
    }
    return own
}

/** Quello che dà si chiude dopo aver rilasciato il lettore: Android non lo fa sempre. */
fun MediaMetadataRetriever.setContent(content: Content): Closeable = content.toMedia(::setDataSource, ::setDataSource)

fun MediaExtractor.setContent(content: Content): Closeable = content.toMedia({ setDataSource(it) }, { setDataSource(it) })

fun MediaPlayer.setContent(content: Content): Closeable = content.toMedia({ setDataSource(it) }, { setDataSource(it) })

/** Per il lettore di Media3. */
class ContentDataSource(private val content: Content) : BaseDataSource(false) {
    private var input: ContentInput? = null
    private var uri: Uri? = null
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        val f = content.input().also { input = it }
        f.seek(spec.position)
        left = (f.length() - spec.position).coerceAtLeast(0)
        if (spec.length != C.LENGTH_UNSET.toLong()) left = minOf(left, spec.length)
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = input!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) throw IOException("contenuto tagliato")
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        uri = null
        input?.let {
            input = null
            it.close()
            transferEnded()
        }
    }
}

/** Per pdfbox. */
class ContentRandomAccess(content: Content) : RandomAccessRead {
    private val input = content.input()
    private val size = input.length()
    private var closed = false

    override fun read() = input.read()
    override fun read(b: ByteArray) = input.read(b)
    override fun read(b: ByteArray, offset: Int, length: Int) = input.read(b, offset, length)
    override fun getPosition() = input.filePointer
    override fun seek(position: Long) = input.seek(position)
    override fun length() = size
    override fun isClosed() = closed
    override fun peek(): Int = read().also { if (it >= 0) rewind(1) }
    override fun rewind(bytes: Int) = seek(position - bytes)
    override fun readFully(length: Int): ByteArray = ByteArray(length).also { input.readFully(it) }
    override fun isEOF() = position >= size
    override fun available() = minOf(size - position, Int.MAX_VALUE.toLong()).toInt()

    override fun close() {
        closed = true
        input.close()
    }
}

/** Gli appoggi di un PDF che non è un file stanno in memoria, e più di così non ne prendono. */
private const val PDF_MEMORY = 96L shl 20

/** Il PDF aperto con pdfbox. Gli appoggi di un file vanno in [temporaries]; gli altri non toccano il disco. */
fun Content.pdf(temporaries: File, password: String = ""): PDDocument = try {
    openPdf(temporaries, password)
} catch (e: StackOverflowError) {
    // elenchi uno dentro l'altro a migliaia
    throw IOException("pdf troppo annidato", e)
} catch (e: UnreadableException) {
    throw IOException("busta della firma rovinata", e)
}

/** Un PDF che nella busta della sua firma è a pezzi, ricomposto in memoria: Android così com'è non lo apre. Gli altri restano come sono. */
fun Content.joinedPdf(): Content = if (!CasadocFormat.isSignedPdf(head(FileTypes.HEAD))) this else try {
    SourceBytes(this).use { bytes -> Envelope(bytes).run { if (inPieces && size <= PDF_MEMORY) BytesContent(name, stream().readBytes()) else this@joinedPdf } }
} catch (e: UnreadableException) {
    this
}

private fun Content.openPdf(temporaries: File, password: String): PDDocument {
    // dentro la busta di una firma pdfbox non lo trova, e può essere a pezzi: legge quello che se ne ricompone
    if (CasadocFormat.isSignedPdf(head(FileTypes.HEAD))) return SourceBytes(this).use { bytes ->
        PDDocument.load(Envelope(bytes).stream(), password, if (leavesTraces) MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries) else MemoryUsageSetting.setupMainMemoryOnly(PDF_MEMORY))
    }
    file?.let { return PDDocument.load(it, password, MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries)) }
    val scratch = ScratchFile(MemoryUsageSetting.setupMainMemoryOnly(PDF_MEMORY))
    try {
        val source = ContentRandomAccess(this)
        try {
            return PDFParser(source, password, scratch).apply { parse() }.pdDocument
        } catch (e: Throwable) {
            source.close()
            throw e
        }
    } catch (e: Throwable) {
        scratch.close()
        throw e
    }
}
