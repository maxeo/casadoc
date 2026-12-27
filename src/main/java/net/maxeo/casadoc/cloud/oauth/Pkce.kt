package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Un servizio dove si entra dal browser. Niente segreto: chi ha l'APK lo leggerebbe, al suo posto c'è PKCE. */
class OAuthService(
    val clientId: String,
    val authorizeUrl: String,
    val tokenUrl: String,
    val redirect: String,
    val scope: String,
    /** Quello che ogni servizio vuole in più nella pagina di accesso. */
    val extra: Map<String, String> = emptyMap(),
)

/** Un accesso in corso: la pagina da aprire, e il controllo che la risposta sia proprio la sua. */
class Authorization(private val service: OAuthService, private val verifier: String = random(), private val state: String = random()) {
    val url: String = service.authorizeUrl + "?" + Http.query(
        "client_id" to service.clientId, "redirect_uri" to service.redirect, "response_type" to "code", "scope" to service.scope,
        "state" to state, "code_challenge" to challenge(verifier), "code_challenge_method" to "S256", *service.extra.toList().toTypedArray(),
    )

    /** Dall'indirizzo di ritorno al token. */
    fun finish(returned: String): Tokens {
        val fields = fieldsOf(returned)
        // un'altra app può aprire il nostro indirizzo: senza lo stato giusto la risposta non si guarda nemmeno
        if (fields["state"] != state) throw RemoteException(RemoteProblem.AUTH, "risposta di un altro accesso")
        fields["error"]?.let { throw RemoteException(RemoteProblem.AUTH, "accesso rifiutato: ${safeCode(it)}") }
        val code = fields["code"] ?: throw RemoteException(RemoteProblem.AUTH, "risposta senza codice")
        val answer = OAuthSession.ask(
            Http.form(service.tokenUrl, "client_id" to service.clientId, "grant_type" to "authorization_code", "code" to code, "redirect_uri" to service.redirect, "code_verifier" to verifier),
        )
        if (answer.refresh == null) throw RemoteException(RemoteProblem.AUTH, "accesso senza permesso duraturo")
        // da Google si può togliere la spunta a un permesso e proseguire lo stesso
        val missing = service.scope.split(' ').filter { it.startsWith("https://www.googleapis.com/") } - answer.scope.orEmpty().split(' ').toSet()
        if (answer.scope != null && missing.isNotEmpty()) throw RemoteException(RemoteProblem.FORBIDDEN, "permesso non dato")
        return answer
    }

    companion object {
        /** 32 byte a caso: 43 caratteri, il minimo che PKCE chiede. */
        fun random(): String = base64(ByteArray(32).also { SecureRandom().nextBytes(it) })

        fun challenge(verifier: String): String = base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        private fun base64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }
}

/** Vero se [returned] è il ritorno dell'accesso cominciato con la pagina [page]: porta lo stesso stato. */
internal fun answers(page: String, returned: String): Boolean = fieldsOf(page)["state"].let { it == null || fieldsOf(returned)["state"] == it }

/** I campi di un indirizzo, dopo il «?». */
private fun fieldsOf(address: String): Map<String, String> = address.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }
    .associate { it.substringBefore('=') to decode(it.substringAfter('=')) }

// i % rotti di un indirizzo inventato non devono far cadere l'app
private fun decode(s: String) = try {
    URLDecoder.decode(s, "UTF-8")
} catch (_: IllegalArgumentException) {
    ""
}

/** Un codice d'errore da mettere nei registri: solo se ha la forma di un codice, mai testo arrivato da fuori. */
internal fun safeCode(s: String?): String = s?.takeIf { it.length in 1..120 && it.all { c -> c.isLetterOrDigit() || c in "_-./" } } ?: "sconosciuto"
