package net.maxeo.casadoc.photo.decode

import kotlin.math.exp
import kotlin.math.pow

/** I passaggi di colore che servono a più formati. Senza i profili del file: colori vicini, non da prova di stampa. */
object Colors {
    /** Inchiostri da 0 (carta) a 255 (pieno). Un polinomio che imita la stampa su carta patinata (SWOP): il ciano pieno non è 00FFFF. */
    fun cmyk(ci: Int, mi: Int, yi: Int, ki: Int): Int {
        val c = ci / 255f
        val m = mi / 255f
        val y = yi / 255f
        val k = ki / 255f
        val r = 255 + c * (-4.387332384609988f * c + 54.48615194189176f * m + 18.82290502165302f * y + 212.25662451639585f * k - 285.2331026137004f) +
            m * (1.7149763477362134f * m - 5.6096736904047315f * y - 17.873870861415444f * k - 5.497006427196366f) +
            y * (-2.5217340131683033f * y - 21.248923337353073f * k + 17.5119270841813f) + k * (-21.86122147463605f * k - 189.48180835922747f)
        val g = 255 + c * (8.841041422036149f * c + 60.118027045597366f * m + 6.871425592049007f * y + 31.159100130055922f * k - 79.2970844816548f) +
            m * (-15.310361306967817f * m + 17.575251261109482f * y + 131.35250912493976f * k - 190.9453302588951f) +
            y * (4.444339102852739f * y + 9.8632861493405f * k - 24.86741582555878f) + k * (-20.737325471181034f * k - 187.80453709719578f)
        val b = 255 + c * (0.8842522430003296f * c + 8.078677503112928f * m + 30.89978309703729f * y - 0.23883238689178934f * k - 14.183576799673286f) +
            m * (10.49593273432072f * m + 63.02378494754052f * y + 50.606957656360734f * k - 112.23884253719248f) +
            y * (0.03296041114873217f * y + 115.60384449646641f * k - 193.58209356861505f) + k * (-22.33816807309886f * k - 180.12613974708367f)
        return rgb(clamp((r + 0.5f).toInt()), clamp((g + 0.5f).toInt()), clamp((b + 0.5f).toInt()))
    }

    /** [l] da 0 a 100, [a] e [b] da -128 a 127, bianco D50 come fanno Photoshop e i tiff. */
    fun lab(l: Float, a: Float, b: Float): Int {
        val fy = (l + 16) / 116
        fun back(t: Float) = if (t > 6f / 29) t * t * t else (t - 4f / 29) * 0.12841855f
        val x = 0.9642f * back(fy + a / 500)
        val y = back(fy)
        val z = 0.8249f * back(fy - b / 200)
        return rgb(encode(3.1338561f * x - 1.6168667f * y - 0.4906146f * z), encode(-0.9787684f * x + 1.9161415f * y + 0.0334540f * z), encode(0.0719453f * x - 0.2289914f * y + 1.4052427f * z))
    }

    fun ycc(y: Int, cb: Int, cr: Int): Int {
        val b = cb - 128
        val r = cr - 128
        return rgb(clamp(y + ((91881 * r + 32768) shr 16)), clamp(y - ((22554 * b + 46802 * r - 32768) shr 16)), clamp(y + ((116130 * b + 32768) shr 16)))
    }

    // la curva sRGB in 4096 passi: farla con le potenze per ogni punto costerebbe secondi
    private val curve = ByteArray(4097) {
        val v = it / 4096f
        ((if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - 0.055f) * 255 + 0.5f).toInt().toByte()
    }

    /** Luce lineare 0-1 → 0-255 sullo schermo. */
    fun encode(v: Float): Int = if (!(v > 0f)) 0 else if (v >= 1f) 255 else curve[(v * 4096 + 0.5f).toInt()].toInt() and 0xff

    /** Luce lineare senza tetto: fino a 0,6 resta com'è, le luci oltre si schiacciano piano verso il bianco. */
    fun tone(v: Float): Int = encode(if (!(v > KNEE)) v else KNEE + (1 - KNEE) * (1 - exp(-(v - KNEE) / (1 - KNEE))))

    private const val KNEE = 0.6f

    /** Un numero a mezza precisione (16 bit). */
    fun half(h: Int): Float {
        val e = h shr 10 and 31
        val m = h and 0x3ff
        val v = when (e) {
            0 -> m / 16777216f
            31 -> if (m == 0) Float.MAX_VALUE else 0f
            else -> Float.fromBits((e + 112 shl 23) or (m shl 13))
        }
        return if (h and 0x8000 != 0) -v else v
    }

    fun bt709(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b
}
