package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import net.maxeo.casadoc.photoedit.AutoLight
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.at
import java.io.File

/** Quello che «Migliora» guarda di un pezzo: la foto, o alcuni fotogrammi sparsi, coi colori che hanno già. */
internal object AutoFrames {
    private const val FRAMES = 5

    /** Del pezzo da [start] a [end] di [file]; [still] se è una foto. Bloccante. */
    fun tones(file: File, still: Boolean, start: Long, end: Long, effects: List<Effect>): AutoLight.Tones {
        val tones = AutoLight.Tones()
        fun see(b: Bitmap, time: Long) {
            val pixels = IntArray(b.width * b.height)
            b.getPixels(pixels, 0, b.width, 0, 0, b.width, b.height)
            b.recycle()
            effects.at(time).firstOrNull { it.kind == EffectKind.GRADE }?.let { graded(pixels, it) }
            tones.add(pixels)
        }
        if (still) see(photo(file), start)
        else MediaMetadataRetriever().run {
            try {
                setDataSource(file.path)
                for (i in 0 until FRAMES) {
                    val time = start + (end - start) * (2 * i + 1) / (2 * FRAMES)
                    getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST, AutoLight.SIDE, AutoLight.SIDE)?.let { see(it, time) }
                }
            } finally {
                release()
            }
        }
        check(tones.count > 0) { "nessun fotogramma" }
        return tones
    }

    private fun photo(file: File) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetSampleSize((maxOf(info.size.width, info.size.height) / AutoLight.SIDE).coerceAtLeast(1))
    }

    private fun graded(pixels: IntArray, effect: Effect) {
        val apply = Grade.chain(effect.grade)
        val v = FloatArray(3)
        for ((i, p) in pixels.withIndex()) {
            for (c in 0..2) v[c] = (p shr 16 - c * 8 and 255) / 255f
            apply(v)
            pixels[i] = (p and -0x1000000) or ((v[0] * 255 + .5f).toInt() shl 16) or ((v[1] * 255 + .5f).toInt() shl 8) or (v[2] * 255 + .5f).toInt()
        }
    }
}
