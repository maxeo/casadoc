package net.maxeo.casadoc.photo.decode

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.pow

/** Icone e puntatori di Windows: di tutte le misure si mostra la più grande e con più colori. */
object IcoDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = (input.has(0, 0, 0, 1, 0) || input.has(0, 0, 0, 2, 0)) && input.size > 22 && input.u8(4) + input.u8(5) > 0 && input.u8(9) == 0

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = true
        val cursor = f.u16(2) == 2
        val entries = (0 until minOf(f.u16(4), 256)).map { 6L + it * 16 }.filter { it + 16 <= f.size }
            .sortedByDescending { (f.u8(it).let { w -> if (w == 0) 256 else w } * 1000L) + if (cursor) 0 else f.u16(it + 6) }
        // se la più grande è rovinata va bene la successiva
        var problem: Exception = IOException("vuota")
        for (e in entries) try {
            val at = f.u32(e + 12)
            f.little = true
            return if (f.has(at, 0x89, 0x50, 0x4e, 0x47)) job.picture(f.bytes(at, f.u32(e + 8))) else Dib.decode(f, at, job.max, true)
        } catch (x: IOException) {
            problem = x
        }
        throw problem
    }
}

/** Radiance: luci vere, 32 bit con esponente comune. */
object HdrDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(0, "#?RADIANCE") || input.has(0, "#?RGBE")

    override fun decode(job: Job): Pixels {
        val f = job.input
        var at = 0L
        fun line(): String {
            val s = StringBuilder()
            while (f.u8(at) != 10) if (s.length < 2000) s.append(f.u8(at++).toChar()) else throw IOException("intestazione")
            at++
            return s.toString()
        }
        while (line().isNotEmpty()) Unit
        val size = Regex("""([-+])Y\s+(\d{1,6})\s+([-+])X\s+(\d{1,6})""").matchEntire(line().trim()) ?: throw IOException("misure")
        val raster = Raster(size.groupValues[4].toInt(), size.groupValues[2].toInt(), job.max)
        val up = size.groupValues[1] == "+"
        val back = size.groupValues[3] == "-"
        val width = raster.width
        val parts = Array(4) { IntArray(width) }
        val scale = FloatArray(256) { if (it == 0) 0f else 2f.pow(it - 136) }
        return raster.fill {
            for (y in 0 until height) {
                if (width in 8..32767 && f.has(at, 2, 2) && f.u8(at + 2) * 256 + f.u8(at + 3) == width) {
                    at += 4
                    for (part in parts) {
                        var x = 0
                        while (x < width) {
                            val n = f.u8(at++)
                            if (n > 128) {
                                val v = f.u8(at++)
                                for (i in 0 until n - 128) if (x < width) part[x++] = v
                            } else for (i in 0 until maxOf(n, 1)) f.u8(at++).let { if (x < width) part[x++] = it }
                        }
                    }
                } else {
                    var x = 0
                    var shift = 0
                    while (x < width) {
                        // il vecchio modo di ripetere il punto prima: 1, 1, 1, quante volte
                        if (x > 0 && f.has(at, 1, 1, 1)) {
                            for (i in 0 until (f.u8(at + 3) shl shift)) if (x < width) {
                                for (part in parts) part[x] = part[x - 1]
                                x++
                            }
                            shift = minOf(shift + 8, 16)
                        } else {
                            for (k in 0..3) parts[k][x] = f.u8(at + k)
                            x++
                            shift = 0
                        }
                        at += 4
                    }
                }
                for (x in 0 until width) {
                    val s = scale[parts[3][x]]
                    row[if (back) width - 1 - x else x] = rgb(Colors.tone(parts[0][x] * s), Colors.tone(parts[1][x] * s), Colors.tone(parts[2][x] * s))
                }
                put(if (up) height - 1 - y else y)
            }
        }
    }
}

/** Kodak Photo CD: la foto alla risoluzione base, 768 × 512. */
object PcdDecoder : Decoder {
    private const val BASE = 96L * 2048

    override fun accepts(input: Input, extension: String) = input.has(2048, "PCD_IPI")

    override fun decode(job: Job): Pixels {
        val f = job.input
        val raster = Raster(768, 512, job.max)
        val picture = raster.fill {
            for (y in 0 until height) {
                // due righe di luce e poi i due colori a metà
                val pair = BASE + y / 2 * 2304L
                for (x in 0 until width) {
                    val l = 1.3584f * f.u8(pair + y % 2 * 768 + x)
                    val blue = f.u8(pair + 1536 + x / 2) - 156
                    val red = f.u8(pair + 1920 + x / 2) - 137
                    row[x] = rgb(clamp((l + 1.8215f * red).toInt()), clamp((l - 0.4303f * blue - 0.9271f * red).toInt()), clamp((l + 2.2179f * blue).toInt()))
                }
                put(y)
            }
        }
        return picture.turned(-(f.u8(2048 + 1538) and 3))
    }
}

/** Le animazioni MNG e i JNG (jpeg con la trasparenza a parte): si mostra il primo fotogramma. */
object MngDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.has(1, "MNG\r\n") || input.has(1, "JNG\r\n")

    override fun decode(job: Job): Pixels {
        val f = job.input
        var at = 8L
        var start = -1L
        var jng = false
        val color = ByteArrayOutputStream()
        val alpha = ByteArrayOutputStream()
        val jpegAlpha = ByteArrayOutputStream()
        while (at + 12 <= f.size) {
            val length = f.u32(at)
            val kind = f.text(at + 4, 4)
            val end = at + 12 + length
            when (kind) {
                "IHDR", "JHDR" -> {
                    start = at
                    jng = kind == "JHDR"
                }
                // dopo il separatore ci sono gli stessi punti a 12 bit
                "JSEP" -> Unit
                "JDAT" -> if (color.size() < Input.MAX_PIECE) color.write(f.bytes(at + 8, length))
                "JDAA" -> jpegAlpha.write(f.bytes(at + 8, length))
                "IDAT" -> if (jng) alpha.write(f.bytes(at, length + 12))
                "IEND" -> if (start >= 0) return if (jng) jng(job, start, color.toByteArray(), alpha.toByteArray(), jpegAlpha.toByteArray()) else job.picture(SIGNATURE + f.bytes(start, end - start))
            }
            at = end
        }
        throw IOException("nessun fotogramma")
    }

    private fun jng(job: Job, header: Long, color: ByteArray, alpha: ByteArray, jpegAlpha: ByteArray): Pixels {
        val f = job.input
        val picture = job.picture(color)
        val bits = f.u8(header + 20)
        val mask = when {
            jpegAlpha.isNotEmpty() -> job.picture(jpegAlpha)
            alpha.isEmpty() || bits == 0 -> null
            else -> job.picture(SIGNATURE + PngPieces.chunk("IHDR", f.bytes(header + 8, 8) + byteArrayOf(bits.toByte(), 0, 0, 0, 0)) + alpha + PngPieces.chunk("IEND", ByteArray(0)))
        } ?: return picture
        if (mask.width != picture.width || mask.height != picture.height) return picture
        for (i in picture.argb.indices) picture.argb[i] = picture.argb[i] and 0xffffff or (mask.argb[i] shl 24)
        return picture
    }

    private val SIGNATURE = PngPieces.SIGNATURE
}
