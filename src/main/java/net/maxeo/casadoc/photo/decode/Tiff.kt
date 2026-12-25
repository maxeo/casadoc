package net.maxeo.casadoc.photo.decode

import java.io.IOException

/** La struttura a cartelle di campi dei tiff, che usano anche i raw e l'EXIF. [base] è dove comincia dentro il file. */
class Tiff private constructor(val input: Input, val base: Long, val little: Boolean, private val big: Boolean, val first: Long) {
    class Field(val type: Int, val count: Long, val at: Long)

    class Folder(val tiff: Tiff, val at: Long, val fields: Map<Int, Field>, val next: Long) {
        fun numbers(tag: Int, limit: Int = 4_000_000): LongArray? {
            val field = fields[tag] ?: return null
            val f = tiff.input
            f.little = tiff.little
            if (field.count > limit) throw IOException("campo troppo lungo")
            return LongArray(field.count.toInt()) {
                when (field.type) {
                    1, 2, 6, 7 -> f.u8(field.at + it).toLong()
                    3 -> f.u16(field.at + it * 2L).toLong()
                    8 -> f.s16(field.at + it * 2L).toLong()
                    4, 9, 13 -> f.u32(field.at + it * 4L)
                    16, 17, 18 -> f.s64(field.at + it * 8L)
                    5, 10 -> f.s32(field.at + it * 8L).toLong() / f.s32(field.at + it * 8L + 4).let { d -> if (d == 0) 1 else d }
                    else -> 0
                }
            }
        }

        fun number(tag: Int, missing: Long = 0): Long = numbers(tag)?.firstOrNull() ?: missing
        fun int(tag: Int, missing: Int = 0): Int = number(tag, missing.toLong()).coerceIn(-1, Int.MAX_VALUE.toLong()).toInt()
        fun bytes(tag: Int): ByteArray? = fields[tag]?.let { tiff.input.bytes(it.at, it.count) }
        fun children(tag: Int): List<Folder> = (numbers(tag, 64) ?: LongArray(0)).toList().mapNotNull { tiff.folder(tiff.base + it) }
    }

    /** La cartella in [at] (posizione nel file), o null se non si legge. */
    fun folder(at: Long): Folder? {
        if (at <= base || at + 2 > input.size) return null
        input.little = little
        return try {
            val size = if (big) 20 else 12
            val count = if (big) input.s64(at).toInt() else input.u16(at)
            if (count !in 1..4096) return null
            val from = at + if (big) 8 else 2
            val fields = HashMap<Int, Field>()
            for (i in 0 until count) {
                val e = from + i * size
                if (e + size > input.size) break
                val type = input.u16(e + 2)
                val n = if (big) input.s64(e + 4) else input.u32(e + 4)
                val here = e + if (big) 12 else 8
                val bytes = n * (SIZES.getOrNull(type) ?: continue)
                if (n < 0 || bytes < 0) continue
                val place = if (bytes <= size - (here - e)) here else base + if (big) input.s64(here) else input.u32(here)
                if (place + bytes <= input.size && place >= 0) fields[input.u16(e)] = Field(type, n, place)
            }
            val end = from + count * size
            val next = if (end + 4 > input.size) 0 else if (big) input.s64(end) else input.u32(end)
            Folder(this, at, fields, if (next == 0L) 0 else base + next)
        } catch (e: IOException) {
            null
        }
    }

    /** Le cartelle una dopo l'altra; mai due volte la stessa. */
    fun folders(limit: Int = 2000): List<Folder> {
        val seen = LinkedHashMap<Long, Folder>()
        var at = first
        while (at > 0 && seen.size < limit && at !in seen) {
            val x = folder(at) ?: break
            seen[at] = x
            at = x.next
        }
        return seen.values.toList()
    }

    companion object {
        private val SIZES = listOf(0L, 1L, 1L, 2L, 4L, 8L, 1L, 1L, 2L, 4L, 8L, 4L, 8L, 4L, null, null, 8L, 8L, 8L)

        /** Legge l'inizio di un tiff; [any] accetta anche i numeri di versione inventati dai fabbricanti di fotocamere. */
        fun open(input: Input, base: Long = 0, any: Boolean = false): Tiff? {
            if (base + 8 > input.size) return null
            val little = when {
                input.has(base, "II") -> true
                input.has(base, "MM") -> false
                else -> return null
            }
            input.little = little
            val version = input.u16(base + 2)
            return when {
                version == 43 -> Tiff(input, base, little, true, base + input.s64(base + 8))
                version == 42 || any -> Tiff(input, base, little, false, base + input.u32(base + 4))
                else -> null
            }
        }
    }
}
