// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

internal class BitWriter(size: Int) {
    val buffer = ByteArray(size)
    private var acc = 0L
    private var pending = 0
    /** Byte interi scritti finora. */
    var size = 0
        private set
    val bits get() = 8 * size + pending

    fun reset() {
        acc = 0
        pending = 0
        size = 0
    }

    /** I [n] bit bassi di [value], al massimo 32. */
    fun write(value: Int, n: Int) {
        acc = acc shl n or (value.toLong() and (1L shl n) - 1)
        pending += n
        while (pending >= 8) {
            pending -= 8
            buffer[size++] = (acc shr pending).toByte()
        }
    }

    /** Chiude il byte in corso e aggiunge zeri fino a [least] byte. */
    fun flush(least: Int = 0) {
        if (pending > 0) write(0, 8 - pending)
        while (size < least) buffer[size++] = 0
    }
}

/** Lunghezze dei fattori di scala, prime bande e ultime, per ogni valore di scalefac_compress. */
private val LENGTHS_LOW = intArrayOf(0, 0, 0, 0, 3, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4)
private val LENGTHS_HIGH = intArrayOf(0, 1, 2, 3, 0, 1, 2, 3, 1, 2, 3, 1, 2, 3, 2, 3)

/** I gruppi di bande lunghe che il secondo granulo può riprendere dal primo (scfsi). */
private val GROUPS = intArrayOf(0, 6, 11, 16, 21)

/** Un canale di un granulo, codificato: fattori di scala, guadagno, regioni e valori quantizzati. */
internal class Coding {
    var layout = BandLayout.of(LONG, 0)
    var blockType = LONG
    val scale = IntArray(36)
    val windowGain = IntArray(3)
    var coarse = 0                       // scalefac_scale: 1 raddoppia il passo dei fattori di scala
    var compress = 0
    var reused = 0                       // scfsi, un bit per gruppo
    var scaleBits = 0
    var gain = 0
    var bigPairs = 0
    var quads = 0
    var region0 = 0
    var region1 = 0
    val books = IntArray(3)
    var quadBook = 0
    var bits = 0                         // bit dello spettro
    val ix = IntArray(LINES)

    val length get() = scaleBits + bits
    /** I bit che contano per il bilancio: niente se non c'è spettro. */
    val spent get() = if (bits == 0) 0 else length

    fun copyFrom(o: Coding) {
        copyScale(o)
        layout = o.layout; blockType = o.blockType; reused = o.reused; gain = o.gain; bigPairs = o.bigPairs; quads = o.quads
        region0 = o.region0; region1 = o.region1; quadBook = o.quadBook; bits = o.bits; compress = o.compress; scaleBits = o.scaleBits
        o.books.copyInto(books)
        o.ix.copyInto(ix)
    }

    fun copyScale(o: Coding) {
        coarse = o.coarse
        o.scale.copyInto(scale)
        o.windowGain.copyInto(windowGain)
    }

    fun clearScale() {
        coarse = 0
        scale.fill(0)
        windowGain.fill(0)
    }

    fun silence(layout: BandLayout, gain: Int) {
        clearScale()
        this.layout = layout
        this.gain = gain
        compress = 0; reused = 0; scaleBits = 0; bigPairs = 0; quads = 0; region0 = 0; region1 = 0; quadBook = 0; bits = 0
        books.fill(0)
        ix.fill(0)
    }

    /** Di quanti quarti di potenza di due i fattori di scala amplificano la banda [b]. */
    fun amplification(b: Int, layout: BandLayout) =
        (if (b < layout.scaled) 2 * (coarse + 1) * scale[b] else 0) + if (layout.short) 8 * windowGain[b % 3] else 0

    private fun group(band: Int) = (1..4).first { band < GROUPS[it] } - 1
    private fun skipped(band: Int, layout: BandLayout, mask: Int) = !layout.short && mask and (8 shr group(band)) != 0

    /** Sceglie lo scalefac_compress più corto che basta; i gruppi in [mask] non si trasmettono. */
    fun compress(layout: BandLayout, mask: Int) {
        var low = 0; var high = 0; var lows = 0; var highs = 0
        for (b in 0 until layout.scaled) {
            if (mask != 0 && skipped(b, layout, mask)) continue
            if (b < layout.lowEnd) { lows++; low = maxOf(low, scale[b]) } else { highs++; high = maxOf(high, scale[b]) }
        }
        var best = Int.MAX_VALUE
        for (i in 0 until 16) {
            if ((1 shl LENGTHS_LOW[i]) <= low || (1 shl LENGTHS_HIGH[i]) <= high) continue
            val cost = lows * LENGTHS_LOW[i] + highs * LENGTHS_HIGH[i]
            if (cost < best) {
                best = cost
                compress = i
            }
        }
        scaleBits = best
    }

    /** Riprende dal primo granulo [first] i gruppi di fattori di scala uguali. */
    fun reuse(first: Coding) {
        if (blockType != LONG || first.blockType != LONG || coarse != first.coarse) return
        var mask = 0
        for (g in 0 until 4) if ((GROUPS[g] until GROUPS[g + 1]).all { scale[it] == first.scale[it] }) mask = mask or (8 shr g)
        if (mask == 0) return
        reused = mask
        compress(layout, mask)
    }

    fun writeScale(w: BitWriter) {
        for (b in 0 until layout.scaled) {
            if (reused != 0 && skipped(b, layout, reused)) continue
            w.write(scale[b], if (b < layout.lowEnd) LENGTHS_LOW[compress] else LENGTHS_HIGH[compress])
        }
    }

    fun writeSide(w: BitWriter) {
        w.write(length, 12)
        w.write(bigPairs, 9)
        w.write(gain, 8)
        w.write(compress, 4)
        if (blockType != LONG) {
            w.write(1, 1)
            w.write(blockType, 2)
            w.write(0, 1) // mai blocchi misti
            for (i in 0 until 2) w.write(books[i], 5)
            for (g in windowGain) w.write(g, 3)
        } else {
            w.write(0, 1)
            for (t in books) w.write(t, 5)
            w.write(region0, 4)
            w.write(region1, 3)
        }
        w.write(0, 1) // preflag
        w.write(coarse, 1)
        w.write(quadBook, 1)
    }
}

/** Misure e intestazione dei fotogrammi di un file a bitrate costante. */
internal class FrameFormat(val rate: Int, val channels: Int, bitrate: Int) {
    val rateIndex = RATES.indexOf(rate)
    private val bitrateIndex = BITRATES.indexOf(bitrate)
    private val scaled = 144000 * bitrate

    init {
        require(rateIndex >= 0) { "Frequenza non prevista: $rate" }
        require(channels == 1 || channels == 2) { "Numero di canali non previsto: $channels" }
        require(bitrateIndex > 0) { "Bitrate non previsto: $bitrate" }
    }

    /** Intestazione più informazioni laterali. */
    val sideEnd = if (channels == 2) 36 else 21
    private var remainder = 0

    fun length(padding: Int) = scaled / rate + padding

    /** 1 quando al fotogramma serve un byte in più per tenere la media. */
    fun nextPadding(): Int {
        remainder += scaled % rate
        if (remainder < rate) return 0
        remainder -= rate
        return 1
    }

    fun writeHeader(w: BitWriter, padding: Int, midSide: Boolean, original: Boolean = true) {
        w.write(0xFFFB, 16) // MPEG-1 Layer III senza CRC
        w.write(bitrateIndex shl 4 or (rateIndex shl 2) or (padding shl 1), 8)
        w.write((if (channels == 2) 0x40 else 0xC0) or (if (midSide) 0x20 else 0) or (if (original) 4 else 0), 8)
    }
}

/** I fotogrammi in attesa: il serbatoio di bit fa cominciare i dati di uno nello spazio avanzato di quelli prima. */
internal class FrameQueue(private val out: (ByteArray, Int) -> Unit) {
    private class Slot {
        val bytes = ByteArray(1441)
        var length = 0
        var filled = 0
    }

    private val slots = Array(12) { Slot() }
    private var head = 0
    private var count = 0

    fun push(side: BitWriter, length: Int) {
        check(count < slots.size)
        val slot = slots[(head + count++) % slots.size]
        System.arraycopy(side.buffer, 0, slot.bytes, 0, side.size)
        slot.filled = side.size
        slot.length = length
    }

    fun place(data: BitWriter) {
        var from = 0
        for (i in 0 until count) {
            val slot = slots[(head + i) % slots.size]
            val n = minOf(data.size - from, slot.length - slot.filled)
            System.arraycopy(data.buffer, from, slot.bytes, slot.filled, n)
            slot.filled += n
            from += n
        }
        check(from == data.size)
    }

    /** Scrive i fotogrammi pieni; con [all] anche gli altri, completati con zeri. */
    fun flush(all: Boolean = false) {
        while (count > 0) {
            val slot = slots[head]
            if (slot.filled < slot.length && !all) return
            slot.bytes.fill(0, slot.filled, slot.length)
            out(slot.bytes, slot.length)
            head = (head + 1) % slots.size
            count--
        }
    }
}
