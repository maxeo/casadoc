package net.maxeo.casadoc.photo.decode

import java.io.EOFException
import java.io.IOException

/** La famiglia Netpbm: pbm, pgm, ppm (testo e binari), pam e pfm. */
object PnmDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.size > 8 && input.u8(0) == 'P'.code && (input.u8(1).toChar() in '1'..'7' || input.u8(1).toChar() in "Ff") && input.u8(2) <= 32

    private class Reader(val f: Input) {
        var at = 2L

        /** La prossima parola, saltando spazi e commenti; si ferma subito dopo lo spazio che la chiude. */
        fun word(): String {
            while (true) {
                val c = f.u8(at)
                if (c == '#'.code) while (f.u8(at) != 10) at++ else if (c <= 32) at++ else break
            }
            val s = StringBuilder()
            while (at < f.size && f.u8(at) > 32) {
                s.append(f.u8(at++).toChar())
                if (s.length > 40) throw IOException("intestazione")
            }
            at++
            return s.toString()
        }

        fun number() = word().toInt()

        /** Un bit di un pbm di testo: le cifre possono stare attaccate. */
        fun bit(): Int {
            while (true) when (f.u8(at++).toChar()) {
                '0' -> return 0
                '1' -> return 1
                '#' -> while (f.u8(at) != 10) at++
                else -> Unit
            }
        }
    }

    private fun level(v: Int, top: Int) = ((v.toLong() * 255 + top / 2) / top).toInt().coerceIn(0, 255)

    override fun decode(job: Job): Pixels {
        val r = Reader(job.input)
        val kind = job.input.u8(1).toChar()
        if (kind in "Ff") return floats(r, if (kind == 'F') 3 else 1, job.max)
        var width = 0
        var height = 0
        var top = 1
        var channels = if (kind == '3' || kind == '6') 3 else 1
        var ink = kind == '1' || kind == '4'
        if (kind == '7') while (true) when (r.word()) {
            "WIDTH" -> width = r.number()
            "HEIGHT" -> height = r.number()
            "DEPTH" -> channels = r.number()
            "MAXVAL" -> top = r.number()
            "ENDHDR" -> break
            else -> Unit
        } else {
            width = r.number()
            height = r.number()
            if (!ink) top = r.number()
        }
        if (top !in 1..65535 || channels !in 1..4) throw IOException("valori")
        val raster = Raster(width, height, job.max)
        val f = r.f
        val wide = top > 255
        val scale = IntArray(if (wide) 0 else 256) { level(it, top) }
        val values = IntArray(channels)
        return raster.fill {
            for (y in 0 until height) {
                if (kind == '4') {
                    for (x in 0 until width) row[x] = if (f.u8(r.at + x / 8) shr (7 - x % 8) and 1 == 1) OPAQUE else gray(255)
                    r.at += (width + 7) / 8
                } else for (x in 0 until width) {
                    for (c in 0 until channels) values[c] = when {
                        ink -> 255 * (1 - r.bit())
                        kind <= '3' -> level(r.number(), top)
                        wide -> level(f.u8(r.at) * 256 + f.u8(r.at + 1), top).also { r.at += 2 }
                        else -> scale[f.u8(r.at++)]
                    }
                    row[x] = when (channels) {
                        1 -> gray(values[0])
                        2 -> argb(values[1], values[0], values[0], values[0])
                        3 -> rgb(values[0], values[1], values[2])
                        else -> argb(values[3], values[0], values[1], values[2])
                    }
                }
                put(y)
            }
        }
    }

    private fun floats(r: Reader, channels: Int, max: Int): Pixels {
        val width = r.number()
        val height = r.number()
        r.f.little = r.word().toFloat() < 0
        val raster = Raster(width, height, max)
        return raster.fill {
            for (i in 0 until height) {
                val from = r.at + i.toLong() * width * channels * 4
                if (from >= r.f.size) throw EOFException()
                for (x in 0 until width) {
                    val at = from + x * channels * 4L
                    row[x] = if (channels == 1) gray(Colors.tone(r.f.f32(at))) else rgb(Colors.tone(r.f.f32(at)), Colors.tone(r.f.f32(at + 4)), Colors.tone(r.f.f32(at + 8)))
                }
                // le righe vanno dal basso in su
                put(height - 1 - i)
            }
        }
    }
}
