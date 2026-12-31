package net.maxeo.casadoc.updates

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp

/** Sveglia CasaDoc una volta al giorno, con la rete, per sapere se c'è una versione nuova ([Updates]). */
class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as CasadocApp
        work = app.scope.launch {
            try {
                app.updates.check()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    // si riprova domani
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        private const val ID = 74
        private const val HOUR = 3_600_000L

        /** Mette in programma il controllo, o lo toglie. Quello già in programma resta. */
        fun schedule(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) return jobs.cancel(ID)
            if (jobs.getPendingJob(ID) != null) return
            try {
                jobs.schedule(JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java)).setPeriodic(24 * HOUR, 6 * HOUR)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
            } catch (_: RuntimeException) {
                // si ritenta al prossimo avvio
            }
        }
    }
}
