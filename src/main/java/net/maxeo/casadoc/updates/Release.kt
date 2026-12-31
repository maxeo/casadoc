package net.maxeo.casadoc.updates

import net.maxeo.casadoc.cloud.oauth.Http
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response

/** Una versione uscita: GitHub ne dà il nome, il Play Store solo il numero progressivo. */
data class Release(val version: String?, val code: Int = 0) {
    fun newerThan(version: String, code: Int) = if (this.version != null) compare(this.version, version) > 0 else this.code > code

    fun save() = version ?: "#$code"

    companion object {
        fun read(saved: String?): Release? = when {
            saved == null -> null
            saved.startsWith("#") -> saved.drop(1).toIntOrNull()?.let { Release(null, it) }
            else -> Release(saved).takeIf { VERSION.matches(saved) }
        }

        /** Numero per numero: 0.4.14.1 viene dopo 0.4.14 e prima di 0.4.15. */
        fun compare(a: String, b: String): Int {
            val x = a.split(".").map { it.toIntOrNull() ?: 0 }
            val y = b.split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 }).let { if (it != 0) return it }
            return 0
        }

        internal val VERSION = Regex("""\d{1,6}(\.\d{1,6}){1,4}""")
    }
}

/**
 * L'ultima versione su GitHub. La pagina «latest» rimanda a quella della versione: basta leggere dove, senza seguirla. Non si manda niente
 * che dica chi chiede o con che telefono, nemmeno la versione che ha: l'unica intestazione è il nome dell'app.
 */
class GitHubReleases(private val send: (Request) -> Response = Http::send) {
    /** Null se la risposta non è quella attesa. */
    fun latest(): Release? = send(Request("GET", "$PAGE/latest", mapOf("User-Agent" to "CasaDoc"))).use { r ->
        if (r.code in 300..399) version(r.header("Location"))?.let { Release(it) } else null
    }

    companion object {
        private const val PAGE = "https://github.com/maxeo/casadoc/releases"

        fun version(location: String?): String? = location?.trim()?.takeIf { it.startsWith("$PAGE/tag/v") }?.removePrefix("$PAGE/tag/v")?.takeIf(Release.VERSION::matches)

        /** La pagina da cui si scarica [version]. */
        fun page(version: String) = "$PAGE/tag/v$version"
    }
}
