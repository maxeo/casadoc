// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private const val MAX_PART = 4095            // il più grande part2_3_length
private const val MAX_GAIN = 254             // il guadagno più alto che si chiede; solo la ricerca arriva a 255
private const val UNCAPPED = 1 shl 20

// Il fattore del fotogramma si misura in quarti di log2 di energia: un passo di guadagno ne vale 1,5.
private const val PER_LOG2 = 4
private const val PER_GAIN = 1.5
private const val FLOOR = -100.0             // sotto, altri bit non servono a niente
private const val CEILING = 60.0
private const val SHARE = 0.1                // quanto un fotogramma sposta il fattore verso il suo
private const val EMPTY_SHARE = 0.3          // lo stesso quando il serbatoio è vuoto
private const val LEAK = 0.05                // quanto scende da solo a ogni fotogramma

private const val SHORT_LESS = 8.0           // 6 dB di rumore in meno nei blocchi corti…
private const val ATTACK_FROM = 20.0         // …e ancora meno nella finestra dell'attacco, sopra 15 dB di salita
private const val ATTACK_MOST = 16.0         // fino a 12 dB

private const val PRESENCE_FACTOR = -20.0    // le bande entro 54 dB dal livello medio si codificano sempre, almeno un poco
private const val PRESENCE_END = -50.0
private const val PRESENCE_LEVEL_TEN = 3.321928024291992
private const val PRESENCE_LEVEL_DROP = 8.969205856323242 // 54 dB come log2 di un'ampiezza

private const val SLACK = 3                  // tolleranza sull'obiettivo di bit, in passi di guadagno
private const val PEAK_OFFSET = 72           // dall'esponente massimo a quello con cui la riga più grande diventa 1
private const val NONE = Int.MIN_VALUE       // esponente di una banda che non si codifica

/** Una codifica e quello che si sa di come è venuta: il guadagno, quello chiesto e se era il primo a starci. */
private class Attempt(val coding: Coding = Coding()) {
    var coded = -1
    var full = false
    var asked = 0

    fun copyFrom(o: Attempt) {
        coding.copyFrom(o.coding)
        coded = o.coded
        full = o.full
        asked = o.asked
    }
}

/** Un canale di un granulo, durante la divisione dei bit. */
internal class Slot {
    val spectrum = LoopSpectrum()
    /** Il rumore mascherato di ogni banda. */
    val allowed = DoubleArray(39)
    var energy = 0.0
    /** Salita dell'attacco in ogni finestra di un blocco corto. */
    val rise = DoubleArray(3)
    private val attempt = Attempt()
    val coding get() = attempt.coding

    private val less = DoubleArray(3)        // rumore in meno per finestra
    private val exponents = IntArray(39)
    private var base = 0                     // il guadagno che il fattore del fotogramma chiede
    private var even = 0                     // lo stesso senza fattori di scala
    var active = false
        private set
    var heard = false
    private val over = Attempt()             // le codifiche ai due lati dell'obiettivo
    private val under = Attempt()

    fun quietNow() = less.fill(0.0)

    fun applyAttack() {
        for (w in 0 until 3) {
            less[w] = 0.0
            if (coding.blockType != SHORT) continue
            less[w] = SHORT_LESS
            if (rise[w] > 0) less[w] += minOf(maxOf(PER_LOG2 * log2(rise[w]) - ATTACK_FROM, 0.0), ATTACK_MOST)
        }
    }

    fun overThreshold() = (0 until spectrum.layout.scaled).any { spectrum.top[it].toDouble() * spectrum.top[it] > allowed[it] }

    fun silence() = coding.silence(spectrum.layout, 210)

    /** Esponenti, fattori di scala e guadagno di partenza per il fattore [shared]; [level] e [steps] tengono vive le bande udibili. */
    fun prepare(shared: Double, level: Double, steps: Int) {
        val layout = spectrum.layout
        var sum = 0
        var n = 0
        for (b in 0 until layout.bands) {
            exponents[b] = exponent(b, layout, shared, level, steps)
            if (exponents[b] != NONE) {
                sum += exponents[b]
                n++
            }
        }
        active = n > 0
        coding.layout = layout
        if (!active) return silence()
        val top = scale(layout)
        scaled()
        base = (GAIN_BASE - top).coerceIn(0, MAX_GAIN)
        even = (GAIN_BASE - sum / n).coerceIn(0, MAX_GAIN)
    }

    private fun exponent(b: Int, layout: BandLayout, shared: Double, level: Double, steps: Int): Int {
        val m = spectrum.top[b].toDouble()
        if (m == 0.0) return NONE
        val limit = spectrum.maxExponent[b]
        val peak = limit - PEAK_OFFSET
        val q = if (m >= level) minOf(peak + steps, limit) else NONE
        if (b >= layout.scaled) return q
        // il rumore del quantizzatore in forma chiusa: 4/27 s^(-3/2) somma |x|^(1/2)
        val f = spectrum.roots[b].toDouble()
        var v = shared + 0.5 * log2(f * f / maxOf(allowed[b], LEAST_ALLOWED)) - layout.halfTarget[b]
        if (layout.short) v += less[b % 3] * (1.0 / PER_LOG2)
        val e = ceil(8.0 / 3 * v).toInt()
        return if (e >= peak) minOf(maxOf(q, e), limit) else q
    }

    /** Trasforma gli esponenti in fattori di scala e dà l'esponente comune, il più basso che le bande riescono a raggiungere. */
    private fun scale(layout: BandLayout): Int {
        val c = coding
        c.clearScale()
        val reach = if (layout.short) 7 * 8 else 0
        var lowest = Int.MAX_VALUE; var fine = Int.MIN_VALUE; var rough = Int.MIN_VALUE
        for (b in 0 until layout.bands) {
            val q = exponents[b]
            if (q == NONE) continue
            lowest = minOf(lowest, q)
            fine = maxOf(fine, q - 2 * layout.cap(b) - reach)
            rough = maxOf(rough, q - 4 * layout.cap(b) - reach)
        }
        c.coarse = if (fine > maxOf(lowest, rough)) 1 else 0
        val step = 2 + 2 * c.coarse
        val base = maxOf(lowest, if (c.coarse == 1) rough else fine)
        if (layout.short) for (w in 0 until 3) c.windowGain[w] = windowGain(layout, w, base, step)
        for (b in 0 until layout.scaled) {
            if (exponents[b] == NONE) continue
            val d = exponents[b] - base - if (layout.short) 8 * c.windowGain[b % 3] else 0
            if (d > 0) c.scale[b] = minOf((d + step - 1) / step, layout.cap(b))
        }
        return base
    }

    private fun windowGain(layout: BandLayout, w: Int, base: Int, step: Int): Int {
        var low = Int.MAX_VALUE
        var high = Int.MIN_VALUE
        for (b in w until layout.bands step 3) {
            if (exponents[b] == NONE) continue
            low = minOf(low, exponents[b])
            high = maxOf(high, exponents[b] - layout.cap(b) * step)
        }
        return if (low == Int.MAX_VALUE) 0 else maxOf((low - base) / 8, (high - base + 7) / 8, 0).coerceAtMost(7)
    }

    private fun scaled() {
        coding.reused = 0
        coding.compress(spectrum.layout, 0)
        spectrum.amplify(coding)
        attempt.coded = -1
    }

    fun dropScale() {
        coding.clearScale()
        scaled()
        base = even
    }

    /** Codifica a [offset] passi dal guadagno di partenza, o al primo dopo che sta nel campo della lunghezza. */
    fun code(offset: Int) {
        if (!active) return
        val gain = maxOf(minOf(base + offset, MAX_GAIN), spectrum.minGain)
        val a = attempt
        if (gain == a.coded || a.full && a.asked <= gain && gain < a.coded) return
        val room = MAX_PART - coding.scaleBits
        codeFrom(if (a.full) maxOf(gain, spectrum.firstGain(room)) else gain, room)
        a.coded = coding.gain
        a.full = coding.gain > gain
        a.asked = gain
    }

    fun atFinest(offset: Int) = !active || base + offset <= spectrum.minGain

    private fun codeFrom(gain: Int, room: Int) {
        coding.layout = spectrum.layout
        search(gain, room)
        if (coding.bits > room) truncate(room)
    }

    private fun search(from: Int, room: Int) {
        val pairs = spectrum.pairs
        var gain = from
        var first = true
        while (true) {
            coding.gain = gain
            spectrum.quantize(gain, coding.ix)
            if (gain == 255) return count()
            pairs.load(coding.ix)
            pairs.partition(coding)
            val quads = pairs.quadBits(coding)
            if (pairs.mayFit(coding.bigPairs, room - quads)) {
                spectrum.classes(gain, coding)
                if (pairs.regions(coding, quads, room - quads)) return
            }
            gain++
            if (first) gain = maxOf(gain, spectrum.firstGain(room))
            first = false
        }
    }

    /** Conta i bit di quello che c'è in [coding], senza limiti. */
    private fun count() {
        val pairs = counter
        pairs.load(coding.ix)
        pairs.partition(coding)
        val quads = pairs.quadBits(coding)
        pairs.classes(coding.ix, coding.bigPairs, coding.layout)
        check(pairs.regions(coding, quads, UNCAPPED))
    }

    private val counter = PairCounter()

    /** Azzera le bande dall'alto finché lo spettro sta in [room] bit. */
    private fun truncate(room: Int) {
        do count() while (coding.bits > room && zeroTop())
    }

    private fun zeroTop(): Boolean {
        val top = coding.ix.indexOfLast { it != 0 }
        if (top < 0) return false
        var from = 0
        for (w in coding.layout.width) {
            if (top < from + w) break
            from += w
        }
        coding.ix.fill(0, from, top + 1)
        return true
    }

    /** Codifica almeno qualcosa, in [room] bit o al più in [limit]: se occorre una riga sola. */
    fun codeAtLeast(room: Int, limit: Int) {
        for (bits in intArrayOf(room, limit)) {
            val most = minOf(bits, MAX_PART)
            codeFrom(spectrum.firstGain(most), most)
            if (coding.bits > 0 || coding.gain == spectrum.minGain) return
        }
        coding.gain--
        spectrum.quantize(coding.gain, coding.ix)
        truncate(minOf(limit, MAX_PART))
        if (coding.bits > 0) return
        spectrum.quantize(coding.gain, coding.ix)
        var largest = 0
        for (i in 0 until LINES) if (abs(spectrum.xr[i]) > abs(spectrum.xr[largest])) largest = i
        val line = coding.ix[largest]
        coding.ix.fill(0)
        coding.ix[largest] = line
        truncate(minOf(limit, MAX_PART))
    }

    fun keep(isOver: Boolean) = (if (isOver) over else under).copyFrom(attempt)
    fun restore(isOver: Boolean) = attempt.copyFrom(if (isOver) over else under)
    fun kept(isOver: Boolean) = (if (isOver) over else under).coding.spent

    private companion object { const val LEAST_ALLOWED = 6.223015277861142e-61 } // 2^-200
}

/**
 * Divide i bit di un fotogramma fra bande, canali e granuli: un solo fattore fissa il rumore di ogni banda in proporzione al suo obiettivo e il
 * serbatoio lo tiene fermo da un fotogramma all'altro. Il rumore si ricava da una formula: si codifica solo per contare i bit.
 */
internal class Allocator(private val slots: Array<Slot>) {
    private var loud = 0.0                   // l'energia per riga del più forte degli ultimi fotogrammi
    private var mean = 0.0                   // l'energia media per riga
    private var level = 0.0                  // quella di questo fotogramma
    private var factor = 0.0
    private var at = 0.0                     // il fattore per cui sono preparati gli slot
    private var idle = 0.0                   // un fattore che lascia troppo poco da codificare
    private var offset = 0                   // da dove riparte la ricerca del prossimo fotogramma
    private var primed = false

    // I due risultati di una ricerca: la distanza dall'obiettivo in passi di guadagno e il passo da cui cominciare la prossima.
    private var distance = 0.0
    private var next = 0

    /** [area] sono i byte che il fotogramma aggiunge, [stored] quelli nel serbatoio, che ne tiene [capacity]; se ne spendono da [least] a [most]. */
    fun run(area: Int, stored: Int, capacity: Int, least: Int, most: Int) {
        loud *= 0.5
        for (s in slots) s.quietNow()
        if (slots.all { it.spectrum.silent }) {
            for (s in slots) s.silence()
            factor += SHARE * minOf(PRESENCE_FACTOR - factor, 0.0)
            return
        }
        idle = Double.POSITIVE_INFINITY
        level = maxOf(slots.sumOf { it.energy } / (LINES * slots.size), 7.888609052210118e-31)
        loud = maxOf(loud, level)
        for (s in slots) s.heard = s.energy >= LINES * 0.25 * loud && s.overThreshold()
        val first = !primed
        if (first) {
            primed = true
            mean = level
            factor = PRESENCE_FACTOR
        }
        mean += 0.02 * (level - mean)
        val even = area * 8
        val limit = most * 8
        if (first) {
            prepare(factor)
            reach()
            settle(0, even, even)
            idle = Double.POSITIVE_INFINITY
            factor = at
        }
        for (s in slots) s.applyAttack()
        prepare(factor)
        reach()

        fun aim(demand: Int): Int {
            val fill = stored * 8 - 0.8 * (capacity * 8)
            val budget = even + 0.15 * fill + 0.8 * (minOf(demand, 4 * even) - even)
            return minOf(maxOf(budget.toInt(), least * 8, even / 4), limit)
        }
        var target = aim(code(0))
        distance = 0.0
        var shaped = slots.sumOf { if (it.active) it.coding.scaleBits else 0 } <= 0.25 * target
        if (shaped) {
            settle(offset, target, limit)
            offset = next
            shaped = bits() in 1..limit
        }
        if (!shaped) { // senza fattori di scala, che allo stesso fattore costa meno
            for (s in slots) s.dropScale()
            target = aim(code(0))
            search(offset, target, limit)
            since()
            offset = next
            if (bits() == 0) slots.maxByOrNull { it.spectrum.top.max() }!!.codeAtLeast(maxOf(target, even / 2), limit)
        }
        for (s in slots) if (s.coding.bits == 0) s.silence()
        factor = moved(factor, distance, if (distance > 0 && target == limit) EMPTY_SHARE else SHARE)
    }

    private fun moved(from: Double, d: Double, share: Double) = minOf(maxOf(from + share * PER_GAIN * d - LEAK, FLOOR), CEILING)

    /** Cerca l'obiettivo e, se è lontano, prepara di nuovo gli slot per il fattore trovato: i fattori di scala valgono solo lì vicino. */
    private fun settle(offset: Int, target: Int, limit: Int) {
        while (at > FLOOR && !anyActive()) lower(PER_GAIN * 2 * SLACK)
        search(offset, target, limit)
        var d = distance
        var from = next
        since()
        var bestDistance = distance
        var bestNext = next
        while (abs(d) > 5 && (d > 0 || near(bits(), target))) {
            val last = abs(d)
            val was = at
            val to = moved(was, d, 1.0)
            if (to >= idle || abs(to - was) < PER_GAIN / 2 * last) break
            prepare(to)
            if (!anyActive()) {
                prepare(was)
                search(from, target, limit)
                break
            }
            search(0, target, limit)
            d = distance
            from = next
            if (abs(d) > last / 2) break
            since()
            bestDistance = distance
            bestNext = next
        }
        distance = bestDistance
        next = bestNext
    }

    /** Riporta il risultato di una ricerca dal fattore degli slot a quello corrente. */
    private fun since() {
        val off = (at - factor) * (1 / PER_GAIN)
        distance += off
        next += round(off)
    }

    private fun round(x: Double) = if (x < 0) -floor(0.5 - x).toInt() else floor(x + 0.5).toInt()

    /** Abbassa il fattore finché non resta solo uno slot di più che si sentono. */
    private fun reach() {
        while (at > FLOOR && slots.count { it.active } < 2 && slots.count { it.heard } > 1) lower(PER_GAIN)
    }

    private fun lower(step: Double) {
        idle = at
        prepare(maxOf(at - step, FLOOR))
    }

    private fun anyActive() = slots.any { it.active }

    private fun prepare(to: Double) {
        at = to
        val f = maxOf(at, PRESENCE_END)
        val audible = exp2(0.5 * log2(mean) + PRESENCE_LEVEL_TEN - PRESENCE_LEVEL_DROP + (f - PRESENCE_FACTOR) * (0.5 / PER_LOG2))
        val steps = 2 + maxOf(0, floor(0.3 * (PRESENCE_FACTOR - f)).toInt())
        val shared = -2.7545852661132812 - 0.5 * log2(level) - at * (1.0 / PER_LOG2) // log2(4/27)
        for (s in slots) s.prepare(shared, audible, steps)
    }

    private fun code(d: Int): Int {
        for (s in slots) s.code(d)
        return bits()
    }

    private fun bits() = slots.sumOf { it.coding.spent }

    private fun near(bits: Int, target: Int) = abs(bits - target) * STEPS_PER_FOLD <= SLACK * bits

    /** Codifica tutti gli slot agli stessi passi dal loro guadagno finché i bit arrivano vicino a [target] senza passare [limit]. */
    private fun search(offset: Int, target: Int, limit: Int) {
        val unbounded = 1 shl 20
        val farthest = 24
        val guided = 4
        var lo = -unbounded; var hi = unbounded; var over = 0; var under = 0
        var reach = farthest
        var mute = false
        var d = 0
        var n = 1
        while (true) {
            val v = code(d)
            val off = (v - target) * STEPS_PER_FOLD
            if (v <= limit && near(v, target)) {
                distance = minOf(maxOf(d + off.toDouble() / (v + 1), lo + 1.0), hi - 1.0)
                next = round(distance)
                return
            }
            if (off < 0 && finest(d) || off > 0 && hi == unbounded && d > MAX_GAIN) { // nessun guadagno si avvicina di più
                distance = d.toDouble()
                next = d
                return
            }
            var step = minOf(maxOf(-farthest, off / (v + 1)), farthest)
            if (off > 0) {
                lo = d
                over = v
                step = maxOf(1, step)
            } else {
                hi = d
                under = v
                step = minOf(-1, step)
                mute = v == 0
            }
            for (s in slots) s.keep(off > 0)
            if (hi - lo == 1) { // i bit saltano oltre l'obiettivo: si mescolano le due codifiche
                split(target, limit)
                next = if (hi <= 0) lo else hi
                distance = lo + (over - target).toDouble() / (over - under)
                return
            }
            val enclosed = lo != -unbounded && hi != unbounded
            when {
                n == 1 && offset * off > 0 -> d = offset
                n <= guided && enclosed && mute -> d = lo + (hi - lo) / 4
                n <= guided && enclosed -> d = lo + (hi - lo) * (over - target) / (over - under)
                enclosed -> d = lo + (hi - lo) / 2
                n <= guided -> d += step
                else -> {
                    reach *= 2
                    d += if (off < 0) -reach else reach
                }
            }
            if (enclosed) d = minOf(maxOf(d, lo + 1), hi - 1)
            n++
        }
    }

    /** Prende la codifica più fine negli slot in cui avvicina all'obiettivo, a cominciare da quelli che resterebbero muti. */
    private fun split(target: Int, limit: Int) {
        var sum = slots.sumOf { it.kept(false) }
        var finer = 0
        for (silent in booleanArrayOf(true, false)) for (i in slots.indices) {
            val under = slots[i].kept(false)
            if (sum >= target || (under == 0) != silent) continue
            val v = sum - under + slots[i].kept(true)
            if (v <= limit && (sum == 0 || v - target < target - sum)) {
                sum = v
                finer = finer or (1 shl i)
            }
        }
        for (i in slots.indices) slots[i].restore(finer shr i and 1 != 0)
    }

    private fun finest(d: Int) = at + PER_GAIN * d <= FLOOR || slots.all { it.atFinest(d) }
}
