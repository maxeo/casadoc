package net.maxeo.casadoc.video

import net.maxeo.casadoc.video.exchange.ExchangeFormat
import java.io.File

enum class SaveGroup { VIDEO, SOUND, PROJECT }

/** I codec video che si sanno scrivere; [share] è quanto pesa, a occhio con la stessa qualità, rispetto a H.264. */
enum class VideoCodec(val mime: String, val share: Double) {
    H264("video/avc", 1.0), H265("video/hevc", 0.5), VP9("video/x-vnd.on2.vp9", 0.6), VP8("video/x-vnd.on2.vp8", 1.0);

    companion object {
        /** I codec che pesano poco già di loro: passando da uno all'altro non si dimezza niente. */
        private val LEAN = setOf(H265.mime, VP9.mime, "video/av01")

        fun lean(mime: String) = mime in LEAN
    }
}

/** In che cosa si salva un montaggio, nell'ordine in cui si propone. */
enum class SaveFormat(val group: SaveGroup, val extension: String, val exchange: ExchangeFormat? = null) {
    MP4(SaveGroup.VIDEO, "mp4"),
    /** H.265, che pesa meno. */
    MP4_SMALL(SaveGroup.VIDEO, "mp4"),
    MKV(SaveGroup.VIDEO, "mkv"),
    WEBM(SaveGroup.VIDEO, "webm"),
    GIF(SaveGroup.VIDEO, "gif"),
    M4A(SaveGroup.SOUND, "m4a"),
    MP3(SaveGroup.SOUND, "mp3"),
    OPUS(SaveGroup.SOUND, "opus"),
    FLAC(SaveGroup.SOUND, "flac"),
    WAV(SaveGroup.SOUND, "wav"),
    CASADOC(SaveGroup.PROJECT, "casadoc"),
    XMEML(SaveGroup.PROJECT, "zip", ExchangeFormat.XMEML),
    FCPXML(SaveGroup.PROJECT, "zip", ExchangeFormat.FCPXML),
    OTIO(SaveGroup.PROJECT, "zip", ExchangeFormat.OTIO);

    /** Un video che si può guardare anche qui, appena fatto. */
    val played get() = group == SaveGroup.VIDEO && this != GIF

    companion object {
        /** Oltre, una GIF pesa più del video e non la si apre più. */
        const val GIF_LONGEST = 30_000_000L
        const val GIF_SIDE = 480
    }
}

/** La scelta di chi salva: [light] vale per i video, [compact] è l'H.265 dentro un MKV. */
data class SaveChoice(val format: SaveFormat = SaveFormat.MP4, val light: Boolean = false, val compact: Boolean = false)

/** Che cosa sa scrivere questo telefono. */
class SaveAbilities(val codecs: Set<VideoCodec>, val sounds: Set<SaveFormat>) {
    private val webm get() = SaveFormat.OPUS in sounds && (VideoCodec.VP9 in codecs || VideoCodec.VP8 in codecs)

    /** I formati di [group] da mostrare; [heard] se il montaggio si sente, [document] se è già un Video CasaDoc. */
    fun formats(group: SaveGroup, heard: Boolean, document: Boolean): List<SaveFormat> = SaveFormat.entries.filter {
        it.group == group && when (it) {
            SaveFormat.MP4_SMALL -> VideoCodec.H265 in codecs
            SaveFormat.WEBM -> webm
            SaveFormat.CASADOC -> !document
            else -> it.group != SaveGroup.SOUND || heard && it in sounds
        }
    }

    /** Il codec video con cui si fa [choice]. */
    fun codec(choice: SaveChoice): VideoCodec = when (choice.format) {
        SaveFormat.MP4_SMALL -> VideoCodec.H265
        SaveFormat.MKV -> if (choice.compact && VideoCodec.H265 in codecs) VideoCodec.H265 else VideoCodec.H264
        SaveFormat.WEBM -> if (VideoCodec.VP9 in codecs) VideoCodec.VP9 else VideoCodec.VP8
        else -> VideoCodec.H264
    }

    /** [choice] se qui si può ancora fare, se no l'MP4 di sempre. */
    fun possible(choice: SaveChoice, p: VideoProject, heard: Boolean, document: Boolean) =
        if (choice.format in formats(choice.format.group, heard, document) && fits(choice.format, p)) choice else choice.copy(format = SaveFormat.MP4)

    companion object {
        /** Falso se il montaggio è troppo lungo per [format]. */
        fun fits(format: SaveFormat, p: VideoProject) = format != SaveFormat.GIF || p.length <= SaveFormat.GIF_LONGEST
    }
}

/** Se del montaggio si sente qualcosa; [audio] dice se un file ne ha. */
fun VideoProject.heard(audio: (File) -> Boolean): Boolean {
    val p = Edits.fit(this).visible()
    return p.sounds.isNotEmpty() || p.clips.any { !it.still && !it.sound.muted && audio(it.file) } || p.overlays.any { !it.still && !it.sound.muted && it.at < p.length && audio(it.file) }
}

/** Quanto pesa, circa, [length] microsecondi di solo audio in [format]: 48 kHz e due canali. */
fun soundBytes(format: SaveFormat, length: Long): Long {
    val kbps = when (format) {
        SaveFormat.M4A -> 160
        SaveFormat.MP3 -> 192
        SaveFormat.OPUS -> 128
        SaveFormat.FLAC -> 900
        else -> 1536
    }
    return length * kbps / 8000
}
