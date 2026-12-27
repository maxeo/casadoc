package net.maxeo.casadoc.photo.decode

import java.io.IOException

/**
 * Il jpeg più grande dentro uno scatto raw: ogni fabbricante lo mette a modo suo, dentro cartelle tiff, scatole ISO o blocchi propri.
 * [orientation] è quello EXIF; [written]: sta scritto anche dentro il jpeg, e chi lo legge lo applica già.
 */
class RawPreview(val at: Long, val length: Long, val width: Int, val height: Int, val orientation: Int, val written: Boolean) {
    fun bytes(f: Input) = f.bytes(at, length)

    companion object {
        val EXTENSIONS = setOf("cr2", "cr3", "crw", "nef", "nrw", "arw", "sr2", "orf", "rw2", "raf", "pef", "srw", "x3f", "3fr", "erf", "dcr", "kdc", "mos", "mrw", "rwl", "bay", "raw", "dng")

        fun find(f: Input): RawPreview? = Search(f).run()
    }

    private class Search(private val f: Input) {
        private var orientation = 0
        private var best: RawPreview? = null

        fun run(): RawPreview? {
            for (look in listOf(::structure, ::everywhere)) {
                try {
                    look()
                } catch (e: IOException) {
                    // quello che si è trovato fin qui
                }
                // una miniatura non basta: si cerca meglio
                best?.let { if (it.width >= 640) return finish(it) }
            }
            return best?.let(::finish)
        }

        private fun finish(p: RawPreview) = if (p.written) p else RawPreview(p.at, p.length, p.width, p.height, orientation.coerceIn(1, 8), false)

        private fun offer(at: Long, length: Long) {
            if (length < 100 || at < 0 || at >= f.size) return
            val j = Jpeg.read(f, at) ?: return
            val old = best
            if (old == null || j.width.toLong() * j.height > old.width.toLong() * old.height) best = RawPreview(at, minOf(length, f.size - at), j.width, j.height, j.orientation, j.orientation in 1..8)
        }

        private fun structure() {
            when {
                f.has(0, "FUJIFILMCCD-RAW") -> {
                    f.little = false
                    offer(f.u32(84), f.u32(88))
                }
                f.has(0, "FOVb") -> sigma()
                f.has(4, "ftypcrx") -> boxes(0, f.size, 0)
                f.has(6, "HEAPCCDR") -> {
                    f.little = true
                    heap(f.u32(2), f.size, 0)
                }
                f.has(1, "MRM") -> minolta()
                else -> Tiff.open(f, any = true)?.let { tiff(it) }
            }
        }

        // ---------------------------------------------------------------- tiff e cartelle dentro cartelle

        private fun tiff(t: Tiff) {
            val seen = HashSet<Long>()
            t.folders(20).forEachIndexed { i, x -> folder(x, i == 0, 0, seen) }
        }

        private fun folder(x: Tiff.Folder, main: Boolean, depth: Int, seen: HashSet<Long>) {
            if (main && orientation == 0) orientation = x.int(274)
            val base = x.tiff.base
            // 0x201/0x202: jpeg con posizione e lunghezza
            x.numbers(0x201, 8)?.firstOrNull()?.let { offer(base + it, x.number(0x202)) }
            // un'immagine jpeg in una striscia sola
            if (x.int(259) in setOf(6, 7, 99)) x.numbers(273)?.singleOrNull()?.let { offer(base + it, x.number(279, f.size)) }
            // Panasonic e Leica: il jpeg intero in un campo; con l'EXIF dentro
            x.fields[0x2e]?.let { offer(it.at, it.count) }
            // Olympus: PreviewImage dentro le note, più sotto si trova con la ricerca
            if (depth < 3) for (tag in intArrayOf(330, 34665)) for (c in x.children(tag)) if (seen.size < MAX_FOLDERS && seen.add(c.at)) folder(c, false, depth + 1, seen)
        }

        // ---------------------------------------------------------------- Canon CR3: scatole come i video

        private fun boxes(from: Long, end: Long, depth: Int) {
            var at = from
            var chunk = 0L
            while (at + 8 <= end) {
                f.little = false
                var size = f.u32(at)
                val kind = f.text(at + 4, 4)
                var inside = at + 8
                if (size == 1L) {
                    size = f.s64(at + 8)
                    inside += 8
                } else if (size == 0L) size = end - at
                if (size < 8) return
                val next = minOf(end, at + size)
                when (kind) {
                    "moov", "trak", "mdia", "minf", "stbl" -> if (depth < 8) boxes(inside, next, depth + 1)
                    "uuid" -> if (depth < 8) boxes(inside + 16 + if (f.has(inside, 0xea, 0xf4, 0x2b, 0x5e)) 8 else 0, next, depth + 1)
                    "CMT1" -> Tiff.open(f, inside)?.let { t -> orientation = t.folder(t.first)?.int(274) ?: 0 }
                    "PRVW" -> offer(inside + 16, f.u32(inside + 12))
                    // il jpeg a grandezza piena è la prima traccia: una posizione e una misura
                    "stsz" -> chunk = f.u32(inside + 4).let { if (it > 0) it else f.u32(inside + 12) }
                    "co64" -> offer(f.s64(inside + 8), if (chunk > 0) chunk else f.size)
                }
                at = next
            }
        }

        // ---------------------------------------------------------------- Canon CRW

        // un file rovinato può avere mucchi che contengono sé stessi
        private var heapEntries = 0

        private fun heap(from: Long, end: Long, depth: Int) {
            val table = from + f.u32(end - 4)
            val count = f.u16(table)
            for (i in 0 until minOf(count, 500)) {
                if (++heapEntries > MAX_HEAP_ENTRIES) return
                val e = table + 2 + i * 10
                val tag = f.u16(e)
                val length = f.u32(e + 2)
                val at = from + f.u32(e + 6)
                when {
                    tag and 0xc000 != 0 -> Unit
                    tag and 0x3fff == 0x2007 -> offer(at, length)
                    tag and 0x3fff == 0x1810 -> orientation = when (f.s32(at + 12)) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
                    tag and 0x3800 in setOf(0x2800, 0x3000) && depth < 5 -> heap(at, at + length, depth + 1)
                }
            }
        }

        // ---------------------------------------------------------------- Sigma e Minolta

        private fun sigma() {
            f.little = true
            val directory = f.u32(f.size - 4)
            if (!f.has(directory, "SECd")) return
            for (i in 0 until minOf(f.s32(directory + 8), 200)) {
                val e = directory + 12 + i * 12
                val at = f.u32(e)
                if (f.has(e + 8, "IMA") && f.has(at, "SECi") && f.s32(at + 12) == 18) offer(at + 28, f.u32(e + 4) - 28)
            }
            f.little = true
            orientation = when (f.s32(36)) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
        }

        private fun minolta() {
            f.little = false
            val end = 8 + f.u32(4)
            var at = 8L
            while (at + 8 < end) {
                f.little = false
                val size = f.u32(at + 4)
                if (f.has(at, 0, 'T'.code, 'T'.code, 'W'.code)) Tiff.open(f, at + 8)?.let { tiff(it) }
                at += 8 + size
            }
        }

        // ---------------------------------------------------------------- dove capita

        /** Nessuna struttura nota: si provano tutti i punti che cominciano come un jpeg. */
        private fun everywhere() {
            val piece = ByteArray(1 shl 20)
            var at = 0L
            val limit = minOf(f.size, 400L shl 20)
            var tries = 0
            while (at < limit) {
                val n = f.read(at, piece)
                for (i in 0 until n - 2) if (piece[i] == JPEG[0] && piece[i + 1] == JPEG[1] && piece[i + 2] == JPEG[0]) {
                    if (++tries > MAX_TRIES) return
                    offer(at + i, f.size - at - i)
                }
                at += piece.size - 2
            }
        }

        private companion object {
            const val MAX_HEAP_ENTRIES = 20_000
            const val MAX_FOLDERS = 2_000

            // in cento mega di dati a caso ce ne sono una decina
            const val MAX_TRIES = 5_000
            val JPEG = byteArrayOf(0xff.toByte(), 0xd8.toByte())
        }
    }
}
