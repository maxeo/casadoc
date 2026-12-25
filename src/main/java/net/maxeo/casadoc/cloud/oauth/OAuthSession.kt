package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.text
import java.util.concurrent.locks.ReentrantLock

/** Quello che dà un servizio: [access] vale un'ora o poco più, [refresh] ne chiede altri ed è quello da conservare. */
class Tokens(val access: String, val refresh: String?, val seconds: Long, val scope: String?)

/**
 * Il permesso di un collegamento. In [refresh] c'è il RemoteField.TOKEN conservato; [onToken] riceve quello nuovo quando il servizio lo
 * cambia (Microsoft, a ogni rinnovo). Più thread insieme aspettano un rinnovo solo.
 */
class OAuthSession(private val service: OAuthService, private var refresh: String, private val onToken: (String) -> Unit) {
    private val lock = ReentrantLock()
    private var access: String? = null
    private var until = 0L
    private var refused = false

    /** I permessi dati davvero, dal primo token in poi. */
    @Volatile var scope: String? = null
        private set

    /** Un token buono. [bad] è quello che il servizio ha appena rifiutato: se intanto un altro thread lo ha già cambiato, non si rinnova. */
    fun token(bad: String? = null): String {
        guarded { lock.lockInterruptibly() }
        try {
            access?.takeIf { it != bad && System.nanoTime() < until }?.let { return it }
            // revocato: chiederlo ancora a ogni file sarebbe inutile
            if (refused) throw RemoteException(RemoteProblem.AUTH, "permesso revocato o scaduto")
            val t = try {
                ask(Http.form(service.tokenUrl, "client_id" to service.clientId, "grant_type" to "refresh_token", "refresh_token" to refresh))
            } catch (e: RemoteException) {
                refused = e.problem == RemoteProblem.AUTH
                throw e
            }
            access = t.access
            scope = t.scope ?: scope
            until = System.nanoTime() + (t.seconds - MARGIN).coerceAtLeast(1) * 1_000_000_000
            if (t.refresh != null && t.refresh != refresh) {
                refresh = t.refresh
                onToken(t.refresh)
            }
            return t.access
        } finally {
            lock.unlock()
        }
    }

    companion object {
        /** Si rinnova un minuto prima, per non farsi trovare col token scaduto a metà di una richiesta. */
        private const val MARGIN = 60

        /** Chiede un token; un rifiuto del servizio è AUTH, il resto passerà. */
        internal fun ask(r: Request): Tokens {
            val (code, body) = Retry.run { Http.send(r) }.let { it.code to it.text() }
            val o = Response.parse(body)
            if (code in 200..299) {
                val access = o?.get("access_token").text ?: throw RemoteException(RemoteProblem.BROKEN, "risposta senza token")
                return Tokens(access, o?.get("refresh_token").text, (o?.get("expires_in") as? JsonNumber)?.double?.toLong() ?: 3600, o?.get("scope").text)
            }
            val error = safeCode(o?.get("error").text)
            throw RemoteException(if (code == 429 || code >= 500) RemoteProblem.BUSY else RemoteProblem.AUTH, "token rifiutato: $code $error")
        }
    }
}

/** Riprova quando il servizio dice di aspettare, per il tempo che dice lui. */
internal object Retry {
    private const val TIMES = 5
    /** Oltre non si tiene fermo chi aspetta: si dice che il servizio è occupato. */
    private const val LONGEST = 60L

    /** Nelle prove si accorcia. */
    @Volatile var unitMs = 1000L

    /** Quanti secondi aspettare prima del tentativo dopo il [n]-esimo, null se non conviene. */
    fun delay(n: Int, header: String? = null, times: Int = TIMES): Long? {
        if (n >= times - 1) return null
        return (header?.trim()?.toLongOrNull()?.coerceAtLeast(0) ?: (1L shl n)).takeIf { it <= LONGEST }
    }

    fun hold(seconds: Long) = pause(seconds * unitMs + (Math.random() * unitMs / 4).toLong())

    /** Ripete [send] finché il servizio è occupato; [busy] dice se lo è, e il chiamante guarda la risposta che resta. */
    fun run(busy: (Response) -> Boolean = { it.code == 429 || it.code == 503 }, send: () -> Response): Response {
        var n = 0
        while (true) {
            val r = send()
            if (!busy(r)) return r
            val seconds = delay(n++, r.header("Retry-After")) ?: return r
            r.close()
            hold(seconds)
        }
    }
}
