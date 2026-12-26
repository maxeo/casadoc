package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.textured
import java.io.File

/** Un fotogramma vicino all'inizio, come si vede nel montaggio: è l'immagine di un Video CasaDoc. */
object MontageCover {
    private const val SIDE = 1280
    private const val AT = 500_000L

    fun write(sources: Sources, project: VideoProject, target: File) {
        val clip = project.clips.first { it.file.isFile }
        val plan = checkNotNull(ExportPlan.of(project, sources::info, light = true))
        val scale = minOf(1f, SIDE.toFloat() / maxOf(plan.width, plan.height))
        val w = (plan.width * scale).toInt().coerceAtLeast(2)
        val h = (plan.height * scale).toInt().coerceAtLeast(2)
        val at = clip.start + minOf(AT, clip.length / 2)
        val on = clip.effects.at(at)
        val picture = checkNotNull(PairStill(w, h, { f, t -> Sources.frame(f, t, w, h) }, sources::aspect, sources::length).of(clip, at, on))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // con gli altri effetti il fotogramma li ha già tutti
        Canvas(out).drawBitmap(picture, 0f, 0f, Paint().apply { if (on.isNotEmpty() && !on.textured) colorFilter = ColorMatrixColorFilter(colorMatrix(on)) })
        target.outputStream().use { check(out.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
    }
}
