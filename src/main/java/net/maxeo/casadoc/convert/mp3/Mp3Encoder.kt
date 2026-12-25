// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

private const val DELAY = 528 // il ritardo del codificatore; i 529 campioni del decodificatore li toglie già chi legge

/**
 * Scrive in [file] un MP3 a bitrate costante: [rate] 32000, 44100 o 48000 Hz, 1 o 2 [channels], [bitrate] in kbit/s fra quelli di MPEG-1 Layer III
 * (32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320). [finish] completa il file; [close] da solo lo lascia a metà.
 */
class Mp3Encoder(file: File, rate: Int, private val channels: Int, bitrate: Int) : Closeable {
    private val format = FrameFormat(rate, channels, bitrate)
    private val output = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val coder = FrameCoder(format) { bytes, n -> output.write(bytes, 0, n) }
    private var start = PAST        // il primo fotogramma va subito al suo posto, gli altri dietro a quello che aspetta
    private var filled = 0          // short del fotogramma in arrivo
    private var total = 0L          // campioni per canale
    private var finished = false

    init {
        writeInfo(0, 0)             // il posto del tag, che si completa alla fine
    }

    /** Aggiunge i primi [count] valori di [samples], coi canali intercalati. */
    fun write(samples: ShortArray, count: Int) {
        check(!finished) { "Il file è già completo" }
        for (i in 0 until count) {
            coder.pcm[filled % channels][start + filled / channels] = samples[i] * (1f / 32768)
            if (++filled == FRAME * channels) nextFrame()
        }
    }

    private fun nextFrame() {
        total += filled / channels
        filled = 0
        if (start == PAST) start = PAST + FRAME else coder.encode()
    }

    /** Codifica quello che resta e scrive nel tag la durata esatta. */
    fun finish() {
        if (finished) return
        if (filled >= channels) {
            total += filled / channels
            silence(filled / channels)
            filled = 0
            if (start == PAST) start = PAST + FRAME else coder.encode()
        }
        silence(0)
        if (start != PAST) coder.encode()
        coder.encode()              // la coda dei filtri
        coder.drain()
        val padding = coder.frames * FRAME - total - DELAY
        val size = output.filePointer
        output.seek(0)
        writeInfo(size, padding.toInt())
        output.seek(size)
        finished = true
    }

    private fun silence(from: Int) {
        for (p in coder.pcm) p.fill(0f, start + from, start + FRAME)
    }

    /** Il fotogramma muto col tag Info: numero di fotogrammi, byte e campioni da togliere all'inizio e alla fine. */
    private fun writeInfo(size: Long, padding: Int) {
        val w = BitWriter(format.length(0))
        format.writeHeader(w, 0, midSide = false, original = false)
        w.flush(format.sideEnd)
        for (c in "Info") w.write(c.code, 8)
        w.write(3, 32)              // seguono i fotogrammi e i byte
        w.write(coder.frames.toInt(), 32)
        w.write(size.toInt(), 32)
        for (c in "LAMEgo") w.write(c.code, 8) // i lettori credono a ritardo e coda solo se comincia per LAME
        w.flush(w.size + 15)
        w.write(DELAY, 12)
        w.write(padding, 12)
        w.flush(format.length(0))
        output.write(w.buffer)
    }

    override fun close() = output.close()
}
