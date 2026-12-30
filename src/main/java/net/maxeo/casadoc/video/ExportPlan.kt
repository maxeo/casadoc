package net.maxeo.casadoc.video

import net.maxeo.casadoc.convert.media.GifMaker
import java.io.File

/** Quello che serve sapere di un file per l'esportazione; [codec] è il tipo della sua traccia video. */
data class SourceInfo(val width: Int, val height: Int, val rotation: Int, val bitrate: Long, val hdr: Boolean, val audio: Boolean, val codec: String = VideoCodec.H264.mime) {
    /** Larghezza e altezza come si vedono, con la rotazione. */
    val shown get() = if (rotation % 180 != 0) height to width else width to height
}

/** Come esportare il montaggio. */
data class ExportPlan(val width: Int, val height: Int, val bitrate: Long, val bytes: Long, val plainCut: Boolean, val losesHdr: Boolean) {
    companion object {
        /** Un video «più leggero» non supera questo lato corto. */
        const val LIGHT_SHORT_SIDE = 1080

        /** Una foto come primo pezzo non chiede un video più grande del 4K: i telefoni non lo sanno comprimere. */
        internal const val PHOTO_SHORT_SIDE = 2160
        internal const val PHOTO_LONG_SIDE = 3840

        private const val AUDIO_BITRATE = 128_000L

        /** Quanti byte prende in una GIF ogni punto di ogni fotogramma: fra 0,07 e 0,27 nei video provati, e si promette il caso peggiore. */
        private const val GIF_BYTES = 0.3

        /**
         * La misura è quella del primo pezzo, con la sua rotazione; gli altri si adattano. [light] scende al massimo a 1080p e a circa metà peso.
         * Le foto e i file che non si leggono contano come il primo pezzo. [format] è uno dei video, compresso con [codec].
         */
        fun of(p: VideoProject, info: (File) -> SourceInfo?, light: Boolean, format: SaveFormat = SaveFormat.MP4, codec: VideoCodec = VideoCodec.H264): ExportPlan? {
            val first = p.clips.firstOrNull() ?: return null
            val (model, main) = info(first.file)?.let { first to it } ?: p.clips.firstNotNullOfOrNull { c -> info(c.file)?.let { c to it } } ?: return null
            var (w, h) = main.shown.let { if (model.pose.sideways) it.second to it.first else it }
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
            p.shape?.let { shape ->
                // il lato corto resta quello di adesso, l'altro lo dà la forma, fino al 4K
                val side = minOf(w, h).toLong()
                val (sw, sh) = shape.w.toLong() to shape.h.toLong()
                var newW = even(side * sw / minOf(sw, sh))
                var newH = even(side * sh / minOf(sw, sh))
                val most4k = maxOf(newW, newH)
                if (most4k > PHOTO_LONG_SIDE) {
                    newW = even(newW.toLong() * PHOTO_LONG_SIDE / most4k)
                    newH = even(newH.toLong() * PHOTO_LONG_SIDE / most4k)
                }
                w = newW
                h = newH
            }
            if (format == SaveFormat.GIF) {
                val scale = minOf(1.0, SaveFormat.GIF_SIDE.toDouble() / maxOf(w, h))
                w = even((w * scale).toLong())
                h = even((h * scale).toLong())
            }
            val area = w.toLong() * h
            val mainArea = main.shown.let { it.first.toLong() * it.second }
            // copiare vuol dire tenere il codec che c'è: si può solo se è quello scelto
            val plain = !light && format != SaveFormat.GIF && plainCut(p) && main.codec == codec.mime && (format != SaveFormat.MKV || main.rotation == 0)
            /** Un codec che pesa meno risparmia solo sui video che non lo hanno già. */
            fun share(s: SourceInfo) = if (plain || VideoCodec.lean(s.codec)) 1.0 else codec.share
            var bits = 0L
            for (c in p.clips) {
                val s = (if (c.still) null else info(c.file)) ?: main
                // un file più grande o più piccolo del risultato cambia peso con la superficie
                val sArea = s.shown.let { it.first.toLong() * it.second }.coerceAtLeast(1)
                val rate = (s.bitrate * (area.toDouble() / sArea).coerceIn(0.25, 4.0)).toLong()
                bits += (rate * share(s) * (if (light) 0.5 else 1.0)).toLong() * c.length / 1_000_000 + AUDIO_BITRATE * c.length / 1_000_000
            }
            val bitrate = (main.bitrate * (area.toDouble() / mainArea.coerceAtLeast(1)) * share(main) * (if (light) 0.5 else 1.0)).toLong().coerceAtLeast(if (format == SaveFormat.GIF) 2_000_000 else 300_000)
            val hdr = p.clips.any { !it.still && info(it.file)?.hdr == true }
            val bytes = if (format == SaveFormat.GIF) (area * GIF_BYTES * GifMaker.PER_SECOND * p.length / 1_000_000).toLong() else bits / 8
            return ExportPlan(w, h, bitrate, bytes, plain, hdr && !plain)
        }

        /** Solo un tratto di un file, senza nient'altro: si può copiare senza ricomprimere. */
        fun plainCut(p: VideoProject): Boolean {
            val c = p.clips.singleOrNull() ?: return false
            return !c.still && c.made == null && c.zones.isEmpty() && c.patches.isEmpty() && c.keep == null && c.second == null && c.framing == null && !c.pose.changes && c.speed == 1f && p.shape == null && !p.fill && p.fadeIn == 0L && p.fadeOut == 0L && c.effects.isEmpty() && c.sound == ClipSound() && p.titles.isEmpty() && p.sounds.isEmpty() &&
                p.overlays.isEmpty() && !p.hiddenFirst && !p.mutedFirst
        }

        private fun even(n: Long) = ((n + 1) / 2 * 2).toInt()
    }
}
