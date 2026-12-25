package net.maxeo.casadoc.cloud.webdav

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.hex
import okhttp3.Credentials
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * L'accesso con utente e password: Digest se il server lo offre, se no Basic. Si impara dal primo 401 e poi si manda da subito, perché un
 * caricamento non si può ripetere. Si usa da più thread.
 */
internal class HttpLogin(private val user: String, private val password: String) {
    private class Digest(val realm: String, val nonce: String, val opaque: String?, val algorithm: String?, val qop: Boolean) {
        val count = AtomicInteger()
    }

    @Volatile private var digest: Digest? = null
    @Volatile private var basic = false

    /** L'intestazione Authorization per una richiesta, null se non si sa ancora che cosa vuole il server. */
    fun header(method: String, uri: String): String? {
        val d = digest ?: return if (basic) Credentials.basic(user, password, Charsets.UTF_8) else null
        val name = d.algorithm?.removeSuffix("-sess")?.removeSuffix("-SESS") ?: "MD5"
        fun hash(s: String) = MessageDigest.getInstance(if (name.equals("MD5", true)) "MD5" else "SHA-256").digest(s.toByteArray()).hex()
        val cnonce = UUID.randomUUID().toString().replace("-", "")
        val nc = "%08x".format(d.count.incrementAndGet())
        var secret = hash("$user:${d.realm}:$password")
        if (d.algorithm?.endsWith("-sess", true) == true) secret = hash("$secret:${d.nonce}:$cnonce")
        val request = hash("$method:$uri")
        val response = hash(if (d.qop) "$secret:${d.nonce}:$nc:$cnonce:auth:$request" else "$secret:${d.nonce}:$request")
        return buildString {
            append("Digest username=\"${quoted(user)}\", realm=\"${quoted(d.realm)}\", nonce=\"${d.nonce}\", uri=\"$uri\", response=\"$response\"")
            if (d.algorithm != null) append(", algorithm=${d.algorithm}")
            if (d.opaque != null) append(", opaque=\"${d.opaque}\"")
            if (d.qop || d.algorithm?.endsWith("-sess", true) == true) append(", cnonce=\"$cnonce\"")
            if (d.qop) append(", qop=auth, nc=$nc")
        }
    }

    /** Legge le proposte di un 401; false se quella mandata era già giusta per il server, cioè se la password è sbagliata. */
    fun learn(challenges: List<String>, sent: String?): Boolean {
        val offers = challenges.flatMap(::parse)
        val d = offers.filter { it.first.equals("Digest", true) }.map { it.second }
            .filter { o -> (o["algorithm"] ?: "MD5").uppercase().removeSuffix("-SESS") in setOf("MD5", "SHA-256") && (o["qop"] == null || o["qop"]!!.split(',').any { it.trim() == "auth" }) }
            .maxByOrNull { if (it["algorithm"]?.startsWith("SHA", true) == true) 1 else 0 }
        if (d != null) {
            val again = sent?.startsWith("Digest") != true || d["stale"].equals("true", true)
            digest = Digest(d["realm"].orEmpty(), d["nonce"] ?: return false, d["opaque"], d["algorithm"], d["qop"] != null)
            return again
        }
        if (offers.none { it.first.equals("Basic", true) }) throw RemoteException(if (offers.isEmpty()) RemoteProblem.AUTH else RemoteProblem.UNSUPPORTED, "accesso non previsto dal server")
        digest = null
        basic = true
        return sent == null
    }

    private fun quoted(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    internal companion object {
        private val TOKEN = Regex("""\s*,?\s*([A-Za-z0-9_-]+)(?:\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^\s,]*)))?""")

        /** «Digest realm="a, b", nonce=x, Basic realm="c"» → le proposte coi loro parametri. Una parola senza «=» ne comincia una nuova. */
        fun parse(header: String): List<Pair<String, Map<String, String>>> {
            val out = ArrayList<Pair<String, HashMap<String, String>>>()
            for (m in TOKEN.findAll(header.take(8000))) {
                val value = m.groups[2]?.value?.replace(Regex("""\\(.)"""), "$1") ?: m.groups[3]?.value
                if (value == null) out += m.groupValues[1] to HashMap() else out.lastOrNull()?.second?.put(m.groupValues[1].lowercase(), value)
            }
            return out
        }
    }
}
