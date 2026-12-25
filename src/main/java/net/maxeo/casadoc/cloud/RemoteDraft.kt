package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.net.URI

/** Da quello che si scrive nel modulo ai campi di un collegamento: controllati, e messi ognuno al suo posto. */
class RemoteDraft private constructor(val fields: Map<RemoteField, String>, val trusted: String?) {
    /** Manca qualcosa, o non va bene, in [fields]. */
    class Incomplete(val fields: Set<RemoteField>, override val text: UiText) : Exception(), ShownProblem

    companion object {
        private val WEB = setOf(RemoteKind.WEBDAV, RemoteKind.S3)

        /** La password viaggerebbe in chiaro? */
        fun isPlain(kind: RemoteKind?, values: Map<RemoteField, String>) = kind in WEB && values[RemoteField.ADDRESS].orEmpty().trim().startsWith("http://", ignoreCase = true)

        /** [saved] è il collegamento che si modifica: i segreti lasciati vuoti restano i suoi, ma solo per lo stesso server. */
        fun of(kind: RemoteKind, typed: Map<RemoteField, String>, saved: SavedRemote?, trusted: String?): RemoteDraft {
            val all = kind.required + kind.optional
            val values = LinkedHashMap<RemoteField, String>()
            for (f in all) typed[f]?.let { if (f.secret && f != RemoteField.PRIVATE_KEY) it else it.trim() }?.takeIf { it.isNotEmpty() }?.let { values[f] = it }
            values[RemoteField.ADDRESS]?.let { address(kind, it, values) }
            values[RemoteField.PORT]?.let { if (it.toIntOrNull() !in 1..65535) throw Incomplete(setOf(RemoteField.PORT), UiText(R.string.cloud_wrong_port)) }

            val before = saved?.account
            val same = before != null && place(before.fields) == place(values)
            // a un altro server, o senza più protezione, la password di prima non si manda: la si riscrive
            if (same && !saved!!.locked && !(isPlain(kind, values) && !isPlain(kind, before!!.fields))) {
                val key = RemoteField.PRIVATE_KEY in values
                val password = RemoteField.PASSWORD in values
                for ((f, v) in before!!.fields) if (f.secret && f !in values && f in all) {
                    // passando dalla password alla chiave, o cambiando chiave, quello di prima non serve più
                    val replaced = kind == RemoteKind.SFTP && (if (f == RemoteField.PASSWORD) key else key || password)
                    if (!replaced) values[f] = v
                }
            }
            val missing = kind.required.filter { it !in values }.toMutableSet()
            if (kind == RemoteKind.SFTP && RemoteField.PASSWORD !in values && RemoteField.PRIVATE_KEY !in values) missing += RemoteField.PASSWORD
            // di quelli facoltativi che c'erano, e non si possono più riusare, si chiede invece di toglierli in silenzio
            if (before != null && (saved.locked || !same && !before.fields[RemoteField.PASSWORD].isNullOrEmpty()) && RemoteField.PASSWORD in kind.optional && RemoteField.USER in values && RemoteField.PASSWORD !in values && RemoteField.PRIVATE_KEY !in values) missing += RemoteField.PASSWORD
            if (missing.isNotEmpty()) throw Incomplete(missing, UiText(if (before == null || missing.none { it.secret }) R.string.cloud_fill_fields else if (saved.locked) R.string.cloud_locked else R.string.cloud_type_again))
            // l'impronta è di quel server lì
            return RemoteDraft(values, trusted.takeIf { before == null || same })
        }

        private fun place(fields: Map<RemoteField, String>) = Pair(RemoteAccount("", RemoteKind.WEBDAV, "", fields).host.lowercase(), portOf(fields))

        private fun portOf(fields: Map<RemoteField, String>): Int? = fields[RemoteField.PORT]?.toIntOrNull() ?: runCatching { URI(fields[RemoteField.ADDRESS].orEmpty()) }.getOrNull()?.let {
            if (it.port > 0) it.port else if (it.scheme == "https") 443 else if (it.scheme == "http") 80 else null
        }

        private fun address(kind: RemoteKind, typed: String, values: MutableMap<RemoteField, String>) {
            fun wrong(): Nothing = throw Incomplete(setOf(RemoteField.ADDRESS), UiText(R.string.cloud_wrong_address))
            if (kind in WEB) {
                val full = if ("://" in typed) typed else "https://$typed"
                val uri = runCatching { URI(full.replace(" ", "%20")) }.getOrNull()
                val scheme = uri?.scheme?.lowercase()
                if (uri?.host.isNullOrEmpty() || scheme != "https" && scheme != "http") wrong()
                // «utente:password@server»: nell'indirizzo la password non resterebbe cifrata
                uri!!.rawUserInfo?.let { user(it, values) }
                values[RemoteField.ADDRESS] = "$scheme://" + full.substringAfter("://").let { rest -> if (uri.rawUserInfo != null) rest.substringAfter('@') else rest }.replace(" ", "%20")
                return
            }
            var rest = typed.replace('\\', '/').substringAfter("://").trimStart('/')
            val path = rest.substringAfter('/', "").trim('/')
            rest = rest.substringBefore('/')
            if ('@' in rest) {
                user(rest.substringBeforeLast('@'), values)
                rest = rest.substringAfterLast('@')
            }
            if (rest.count { it == ':' } == 1) {
                values.putIfAbsent(RemoteField.PORT, rest.substringAfter(':'))
                rest = rest.substringBefore(':')
            }
            if (rest.isEmpty() || rest.any { it.isWhitespace() }) wrong()
            values[RemoteField.ADDRESS] = rest
            if (path.isEmpty()) return
            if (kind == RemoteKind.SMB) {
                values.putIfAbsent(RemoteField.SHARE, path.substringBefore('/'))
                path.substringAfter('/', "").takeIf { it.isNotEmpty() }?.let { values.putIfAbsent(RemoteField.FOLDER, it) }
            } else values.putIfAbsent(RemoteField.FOLDER, "/$path")
        }

        private fun user(info: String, values: MutableMap<RemoteField, String>) {
            fun plain(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
            values.putIfAbsent(RemoteField.USER, plain(info.substringBefore(':')))
            if (':' in info) values.putIfAbsent(RemoteField.PASSWORD, plain(info.substringAfter(':')))
        }
    }
}
