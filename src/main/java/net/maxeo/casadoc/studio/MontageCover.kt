package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.flattened
import net.maxeo.casadoc.video.visible
import java.io.File

/** Un fotogramma vicino all'inizio, come si vede nel montaggio: è l'immagine di un Video CasaDoc. */
object MontageCover {
    private const val SIDE = 1280
    private const val AT = 500_000L

    fun write(sources: Sources, project: VideoProject, target: File) {
        val shown = project.visible()
        // sotto un pezzo che manca si vede quello che c'è
        val whole = shown.copy(overlays = shown.overlays.filter { it.file.isFile })
        val flat = whole.flattened()
        val first = flat.indexOfFirst { it.clip.file.isFile }
        // con più pezzi uno sull'altro, o su un'inquadratura, si compone uno strato per volta
        val pair = whole.clips[flat[first].index].second
        val apart = flat[first].overs.isNotEmpty() && (flat[first].overs.size > 1 || pair != null || flat[first].clip.framing != null || flat[first].clip.second == null)
        val clip = flat[first].clip.let { if (apart) it.copy(second = pair) else it }
        val plan = checkNotNull(ExportPlan.of(project, sources::info, light = true))
        val scale = minOf(1f, SIDE.toFloat() / maxOf(plan.width, plan.height))
        val w = (plan.width * scale).toInt().coerceAtLeast(2)
        val h = (plan.height * scale).toInt().coerceAtLeast(2)
        val at = clip.fileAt(minOf(AT, clip.length / 2))
        val on = clip.effects.at(at)
        val still = PairStill(w, h, { f, t, pose -> Sources.frame(f, t, w, h, pose) }, sources::aspect, sources::length, project.hiddenFirst, project.fill)
        val picture = checkNotNull(still.of(clip, at, on))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // con gli altri effetti il fotogramma li ha già tutti
        Canvas(out).drawBitmap(picture, 0f, 0f, Paint().apply { if (on.isNotEmpty() && !ClipLooks.baked(clip, on)) colorFilter = ColorMatrixColorFilter(colorMatrix(on)) })
        if (apart) {
            val now = flat.take(first).sumOf { it.clip.length } + clip.elapsedAt(at)
            var done = out
            for (o in flat[first].overs) if (now in o.at until o.until)
                done = still.above(done, o, o.fileAt(now - o.at), if (clip.framing == null && !project.fill && Tracks.restsOnFirst(whole, o)) clip.pose.aspect(sources.aspect(clip.file)) else null) ?: done
            Canvas(out).drawBitmap(done.copy(Bitmap.Config.ARGB_8888, false), 0f, 0f, null)
        }
        target.outputStream().use { check(out.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
    }
}
