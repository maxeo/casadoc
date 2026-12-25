package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeParseException

/** Un errore del servizio già letto: [code] HTTP, [reason] il codice nel corpo. */
class ApiError(val code: Int, val reason: String)

/**
 * Le richieste col permesso: token rinnovato se serve, attese quando il servizio è occupato, errori tradotti da [problem]. [reason] trova il
 * codice d'errore nel corpo, [busy] dice quali vogliono solo un'attesa.
 */
class Api(
    private val session: OAuthSession,
    private val reason: (String) -> String,
    private val busy: (ApiError) -> Boolean,
    private val problem: (ApiError) -> RemoteProblem,
) {
    /** La risposta buona; con [accept] anche altri codici. Chi la riceve la chiude. */
    fun send(r: Request, accept: Set<Int> = emptySet(), authorized: Boolean = true): Response {
        var renewed = false
        var token = if (authorized) session.token() else null
        var n = 0
        while (true) {
            val answer = try {
                Http.send(if (token == null) r else r.with("Authorization", "Bearer $token"))
            } catch (e: RemoteException) {
                // leggere due volte non fa danni, scrivere sì: lì decide chi chiama
                if (e.problem != RemoteProblem.OFFLINE || !r.again) throw e
                Retry.hold(Retry.delay(n++)?.takeIf { n < 3 } ?: throw e)
                continue
            }
            if (answer.ok || answer.code in accept) return answer
            val after = answer.header("Retry-After")
            val error = ApiError(answer.code, safeCode(reason(answer.text())))
            // il permesso c'era ma non per questo: rinnovarlo non cambia niente
            if (error.code == 401 && "missing_scope" in error.reason) throw fail(error, false)
            if (error.code == 401 && token != null && !renewed) {
                renewed = true
                token = session.token(bad = token)
                continue
            }
            val waiting = error.code == 429 || error.code in 500..504 && r.again || busy(error)
            val seconds = if (waiting) Retry.delay(n++, after) else null
            if (seconds == null) throw fail(error, waiting)
            Retry.hold(seconds)
        }
    }

    /** L'eccezione per una risposta che chi chiama aveva accettato e poi letto da sé. */
    fun failure(code: Int, body: String): RemoteException = fail(ApiError(code, safeCode(reason(body))), waited = false)

    private fun fail(e: ApiError, waited: Boolean) = RemoteException(
        when {
            waited || e.code == 429 || e.code >= 500 && e.code != 507 -> RemoteProblem.BUSY
            e.code == 401 -> RemoteProblem.AUTH
            else -> problem(e)
        },
        "risposta ${e.code} ${e.reason}",
    )

    fun json(r: Request): JsonObject = send(r).json()

    companion object {
        fun body(method: String, url: String, o: JsonObject, headers: Map<String, String> = emptyMap(), again: Boolean = false) =
            Request(method, url, headers + ("Content-Type" to "application/json; charset=UTF-8"), Json.compact(o).toByteArray(), again)

        fun time(v: JsonValue?): Long? = try {
            v.text?.let { Instant.parse(it).toEpochMilli() }
        } catch (_: DateTimeParseException) {
            null
        }

        /** Un numero, anche scritto come testo: Google fa così con quelli grandi. */
        fun long(v: JsonValue?): Long? = when (v) {
            is JsonNumber -> v.double.toLong()
            is JsonText -> v.value.toLongOrNull()
            else -> null
        }

        fun objects(v: JsonValue?): List<JsonObject> = (v as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()

        /** Un nome che nessuno dei servizi, né il telefono, prenderebbe per un percorso. */
        fun requireName(name: String) {
            if (name.isBlank() || name == "." || name == ".." || name.any { it == '/' || it < ' ' }) throw RemoteException(RemoteProblem.UNSUPPORTED, "nome non ammesso")
        }

        /** Un contenuto da [from] in poi, da un servizio che lo dà solo intero. */
        fun skip(s: InputStream, from: Long): InputStream {
            var left = from
            val buffer = ByteArray(16384)
            while (left > 0) {
                val n = s.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) break
                left -= n
            }
            return s
        }
    }
}
