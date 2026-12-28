package net.maxeo.casadoc.studio

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.exchange.ProjectExport
import net.maxeo.casadoc.video.heard
import net.maxeo.casadoc.video.soundBytes
import java.io.File
import java.io.FileOutputStream

/**
 * Quello che si sa di [choice] prima di farla: quanto pesa, com'è il video ([plan]), a che misura si riduce ([shrunk]) o che cosa passa del progetto
 * ([exchange]); [heard] se il montaggio si sente.
 */
class SaveEstimate(val choice: SaveChoice, val heard: Boolean, val bytes: Long, val plan: ExportPlan?, val exchange: ProjectExport?, val shrunk: Pair<Int, Int>? = null) {
    /** Falso se nessuno dei video si riesce a leggere. */
    val possible get() = choice.format.group != SaveGroup.VIDEO || plan != null

    companion object {
        /** Bloccante: legge com'è fatto ogni file. */
        fun of(context: Context, project: VideoProject, choice: SaveChoice, sources: Sources): SaveEstimate {
            val format = choice.format
            val heard = project.heard(sources::audio)
            val plan = if (format.group == SaveGroup.VIDEO) ExportPlan.of(project, sources::info, choice.light, format, abilities.codec(choice)) else null
            val exchange = format.exchange?.let { ProjectExport.prepare(project, it, project.name.ifBlank { "Video" }, ExchangeMedia(context, sources)::info) }
            val bytes = plan?.bytes ?: exchange?.bytes ?: if (format.group == SaveGroup.SOUND) soundBytes(format, project.length) else project.files.sumOf { it.length() }
            return SaveEstimate(choice, heard, bytes, plan, exchange, plan?.let { shrunk(it, abilities.codec(choice)) })
        }

        /** Il progetto per un altro programma, coi suoi file: uno ZIP accanto ai video fatti. Bloccante; annullando non resta niente. */
        fun writeProject(context: Context, project: VideoProject, format: SaveFormat, progress: Progress,
            folder: File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc")): File {
            if (project.files.any { !it.isFile }) throw FileProblem(UiText(R.string.studio_missing_export))
            progress.step(0, 0, project.name)
            val export = checkNotNull(of(context, project, SaveChoice(format), Sources(context)).exchange)
            val total = export.media.sumOf { it.bytes }
            val volume = if (folder.path.startsWith(context.filesDir.path)) context.filesDir else Environment.getExternalStorageDirectory()
            val made = NewPlace.Phone(folder, volume).create(export.zipName, export.bytes) { target ->
                FileOutputStream(target).use { out ->
                    export.writeTo(out) { progress.step(it, total, project.name) }
                    out.fd.sync()
                }
            }
            MediaScannerConnection.scanFile(context, arrayOf(made.path), null, null)
            return made
        }
    }
}
