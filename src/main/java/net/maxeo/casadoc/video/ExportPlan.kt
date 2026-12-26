package net.maxeo.casadoc.video

import java.io.File

/** Quello che serve sapere di un file per l'esportazione. */
data class SourceInfo(val width: Int, val height: Int, val rotation: Int, val bitrate: Long, val hdr: Boolean, val audio: Boolean) {
    /** Larghezza e altezza come si vedono, con la rotazione. */
    val shown get() = if (rotation % 180 != 0) height to width else width to height
}

/** Come esportare il montaggio. */
data class ExportPlan(val width: Int, val height: Int, val bitrate: Long, val bytes: Long, val plainCut: Boolean, val losesHdr: Boolean) {
    companion object {
        /** Un video «più leggero» non supera questo lato corto. */
        const val LIGHT_SHORT_SIDE = 1080

        /** Una foto come primo pezzo non chiede un video più grande del 4K: i telefoni non lo sanno comprimere. */
        private const val PHOTO_SHORT_SIDE = 2160
        private const val PHOTO_LONG_SIDE = 3840

        private const val AUDIO_BITRATE = 128_000L

        /**
         * La misura è quella del primo pezzo, con la sua rotazione; gli altri si adattano. [light] scende al massimo a 1080p e a circa metà peso.
         * Le foto e i file che non si leggono contano come il primo pezzo.
         */
        fun of(p: VideoProject, info: (File) -> SourceInfo?, light: Boolean): ExportPlan? {
            val first = p.clips.firstOrNull() ?: return null
            val main = info(first.file) ?: p.clips.firstNotNullOfOrNull { info(it.file) } ?: return null
            var (w, h) = main.shown
            val short = minOf(w, h)
            val most = if (light) LIGHT_SHORT_SIDE else if (first.still) PHOTO_SHORT_SIDE else short
            if (short > most) {
                w = even(w.toLong() * most / short)
                h = even(h.toLong() * most / short)
            }
            // una foto panoramica starebbe nel lato corto ma non in quello lungo
            val long = maxOf(w, h)
            if (first.still && long > PHOTO_LONG_SIDE) {
                w = even(w.toLong() * PHOTO_LONG_SIDE / long)
                h = even(h.toLong() * PHOTO_LONG_SIDE / long)
            }
            val area = w.toLong() * h
            val mainArea = main.shown.let { it.first.toLong() * it.second }
            val plain = plainCut(p)
            var bits = 0L
            for (c in p.clips) {
                val s = (if (c.still) null else info(c.file)) ?: main
                // un file più grande o più piccolo del risultato cambia peso con la superficie
                val sArea = s.shown.let { it.first.toLong() * it.second }.coerceAtLeast(1)
                val rate = (s.bitrate * (area.toDouble() / sArea).coerceIn(0.25, 4.0)).toLong()
                bits += (rate * (if (light) 0.5 else 1.0)).toLong() * c.length / 1_000_000 + AUDIO_BITRATE * c.length / 1_000_000
            }
            val bitrate = (main.bitrate * (area.toDouble() / mainArea.coerceAtLeast(1)) * (if (light) 0.5 else 1.0)).toLong().coerceAtLeast(300_000)
            val hdr = p.clips.any { !it.still && info(it.file)?.hdr == true }
            return ExportPlan(w, h, bitrate, bits / 8, plain && !light, hdr && !(plain && !light))
        }

        /** Solo un tratto di un file, senza nient'altro: si può copiare senza ricomprimere. */
        fun plainCut(p: VideoProject): Boolean {
            val c = p.clips.singleOrNull() ?: return false
            return !c.still && c.second == null && c.framing == null && c.effects.isEmpty() && c.sound == ClipSound() && p.titles.isEmpty() && p.sounds.isEmpty() &&
                p.overlays.isEmpty() && !p.hiddenFirst && !p.mutedFirst
        }

        private fun even(n: Long) = ((n + 1) / 2 * 2).toInt()
    }
}
