@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.media

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentDataSource
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.developer.playerDecoders
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.cloud.Remotes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.IOException

/** Il lettore di Media3 messo a punto per i file del telefono: la rete solo per un file che si apre da un collegamento, focus audio e cuffie staccate gestiti da lui. */
object LocalPlayer {
    private const val M2TS = "m2ts"
    private const val REMOTE = "casadoc-remote"
    private const val CONTENT = "casadoc-content"

    /** Quello che il lettore può aprire: un indirizzo scritto in un file non porta mai in rete. */
    private val OWN = setOf("file", "data", M2TS, REMOTE, CONTENT)

    fun create(context: Context, video: Boolean): ExoPlayer {
        return ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true).setMediaCodecSelector(playerDecoders))
            .setMediaSourceFactory(ItemSources(context))
            .setBandwidthMeter(NoNetwork)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (video) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(if (video) 10_000 else 15_000).setSeekForwardIncrementMs(if (video) 10_000 else 15_000)
            .build()
    }

    private val extractors = ExtractorsFactory { arrayOf(AiffExtractor(), *DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).createExtractors()) }

    private fun data(context: Context, content: Content? = null) = DefaultDataSource.Factory(context).let { base -> DataSource.Factory { Source(base.createDataSource(), (context.applicationContext as CasadocApp).remotes, content) } }

    /** Come si leggono i file: anche chi converte deve aprire gli stessi. */
    fun sources(context: Context) = DefaultMediaSourceFactory(data(context), extractors)

    /** Le tracce di [file] un pezzo alla volta; chi lo riceve lo deve rilasciare. */
    fun extractor(context: Context, file: File): MediaExtractorCompat = extractor(context, file.content())

    fun extractor(context: Context, content: Content): MediaExtractorCompat = MediaExtractorCompat(extractors, data(context, content)).also {
        try {
            it.setDataSource(uriOf(content), 0)
        } catch (e: IOException) {
            it.release()
            throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
        }
    }

    /** L'indirizzo con cui il lettore apre [file]: quello solito, quello dei video delle videocamere, o quello di un file che si legge da un collegamento. */
    fun uriOf(file: File): Uri = if (Remotes.streamOf(file) != null) Uri.fromFile(file).buildUpon().scheme(REMOTE).build() else if (isM2ts(file)) Uri.fromFile(file).buildUpon().scheme(M2TS).build() else Uri.fromFile(file)

    /** Un contenuto senza file non ha un indirizzo vero, e il suo nome non deve finire da nessuna parte: chi legge lo trova in [item]. */
    private fun uriOf(content: Content): Uri = content.file?.let(::uriOf) ?: Uri.Builder().scheme(if (runCatching { isM2ts(content) }.getOrDefault(false)) M2TS else CONTENT).path("/").build()

    /** Quello da dare al lettore di [create] per sentire o vedere [content]. */
    fun item(content: Content): MediaItem.Builder = MediaItem.Builder().setUri(uriOf(content)).setTag(content.takeIf { it.file == null })

    /** Il contenuto senza file di [item], se lo è. */
    fun contentOf(item: MediaItem?) = item?.localConfiguration?.tag as? Content

    /** I sottotitoli viaggiano dentro l'indirizzo: nessun file di appoggio da ripulire. */
    fun subtitle(s: SideSubtitle, id: String, chosen: Boolean): MediaItem.SubtitleConfiguration =
        MediaItem.SubtitleConfiguration.Builder(Uri.parse("data:text/plain;base64," + Base64.encodeToString(s.text.toByteArray(), Base64.NO_WRAP)))
            .setMimeType(when (s.kind) { SubtitleKind.SRT -> MimeTypes.APPLICATION_SUBRIP; SubtitleKind.VTT -> MimeTypes.TEXT_VTT; SubtitleKind.ASS -> MimeTypes.TEXT_SSA })
            .setLanguage(s.language).setLabel(s.name).setId(id).setSelectionFlags(if (chosen) C.SELECTION_FLAG_DEFAULT else 0).build()

    // le videocamere mettono quattro byte davanti a ogni pacchetto: 192 invece di 188
    private fun isM2ts(file: File) = isM2ts(file.content())

    private fun isM2ts(content: Content) = content.size > 192 * 3 && content.input().use { f ->
        val b = ByteArray(192 * 2 + 5)
        f.readFully(b)
        listOf(4, 196, 388).all { b[it] == 0x47.toByte() } && b[0] != 0x47.toByte()
    }

    /** Un contenuto senza file viaggia insieme a quello che si suona: ognuno ha la sua lettura. */
    private class ItemSources(private val context: Context) : MediaSource.Factory {
        private val files = sources(context)

        override fun createMediaSource(item: MediaItem): MediaSource =
            (contentOf(item)?.let { DefaultMediaSourceFactory(data(context, it), extractors) } ?: files).createMediaSource(item)

        override fun getSupportedTypes() = files.supportedTypes
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = apply { files.setDrmSessionManagerProvider(provider) }
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = apply { files.setLoadErrorHandlingPolicy(policy) }
    }

    private class Source(private val base: DataSource, private val remotes: Remotes, private val content: Content?) : DataSource {
        private var current: DataSource? = null
        private val listeners = ArrayList<TransferListener>()

        override fun addTransferListener(l: TransferListener) {
            base.addTransferListener(l)
            listeners += l
        }

        override fun open(spec: DataSpec): Long {
            if (spec.uri.scheme !in OWN) throw IOException("indirizzo non dell'app")
            val source = when (spec.uri.scheme) {
                M2TS -> StrippedSource(content ?: File(spec.uri.path!!).content())
                CONTENT -> ContentDataSource(content ?: throw IOException("contenuto sparito"))
                REMOTE -> RemoteSource(remotes)
                else -> base
            }
            if (source !== base) listeners.forEach(source::addTransferListener)
            current = source
            return source.open(spec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = current!!.read(buffer, offset, length)
        override fun getUri() = current?.uri
        override fun close() {
            current?.close()
            current = null
        }
    }

    /** Un m2ts senza i quattro byte in più: per chi legge è un normale flusso di pacchetti da 188. */
    private class StrippedSource(private val content: Content) : BaseDataSource(false) {
        private var file: ContentInput? = null
        private var uri: Uri? = null
        private var at = 0L
        private var left = 0L

        override fun open(spec: DataSpec): Long {
            transferInitializing(spec)
            uri = spec.uri
            val f = content.input().also { file = it }
            at = spec.position
            left = (f.length() / 192 * 188 - at).coerceAtLeast(0)
            if (spec.length != C.LENGTH_UNSET.toLong()) left = minOf(left, spec.length)
            transferStarted(spec)
            return left
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (left <= 0) return C.RESULT_END_OF_INPUT
            var done = 0
            while (done < length && left > 0) {
                val inside = (at % 188).toInt()
                val n = minOf(188 - inside, length - done, left.coerceAtMost(188).toInt())
                file!!.seek(at / 188 * 192 + 4 + inside)
                file!!.readFully(buffer, offset + done, n)
                done += n
                at += n
                left -= n
            }
            bytesTransferred(done)
            return done
        }

        override fun getUri() = uri
        override fun close() {
            uri = null
            file?.let {
                file = null
                it.close()
                transferEnded()
            }
        }
    }

    // la misura della rete non serve, e quella solita chiederebbe lo stato della connessione
    private object NoNetwork : BandwidthMeter {
        override fun getBitrateEstimate() = 100_000_000L
        override fun getTransferListener(): TransferListener? = null
        override fun addEventListener(handler: android.os.Handler, listener: BandwidthMeter.EventListener) = Unit
        override fun removeEventListener(listener: BandwidthMeter.EventListener) = Unit
    }
}
