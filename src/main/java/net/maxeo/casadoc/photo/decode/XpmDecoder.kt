package net.maxeo.casadoc.photo.decode

import java.io.EOFException
import java.io.IOException

/** X pixmap: un pezzo di C con i colori per nome o in esadecimale. */
object XpmDecoder : Decoder {
    override fun accepts(input: Input, extension: String) = input.size > 20 && "XPM" in input.text(0, 20) && input.has(0, "/*")

    override fun decode(job: Job): Pixels {
        val f = job.input
        var at = 0L

        /** La prossima stringa fra virgolette. */
        fun next(): String {
            while (f.u8(at) != '"'.code) if (f.has(at, "/*")) {
                at += 2
                while (!f.has(at, "*/")) if (++at >= f.size) throw EOFException()
                at += 2
            } else at++
            at++
            val s = StringBuilder()
            while (f.u8(at) != '"'.code) s.append(f.u8(at++).toChar())
            at++
            return s.toString()
        }
        val (width, height, colors, chars) = next().trim().split(Regex("\\s+")).map { it.toInt() }
        if (chars !in 1..8 || colors !in 1..1_000_000) throw IOException("colori")
        val raster = Raster(width, height, job.max)
        val map = HashMap<String, Int>()
        repeat(colors) {
            val line = next()
            // «. c #ffffff m white»: si prende il colore, o quello che c'è
            val words = line.drop(chars).trim().split(Regex("\\s+"))
            val keys = words.indices.filter { words[it] in KEYS }
            val at = keys.firstOrNull { words[it] == "c" } ?: keys.lastOrNull() ?: -1
            val end = keys.firstOrNull { it > at } ?: words.size
            map[line.take(chars)] = color(words.subList(at + 1, end).joinToString("").lowercase())
        }
        return raster.fill {
            for (y in 0 until height) {
                val line = next()
                for (x in 0 until width) row[x] = map[line.substring(x * chars, (x + 1) * chars)] ?: 0
                put(y)
            }
        }
    }

    private val KEYS = setOf("c", "g", "g4", "m", "s")

    private fun color(s: String): Int {
        if (s == "none") return 0
        if (s.startsWith("#")) {
            val n = (s.length - 1) / 3
            if (n !in 1..4) return OPAQUE
            fun part(i: Int) = s.substring(1 + i * n, 1 + (i + 1) * n).toInt(16).let { if (n == 1) it * 17 else it shr (n * 4 - 8) }
            return rgb(part(0), part(1), part(2))
        }
        if (s.startsWith("gray") || s.startsWith("grey")) s.drop(4).toIntOrNull()?.let { return gray(clamp((it * 255 + 50) / 100)) }
        return OPAQUE or (NAMES[s] ?: NAMES[s.trimEnd('1', '2', '3', '4')] ?: 0)
    }

    // i nomi X11 che si trovano davvero nelle icone
    private val NAMES = mapOf("black" to 0, "white" to 0xffffff, "red" to 0xff0000, "green" to 0x00ff00, "blue" to 0x0000ff, "yellow" to 0xffff00, "cyan" to 0x00ffff, "magenta" to 0xff00ff,
        "gray" to 0xbebebe, "grey" to 0xbebebe, "lightgray" to 0xd3d3d3, "lightgrey" to 0xd3d3d3, "darkgray" to 0xa9a9a9, "darkgrey" to 0xa9a9a9, "dimgray" to 0x696969, "slategray" to 0x708090,
        "orange" to 0xffa500, "darkorange" to 0xff8c00, "brown" to 0xa52a2a, "pink" to 0xffc0cb, "purple" to 0xa020f0, "violet" to 0xee82ee, "navy" to 0x000080, "navyblue" to 0x000080,
        "darkblue" to 0x00008b, "lightblue" to 0xadd8e6, "skyblue" to 0x87ceeb, "steelblue" to 0x4682b4, "royalblue" to 0x4169e1, "darkgreen" to 0x006400, "forestgreen" to 0x228b22,
        "limegreen" to 0x32cd32, "lightgreen" to 0x90ee90, "seagreen" to 0x2e8b57, "darkred" to 0x8b0000, "firebrick" to 0xb22222, "maroon" to 0xb03060, "gold" to 0xffd700, "khaki" to 0xf0e68c,
        "tan" to 0xd2b48c, "beige" to 0xf5f5dc, "ivory" to 0xfffff0, "wheat" to 0xf5deb3, "tomato" to 0xff6347, "coral" to 0xff7f50, "salmon" to 0xfa8072, "turquoise" to 0x40e0d0, "chocolate" to 0xd2691e)
}
