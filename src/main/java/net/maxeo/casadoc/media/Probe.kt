package net.maxeo.casadoc.media

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.io.IOException

/**
 * Che cosa c'è in un file audio o video, letto dai suoi byte: serve a dire perché non si apre. [video] e [audio] sono i nomi dei
 * codec, null se la traccia manca o non si sa; [foreign] se è un formato che né Android né il lettore dell'app conoscono.
 */
class Probe(val container: String?, val video: String? = null, val audio: String? = null, val foreign: Boolean = false) {
    companion object {
        private const val HEAD = 256 * 1024

        fun of(file: File): Probe = of(file.content())

        fun of(file: Content): Probe = try {
            read(file)
        } catch (e: IOException) {
            Probe(null)
        } catch (e: IndexOutOfBoundsException) {
            Probe(null)
        }

        private fun read(file: Content): Probe {
            val b = ByteArray(minOf(file.size, HEAD.toLong()).toInt())
            file.input().use { it.readFully(b) }
            return when {
                b.has(0, 0x30, 0x26, 0xb2, 0x75, 0x8e, 0x66, 0xcf, 0x11) -> {
                    // il tipo di flusso «video» di ASF
                    val pictures = (0..b.size - 8).any { b.has(it, 0xc0, 0xef, 0x19, 0xbc, 0x4d, 0x5b, 0xcf, 0x11) }
                    Probe("Windows Media", if (pictures) "Windows Media (WMV)" else null, "Windows Media (WMA)", foreign = true)
                }
                b.text(0, 4) == ".RMF" || b.text(0, 3) == ".ra" -> {
                    val pictures = (0 until b.size - 4).any { b[it] == 'V'.code.toByte() && b.text(it, 4) == "VIDO" }
                    Probe("RealMedia", if (pictures) "RealMedia (RealVideo)" else null, "RealMedia (RealAudio)", foreign = true)
                }
                b.text(0, 4) == "RIFF" && b.text(8, 4) == "AVI " -> avi(b)
                b.text(0, 3) == "FLV" -> flv(b)
                b.text(0, 4) == "OggS" -> {
                    val names = Ogg.tracks(file).map { it.codec }
                    val video = names.firstOrNull { it == "Theora" || it == "Dirac" }
                    val audio = names.firstOrNull { it in setOf("Opus", "Vorbis", "FLAC", "Speex") }
                    Probe("Ogg", video?.let { "Ogg $it" }, audio, foreign = video != null || audio == "Speex")
                }
                b.text(4, 4) in setOf("ftyp", "moov", "mdat", "wide", "free", "skip", "pnot") -> {
                    val (video, audio) = Mp4.codecs(file)
                    Probe("MP4", video?.let(::fourcc), audio?.let(::fourcc))
                }
                b.text(0, 4) == "FORM" && b.text(8, 3) == "AIF" -> Probe("AIFF", audio = tr(R.string.media_format_aiff))
                b.has(0, 0x1a, 0x45, 0xdf, 0xa3) -> Probe("Matroska")
                // il flusso dei video CD: il lettore apre solo quello dei DVD
                b.has(0, 0, 0, 1, 0xba) -> if (b[4].toInt() and 0xf0 == 0x20) Probe("MPEG", "MPEG-1 (video CD)", foreign = true) else Probe("MPEG")
                else -> Probe(null)
            }
        }

        private fun avi(b: ByteArray): Probe {
            var video: String? = null
            var audio: String? = null
            var at = 12
            while (at + 72 < b.size) {
                if (b[at] != 's'.code.toByte() || b.text(at, 4) != "strh") {
                    at++
                    continue
                }
                val size = b.little(at + 4, 4)
                val format = at + 8 + size
                if (size in 48..200 && b.text(format, 4) == "strf") when (b.text(at + 8, 4)) {
                    "vids" -> video = video ?: fourcc(b.text(format + 24, 4))
                    "auds" -> audio = audio ?: waveName(b.little(format + 8, 2))
                }
                at += 8
            }
            return Probe("AVI", video, audio)
        }

        private fun flv(b: ByteArray): Probe {
            var video: String? = null
            var audio: String? = null
            var known = true
            var at = 13
            var tags = 0
            while (at + 12 < b.size && tags++ < 200 && (video == null || audio == null)) {
                val first = b[at + 11].toInt() and 0xff
                when (b[at].toInt() and 0x1f) {
                    9 -> if (video == null) {
                        val codec = first and 15
                        known = codec == 7
                        video = when (codec) { 2 -> "Sorenson H.263 (Flash)"; 3 -> "Screen Video (Flash)"; 4, 5 -> "VP6 (Flash)"; 7 -> "H.264"; else -> tr(R.string.media_format_flash, codec) }
                    }
                    8 -> if (audio == null) audio = when (first shr 4) { 2, 14 -> "MP3"; 10 -> "AAC"; 4, 5, 6 -> "Nellymoser (Flash)"; 11 -> "Speex"; 7, 8 -> "G.711"; else -> "PCM" }
                }
                at += 15 + ((b[at + 1].toInt() and 0xff) shl 16 or ((b[at + 2].toInt() and 0xff) shl 8) or (b[at + 3].toInt() and 0xff))
            }
            return Probe("Flash", video, audio, foreign = !known)
        }

        private fun waveName(tag: Int) = when (tag) {
            1, 3 -> "PCM"; 2, 0x11 -> "ADPCM"; 6, 7 -> "G.711"; 0x50 -> "MP2"; 0x55 -> "MP3"; 0xff, 0x1600, 0x1610 -> "AAC"
            0x160, 0x161, 0x162, 0x163 -> "Windows Media (WMA)"; 0x2000 -> "Dolby Digital (AC-3)"; 0x2001 -> "DTS"; 0x674f, 0x6750, 0x6751 -> "Vorbis"
            else -> "n. $tag"
        }

        /** Il nome di un codec dalle sue quattro lettere. */
        fun fourcc(code: String): String = when (code.lowercase()) {
            "avc1", "avc3", "h264", "x264" -> "H.264"
            "hvc1", "hev1", "hevc", "h265", "x265" -> "HEVC (H.265)"
            "dvh1", "dvhe", "dva1", "dvav", "dav1" -> "Dolby Vision"
            "av01" -> "AV1"
            "vp08", "vp80" -> "VP8"
            "vp09", "vp90" -> "VP9"
            "vvc1", "vvi1" -> "VVC (H.266)"
            "mp4v", "xvid", "divx", "dx50", "fmp4", "3iv2" -> "MPEG-4 (DivX/Xvid)"
            "div3", "mp43", "div4", "mp42", "mpg4" -> "DivX 3"
            "s263", "h263" -> "H.263"
            "mpg1", "mpeg", "m1v " -> "MPEG-1"
            "mpg2", "m2v1", "mx5p", "xdvc" -> "MPEG-2"
            "wmv1", "wmv2", "wmv3", "wvc1" -> "Windows Media (WMV)"
            "apcn", "apch", "apcs", "apco", "ap4h", "ap4x" -> "Apple ProRes"
            "aprn" -> "Apple ProRes RAW"
            "mjpg", "jpeg", "mjpa", "mjpb", "dmb1" -> "Motion JPEG"
            "avdn", "avdh" -> "Avid DNxHD"
            "svq1", "svq3" -> "Sorenson Video"
            "cvid" -> "Cinepak"
            "rle " -> tr(R.string.media_format_animation)
            "dvsd", "dvc ", "dvcp", "dvhd", "dv25", "dv50" -> "DV"
            "cfhd" -> "GoPro CineForm"
            "mp4a" -> "AAC"
            "alac" -> "Apple Lossless (ALAC)"
            "ac-3" -> "Dolby Digital (AC-3)"
            "ec-3" -> "Dolby Digital Plus (E-AC-3)"
            "ac-4" -> "Dolby AC-4"
            "samr" -> "AMR"
            "sawb" -> "AMR-WB"
            "opus" -> "Opus"
            "flac" -> "FLAC"
            "drms", "drmi", "encv", "enca", "aavd" -> tr(R.string.media_format_protected)
            "lpcm", "sowt", "twos", "raw ", "in24", "in32", "fl32" -> "PCM"
            else -> tr(R.string.media_format_code, code.filter { it in ' '..'~' }.trim())
        }

        /** Il nome di un codec dal tipo che gli dà il lettore. */
        fun mimeName(mime: String?): String = when (mime) {
            "video/avc" -> "H.264"
            "video/hevc" -> "HEVC (H.265)"
            "video/dolby-vision" -> "Dolby Vision"
            "video/av01" -> "AV1"
            "video/x-vnd.on2.vp8" -> "VP8"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/mp4v-es" -> "MPEG-4 (DivX/Xvid)"
            "video/3gpp" -> "H.263"
            "video/mpeg" -> "MPEG-1"
            "video/mpeg2" -> "MPEG-2"
            "video/mjpeg" -> "Motion JPEG"
            "video/mp42", "video/mp43" -> "DivX 3"
            "video/wvc1" -> "Windows Media (WMV)"
            "audio/mp4a-latm" -> "AAC"
            "audio/mpeg" -> "MP3"
            "audio/mpeg-L1", "audio/mpeg-L2" -> "MP2"
            "audio/ac3" -> "Dolby Digital (AC-3)"
            "audio/eac3", "audio/eac3-joc" -> "Dolby Digital Plus (E-AC-3)"
            "audio/ac4" -> "Dolby AC-4"
            "audio/true-hd" -> "Dolby TrueHD"
            "audio/vnd.dts", "audio/vnd.dts.hd", "audio/vnd.dts.hd;profile=lbr", "audio/vnd.dts.uhd;profile=p2" -> "DTS"
            "audio/alac" -> "Apple Lossless (ALAC)"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            "audio/flac" -> "FLAC"
            "audio/3gpp" -> "AMR"
            "audio/amr-wb" -> "AMR-WB"
            "audio/raw" -> "PCM"
            "audio/g711-alaw", "audio/g711-mlaw" -> "G.711"
            else -> mime?.substringAfter('/')?.removePrefix("x-")?.uppercase() ?: tr(R.string.media_format_unknown)
        }

        private fun ByteArray.has(at: Int, vararg x: Int) = size >= at + x.size && x.indices.all { this[at + it] == x[it].toByte() }
        private fun ByteArray.text(at: Int, n: Int) = if (at >= 0 && at + n <= size) String(this, at, n, Charsets.ISO_8859_1) else ""
        private fun ByteArray.little(at: Int, n: Int) = (0 until n).fold(0) { a, i -> a or ((this[at + i].toInt() and 0xff) shl (8 * i)) }
    }
}
