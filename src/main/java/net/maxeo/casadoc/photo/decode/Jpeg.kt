package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** Quello che si legge di un jpeg senza decodificarlo. [orientation] 0 se non è scritto. */
class Jpeg(val width: Int, val height: Int, val orientation: Int) {
    companion object {
        /** L'intestazione del jpeg che comincia in [at]; null se non c'è o se è di quelli che le foto non usano (il raw senza perdita). */
        fun read(f: Input, at: Long): Jpeg? {
            val little = f.little
            f.little = false
            return try {
                scan(f, at, f.size)
            } catch (e: IOException) {
                null
            } finally {
                f.little = little
            }
        }

        private fun scan(f: Input, start: Long, end: Long): Jpeg? {
            if (!f.has(start, 0xff, 0xd8, 0xff)) return null
            var at = start + 2
            var orientation = 0
            var exif = false
            // le foto vere hanno qualche decina di pezzi
            var left = MAX_SEGMENTS
            while (at + 4 < end && left-- > 0) {
                if (f.u8(at) != 0xff) return null
                val marker = f.u8(at + 1)
                if (marker == 0xff) {
                    at++
                    continue
                }
                if (marker == 0xd9 || marker == 0xda) return null
                val size = f.u16(at + 2)
                if (size < 2) return null
                if (marker == 0xe1 && !exif && f.has(at + 4, "Exif")) {
                    exif = true
                    orientation = Tiff.open(f, at + 10)?.let { it.folder(it.first)?.int(274) } ?: 0
                    f.little = false
                }
                if (marker in 0xc0..0xc2) return Jpeg(f.u16(at + 7), f.u16(at + 5), orientation).takeIf { f.u8(at + 4) == 8 && f.u8(at + 9) in setOf(1, 3) && it.width > 0 && it.height > 0 }
                if (marker in 0xc3..0xcf && marker != 0xc4 && marker != 0xcc && marker != 0xc8) return null
                at += 2 + size
            }
            return null
        }

        private const val MAX_SEGMENTS = 5_000
    }
}
