package net.maxeo.casadoc.cloud.onedrive

import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemotePage
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteSpace
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.oauth.Api
import net.maxeo.casadoc.cloud.oauth.ApiError
import net.maxeo.casadoc.cloud.oauth.Http
import net.maxeo.casadoc.cloud.oauth.ItemRef
import net.maxeo.casadoc.cloud.oauth.OAuthSession
import net.maxeo.casadoc.cloud.oauth.Pieces
import net.maxeo.casadoc.cloud.oauth.Progress
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.cloud.oauth.sendPiece
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.InputStream

/**
 * OneDrive, personale e di lavoro, con Microsoft Graph. Le voci hanno un codice; quelle di altri aggiunte al proprio OneDrive («remoteItem»)
 * stanno in un altro disco. La versione è il cTag, che cambia solo col contenuto.
 */
class OneDriveStore(session: OAuthSession, private val host: String = "https://graph.microsoft.com/v1.0") : RemoteStore {
    override val root = "root"
    override val features = setOf(RemoteFeature.SPACE, RemoteFeature.MOVE, RemoteFeature.TRASH, RemoteFeature.RANGE)

    private val api = Api(session, ::graphReason, { it.reason == "activityLimitReached" || it.code == 509 }, ::graphProblem)

    override fun check() {
        api.json(Request("GET", "$host/me/drive/root?\$select=id"))
    }

    override fun list(folder: String, next: String?): RemotePage {
        // il seguito è un indirizzo intero: il token va solo a Microsoft
        if (next != null && !next.startsWith("$host/")) throw RemoteException(RemoteProblem.BROKEN, "seguito dell'elenco non valido")
        val o = api.json(Request("GET", next ?: "${at(ItemRef.parse(folder).real)}/children?\$top=200&\$select=$FIELDS"))
        return RemotePage(Api.objects(o["value"]).map(::entryOf), o["@odata.nextLink"].text)
    }

    override fun entry(id: String): RemoteEntry {
        val ref = ItemRef.parse(id)
        val e = entryOf(get(ref))
        val t = entryOf(get(ref.target ?: return if (id == root) e.copy(id = root) else e))
        return t.copy(id = id, name = e.name)
    }

    private fun get(ref: ItemRef): JsonObject = api.json(Request("GET", "${at(ref)}?\$select=$FIELDS"))

    override fun read(id: String, from: Long): InputStream {
        val r = api.send(Request("GET", "${at(ItemRef.parse(id).real)}/content"), accept = setOf(302))
        val there = r.use { if (it.code == 302) it.header("Location") else null } ?: throw RemoteException(RemoteProblem.UNSUPPORTED, "senza contenuto")
        // l'indirizzo vale da solo e sta su un altro server: il token lì non va, il pezzo sì
        val plain = mapOf("Accept-Encoding" to "identity")
        val body = api.send(Request("GET", there, if (from > 0) plain + ("Range" to "bytes=$from-") else plain), accept = setOf(416), authorized = false)
        if (body.code == 416) return ByteArray(0).inputStream().also { body.close() }
        return if (from > 0 && body.code != 206) Api.skip(body.body(), from) else body.body()
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        requireName(name, false)
        val target = replacing?.let { ItemRef.parse(it.id).real }
        if (replacing != null) requireSame(target!!, replacing)
        val at = if (target != null) at(target) else child(folder, name)
        // una sessione non sa fare un file vuoto
        if (size == 0L) {
            val url = if (target != null) "$at/content" else "$at:/content?@microsoft.graph.conflictBehavior=fail"
            return written(api.json(Request("PUT", url, mapOf("Content-Type" to "application/octet-stream"), ByteArray(0))), folder, replacing)
        }
        val behavior = JsonObject("item" to JsonObject("@microsoft.graph.conflictBehavior" to JsonText(if (target != null) "replace" else "fail")))
        val version = replacing?.version?.let { mapOf("if-match" to it) } ?: emptyMap()
        val session = api.json(Api.body("POST", at + (if (target != null) "" else ":") + "/createUploadSession", behavior, version))["uploadUrl"].text
            ?: throw RemoteException(RemoteProblem.BROKEN, "caricamento senza indirizzo")
        try {
            val pieces = Pieces(source, size, PIECE)
            while (true) {
                val from = pieces.at
                val data = pieces.next()
                // «if-match» vale quando la sessione nasce: con un caricamento lungo si guarda di nuovo appena prima della fine
                if (pieces.finished && size > PIECE && replacing != null) requireSame(target!!, replacing)
                val p = sendPiece(data, from, put = { i, b -> put(session, i, b, size) }, status = { status(session, target, child = at, size, replacing) })
                if (p.done != null) return written(p.done, folder, replacing)
                if (pieces.finished) throw RemoteException(RemoteProblem.BROKEN, "caricamento non concluso")
            }
        } catch (e: RemoteException) {
            cancel(session)
            throw e
        }
    }

    private fun put(session: String, from: Long, data: ByteArray, size: Long): Progress {
        val r = api.send(Request("PUT", session, mapOf("Content-Range" to "bytes $from-${from + data.size - 1}/$size"), data), accept = setOf(202, 416), authorized = false)
        // 416: quei byte ci sono già, la risposta di prima si era persa
        if (r.code == 416) throw RemoteException(RemoteProblem.BUSY, "pezzo già arrivato").also { r.close() }
        val o = r.json()
        return if (r.code == 202) Progress(expected(o) ?: (from + data.size)) else Progress(0, o)
    }

    private fun status(session: String, target: ItemRef?, child: String, size: Long, replacing: RemoteEntry?): Progress {
        val r = api.send(Request("GET", session), accept = setOf(404), authorized = false)
        if (r.code != 404) return Progress(expected(r.json()) ?: throw RemoteException(RemoteProblem.BROKEN, "stato del caricamento illeggibile"))
        r.close()
        // la sessione non c'è più: o è scaduta, o il file è fatto e si è persa la risposta
        val o = try {
            if (target != null) get(target) else api.json(Request("GET", "$child?\$select=$FIELDS"))
        } catch (e: RemoteException) {
            if (e.problem == RemoteProblem.NOT_FOUND) null else throw e
        }
        if (o != null && Api.long(o["size"]) == size && o["cTag"].text != replacing?.version) return Progress(0, o)
        throw RemoteException(RemoteProblem.BROKEN, "caricamento scaduto")
    }

    private fun expected(o: JsonObject): Long? = (o["nextExpectedRanges"] as? JsonArray)?.items?.firstOrNull().text?.substringBefore('-')?.toLongOrNull()

    /** Libera lo spazio di un caricamento lasciato a metà; se non riesce scade da solo. */
    private fun cancel(session: String) {
        // annullato: la richiesta va fatta lo stesso, poi il segno torna
        val stopped = Thread.interrupted()
        try {
            Http.send(Request("DELETE", session)).close()
        } catch (_: RemoteException) {
        } finally {
            if (stopped) Thread.currentThread().interrupt()
        }
    }

    /** La risposta di un caricamento può non avere il cTag né il disco, che è quello della cartella; e una scorciatoia tiene il suo id. */
    private fun written(o: JsonObject, folder: String, replacing: RemoteEntry?): RemoteEntry {
        if (replacing != null) return entry(replacing.id)
        val id = o["id"].text ?: throw RemoteException(RemoteProblem.BROKEN, "voce senza codice")
        return entry(ItemRef(ItemRef.parse(folder).real.drive, id).toString())
    }

    private fun requireSame(target: ItemRef, seen: RemoteEntry) {
        val now = get(target)
        if (now["file"] == null) throw RemoteException(RemoteProblem.UNSUPPORTED, "non è un file")
        if (now["cTag"].text == null || now["cTag"].text != seen.version) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    override fun createFolder(folder: String, name: String): RemoteEntry {
        requireName(name, true)
        val o = JsonObject("name" to JsonText(name), "folder" to JsonObject(), "@microsoft.graph.conflictBehavior" to JsonText("fail"))
        return entryOf(api.json(Api.body("POST", "${at(ItemRef.parse(folder).real)}/children", o)))
    }

    override fun rename(entry: RemoteEntry, name: String): RemoteEntry {
        requireName(name, entry.folder)
        return change(entry, JsonObject("name" to JsonText(name), "@microsoft.graph.conflictBehavior" to JsonText("fail")))
    }

    override fun move(entry: RemoteEntry, folder: String): RemoteEntry {
        val to = ItemRef.parse(folder).real
        if (to.drive != ItemRef.parse(entry.id).drive) throw RemoteException(RemoteProblem.UNSUPPORTED, "da un disco all'altro non si sposta")
        // qui «root» non vale come codice
        val id = if (to.item == root) get(to)["id"].text.orEmpty() else to.item
        return change(entry, JsonObject("parentReference" to JsonObject("id" to JsonText(id)), "@microsoft.graph.conflictBehavior" to JsonText("fail")))
    }

    private fun change(e: RemoteEntry, o: JsonObject): RemoteEntry {
        requireOwn(e)
        api.send(Api.body("PATCH", at(ItemRef.parse(e.id)), o)).close()
        return entry(e.id)
    }

    override fun delete(entry: RemoteEntry) {
        requireOwn(entry)
        api.send(Request("DELETE", at(ItemRef.parse(entry.id)))).close()
    }

    private fun requireOwn(e: RemoteEntry) {
        if (e.id == root) throw RemoteException(RemoteProblem.FORBIDDEN, "la radice non si tocca")
    }

    override fun space(): RemoteSpace? {
        val q = api.json(Request("GET", "$host/me/drive?\$select=quota"))["quota"] as? JsonObject ?: return null
        // chi non ha un tetto riceve zero
        return RemoteSpace(Api.long(q["used"]) ?: 0, Api.long(q["total"])?.takeIf { it > 0 })
    }

    /** L'anteprima entro un quadrato di [side] punti; come il contenuto, sta su un altro server e lì il token non va. */
    override fun thumbnail(entry: RemoteEntry, side: Int): InputStream? {
        if (entry.folder) return null
        val r = api.send(Request("GET", "${at(ItemRef.parse(entry.id).real)}/thumbnails/0/c${side}x$side/content"), accept = setOf(302, 404))
        if (r.code == 404) return null.also { r.close() }
        if (r.code != 302) return r.body()
        val there = r.use { it.header("Location") } ?: return null
        return api.send(Request("GET", there), authorized = false).body()
    }

    override fun close() = Unit

    private fun at(ref: ItemRef): String = "$host/" + (if (ref.drive == null) "me/drive" else "drives/${Http.encode(ref.drive)}") + if (ref.item == root) "/root" else "/items/${Http.encode(ref.item)}"

    private fun child(folder: String, name: String) = "${at(ItemRef.parse(folder).real)}:/${Http.encode(name)}"

    /** Le regole di OneDrive sui nomi. Vanno guardate qui: con un percorso, un «:» nel nome cambierebbe la richiesta. */
    private fun requireName(name: String, folder: Boolean) {
        Api.requireName(name)
        val bad = name.any { it in "\"*:<>?/\\|" } || name != name.trim() || folder && name.endsWith('.') || name.startsWith("~$") || "_vti_" in name.lowercase() ||
            name.lowercase() in setOf(".lock", "desktop.ini") || RESERVED.matches(name.substringBefore('.'))
        if (bad) throw RemoteException(RemoteProblem.UNSUPPORTED, "nome non ammesso da OneDrive")
    }

    private fun entryOf(o: JsonObject): RemoteEntry {
        val id = o["id"].text ?: throw RemoteException(RemoteProblem.BROKEN, "voce senza codice")
        val there = o["remoteItem"] as? JsonObject
        val real = there ?: o
        val folder = real["folder"] != null
        val drive = (o["parentReference"] as? JsonObject)?.get("driveId").text
        val target = there?.let { t -> t["id"].text?.let { ItemRef((t["parentReference"] as? JsonObject)?.get("driveId").text, it) } }
        return RemoteEntry(
            // il disco si scrive solo se non è quello dell'utente
            id = ItemRef(drive?.takeIf { !it.equals(myDrive, ignoreCase = true) }, id, target).toString(),
            name = o["name"].text.orEmpty(), folder = folder, size = if (folder) null else Api.long(real["size"]),
            modified = Api.time(real["lastModifiedDateTime"]), version = if (folder) null else real["cTag"].text, mime = (real["file"] as? JsonObject)?.get("mimeType").text,
        )
    }

    private val myDrive: String? by lazy { api.json(Request("GET", "$host/me/drive?\$select=id"))["id"].text }

    private companion object {
        const val FIELDS = "id,name,size,lastModifiedDateTime,cTag,file,folder,remoteItem,parentReference"
        /** Multiplo di 320 KiB, se no l'ultimo pezzo può essere rifiutato. */
        const val PIECE = 16 * 320 * 1024
        val RESERVED = Regex("(con|prn|aux|nul|com\\d|lpt\\d)", RegexOption.IGNORE_CASE)
    }
}

private fun graphReason(body: String): String = (Response.parse(body)?.get("error") as? JsonObject)?.get("code").text.orEmpty()

private fun graphProblem(e: ApiError): RemoteProblem = when (e.code) {
    403, 423 -> if (e.reason == "quotaLimitReached") RemoteProblem.FULL else RemoteProblem.FORBIDDEN
    404, 410 -> RemoteProblem.NOT_FOUND
    409 -> if (e.reason == "nameAlreadyExists") RemoteProblem.EXISTS else RemoteProblem.CONFLICT
    412 -> RemoteProblem.CONFLICT
    507 -> RemoteProblem.FULL
    413, 415, 501 -> RemoteProblem.UNSUPPORTED
    else -> if (e.reason == "notSupported") RemoteProblem.UNSUPPORTED else RemoteProblem.BROKEN
}
