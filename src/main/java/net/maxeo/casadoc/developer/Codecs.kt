package net.maxeo.casadoc.developer

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat

/** La misura più grande di un codec, e quanti fotogrammi al secondo regge a quella misura. */
data class CodecSize(val width: Int, val height: Int, val fps: Int)

/** Un codec del telefono per un tipo di file. */
data class Codec(
    val name: String, val mime: String, val encoder: Boolean, val hardware: Boolean, val instances: Int,
    /** La misura massima, e il Full HD se la misura massima è di più. */
    val sizes: List<CodecSize> = emptyList(), val hdr: List<String> = emptyList(),
    val maxRate: Int = 0, val channels: Int = 0,
) {
    val video get() = mime.startsWith("video/")
}

object Codecs {
    /** Quelli veri: gli altri nomi dello stesso codec si saltano, e uno che non risponde pure. */
    fun read(): List<Codec> = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isAlias }
        .flatMap { c -> c.supportedTypes.mapNotNull { mime -> runCatching { codec(c, mime) }.getOrNull() } }.let(::ordered)

    /** Prima i video, poi gli audio; per tipo di file, e di ognuno prima quelli hardware. */
    fun ordered(all: List<Codec>) = all.filter { it.video || it.mime.startsWith("audio/") }
        .sortedWith(compareBy({ !it.video }, { it.mime }, { !it.hardware }, { it.name }))

    private fun codec(c: MediaCodecInfo, mime: String): Codec {
        val x = c.getCapabilitiesForType(mime)
        return Codec(c.name, mime, c.isEncoder, c.isHardwareAccelerated, x.maxSupportedInstances,
            x.videoCapabilities?.let(::sizes).orEmpty(), hdr(mime, x.profileLevels.map { it.profile }),
            x.audioCapabilities?.supportedSampleRateRanges?.maxOfOrNull { it.upper } ?: 0, x.audioCapabilities?.maxInputChannelCount ?: 0)
    }

    private fun sizes(v: MediaCodecInfo.VideoCapabilities): List<CodecSize> {
        fun at(w: Int, h: Int) = runCatching { CodecSize(w, h, v.getSupportedFrameRatesFor(w, h).upper.toInt()) }.getOrNull()
        val w = v.supportedWidths.upper
        val largest = at(w, v.getSupportedHeightsFor(w).upper)
        return listOfNotNull(largest, if (largest == null || largest.width.toLong() * largest.height > 1920L * 1088) at(1920, 1080) else null)
    }

    /** I formati HDR che si riconoscono dai [profiles] dichiarati; HLG non ha un profilo suo: basta il video a 10 bit. */
    fun hdr(mime: String, profiles: List<Int>): List<String> {
        fun any(vararg p: Int) = p.any { it in profiles }
        val (ten, hdr10, plus) = when (mime) {
            MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION -> return listOf("Dolby Vision")
            MediaFormat.MIMETYPE_VIDEO_HEVC -> Triple(any(CodecProfileLevel.HEVCProfileMain10), any(CodecProfileLevel.HEVCProfileMain10HDR10), any(CodecProfileLevel.HEVCProfileMain10HDR10Plus))
            MediaFormat.MIMETYPE_VIDEO_AV1 -> Triple(any(CodecProfileLevel.AV1ProfileMain10), any(CodecProfileLevel.AV1ProfileMain10HDR10), any(CodecProfileLevel.AV1ProfileMain10HDR10Plus))
            MediaFormat.MIMETYPE_VIDEO_VP9 -> Triple(any(CodecProfileLevel.VP9Profile2, CodecProfileLevel.VP9Profile3), any(CodecProfileLevel.VP9Profile2HDR, CodecProfileLevel.VP9Profile3HDR),
                any(CodecProfileLevel.VP9Profile2HDR10Plus, CodecProfileLevel.VP9Profile3HDR10Plus))
            else -> return emptyList()
        }
        return listOfNotNull("HLG".takeIf { ten || hdr10 || plus }, "HDR10".takeIf { hdr10 || plus }, "HDR10+".takeIf { plus })
    }

    /** Una riga da copiare, uguale in ogni lingua. */
    fun line(c: Codec) = listOfNotNull(c.name, c.mime, if (c.encoder) "encoder" else "decoder", if (c.hardware) "hardware" else "software",
        c.sizes.joinToString(", ") { "${it.width}x${it.height}@${it.fps}" }.ifEmpty { null }, c.hdr.joinToString("/").ifEmpty { null },
        c.maxRate.takeIf { it > 0 }?.let { "$it Hz" }, c.channels.takeIf { it > 0 }?.let { "$it ch" }, "x${c.instances}").joinToString(" | ")
}
