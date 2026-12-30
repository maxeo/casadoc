@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.media3.common.util.GlUtil
import java.io.File
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * I fotogrammi di un video in una texture esterna, quello giusto per ogni istante: avanti si decodifica di seguito, indietro o lontano si riparte
 * dal fotogramma chiave prima. Più di [patience] secondi non si aspetta. [decoder] è quello da usare; se non c'è lo sceglie Android. Tutto sul thread di OpenGL che la crea, e bloccante.
 */
internal class TakeFrames(file: File, private val patience: Int = 2, decoder: String? = null) {
    val texture = GlUtil.createExternalTexture()
    val matrix = FloatArray(16)
    private val image = SurfaceTexture(texture)
    private val surface = Surface(image)
    private val thread = HandlerThread("take-frames").apply { start() }
    private val drawn = Semaphore(0)
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()

    /** Il fotogramma nella texture, e quello già decodificato che viene dopo. */
    private var shown = NONE
    private var aheadIndex = -1
    private var aheadTime = NONE
    private var asked = NONE
    private var fed = false
    private var ended = false

    /** L'ultimo [show] ha smesso di aspettare prima di arrivare all'istante chiesto. */
    var late = false
        private set

    init {
        try {
            image.setOnFrameAvailableListener({ drawn.release() }, Handler(thread.looper))
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (Build.VERSION.SDK_INT >= 31) format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            codec = (if (decoder != null) MediaCodec.createByCodecName(decoder) else MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))).also {
                it.configure(format, surface, null, 0)
                it.start()
            }
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    /**
     * L'istante del fotogramma che è nella texture, e quello che dice la texture stessa: sono lo stesso, a meno che il decodificatore non sia in ritardo di uno. A chi
     * deve sapere che cosa si vede davvero servono tutti e due.
     */
    val times: List<Long> get() = listOfNotNull(shown, (image.timestamp / 1000).takeIf { it != shown && kotlin.math.abs(it - shown) < FAR })

    /** Che cosa c'è nella texture dopo [show]. */
    enum class Shown { NOTHING, SAME, NEW }

    /** Mette nella texture il fotogramma dell'istante [at] del file, e dice se è cambiato. */
    fun show(at: Long): Shown {
        val back = at < asked && shown > at + NEAR
        // finite le immagini, più avanti non c'è altro: ripartire ridarebbe la stessa
        // se l'ultima volta non si è fatto in tempo si continua da dove si era: ripartendo non si arriverebbe mai
        val going = late && at >= asked && at - asked <= FAR
        val far = !going && !ended && at - maxOf(shown, aheadTime) > FAR
        if (shown != NONE && (back || far) || shown == NONE && asked != NONE && !going) restart(at) else if (asked == NONE) extractor.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        asked = at
        late = false
        // il fotogramma migliore visto finora, non ancora disegnato
        var best = -1
        var bestTime = NONE
        val until = System.nanoTime() + patience * 1_000_000_000L
        while (true) {
            if (aheadIndex >= 0) {
                if (aheadTime > at + NEAR) break
                if (best >= 0) checkNotNull(codec).releaseOutputBuffer(best, false)
                best = aheadIndex
                bestTime = aheadTime
                aheadIndex = -1
            }
            if (ended) break
            if (System.nanoTime() > until) {
                late = true
                break
            }
            next()
        }
        // prima dell'inizio, o appena ripartiti troppo avanti: il primo che c'è
        if (best < 0 && shown == NONE && aheadIndex >= 0) {
            best = aheadIndex
            bestTime = aheadTime
            aheadIndex = -1
        }
        val new = best >= 0 && draw(best, bestTime)
        // il decodificatore prepara i prossimi mentre si disegna questo
        feed()
        return if (new) Shown.NEW else if (shown == NONE) Shown.NOTHING else Shown.SAME
    }

    /** Dà al decodificatore tutto quello che può prendere. */
    private fun feed() {
        val codec = checkNotNull(codec)
        while (!fed) {
            val i = codec.dequeueInputBuffer(0)
            if (i < 0) return
            val n = extractor.readSampleData(checkNotNull(codec.getInputBuffer(i)), 0)
            if (n < 0) {
                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                fed = true
            } else {
                codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                extractor.advance()
            }
        }
    }

    private fun next() {
        val codec = checkNotNull(codec)
        feed()
        val o = codec.dequeueOutputBuffer(info, 2_000)
        if (o < 0) return
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
        if (info.size > 0) {
            aheadIndex = o
            aheadTime = info.presentationTimeUs
        } else codec.releaseOutputBuffer(o, false)
    }

    private fun draw(index: Int, time: Long): Boolean {
        drawn.drainPermits()
        checkNotNull(codec).releaseOutputBuffer(index, true)
        if (!drawn.tryAcquire(patience * 250L, TimeUnit.MILLISECONDS)) return false
        image.updateTexImage()
        image.getTransformMatrix(matrix)
        shown = time
        return true
    }

    private fun restart(at: Long) {
        checkNotNull(codec).flush()
        extractor.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        shown = NONE
        aheadIndex = -1
        aheadTime = NONE
        fed = false
        ended = false
    }

    fun release() {
        runCatching { codec?.release() }
        codec = null
        extractor.release()
        surface.release()
        image.release()
        thread.quitSafely()
        runCatching { GlUtil.deleteTexture(texture) }
    }

    companion object {
        /** Il formato del video di [file]. */
        fun mime(file: File): String = MediaExtractor().run {
            try {
                setDataSource(file.path)
                (0 until trackCount).firstNotNullOf { i -> getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.takeIf { it.startsWith("video/") } }
            } finally {
                release()
            }
        }

        private const val NONE = Long.MIN_VALUE / 2

        /** Metà fotogramma: si prende il più vicino. */
        private const val NEAR = 16_000L

        /** Oltre, conviene ripartire dal fotogramma chiave invece di decodificare tutto quello che sta in mezzo. */
        private const val FAR = 700_000L
    }
}
