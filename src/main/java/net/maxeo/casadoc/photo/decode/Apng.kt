package net.maxeo.casadoc.photo.decode

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * I png animati, che Android mostra fermi: ogni fotogramma si riscrive come un png a sé, lo legge [embedded], e qui si compone.
 * I fotogrammi si danno uno alla volta con [next], ricominciando dopo l'ultimo.
 */
class Apng private constructor(private val f: Input, private val embedded: Embedded, val width: Int, val height: Int, private val head: ByteArray, private val shared: ByteArray, private val frames: List<Frame>, val plays: Int) {
    private class Frame(val x: Int, val y: Int, val width: Int, val height: Int, val delay: Int, val dispose: Int, val blend: Int, val data: List<Pair<Long, Long>>)

    val count get() = frames.size

    /** Il disegno di adesso, sempre lo stesso vettore. */
    val canvas = IntArray(width * height)
    private var index = -1
    private var saved: IntArray? = null

    /** Compone il fotogramma dopo in [canvas] e dà quanti millesimi resta. */
    fun next(): Int {
        val old = frames.getOrNull(index)
        index = (index + 1) % frames.size
        if (index == 0) canvas.fill(0) else if (old != null) clean(old)
        val x = frames[index]
        saved = if (x.dispose == 2) canvas.copyOf() else null
        val p = embedded.read(png(x)) ?: throw IOException("fotogramma")
        for (row in 0 until minOf(x.height, p.height)) for (col in 0 until minOf(x.width, p.width)) {
            val c = p.argb[row * p.width + col]
            val at = (x.y + row) * width + x.x + col
            canvas[at] = if (x.blend == 0 || c ushr 24 == 255) c else over(c, canvas[at])
        }
        return x.delay
    }

    private fun clean(x: Frame) {
        val before = saved
        when (x.dispose) {
            1 -> for (row in x.y until x.y + x.height) canvas.fill(0, row * width + x.x, row * width + x.x + x.width)
            2 -> if (before != null) System.arraycopy(before, 0, canvas, 0, canvas.size)
        }
    }

    private fun over(top: Int, under: Int): Int {
        val a = top ushr 24
        val b = (under ushr 24) * (255 - a) / 255
        if (a + b == 0) return 0
        fun mix(shift: Int) = ((top shr shift and 255) * a + (under shr shift and 255) * b) / (a + b)
        return argb(a + b, mix(16), mix(8), mix(0))
    }

    private fun png(x: Frame): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(PngPieces.SIGNATURE)
        val size = java.nio.ByteBuffer.allocate(8).putInt(x.width).putInt(x.height).array()
        out.write(PngPieces.chunk("IHDR", size + head.copyOfRange(8, 13)))
        out.write(shared)
        for ((at, length) in x.data) out.write(PngPieces.chunk("IDAT", f.bytes(at, length)))
        out.write(PngPieces.chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    companion object {
        /** Null se il png non è animato o non si riesce a leggerne i fotogrammi. */
        fun open(f: Input, embedded: Embedded): Apng? = try {
            if (f.has(0, 0x89, 0x50, 0x4e, 0x47)) read(f, embedded) else null
        } catch (e: IOException) {
            null
        }

        private fun read(f: Input, embedded: Embedded): Apng? {
            f.little = false
            var at = 8L
            var head = ByteArray(0)
            var plays = -1
            val shared = ByteArrayOutputStream()
            val frames = ArrayList<Frame>()
            var pieces = ArrayList<Pair<Long, Long>>()
            var control = -1L
            fun close() {
                if (control >= 0 && pieces.isNotEmpty()) {
                    val (w, h, x, y) = List(4) { f.u32(control + 4 + it * 4).coerceAtMost(1_000_000).toInt() }
                    val under = f.u16(control + 22).let { if (it == 0) 100 else it }
                    // come fanno i browser: sotto i 10 millesimi si va a 100
                    val delay = (f.u16(control + 20) * 1000 / under).let { if (it <= 10) 100 else it }
                    frames += Frame(x, y, w, h, delay, f.u8(control + 24), f.u8(control + 25), pieces)
                }
                pieces = ArrayList()
            }
            while (at + 12 <= f.size && frames.size < 2000) {
                val length = f.u32(at)
                val data = at + 8
                when (f.text(at + 4, 4)) {
                    "IHDR" -> head = f.bytes(data, 13)
                    "acTL" -> plays = f.s32(data + 4)
                    "fcTL" -> {
                        close()
                        control = data
                    }
                    // l'immagine ferma fa parte dell'animazione solo se la precede un fcTL
                    "IDAT" -> {
                        if (plays < 0) return null
                        if (control >= 0) pieces += data to length
                    }
                    "fdAT" -> pieces += data + 4 to length - 4
                    "PLTE", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP" -> if (shared.size() < 1_000_000) shared.write(f.bytes(at, length + 12))
                    "IEND" -> break
                }
                at = data + length + 4
            }
            close()
            if (plays < 0 || frames.size < 2 || head.size < 13) return null
            val size = Input(head)
            val width = size.u32(0)
            val height = size.u32(4)
            Raster.checkSize(width, height)
            // il disegno intero sta in memoria a ogni passo
            if (width * height > 16_000_000) return null
            if (frames.any { it.width <= 0 || it.height <= 0 || it.x + it.width > width || it.y + it.height > height }) return null
            return Apng(f, embedded, width.toInt(), height.toInt(), head, shared.toByteArray(), frames, plays)
        }
    }
}
