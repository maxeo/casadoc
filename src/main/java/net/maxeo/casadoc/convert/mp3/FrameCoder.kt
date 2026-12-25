// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

internal const val PAST = 768                 // campioni già codificati che servono ancora alle finestre
private const val CENTER = -241              // dal primo campione di un granulo al centro di quello che la MDCT ne vede
private const val NO_PRIOR = 1e300           // all'inizio un attacco non ha niente prima con cui confrontarsi
private const val XMIN_SCALE = 9.514823425525474e-07      // dalle energie del modello a quelle delle righe
private const val XMIN_SCALE_SHORT = 1.4995833842191539e-05

/**
 * Il codificatore a fotogrammi: i campioni da codificare si scrivono in [pcm] da [PAST] + [FRAME] in poi e [encode] codifica il fotogramma *prima*,
 * perché per scegliere i blocchi corti deve vedere se subito dopo arriva un attacco.
 */
internal class FrameCoder(private val format: FrameFormat, out: (ByteArray, Int) -> Unit) {
    private val channels = format.channels
    val pcm = Array(channels) { FloatArray(PAST + 2 * FRAME) }

    private val rate = format.rateIndex
    private val analysis = Analysis()
    private val psy = PsyModel(rate)
    private val slots = Array(2 * channels) { Slot() }     // [granulo * canali + canale]
    private val allocator = Allocator(slots)
    private val subbands = Array(2) { Array(channels) { FloatArray(LINES) } }
    private val results = Array(2) { Array(4) { PsyResult() } }
    private val isShort = BooleanArray(4)

    // Per canale, la salita di energia nelle tre finestre del secondo granulo di prima e dei due che lo seguono.
    private val attacks = Array(channels) { Array(3) { DoubleArray(3) } }
    private val lastEnergy = DoubleArray(channels) { NO_PRIOR }
    private val lastBlock = IntArray(channels)

    private val queue = FrameQueue(out)
    private val writer = BitWriter(2200)
    private val edges = IntArray(40)
    private var stored = 0                                 // byte liberi nei fotogrammi in attesa: il serbatoio
    var frames = 0L
        private set

    fun encode() {
        val padding = format.nextPadding()
        val area = format.length(padding) - format.sideEnd
        val capacity = minOf(511, 7 * (format.length(0) - format.sideEnd)) // main_data_begin ha nove bit
        chooseBlocks()
        for (g in 0 until 2) {
            for (ch in 0 until channels) {
                val slot = slots[g * channels + ch]
                val type = slot.coding.blockType
                analysis.subbands(pcm[ch], PAST + g * LINES - HISTORY, subbands[g][ch])
                analysis.lines(subbands[1 - g][ch], subbands[g][ch], type, BandLayout.of(type, rate), slot.spectrum.xr)
            }
            for (i in 0 until 4) isShort[i] = slots[g * channels + if (i == 1) channels - 1 else 0].coding.blockType == SHORT
            psy.analyze(pcm, PAST + g * LINES + CENTER - 512, isShort, results[g])
        }
        val midSide = channels == 2 && prefersMidSide()
        for (g in 0 until 2) {
            if (midSide) mix(slots[2 * g].spectrum.xr, slots[2 * g + 1].spectrum.xr)
            for (ch in 0 until channels) prepare(g, ch, midSide)
        }

        val least = maxOf(0, stored + area - capacity)
        allocator.run(area, stored, capacity, least, stored + area)
        for (ch in 0 until channels) slots[channels + ch].coding.reuse(slots[ch].coding)

        writer.reset()
        format.writeHeader(writer, padding, midSide)
        writer.write(stored, 9)
        writer.write(0, if (channels == 2) 3 else 5)
        for (ch in 0 until channels) writer.write(slots[channels + ch].coding.reused, 4)
        for (s in slots) s.coding.writeSide(writer)
        queue.push(writer, format.length(padding))

        writer.reset()
        for (s in slots) {
            val before = writer.bits
            s.coding.writeScale(writer)
            writeSpectrum(writer, s.coding, edges)
            check(writer.bits - before == s.coding.length)
        }
        writer.flush(least)
        queue.place(writer)
        stored += area - writer.size
        queue.flush()
        frames++
        for (p in pcm) System.arraycopy(p, FRAME, p, 0, PAST + FRAME)
    }

    /** Scrive quello che aspettava altri dati nel serbatoio. */
    fun drain() = queue.flush(all = true)

    private fun chooseBlocks() {
        for (ch in 0 until channels) {
            val a = attacks[ch]
            a[0] = a[2].also { a[2] = a[0] }
            for (g in 1..2) lastEnergy[ch] = findAttack(pcm[ch], PAST + LINES * g + CENTER - 288, lastEnergy[ch], a[g])
            for (g in 0 until 2) {
                lastBlock[ch] = nextBlock(lastBlock[ch], a[g].any { it != 0.0 }, a[g + 1].any { it != 0.0 })
                slots[g * channels + ch].coding.blockType = lastBlock[ch]
            }
        }
    }

    /** In [rise] di quanto cresce l'energia in ogni terzo di granulo, se più di dieci volte; torna l'energia dell'ultimo. */
    private fun findAttack(x: FloatArray, from: Int, before: Double, rise: DoubleArray): Double {
        var last = before
        for (w in 0 until 3) {
            var e = 0.0
            for (i in from + 192 * w until from + 192 * (w + 1)) e += x[i].toDouble() * x[i]
            rise[w] = if (e > 1e-3 && e > 10 * last) e / maxOf(last, LEAST_ENERGY) else 0.0
            last = e
        }
        return last
    }

    /** La norma vuole un blocco di avvio prima dei corti e uno di chiusura dopo. */
    private fun nextBlock(last: Int, attack: Boolean, attackNext: Boolean) = when {
        last == START -> SHORT
        attack -> if (last == SHORT) SHORT else START
        last == SHORT -> if (attackNext) SHORT else STOP
        attackNext -> START
        else -> LONG
    }

    /** Somma e differenza convengono se hanno meno entropia, ma i due canali devono avere gli stessi blocchi. */
    private fun prefersMidSide(): Boolean {
        fun entropy(signal: Int): Double {
            fun of(g: Int) = if (slots[2 * g + if (signal == 1) 1 else 0].coding.blockType == SHORT) results[g][signal].shortEntropy else results[g][signal].entropy
            return of(0) + of(1)
        }
        return entropy(2) + entropy(3) + 16 <= entropy(0) + entropy(1) &&
            (0 until 2).all { slots[2 * it].coding.blockType == slots[2 * it + 1].coding.blockType }
    }

    private fun mix(l: DoubleArray, r: DoubleArray) {
        for (i in 0 until LINES) {
            val a = l[i]
            l[i] = (a + r[i]) * 0.7071067811865476
            r[i] = (a - r[i]) * 0.7071067811865476
        }
    }

    private fun prepare(g: Int, ch: Int, midSide: Boolean) {
        val slot = slots[g * channels + ch]
        val layout = BandLayout.of(slot.coding.blockType, rate)
        val r = results[g][if (midSide) 2 + ch else ch]
        val scale = if (layout.short) XMIN_SCALE_SHORT else XMIN_SCALE
        val allowed = if (layout.short) r.shortAllowed else r.allowed
        for (b in 0 until layout.bands) slot.allowed[b] = allowed[b] * scale
        slot.energy = (if (layout.short) r.shortEnergy else r.energy).sum() * scale
        // un attacco in un canale sta sia nella somma sia nella differenza
        for (w in 0 until 3) slot.rise[w] = if (midSide) maxOf(attacks[0][g][w], attacks[1][g][w]) else attacks[ch][g][w]
        slot.spectrum.reset(layout)
    }

    private companion object {
        const val LEAST_ENERGY = 9.094947017729282e-13 // 2^-40
    }
}
