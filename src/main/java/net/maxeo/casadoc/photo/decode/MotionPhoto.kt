package net.maxeo.casadoc.photo.decode

import java.io.File
import java.io.IOException
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content

/** Il video dentro una foto in movimento: in coda al jpeg (Pixel, Samsung e altri) o in una scatola dell'heic. */
class MotionPhoto(val at: Long, val length: Long) {
    fun extract(photo: File, target: File) = extract(photo.content(), target)

    fun extract(photo: Content, target: File) = Input(photo).use { f -> target.outputStream().use { out -> f.stream(at, length).copyTo(out, 1 shl 16) } }

    companion object {
        fun find(photo: File): MotionPhoto? = find(photo.content())

        fun find(photo: Content): MotionPhoto? = try {
            Input(photo).use { f ->
                when {
                    f.has(0, 0xff, 0xd8) -> tail(f)
                    f.has(4, "ftyp") -> box(f)
                    else -> null
                }
            }
        } catch (e: IOException) {
            null
        }

        /** Un mp4 comincia con «ftyp» preceduto dalla sua lunghezza e arriva in fondo a scatole. */
        private fun video(f: Input, at: Long, end: Long): MotionPhoto? {
            f.little = false
            if (at < 0 || !f.has(at + 4, "ftyp") || f.u32(at) !in 8..1024) return null
            var next = at
            var index = false
            // un video che si registra così ha poche scatole
            var left = MAX_BOXES
            while (next + 8 <= end && left-- > 0) {
                val kind = f.text(next + 4, 4)
                if (!kind.all { it.isLetterOrDigit() || it == ' ' }) break
                var size = f.u32(next)
                if (size == 1L) size = f.s64(next + 8)
                if (size == 0L) size = end - next
                if (size < 8 || next + size > end) break
                if (kind == "moov") index = true
                next += size
            }
            return if (index) MotionPhoto(at, next - at) else null
        }

        private fun tail(f: Input): MotionPhoto? {
            // l'XMP dice quanto è lungo il video, contando dalla fine
            val head = f.text(0, minOf(f.size, 200_000).toInt())
            for (r in LENGTHS) for (m in r.findAll(head)) {
                val length = m.groupValues[1].toLongOrNull() ?: continue
                video(f, f.size - length, f.size)?.let { return it }
            }
            // Samsung lo segna con un nome; altri non segnano niente: si cerca dopo la fine del jpeg
            val piece = ByteArray(1 shl 18)
            var at = 0L
            var tries = 0
            while (at < f.size) {
                val n = f.read(at, piece)
                for (i in 0 until n - 4) if (piece[i] == 'f'.code.toByte() && piece[i + 1] == 't'.code.toByte() && piece[i + 2] == 'y'.code.toByte() && piece[i + 3] == 'p'.code.toByte()) {
                    if (++tries > MAX_TRIES) return null
                    video(f, at + i - 4, f.size)?.let { return it }
                }
                at += piece.size - 4
            }
            return null
        }

        /** Negli heic di Samsung il video è nella scatola «mpvd», in quelli di Google in coda. */
        private fun box(f: Input): MotionPhoto? {
            var at = 0L
            while (at + 8 <= f.size) {
                f.little = false
                var size = f.u32(at)
                val kind = f.text(at + 4, 4)
                val head = if (size == 1L) 16 else 8
                if (size == 1L) size = f.s64(at + 8)
                if (size == 0L) size = f.size - at
                if (size < 8) return null
                if (kind == "mpvd") return video(f, at + head, minOf(f.size, at + size))
                if (at > 0 && kind == "ftyp") return video(f, at, f.size)
                at += size
            }
            return null
        }

        private const val MAX_BOXES = 5_000
        private const val MAX_TRIES = 2_000
        private val LENGTHS = listOf(Regex("""MicroVideoOffset(?:="|>)(\d+)"""), Regex("""Item:Semantic="MotionPhoto"[^>]{0,2000}?Item:Length="(\d+)""""), Regex("""Item:Length="(\d+)"[^>]{0,2000}?Item:Semantic="MotionPhoto""""))
    }
}
