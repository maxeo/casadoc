package net.maxeo.casadoc.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/**
 * Per il widget «Cartella» con una cartella del telefono, in cui i file li mettono le altre app: Android sveglia Casadoc quando cambia
 * il suo indice dei file. Niente giri a tempo, e senza un widget così non c'è niente da aspettare.
 */
class FolderWatch : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as CasadocApp
        app.scope.launch {
            app.widgets.update(WidgetKind.FOLDER, WidgetKind.SPACE)
            // vale per una volta: rimetterlo, al posto di jobFinished, tiene anche quello che è cambiato mentre si leggeva
            if (app.widgets.watching()) set(app, true, again = true) else jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val JOB = 71
        private const val CALM = 5_000L
        private const val LATEST = 60_000L

        fun set(context: Context, on: Boolean, again: Boolean = false) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) return jobs.cancel(JOB)
            if (!again && jobs.getPendingJob(JOB) != null) return
            try {
                // tante modifiche di fila contano una volta
                jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, FolderWatch::class.java))
                    .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .setTriggerContentUpdateDelay(CALM).setTriggerContentMaxDelay(LATEST).build())
            } catch (e: RuntimeException) {
                // resta l'aggiornamento uscendo dall'app
                AppLog.warning("CasadocWidgets", LogEvent.FOLDER_WATCH, e)
            }
        }
    }
}
