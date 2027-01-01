package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.at
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.flattened
import net.maxeo.casadoc.video.visible
import java.io.File
import java.io.IOException

/** Un fotogramma del montaggio composto senza farlo suonare: quello vicino all'inizio è l'immagine di un Video CasaDoc. */
object MontageCover {
    private const val SIDE = 1280
    private const val AT = 500_000L

    fun write(sources: Sources, project: VideoProject, target: File) = target.outputStream().use { check(picture(sources, project, null, SIDE).compress(Bitmap.CompressFormat.JPEG, 85, it)) }

    /**
     * Quello che si vede all'istante [at], col lato lungo al più di [side], coi testi e le dissolvenze dei due capi; dentro un passaggio si vede il pezzo che c'è, senza
     * l'altro. Lancia se lì manca il file. Senza [at] è il primo fotogramma buono, e senza testi. Bloccante.
     */
    fun picture(sources: Sources, project: VideoProject, at: Long?, side: Int): Bitmap {
        val shown = project.visible()
        // sotto un pezzo che manca si vede quello che c'è
        val whole = shown.copy(overlays = shown.overlays.filter { it.file.isFile })
        val flat = whole.flattened()
        var passed = 0L
        val first = if (at == null) flat.indexOfFirst { it.clip.file.isFile } else flat.indexOfFirst { f -> at < passed + f.clip.length || (f === flat.last()).also { if (!it) passed += f.clip.length } }
        if (at != null && !flat[first].clip.file.isFile) throw IOException("manca il file")
        // con più pezzi uno sull'altro, o su un'inquadratura, si compone uno strato per volta
        val pair = whole.clips[flat[first].index].second
        val apart = flat[first].overs.isNotEmpty() && (flat[first].overs.size > 1 || pair != null || flat[first].clip.framing != null || flat[first].clip.second == null)
        val clip = flat[first].clip.let { if (apart) it.copy(second = pair) else it }
        val plan = checkNotNull(ExportPlan.of(project, sources::info, light = true))
        val scale = minOf(1f, side.toFloat() / maxOf(plan.width, plan.height))
        val w = (plan.width * scale).toInt().coerceAtLeast(2)
        val h = (plan.height * scale).toInt().coerceAtLeast(2)
        val time = clip.fileAt(if (at == null) minOf(AT, clip.length / 2) else (at - passed).coerceIn(0, maxOf(0, clip.length - 1)))
        val on = clip.effects.at(time)
        val still = PairStill(w, h, { f, t, pose -> Sources.frame(f, t, w, h, pose) }, sources::aspect, sources::length, project.hiddenFirst, project.fill)
        val picture = checkNotNull(still.of(clip, time, on))
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // con gli altri effetti il fotogramma li ha già tutti
        Canvas(out).drawBitmap(picture, 0f, 0f, Paint().apply { if (on.isNotEmpty() && !ClipLooks.baked(clip, on)) colorFilter = ColorMatrixColorFilter(colorMatrix(on)) })
        if (apart) {
            val now = flat.take(first).sumOf { it.clip.length } + clip.elapsedAt(time)
            var done = out
            for (o in flat[first].overs) if (now in o.at until o.until)
                done = still.above(done, o, o.fileAt(now - o.at), if (clip.framing == null && !project.fill && Tracks.restsOnFirst(whole, o)) clip.pose.aspect(sources.aspect(clip.file)) else null) ?: done
            Canvas(out).drawBitmap(done.copy(Bitmap.Config.ARGB_8888, false), 0f, 0f, null)
        }
        if (at == null) return out
        val canvas = Canvas(out)
        for (t in whole.titles) if (at >= t.start && at < t.end) TitleArt.draw(t, w, h).let { canvas.drawBitmap(it, t.x * w - it.width / 2f, t.y * h - it.height / 2f, null) }
        val (head, tail) = Fades.fit(project.length, project.fadeIn, project.fadeOut)
        canvas.drawColor(Color.argb(((1 - Fades.level(at, project.length, head, tail)) * 255).toInt().coerceIn(0, 255), 0, 0, 0))
        return out
    }
}
