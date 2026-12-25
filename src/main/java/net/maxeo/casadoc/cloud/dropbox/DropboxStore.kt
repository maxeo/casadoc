package net.maxeo.casadoc.cloud.dropbox

import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemotePage
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteSpace
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.oauth.Api
import net.maxeo.casadoc.cloud.oauth.ApiError
import net.maxeo.casadoc.cloud.oauth.OAuthSession
import net.maxeo.casadoc.cloud.oauth.Pieces
import net.maxeo.casadoc.cloud.oauth.Progress
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.cloud.oauth.Retry
import net.maxeo.casadoc.cloud.oauth.sendPiece
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.InputStream
import java.security.MessageDigest

/**
 * Dropbox (API v2). L'id di una voce è il suo percorso in minuscolo, che Dropbox usa per dire quando due nomi sono lo stesso: «A.txt» e
 * «a.txt» non stanno insieme. Il nome da mostrare è a parte.
 */
class DropboxStore(private val session: OAuthSession, private val apiHost: String = "https://api.dropboxapi.com", private val contentHost: String = "https://content.dropboxapi.com") : RemoteStore {
    override val root = ""
    override val features = setOf(RemoteFeature.SPACE, RemoteFeature.MOVE, RemoteFeature.TRASH, RemoteFeature.RANGE)

    private val api = Api(session, ::dropboxReason, { "too_many_write_operations" in it.reason }, ::dropboxProblem)

    /** Nelle aziende con lo spazio del team la radice vera è un'altra, e senza dirlo le cartelle del team non si vedono. */
    private val space0: Map<String, String> by lazy {
        val info = call("users/get_current_account", null, again = true, team = false)["root_info"] as? JsonObject
        val ns = info?.get("root_namespace_id").text
        if (ns == null || ns == info?.get("home_namespace_id").text) emptyMap()
        else mapOf("Dropbox-API-Path-Root" to Json.compact(JsonObject(".tag" to JsonText("root"), "root" to JsonText(ns))))
    }

    override fun check() {
        call("files/list_folder", JsonObject("path" to JsonText(root), "limit" to JsonNumber(1L)), again = true)
    }

    override fun list(folder: String, next: String?): RemotePage {
        val o = if (next == null) call("files/list_folder", JsonObject("path" to JsonText(folder), "limit" to JsonNumber(1000L)), again = true)
        else call("files/list_folder/continue", JsonObject("cursor" to JsonText(next)), again = true)
        val more = o["has_more"] == JsonBool(true)
        return RemotePage(Api.objects(o["entries"]).filter { it[".tag"].text != "deleted" && it["path_lower"].text != null }.map(::entryOf), if (more) o["cursor"].text else null)
    }

    override fun entry(id: String): RemoteEntry {
        // la radice non ha una scheda
        if (id == root) return RemoteEntry(root, "Dropbox", folder = true)
        return entryOf(call("files/get_metadata", path(id), again = true))
    }

    override fun read(id: String, from: Long): InputStream {
        val range = if (from > 0) mapOf("Range" to "bytes=$from-") else emptyMap()
        val r = try {
            content("files/download", path(id), ByteArray(0), range + ("Accept-Encoding" to "identity"), again = true, accept = setOf(416))
        } catch (e: RemoteException) {
            if (e.problem != RemoteProblem.UNSUPPORTED) throw e
            // i documenti che esistono solo in Dropbox (Google, Paper) si danno convertiti
            return Api.skip(content("files/export", path(id), ByteArray(0), again = true).body(), from)
        }
        if (r.code == 416) return ByteArray(0).inputStream().also { r.close() }
        return if (from > 0 && r.code != 206) Api.skip(r.body(), from) else r.body()
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        Api.requireName(name)
        if (replacing?.converted == true) throw RemoteException(RemoteProblem.UNSUPPORTED, "un documento convertito non si riscrive")
        if (replacing != null && replacing.version == null) throw RemoteException(RemoteProblem.CONFLICT, "versione sconosciuta")
        val hash = ContentHash()
        // «strict_conflict»: se no un file uguale, o tolto nel frattempo, non risulterebbe un conflitto
        val commit = JsonObject(
            "path" to JsonText(replacing?.id ?: "$folder/$name"),
            "mode" to (if (replacing == null) JsonText("add") else JsonObject(".tag" to JsonText("update"), "update" to JsonText(replacing.version!!))),
            "autorename" to JsonBool(false), "strict_conflict" to JsonBool(true), "mute" to JsonBool(true),
        )
        val pieces = Pieces(source, size, PIECE)
        var data = pieces.next()
        // con un'occhiata prima non si caricano giga per sentirsi dire di no; a decidere è comunque il salvataggio
        if (!pieces.finished) requireSame(folder, name, replacing)
        val id = content("files/upload_session/start", JsonObject("close" to JsonBool(false)), ByteArray(0), again = true).json()["session_id"].text
            ?: throw RemoteException(RemoteProblem.BROKEN, "caricamento senza codice")
        while (true) {
            hash.add(data)
            append(id, pieces.at - data.size, data)
            if (pieces.finished) break
            data = pieces.next()
        }
        val finish = JsonObject("cursor" to cursor(id, size), "commit" to commit)
        var failures = 0
        while (true) {
            try {
                return entryOf(content("files/upload_session/finish", finish, ByteArray(0)).json(), file = true)
            } catch (e: RemoteException) {
                // la risposta può essersi persa dopo il salvataggio: se di là c'è già questo contenuto è fatta
                if (failures > 0 || e.problem == RemoteProblem.OFFLINE || e.problem == RemoteProblem.BUSY) saved(commit["path"].text!!, hash.value, replacing)?.let { return it }
                if (e.problem == RemoteProblem.OFFLINE || e.problem == RemoteProblem.BUSY) Retry.hold(Retry.delay(failures++) ?: throw e)
                else throw if (replacing != null && e.problem == RemoteProblem.EXISTS) RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo", e) else e
            }
        }
    }

    private fun append(id: String, from: Long, data: ByteArray) {
        if (data.isEmpty()) return
        fun put(at: Long, bytes: ByteArray): Progress {
            val r = content("files/upload_session/append_v2", JsonObject("cursor" to cursor(id, at)), bytes, accept = setOf(409))
            if (r.ok) return Progress(at + bytes.size).also { r.close() }
            val text = r.text()
            // il servizio aveva già preso una parte (o tutto) quando la rete è caduta: dice lui da dove ripartire
            val error = Response.parse(text)?.get("error") as? JsonObject
            return Progress(Api.long(error?.get("correct_offset")) ?: Api.long((error?.get("lookup_failed") as? JsonObject)?.get("correct_offset")) ?: throw api.failure(409, text))
        }
        var at = from
        // non c'è modo di chiedere a che punto è: un pezzo vuoto dal punto di prima lo fa dire a lui
        sendPiece(data, from, put = { i, b -> at = i; put(i, b) }, status = { put(at, ByteArray(0)) })
    }

    private fun saved(path: String, hash: String, replacing: RemoteEntry?): RemoteEntry? = try {
        val o = call("files/get_metadata", path(path), again = true)
        if (o["content_hash"].text == hash && o["rev"].text != replacing?.version) entryOf(o) else null
    } catch (e: RemoteException) {
        if (e.problem == RemoteProblem.NOT_FOUND || e.problem == RemoteProblem.OFFLINE || e.problem == RemoteProblem.BUSY) null else throw e
    }

    private fun requireSame(folder: String, name: String, replacing: RemoteEntry?) {
        val now = try {
            entry(replacing?.id ?: "$folder/$name")
        } catch (e: RemoteException) {
            if (e.problem == RemoteProblem.NOT_FOUND && replacing == null) return else throw e
        }
        if (replacing == null) throw RemoteException(RemoteProblem.EXISTS, "nome già usato")
        if (now.version != replacing.version) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    private fun cursor(id: String, at: Long) = JsonObject("session_id" to JsonText(id), "offset" to JsonNumber(at))

    override fun createFolder(folder: String, name: String): RemoteEntry {
        Api.requireName(name)
        return entryOf(call("files/create_folder_v2", JsonObject("path" to JsonText("$folder/$name"), "autorename" to JsonBool(false)))["metadata"], folder = true)
    }

    override fun rename(entry: RemoteEntry, name: String): RemoteEntry {
        val now = call("files/get_metadata", path(entry.id), again = true)
        val before = now["name"].text.orEmpty()
        if (entry.name == name || before == name) return entryOf(now)
        // l'estensione della conversione l'aggiunge entryOf: nel nome vero non c'è
        val real = name.removeSuffix(entry.name.removePrefix(before))
        Api.requireName(real)
        val path = entry.id.substringBeforeLast('/') + "/" + real
        // Dropbox non sa cambiare solo maiuscole e minuscole: ci si passerebbe da un nome provvisorio, che potrebbe restare
        if (path.lowercase() == entry.id) throw RemoteException(RemoteProblem.UNSUPPORTED, "cambiano solo maiuscole e minuscole")
        return relocate(entry.id, path)
    }

    override fun move(entry: RemoteEntry, folder: String): RemoteEntry =
        relocate(entry.id, "$folder/" + if (entry.converted) call("files/get_metadata", path(entry.id), again = true)["name"].text else entry.name)

    private fun relocate(from: String, to: String): RemoteEntry {
        if (from == root) throw RemoteException(RemoteProblem.FORBIDDEN, "la radice non si tocca")
        return entryOf(call("files/move_v2", JsonObject("from_path" to JsonText(from), "to_path" to JsonText(to), "autorename" to JsonBool(false)))["metadata"])
    }

    override fun delete(entry: RemoteEntry) {
        if (entry.id == root) throw RemoteException(RemoteProblem.FORBIDDEN, "la radice non si tocca")
        call("files/delete_v2", path(entry.id))
    }

    override fun space(): RemoteSpace {
        val o = call("users/get_space_usage", null, again = true)
        val a = o["allocation"] as? JsonObject
        val mine = Api.long(a?.get("user_within_team_space_allocated"))?.takeIf { it > 0 }
        // in un team lo spazio è di tutti, a meno che l'utente non abbia un tetto suo
        val used = if (a?.get(".tag").text == "team" && mine == null) Api.long(a?.get("used")) else Api.long(o["used"])
        return RemoteSpace(used ?: 0, mine ?: Api.long(a?.get("allocated")))
    }

    /** Solo per le foto che Dropbox sa ridurre, e non oltre i 20 MB. */
    override fun thumbnail(entry: RemoteEntry, side: Int): InputStream? {
        if (entry.folder || entry.converted || entry.id.substringAfterLast('.', "") !in PICTURES || (entry.size ?: 0) > PICTURE_MAX) return null
        val arg = JsonObject(
            "resource" to JsonObject(".tag" to JsonText("path"), "path" to JsonText(entry.id)),
            "format" to JsonText("jpeg"), "size" to JsonText(if (side <= 256) "w256h256" else "w480h320"), "mode" to JsonText("bestfit"),
        )
        val r = content("files/get_thumbnail_v2", arg, ByteArray(0), again = true, accept = setOf(409))
        if (r.ok) return r.body()
        val reason = dropboxReason(r.text())
        if ("not_found" in reason) throw RemoteException(RemoteProblem.NOT_FOUND, "risposta 409 $reason")
        // immagine che non sa leggere, cifrata o vietata: niente anteprima
        return null
    }

    override fun close() = Unit

    private fun path(id: String) = JsonObject("path" to JsonText(id))

    private fun call(route: String, o: JsonObject?, again: Boolean = false, team: Boolean = true): JsonObject {
        val head = if (team) space0 else emptyMap()
        // chi non ha argomenti vuole proprio «null»
        return api.json(Request("POST", "$apiHost/2/$route", head + ("Content-Type" to "application/json"), (if (o == null) "null" else Json.compact(o)).toByteArray(), again))
    }

    /** Le richieste col contenuto: gli argomenti stanno in un'intestazione, che ammette solo ASCII. */
    private fun content(route: String, o: JsonObject, body: ByteArray, headers: Map<String, String> = emptyMap(), again: Boolean = false, accept: Set<Int> = emptySet()): Response {
        val arg = Json.compact(o).map { if (it in ' '..'~') "$it" else "\\u%04x".format(it.code) }.joinToString("")
        return api.send(Request("POST", "$contentHost/2/$route", space0 + headers + mapOf("Dropbox-API-Arg" to arg, "Content-Type" to "application/octet-stream"), body, again), accept)
    }

    private fun entryOf(v: JsonValue?, folder: Boolean = false, file: Boolean = false): RemoteEntry {
        val o = v as? JsonObject
        val id = o?.get("path_lower").text ?: throw RemoteException(RemoteProblem.BROKEN, "voce senza percorso")
        val name = o!!["name"].text ?: id.substringAfterLast('/')
        // dopo un caricamento o una cartella nuova il tipo non lo dice
        if (folder || !file && o[".tag"].text == "folder") return RemoteEntry(id, name, folder = true)
        val export = (o["export_info"] as? JsonObject)?.get("export_as").text
        val converted = o["is_downloadable"] == JsonBool(false)
        return RemoteEntry(
            id, if (converted && export != null) "$name.$export" else name, folder = false, size = if (converted) null else Api.long(o["size"]),
            modified = Api.time(o["server_modified"]), version = o["rev"].text, converted = converted,
        )
    }

    private companion object {
        /** Dropbox consiglia multipli di 4 MB. */
        const val PIECE = ContentHash.BLOCK
        val PICTURES = setOf("jpg", "jpeg", "png", "tiff", "tif", "gif", "webp", "ppm", "bmp")
        const val PICTURE_MAX = 20L * 1024 * 1024
    }
}

/** L'impronta che Dropbox dà di ogni file: lo SHA-256 degli SHA-256 dei blocchi da 4 MiB, che qui sono i pezzi caricati. */
internal class ContentHash {
    private val all = MessageDigest.getInstance("SHA-256")
    val value: String by lazy { all.digest().joinToString("") { "%02x".format(it) } }

    fun add(block: ByteArray) {
        if (block.isNotEmpty()) all.update(MessageDigest.getInstance("SHA-256").digest(block))
    }

    companion object {
        const val BLOCK = 4 * 1024 * 1024
    }
}

private fun dropboxReason(body: String): String = Response.parse(body)?.get("error_summary").text?.trimEnd('.', '/').orEmpty()

private fun dropboxProblem(e: ApiError): RemoteProblem {
    fun said(vararg s: String) = s.any { it in e.reason }
    return when {
        e.code == 403 -> RemoteProblem.FORBIDDEN
        e.code != 409 -> RemoteProblem.BROKEN
        // il caricamento, non un file: va prima di «not_found»
        said("lookup_failed", "content_hash_mismatch", "payload_too_large", "too_large") -> RemoteProblem.BROKEN
        said("not_found") -> RemoteProblem.NOT_FOUND
        said("conflict") -> RemoteProblem.EXISTS
        said("insufficient_space", "insufficient_quota", "traffic_limit") -> RemoteProblem.FULL
        said("no_write_permission", "access_restricted", "operation_suppressed", "team_folder", "restricted_content", "locked", "cant_transfer_ownership", "shared_folder") -> RemoteProblem.FORBIDDEN
        said("unsupported", "malformed_path", "disallowed_name", "not_file", "not_folder", "non_exportable", "cant_", "too_many_files") -> RemoteProblem.UNSUPPORTED
        else -> RemoteProblem.BROKEN
    }
}
