package net.maxeo.casadoc.files

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException

/**
 * I file su cui un lavoro in sottofondo si è arreso, ricordati in [folder] anche dopo la chiusura dell'app: si riprovano quando cambiano (la
 * chiave è un'altra) o quando cambia [version]. Un lavoro si segna prima di cominciare: se l'app cade a metà per [TRIES] volte è come fallito.
 */
class Unfinished(private val folder: File, private val version: String) {
    /** Se di [key] non vale la pena riprovare. */
    fun gaveUp(key: String) = tries(key) >= TRIES

    /** Segna che si comincia; falso se ci si è già arresi. */
    fun begin(key: String): Boolean {
        val before = tries(key)
        if (before < TRIES) write(key, before + 1)
        return before < TRIES
    }

    /** Finito, bene o male: con [failed] non si riprova. */
    fun end(key: String, failed: Boolean) {
        if (failed) write(key, TRIES) else File(folder, key + MARK).delete()
    }

    private fun tries(key: String): Int = try {
        File(folder, key + MARK).takeIf { it.length() in 1..200 }?.readText()?.split('\n')?.takeIf { it[0] == version }?.getOrNull(1)?.toIntOrNull() ?: 0
    } catch (e: IOException) {
        0
    }

    private fun write(key: String, tries: Int) = try {
        folder.mkdirs()
        File(folder, key + MARK).writeText("$version\n$tries")
    } catch (e: IOException) {
        // disco pieno: la prossima volta si riprova
    }

    companion object {
        /** L'app si chiude anche per altri motivi: una volta sola non basta a dare la colpa al file. */
        const val TRIES = 3
        const val MARK = ".tried"

        private val apart = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Aspetta [work] al massimo [millis]: i lettori di Android non si possono interrompere, ma chi viene dopo non deve aspettarli. Se il
         * tempo finisce lancia [IOException]. Chi annulla aspetta la fine, così i lavori in corso non si ammucchiano.
         */
        suspend fun <T> within(millis: Long, work: suspend () -> T): T = withContext(NonCancellable) {
            val job = apart.async { work() }
            try {
                withTimeout(millis) { job.await() }
            } catch (e: TimeoutCancellationException) {
                job.cancel()
                throw IOException("tempo finito")
            }
        }
    }
}
