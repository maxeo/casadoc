package net.maxeo.casadoc.video.sound

/** «Voce più chiara»: toglie il rimbombo sotto i 90 Hz e alza di 4 dB la zona dove si capiscono le parole. Senza latenza. */
class VoiceFilter(val sampleRate: Int, val channels: Int) {
    private val low = Biquad.highPass(sampleRate, channels, 90.0)
    private val presence = Biquad.peak(sampleRate, channels, 2800.0, .9, 4.0)

    /** Sul posto: [frames] fotogrammi interleaved da [offset]. */
    fun process(samples: FloatArray, offset: Int, frames: Int) {
        var i = offset
        repeat(frames) {
            for (c in 0 until channels) {
                samples[i] = presence.process(low.process(samples[i], c), c)
                i++
            }
        }
    }

    fun reset() {
        low.reset()
        presence.reset()
    }
}
