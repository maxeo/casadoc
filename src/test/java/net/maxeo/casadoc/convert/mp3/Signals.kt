package net.maxeo.casadoc.convert.mp3

import kotlin.math.PI

/** Un segnale inventato, coi canali intercalati. */
class Signal(val name: String, val rate: Int, val channels: Int, val samples: ShortArray) {
    val length get() = samples.size / channels
}

/** Segnali che si ricalcolano sempre uguali: le impronte in Mp3EncoderTest valgono solo per questi. */
object Signals {
    private fun make(name: String, rate: Int, channels: Int, length: Int, at: (ch: Int, i: Int, t: Double) -> Double) =
        Signal(name, rate, channels, ShortArray(length * channels) {
            Math.rint(at(it % channels, it / channels, (it / channels).toDouble() / rate) * 32767).coerceIn(-32768.0, 32767.0).toInt().toShort()
        })

    private fun tone(hz: Double, t: Double) = StrictMath.sin(2 * PI * hz * t)

    private fun random(): () -> Double {
        var seed = 0xC0FFEEL
        return {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            (seed ushr 11) / 4503599627370496.0 - 1
        }
    }

    fun tones(rate: Int = 44100, channels: Int = 2, seconds: Int = 3) = make("tones", rate, channels, rate * seconds) { ch, _, t ->
        0.3 * tone(440.0 + 110 * ch, t) + 0.2 * tone(1318.5, t) + 0.1 * tone(5000.0 - 700 * ch, t)
    }

    /** Da 40 Hz a 15 kHz, uguale sui due canali. */
    fun sweep(rate: Int = 48000) = make("sweep", rate, 2, rate * 3) { _, _, t ->
        val ratio = 375.0
        0.6 * StrictMath.sin(2 * PI * 40 * 3 / StrictMath.log(ratio) * (StrictMath.pow(ratio, t / 3) - 1))
    }

    fun noise(rate: Int = 44100, channels: Int = 2): Signal {
        val next = random()
        return make("noise", rate, channels, rate * 2) { _, _, _ -> 0.4 * next() }
    }

    /** Un colpo che si spegne ogni terzo di secondo, su silenzio: vuole i blocchi corti. */
    fun clicks(rate: Int = 44100, channels: Int = 2): Signal {
        val next = random()
        return make("clicks", rate, channels, rate * 2) { ch, i, _ ->
            val since = (i + 2000 * ch) % (rate / 3)
            0.8 * next() * StrictMath.exp(-since / 150.0)
        }
    }

    /** Pause, un suono debolissimo e uno forte che parte di colpo. */
    fun pauses(rate: Int = 32000) = make("pauses", rate, 1, rate * 3) { _, _, t ->
        if (t < 0.7) 0.0 else if (t < 1.4) 0.0002 * tone(900.0, t) else if (t < 2) 0.7 * tone(300.0, t) * (1 + tone(3.0, t)) / 2 else 0.0
    }

    /** Onda quadra a fondo scala: oltre i sedici bit non c'è spazio per l'errore. */
    fun loud(rate: Int = 48000) = make("loud", rate, 2, rate) { ch, i, _ -> if (i / (50 + 7 * ch) % 2 == 0) 1.0 else -1.1 }

    fun silence(rate: Int = 44100) = make("silence", rate, 2, rate / 2) { _, _, _ -> 0.0 }

    fun short(length: Int, channels: Int = 2) = make("short$length", 44100, channels, length) { _, _, t -> 0.5 * tone(1000.0, t) }
}
