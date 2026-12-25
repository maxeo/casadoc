package net.maxeo.casadoc.files.index

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import net.maxeo.casadoc.CasadocApp

/** Legge le immagini col telefono in carica, anche ad app chiusa: quando farlo, e per quanto, lo decide Android. */
class IndexJob : JobService() {
    class Run(val done: (more: Boolean) -> Unit)

    private var run: Run? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val indexer = (application as CasadocApp).indexer
        if (!indexer.on || !indexer.photos) return false
        run = Run { more -> jobFinished(params, more) }.also(indexer::begin)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        run?.let { (application as CasadocApp).indexer.end(it) }
        return true
    }

    companion object {
        private const val ID = 1

        /** Mette in programma il lavoro, o lo toglie. */
        fun schedule(context: Context, wanted: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!wanted) return scheduler.cancel(ID)
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, IndexJob::class.java)).setRequiresCharging(true).setBackoffCriteria(15 * 60_000L, JobInfo.BACKOFF_POLICY_LINEAR).build())
        }
    }
}
