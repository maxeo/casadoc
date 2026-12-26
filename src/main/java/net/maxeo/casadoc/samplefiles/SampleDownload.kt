package net.maxeo.casadoc.samplefiles

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.oauth.Http
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.files.Progress
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest

/** Perché gli esempi non sono arrivati: senza rete si riprova, il resto si dice e basta. */
enum class SampleProblem { OFFLINE, BROKEN, MISMATCH }

class SampleException(val problem: SampleProblem, message: String) : IOException(message)

/**
 * Scarica un [SamplePack] in un file. Solo https e solo da GitHub, anche dopo i rinvii; mai più byte di quelli attesi; misura e impronta
 * devono tornare. Non si manda niente che dica chi scarica o con che telefono: l'unica intestazione è il nome dell'app.
 */
class SampleDownload(private val send: (Request) -> Response = Http::send) {
    /** Scrive il pacchetto in [target]; se qualcosa va storto o si annulla, [target] non c'è. */
    fun fetch(pack: SamplePack, target: File, progress: Progress) {
        try {
            progress.interruptible { read(pack, target, progress) }
        } catch (e: Throwable) {
            target.delete()
            throw when (e) {
                is SampleException, is java.util.concurrent.CancellationException -> e
                is RemoteException -> SampleException(if (e.problem == RemoteProblem.OFFLINE) SampleProblem.OFFLINE else SampleProblem.BROKEN, e.message.orEmpty())
                is IOException -> SampleException(SampleProblem.OFFLINE, e.javaClass.simpleName)
                else -> e
            }
        }
    }

    private fun read(pack: SamplePack, target: File, progress: Progress) {
        var url = pack.url
        repeat(MAX_HOPS + 1) {
            if (!allowed(url)) throw SampleException(SampleProblem.BROKEN, "indirizzo non ammesso")
            val response = send(Request("GET", url, HEADERS))
            if (response.code in 300..399) {
                val next = response.header("Location")
                response.close()
                url = next?.let { runCatching { URI(url).resolve(it.trim()).toString() }.getOrNull() } ?: throw SampleException(SampleProblem.BROKEN, "rinvio senza indirizzo")
                return@repeat
            }
            if (!response.ok) {
                response.close()
                throw SampleException(SampleProblem.BROKEN, "risposta ${response.code}")
            }
            copy(response, pack, target, progress)
            return
        }
        throw SampleException(SampleProblem.BROKEN, "troppi rinvii")
    }

    private fun copy(response: Response, pack: SamplePack, target: File, progress: Progress) {
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        response.body().use { input ->
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    // uno in più di quelli attesi basta per sapere che non è il pacchetto giusto
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), pack.size + 1 - done).toInt().coerceAtLeast(1))
                    if (n < 0) break
                    done += n
                    if (done > pack.size) throw SampleException(SampleProblem.MISMATCH, "più lungo del previsto")
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                    progress.step(done, pack.size, HOST)
                }
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (done != pack.size || hash != pack.sha256) throw SampleException(SampleProblem.MISMATCH, "misura o impronta diverse")
    }

    companion object {
        private const val MAX_HOPS = 5
        private const val HOST = "GitHub"

        // senza, Android manderebbe il modello del telefono e la versione del sistema
        private val HEADERS = mapOf("User-Agent" to "CasaDoc", "Accept" to "application/octet-stream")

        /** https verso github.com o un suo *.githubusercontent.com, senza porte né credenziali. */
        fun allowed(url: String): Boolean {
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            return uri.scheme.equals("https", ignoreCase = true) && uri.port == -1 && uri.rawUserInfo == null &&
                (host == "github.com" || host.endsWith(".githubusercontent.com"))
        }
    }
}
