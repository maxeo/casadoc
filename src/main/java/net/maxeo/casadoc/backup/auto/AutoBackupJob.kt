package net.maxeo.casadoc.backup.auto

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.files.SavePlace

/**
 * Sveglia CasaDoc quando tocca a una copia automatica. Un lavoro normale, che col telefono in carica ha almeno dieci minuti: dal secondo piano
 * Android 12 non lascia avviare un servizio in primo piano, e un lavoro «chiesto da chi usa il telefono» si può avviare solo con l'app
 * davanti. A chi non bastano c'è «Fai adesso», col servizio.
 */
class AutoBackupJob : JobService() {
    class Run(val done: () -> Unit)

    private var run: Run? = null
    private var started = 0L

    override fun onStartJob(params: JobParameters): Boolean {
        started = SystemClock.elapsedRealtime()
        val own = Run {
            run = null
            jobFinished(params, false)
        }
        run = own
        (application as CasadocApp).autoBackups.begin(own)
        return run != null
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (run == null) return false
        run = null
        val late = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.stopReason == JobParameters.STOP_REASON_TIMEOUT else SystemClock.elapsedRealtime() - started > FULL_TIME
        (application as CasadocApp).autoBackups.end(late)
        // il prossimo lo mette in programma chi stava lavorando, appena si è fermato; questo vale se intanto l'app muore
        return true
    }

    companion object {
        private const val ID = 72
        private const val FULL_TIME = 9 * 60_000L

        /** Mette in programma la prossima copia, o la toglie. Senza [replace] quella già in programma resta. */
        fun schedule(context: Context, state: AutoState, replace: Boolean = true) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val now = System.currentTimeMillis()
            val next = state.next(now) ?: return jobs.cancel(ID)
            if (!replace && jobs.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, AutoBackupJob::class.java)).setMinimumLatency(maxOf(0, next - now)).setRequiresCharging(true).setRequiresBatteryNotLow(true)
                // se no spegnendo il telefono le copie finirebbero lì, senza dirlo
                .setPersisted(true)
            if (state.place is SavePlace.Remote) job.setRequiredNetworkType(if (state.metered) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED)
            try {
                jobs.schedule(job.build())
            } catch (e: RuntimeException) {
                // si ritenta al prossimo avvio
                AppLog.warning("CasadocBackup", LogEvent.BACKUP, e)
            }
        }
    }
}
