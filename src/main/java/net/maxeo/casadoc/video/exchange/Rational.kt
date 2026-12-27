package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import kotlin.math.abs

/** Un tempo in secondi come frazione esatta: sommandone centinaia non si perde niente. */
internal class Rational private constructor(private val num: BigInteger, private val den: BigInteger) : Comparable<Rational> {
    operator fun plus(o: Rational) = of(num * o.den + o.num * den, den * o.den)
    operator fun minus(o: Rational) = of(num * o.den - o.num * den, den * o.den)
    operator fun times(o: Rational) = of(num * o.num, den * o.den)
    operator fun div(o: Rational) = of(num * o.den, den * o.num)
    override fun compareTo(other: Rational) = (num * other.den).compareTo(other.num * den)
    override fun equals(other: Any?) = other is Rational && num == other.num && den == other.den
    override fun hashCode() = num.hashCode() * 31 + den.hashCode()
    override fun toString() = "$num/$den"

    val double get() = BigDecimal(num).divide(BigDecimal(den), 20, RoundingMode.HALF_EVEN).toDouble()

    /** L'intero più vicino; a metà, quello più grande. */
    fun round(): Long = (num * TWO + den).floorDiv(den * TWO).toLong()

    /** In microsecondi, arrotondato una volta sola. */
    val micros get() = (this * MILLION).round()

    companion object {
        private val TWO = BigInteger.valueOf(2)
        private const val MAX_BITS = 256
        /** Oltre undici giorni non è un montaggio. */
        private val MOST = BigInteger.valueOf(1_000_000)
        private val PLAIN = Regex("""[+-]?\d{1,30}(\.\d{0,60})?([eE][+-]?\d{1,2})?|[+-]?\.\d{1,60}""")

        val ZERO = Rational(BigInteger.ZERO, BigInteger.ONE)
        private val MILLION = Rational(BigInteger.valueOf(1_000_000), BigInteger.ONE)

        private fun BigInteger.floorDiv(by: BigInteger) = divideAndRemainder(by).let { (q, r) -> if (r.signum() < 0) q - BigInteger.ONE else q }

        /** Un file ostile può far crescere le frazioni senza fine: lì ci si ferma. */
        private fun of(num: BigInteger, den: BigInteger): Rational {
            if (den.signum() == 0) wrong()
            val by = num.gcd(den).let { if (den.signum() < 0) -it else it }
            val d = den / by
            val n = num / by
            if (d.bitLength() > MAX_BITS || n.bitLength() > MAX_BITS) wrong()
            return Rational(n, d)
        }

        fun of(num: Long, den: Long = 1) = of(BigInteger.valueOf(num), BigInteger.valueOf(den))

        fun micros(value: Long) = of(value, 1_000_000)

        /** Un numero scritto in un file, anche con la virgola; null se non è un numero o è senza senso. */
        fun number(text: String?): Rational? {
            val t = text?.trim() ?: return null
            if (!PLAIN.matches(t)) return null
            val d = BigDecimal(t).let { if (it.scale() > 18) it.setScale(18, RoundingMode.HALF_EVEN) else it }
            return if (d.scale() > 0) of(d.unscaledValue(), BigInteger.TEN.pow(d.scale())) else of(d.toBigInteger(), BigInteger.ONE)
        }

        /** Un tempo di FCPXML: `1001/30000s`, `5s`, `2.5s`. Null se non c'è; se è senza senso il file non si legge. */
        fun seconds(text: String?): Rational? {
            val t = text?.trim()?.removeSuffix("s")?.takeIf { it.isNotEmpty() } ?: return null
            val parts = t.split('/')
            val n = number(parts[0]) ?: wrong()
            return when (parts.size) {
                1 -> n
                2 -> n / (number(parts[1]) ?: wrong())
                else -> wrong()
            }.sane()
        }

        /** Lo stesso tempo, se può stare in un montaggio. */
        fun Rational.sane() = if (num.abs() > MOST * den) wrong() else this

        private fun wrong(): Nothing = throw UnreadableException(tr(R.string.common_file_damaged))
    }
}

/** Fotogrammi al secondo, come frazione: 29,97 è 30000/1001. */
data class FrameRate(val num: Int, val den: Int) {
    /** Il numero intero dei montatori: 30 per 29,97. */
    val timebase get() = (num + den - 1) / den
    val ntsc get() = den == 1001
    val double get() = num.toDouble() / den

    internal val exact get() = Rational.of(num.toLong(), den.toLong())

    /** Il fotogramma più vicino a [micros]. */
    fun frame(micros: Long) = (Rational.micros(micros) * exact).round()

    /** Dove comincia il fotogramma [frame], in microsecondi. */
    fun micros(frame: Long) = (Rational.of(frame) / exact).micros

    internal fun time(frame: Rational) = frame / exact

    companion object {
        private val NTSC = listOf(24, 30, 48, 60, 120, 240).map { FrameRate(it * 1000, 1001) }
        private val WHOLE = listOf(10, 12, 15, 20, 24, 25, 30, 48, 50, 60, 90, 100, 120, 240).map { FrameRate(it, 1) }
        val DEFAULT = FrameRate(30, 1)

        /** Quella vera più vicina a [fps], che i telefoni e i programmi danno con la virgola; null se non si sa. */
        fun near(fps: Double): FrameRate? = if (!fps.isFinite() || fps < 5 || fps > 500) null else (WHOLE + NTSC).minBy { abs(it.double - fps) }

        /** Per il montaggio: i video al rallentatore, oltre i 60, ne mostrano uno ogni tanti. */
        fun timeline(fps: Double): FrameRate? = near(fps)?.let { r ->
            when {
                r.double <= 60 -> r
                r.ntsc -> FrameRate(60_000, 1001)
                r.num % 50 == 0 -> FrameRate(50, 1)
                r.num == 90 -> FrameRate(30, 1)
                else -> FrameRate(60, 1)
            }
        }

        /** Da quella scritta in un file: se è quasi una di quelle vere è quella. */
        internal fun exactly(value: Rational): Rational {
            val fps = value.double
            if (fps < .1 || fps > 100_000) throw UnreadableException(tr(R.string.common_file_damaged))
            return near(fps)?.takeIf { abs(it.double - fps) < .0006 * fps / 24 }?.exact ?: value
        }
    }
}
