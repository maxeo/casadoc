package net.maxeo.casadoc.photoedit.psd

import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.ColorSteps
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Hues
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.Shift
import net.maxeo.casadoc.photoedit.Spline
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/** Le regolazioni come le scrivono i PSD, un blocco per tipo («levl», «curv»…). */
internal object PsdAdjustments {
    /** Quello che i PSD sanno dire con lo stesso risultato: luce e colori diventa una curva e, per la saturazione, un miscelatore di canali. Null se non si può. */
    fun native(a: Adjustment): List<Adjustment>? = when (a) {
        is Light -> {
            val s = ColorSteps.of(a)!!
            val n = ColorSteps.CURVE
            val curves = s.curves!!.let { t -> List(3) { c -> Spline.fit { v -> t[c * n + (v * (n - 1)).roundToInt()] } } }.let { if (a.warmth == 0f) Curves(it[0]) else Curves(red = it[0], green = it[1], blue = it[2]) }
            val mixer = s.matrix?.let { m ->
                Mixer(List(3) { r ->
                    val row = List(3) { (m[r * 4 + it] * 100).roundToInt() }.toMutableList()
                    // la somma deve restare cento, o i grigi cambierebbero
                    row[r] += 100 - row.sum()
                    row + 0
                })
            }
            listOfNotNull(curves.takeIf { !it.neutral }, mixer?.takeIf { !it.neutral })
        }
        is Levels, is Curves, is HueSaturation, is Balance, is BlackWhite, is Exposure, Invert, is Mixer -> listOf(a)
        else -> null
    }

    fun write(a: Adjustment): Pair<String, ByteArray> {
        val bytes = ByteArrayOutputStream()
        val o = DataOutputStream(bytes)
        fun shorts(vararg v: Int) = v.forEach(o::writeShort)
        val key = when (a) {
            is Levels -> {
                o.writeShort(2)
                val all = listOf(a.all, a.red, a.green, a.blue)
                for (i in 0 until 29) (all.getOrNull(i) ?: Range()).let { shorts(it.black, it.white, it.outBlack, it.outWhite, (it.gamma * 100).roundToInt()) }
                "levl"
            }
            is Curves -> {
                val all = listOf(a.all, a.red, a.green, a.blue).map(Spline::few)
                o.writeByte(0)
                o.writeShort(1)
                o.writeInt(0xf)
                fun points(c: List<Knot>) {
                    o.writeShort(c.size)
                    for (k in c) shorts(k.y, k.x)
                }
                all.forEach(::points)
                o.writeBytes("Crv ")
                o.writeShort(4)
                o.writeInt(4)
                all.forEachIndexed { i, c ->
                    o.writeShort(i)
                    points(c)
                }
                "curv"
            }
            is HueSaturation -> {
                shorts(2)
                o.writeByte(if (a.colorize) 1 else 0)
                o.writeByte(0)
                if (a.colorize) shorts(a.all.hue, a.all.saturation, a.all.lightness, 0, 0, 0) else shorts(0, 25, 0, a.all.hue, a.all.saturation, a.all.lightness)
                for ((band, s) in a.bands.zip(a.each)) shorts(*band.toIntArray(), s.hue, s.saturation, s.lightness)
                "hue2"
            }
            is Balance -> {
                for (t in listOf(a.shadows, a.midtones, a.highlights)) shorts(*t.toIntArray())
                o.writeByte(if (a.keepLight) 1 else 0)
                o.writeByte(0)
                "blnc"
            }
            is Exposure -> {
                o.writeShort(1)
                o.writeFloat(a.exposure)
                o.writeFloat(a.offset)
                o.writeFloat(a.gamma)
                "expA"
            }
            is Mixer -> {
                shorts(1, 0)
                for (r in a.rows) shorts(r[0], r[1], r[2], 0, r[3])
                // la riga del monocromatico, che qui non è acceso: così la leggono anche i programmi più severi
                a.rows[0].let { r -> shorts(r[0], r[1], r[2], 0, 0) }
                "mixr"
            }
            is BlackWhite -> {
                o.writeInt(16)
                Descriptor.write(o, "null", listOf("Rd  ", "Yllw", "Grn ", "Cyn ", "Bl  ", "Mgnt").zip(a.each) + ("useTint" to (a.tint != null)) +
                    ("tintColor" to (a.tint ?: 0xe1d3b3).let { c -> Descriptor.Named("RGBC", listOf("Rd  " to (c shr 16 and 255).toDouble(), "Grn " to (c shr 8 and 255).toDouble(), "Bl  " to (c and 255).toDouble())) }) +
                    ("bwPresetKind" to 1) + ("blackAndWhitePresetFileName" to ""))
                "blwh"
            }
            Invert -> "nvrt"
            else -> throw IOException("regolazione")
        }
        // un blocco non allineato rende il file illeggibile per Photoshop
        while (bytes.size() % 4 != 0) o.writeByte(0)
        return key to bytes.toByteArray()
    }

    /** I blocchi che sono una regolazione, anche quelle che qui non ci sono. */
    val KEYS = setOf("levl", "curv", "hue2", "hue ", "blnc", "blwh", "expA", "nvrt", "mixr", "brit", "vibA", "phfl", "clrL", "post", "thrs", "grdm", "selc", "SoCo", "GdFl", "PtFl")

    /** La regolazione scritta in [size] byte da [at]; null se non la si sa fare. */
    fun read(f: Input, key: String, at: Long, size: Long, more: Long? = null): Adjustment? = when (key) {
        "brit" -> {
            val fields = more?.let { runCatching { Descriptor.read(f, it + 4) }.getOrNull() }
            brightness((fields?.get("Brgh") as? Int ?: f.s16(at)).coerceIn(-150, 150), (fields?.get("Cntr") as? Int ?: f.s16(at + 2)).coerceIn(-100, 100), fields?.get("useLegacy") != false)
        }
        "levl" -> List(4) { i -> (at + 2 + i * 10L).let { p -> Range(f.u16(p).coerceIn(0, 253), (f.u16(p + 8) / 100f).coerceIn(0.01f, 9.99f), f.u16(p + 2).coerceIn(2, 255), f.u16(p + 4).coerceIn(0, 255), f.u16(p + 6).coerceIn(0, 255)) } }.let { Levels(it[0], it[1], it[2], it[3]) }
        "curv" -> curves(f, at, at + size)
        "hue2" -> {
            fun shift(p: Long) = Shift(f.s16(p).coerceIn(-360, 360), f.s16(p + 2).coerceIn(-100, 100), f.s16(p + 4).coerceIn(-100, 100))
            val colorize = f.u8(at + 2) != 0
            HueSaturation(shift(at + if (colorize) 4 else 10), if (colorize) List(6) { Shift() } else List(6) { shift(at + 16 + it * 14L + 8) }, colorize,
                List(6) { i -> List(4) { f.s16(at + 16 + i * 14L + it * 2).mod(360) } }.let { b -> if (b.any { it.toSet().size < 3 }) Hues.BANDS else b })
        }
        "blnc" -> List(3) { t -> List(3) { f.s16(at + t * 6L + it * 2).coerceIn(-100, 100) } }.let { Balance(it[0], it[1], it[2], f.u8(at + 18) != 0) }
        "expA" -> Exposure(f.f32(at + 2).finite(0f).coerceIn(-20f, 20f), f.f32(at + 6).finite(0f).coerceIn(-1f, 1f), f.f32(at + 10).finite(1f).coerceIn(0.01f, 9.99f))
        "nvrt" -> Invert
        "mixr" -> if (f.u16(at + 2) != 0) List(4) { f.s16(at + 4 + (if (it == 3) 4 else it) * 2L).coerceIn(-200, 200) }.let { Mixer(listOf(it, it, it)) }
            else Mixer(List(3) { r -> List(4) { c -> f.s16(at + 4 + r * 10L + (if (c == 3) 4 else c) * 2).coerceIn(-200, 200) } })
        "blwh" -> runCatching { Descriptor.read(f, at + 4) }.getOrNull()?.let { d ->
            val each = listOf("Rd  ", "Yllw", "Grn ", "Cyn ", "Bl  ", "Mgnt").map { (d[it] as? Int ?: return@let null).coerceIn(-200, 300) }
            val color = d["tintColor"] as? Map<*, *>
            fun part(n: String) = (color?.get(n) as? Double ?: 0.0).roundToInt().coerceIn(0, 255)
            BlackWhite(each, if (d["useTint"] == true && color != null) (part("Rd  ") shl 16) or (part("Grn ") shl 8) or part("Bl  ") else null)
        }
        else -> null
    }

    /** Luminosità e contrasto diventano una curva. Quelli di una volta ([old]) spostano tutto e basta; quelli nuovi hanno curve loro, qui misurate a tratti. */
    private fun brightness(b: Int, c: Int, old: Boolean): Curves {
        val at = List(17) { (it * 16).coerceAtMost(255) }
        if (old) {
            val slope = if (c < 0) 1 + c / 100f else 1 / maxOf(0.01f, 1 - c / 100f)
            return Curves(at.map { x -> Knot(x, ((x + b - 127.5f) * slope + 127.5f).roundToInt().coerceIn(0, 255)) }.let(Spline::few))
        }
        fun step(rows: List<IntArray>, v: Int, x: Float): Float {
            val row = ((v - LOWEST) / 50f).coerceIn(0f, rows.size - 1f)
            val r = row.toInt().coerceAtMost(rows.size - 2)
            val i = (x / 16).toInt().coerceAtMost(15)
            fun of(t: IntArray) = t[i] + (t[i + 1] - t[i]) * (x - at[i]) / (at[i + 1] - at[i])
            return of(rows[r]) + (of(rows[r + 1]) - of(rows[r])) * (row - r)
        }
        return Curves(at.map { x -> Knot(x, step(CONTRAST, c - 100, step(BRIGHT, b, x.toFloat())).roundToInt().coerceIn(0, 255)) }.let(Spline::few))
    }

    private const val LOWEST = -150
    private val PLAIN = IntArray(17) { (it * 16).coerceAtMost(255) }

    /** Quanto diventano i valori 0, 16, 32… 255 con la luminosità a -150, -100… 150. */
    private val BRIGHT = listOf(
        intArrayOf(0, 6, 12, 18, 25, 31, 37, 43, 49, 55, 63, 71, 80, 92, 107, 130, 251), intArrayOf(0, 8, 17, 25, 34, 42, 51, 59, 68, 76, 86, 97, 110, 125, 145, 175, 255),
        intArrayOf(0, 12, 23, 35, 47, 58, 70, 81, 93, 105, 118, 132, 148, 165, 185, 211, 255), PLAIN, intArrayOf(0, 22, 44, 66, 88, 110, 132, 153, 171, 188, 204, 217, 229, 238, 246, 251, 255),
        intArrayOf(0, 30, 61, 91, 121, 150, 174, 193, 209, 222, 232, 239, 245, 249, 251, 253, 255), intArrayOf(0, 42, 83, 125, 162, 190, 212, 227, 238, 245, 250, 253, 254, 255, 255, 255, 255),
    )

    /** E col contrasto a -50, 0, 50 e 100. */
    private val CONTRAST = listOf(
        intArrayOf(0, 21, 41, 60, 76, 92, 105, 117, 128, 139, 151, 164, 180, 196, 215, 235, 255), PLAIN,
        intArrayOf(0, 11, 23, 36, 52, 68, 87, 107, 128, 149, 169, 188, 204, 220, 233, 245, 255), intArrayOf(0, 5, 13, 25, 39, 57, 77, 101, 128, 155, 179, 199, 217, 231, 243, 250, 255),
    )

    private fun Float.finite(other: Float) = if (isFinite()) this else other

    private fun curves(f: Input, at: Long, end: Long): Curves? {
        // disegnate a mano: 256 valori invece dei punti
        if (f.u8(at) != 0) return null
        val on = f.u32(at + 3)
        var p = at + 7
        val all = MutableList(4) { Curves.LINE }
        for (i in 0 until 32) {
            if (on shr i and 1L == 0L) continue
            if (p + 2 > end) break
            val n = f.u16(p)
            if (n !in 2..19) return null
            if (i < 4) all[i] = List(n) { Knot(f.u16(p + 4 + it * 4L).coerceIn(0, 255), f.u16(p + 2 + it * 4L).coerceIn(0, 255)) }.distinctBy { it.x }.let { if (it.size < 2) Curves.LINE else Spline.few(it) }
            p += 2 + n * 4L
        }
        return Curves(all[0], all[1], all[2], all[3])
    }
}

/** I «descrittori» dei PSD: campi con un nome e un valore. Si leggono solo i tipi che servono; un altro ferma la lettura. */
internal object Descriptor {
    class Named(val name: String, val fields: List<Pair<String, Any>>)

    fun write(o: DataOutputStream, name: String, fields: List<Pair<String, Any>>) {
        unicode(o, "")
        id(o, name)
        o.writeInt(fields.size)
        for ((k, v) in fields) {
            id(o, k)
            when (v) {
                is Int -> {
                    o.writeBytes("long")
                    o.writeInt(v)
                }
                is Double -> {
                    o.writeBytes("doub")
                    o.writeDouble(v)
                }
                is Boolean -> {
                    o.writeBytes("bool")
                    o.writeBoolean(v)
                }
                is String -> {
                    o.writeBytes("TEXT")
                    unicode(o, v)
                }
                is Named -> {
                    o.writeBytes("Objc")
                    write(o, v.name, v.fields)
                }
            }
        }
    }

    private fun unicode(o: DataOutputStream, s: String) {
        o.writeInt(s.length + 1)
        o.writeChars(s + "\u0000")
    }

    private fun id(o: DataOutputStream, s: String) {
        o.writeInt(if (s.length == 4) 0 else s.length)
        o.writeBytes(s)
    }

    private class Place(var at: Long)

    fun read(f: Input, at: Long): Map<String, Any?> = read(f, Place(at), 0)

    private fun read(f: Input, p: Place, depth: Int): Map<String, Any?> {
        if (depth > 8) throw IOException("descrittore")
        text(f, p)
        key(f, p)
        val n = f.u32(p.at)
        p.at += 4
        if (n > 500) throw IOException("descrittore")
        val out = LinkedHashMap<String, Any?>()
        repeat(n.toInt()) {
            val k = key(f, p)
            val kind = f.text(p.at, 4)
            p.at += 4
            out[k] = when (kind) {
                "long" -> f.s32(p.at).also { p.at += 4 }
                "doub" -> Double.fromBits(f.s64(p.at)).also { p.at += 8 }
                "UntF" -> Double.fromBits(f.s64(p.at + 4)).also { p.at += 12 }
                "bool" -> (f.u8(p.at) != 0).also { p.at += 1 }
                "TEXT" -> text(f, p)
                "enum" -> key(f, p).let { key(f, p) }
                "Objc", "GlbO" -> read(f, p, depth + 1)
                "tdta" -> null.also { p.at += 4 + f.u32(p.at) }
                else -> throw IOException("descrittore")
            }
        }
        return out
    }

    /** Il colore di un riempimento, coi byte come in [net.maxeo.casadoc.retouch.LookTable]. */
    fun color(d: Map<String, Any?>): Int? {
        val c = d["Clr "] as? Map<*, *> ?: return null
        val parts = listOf("Rd  ", "Grn ", "Bl  ").map { (c[it] as? Double ?: return null).roundToInt().coerceIn(0, 255) }
        return parts[0] or (parts[1] shl 8) or (parts[2] shl 16) or (255 shl 24)
    }

    private fun text(f: Input, p: Place): String {
        val n = f.u32(p.at)
        if (n > 100_000) throw IOException("descrittore")
        return String(CharArray(n.toInt()) { f.u16(p.at + 4 + it * 2L).toChar() }).trimEnd('\u0000').also { p.at += 4 + n * 2 }
    }

    private fun key(f: Input, p: Place): String {
        val n = f.u32(p.at).let { if (it == 0L) 4 else it }
        if (n > 1000) throw IOException("descrittore")
        return f.text(p.at + 4, n.toInt()).also { p.at += 4 + n }
    }
}
