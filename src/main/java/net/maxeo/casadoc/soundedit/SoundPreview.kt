@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.soundedit

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.wav.WavExtractor
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.media.LocalPlayer
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Fa sentire un audio che si sta tagliando, com'è adesso: si calcola mentre si ascolta, senza scrivere niente. [mix] dà il suono di un progetto, [mayPlay] dice se si può suonare. Dal thread principale. */
class SoundPreview(context: Context, private val mix: (SoundProject) -> SoundMix, private val mayPlay: () -> Boolean = { true }, private val failed: () -> Unit) {
    private val player = LocalPlayer.create(context, false)
    private var loaded: SoundProject? = null
    var playing by mutableStateOf(false)
        private set

    /** In microsecondi. */
    val position get() = player.currentPosition * 1000

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                playing = p.playWhenReady && p.playbackState in Player.STATE_BUFFERING..Player.STATE_READY
            }

            override fun onPlayerError(e: PlaybackException) {
                AppLog.warning("CasadocSound", LogEvent.AUDIO_READ, e)
                loaded = null
                failed()
            }
        })
    }

    fun play(p: SoundProject, from: Long) {
        if (!mayPlay()) return pause()
        if (loaded !== p) {
            loaded = p
            val stream = lazy { SoundStream(mix(p)) }
            player.setMediaSource(ProgressiveMediaSource.Factory({ Source(stream) }, ExtractorsFactory { arrayOf(WavExtractor()) }).createMediaSource(MediaItem.fromUri(Uri.parse("mix:sound"))), from / 1000)
            player.prepare()
        } else player.seekTo(from / 1000)
        player.play()
    }

    /** Dello stesso audio adesso si sa di più: la prossima volta si ricalcola. */
    fun forget() {
        loaded = null
    }

    fun pause() = player.pause()
    fun release() = player.release()

    /** I byte di [stream] da dove li chiede il lettore: li prepara un thread, di poco in anticipo. */
    private class Source(private val stream: Lazy<SoundStream>) : BaseDataSource(false) {
        private val ready = ArrayBlockingQueue<ByteArray>(16)
        private var now = ByteArray(0)
        private var at = 0
        private var left = 0L
        private var uri: Uri? = null
        private var worker: Thread? = null

        @Volatile private var closed = false
        @Volatile private var broken: Throwable? = null

        override fun open(spec: DataSpec): Long {
            transferInitializing(spec)
            uri = spec.uri
            val s = stream.value
            left = (s.size - spec.position).coerceAtLeast(0)
            if (spec.length != C.LENGTH_UNSET.toLong()) left = minOf(left, spec.length)
            val length = left
            worker = thread(name = "sound-preview") {
                try {
                    s.write(spec.position, length, object : OutputStream() {
                        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            val part = b.copyOfRange(off, off + len)
                            while (!ready.offer(part, 100, TimeUnit.MILLISECONDS)) if (closed) throw IOException("chiuso")
                        }
                    })
                } catch (e: Exception) {
                    if (!closed) broken = e
                }
            }
            transferStarted(spec)
            return length
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
            if (length == 0) 0 else if (left <= 0) C.RESULT_END_OF_INPUT else take(buffer, offset, length)
        } catch (e: InterruptedException) {
            throw InterruptedIOException()
        }

        private fun take(buffer: ByteArray, offset: Int, length: Int): Int {
            while (at == now.size) {
                val next = ready.poll(50, TimeUnit.MILLISECONDS)
                if (next != null) {
                    now = next
                    at = 0
                } else {
                    broken?.let { throw IOException(it) }
                    if (worker?.isAlive == false && ready.isEmpty()) throw IOException("suono interrotto")
                }
            }
            val n = minOf(length.toLong(), (now.size - at).toLong(), left).toInt()
            System.arraycopy(now, at, buffer, offset, n)
            at += n
            left -= n
            bytesTransferred(n)
            return n
        }

        override fun getUri() = uri

        override fun close() {
            uri = null
            val w = worker ?: return
            worker = null
            closed = true
            ready.clear()
            // dopo di lui ne può cominciare un altro sullo stesso suono
            try {
                w.join(500)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            transferEnded()
        }
    }
}
