package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.flattened
import net.maxeo.casadoc.video.visible
import java.io.File

/** Un fotogramma vicino all'inizio, come si vede nel montaggio: è l'immagine di un Video CasaDoc. */
object MontageCover {
    private const val SIDE = 1280
    private const val AT = 500_000L

    fun write(sources: Sources, project: VideoProject, target: File) {
        val shown = project.visible()
        // sotto un pezzo di B che manca si vede A
        val clip = shown.copy(overlays = shown.overlays.filter { it.file.isFile }).flattened().first { it.clip.file.isFile }.clip
        val plan = checkNotNull(ExportPlan.of(project, sources::info, light = true))
        val scale = minOf(1f, SIDE.toFloat() / maxOf(plan.width, plan.height))
        val w = (plan.width * scale).toInt().coerceAtLeast(2)
        val h = (plan.height * scale).toInt().coerceAtLeast(2)
        val at = clip.start + minOf(AT, clip.length / 2)
        val second = clip.second
        val own = second?.effects
        fun tinted(file: File, time: Long): Bitmap? {
            val b = Sources.frame(file, time, w, h) ?: return null
            val effects = if (own != null && file == second.file) own else clip.effects
            val kind = effects.firstOrNull { at in it.start until it.end }?.kind ?: return b
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(EffectColors.matrix(kind)) })
            return out
        }
        val out = checkNotNull(PairStill(w, h, ::tinted, sources::aspect, sources::length, project.hiddenFirst).of(clip, at))
        target.outputStream().use { check(out.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
    }
}
