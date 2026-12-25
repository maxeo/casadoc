package net.maxeo.casadoc.cloud.google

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
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.InputStream

/**
 * Google Drive (API v3). Le voci hanno un codice e i nomi si possono ripetere: qui due file omonimi si vedono tutti e due, ma l'app non ne crea.
 *
 * Con tutto Drive nel permesso si sfogliano «Il mio Drive» e, a parte, i Drive condivisi ([RemoteStore.SHARED]). Col solo `drive.file` si vedono soltanto i
 * file creati dall'app o scelti nella pagina di Google: la cartella di uno scelto di solito non si vede, quindi lui sta nella radice.
 */
class DriveStore(private val session: OAuthSession, private val host: String = "https://www.googleapis.com") : RemoteStore {
    override val root = "root"
    override val features = setOf(RemoteFeature.SPACE, RemoteFeature.MOVE, RemoteFeature.TRASH, RemoteFeature.RANGE)

    private val api = Api(session, ::driveReason, { it.reason in BUSY }, ::driveProblem)
    private val files = "$host/drive/v3/files"

    /** Quali permessi ci sono davvero lo dice il token: così un vecchio collegamento continua ad andare anche se l'app cambia permesso. */
    private val picked: Boolean
        get() {
            session.token()
            return session.scope?.split(' ')?.none { it == DriveAccess.ALL } ?: false
        }

    override fun check() {
        api.json(Request("GET", "$files?" + Http.query("pageSize" to "1", "fields" to "files(id)")))
    }

    override fun list(folder: String, next: String?): RemotePage {
        if (folder == root && picked) return pickedRoot()
        if (folder == RemoteStore.SHARED) return RemotePage(sharedDrives())
        var at = ItemRef.parse(folder).real
        // la scorciatoia non dice in quale Drive porta
        if (folder.contains('>') && next == null) at = ItemRef(folderAt(at).get("driveId").text, at.item)
        val o = query("'${at.item}' in parents and trashed = false", at.drive, next, 1000)
        val found = Api.objects(o["files"]).map(::entryOf)
        // una cartella nel cestino si elenca vuota: va detto che non c'è più
        if (found.isEmpty() && next == null && folder != root && !at.isDrive) folderAt(at)
        return RemotePage(found, o["nextPageToken"].text, if (folder == root && next == null) sharedDrives() else emptyList())
    }

    private fun query(q: String, drive: String?, next: String?, size: Int): JsonObject = api.json(
        Request(
            "GET",
            "$files?" + Http.query(
                "q" to q, "pageSize" to "$size", "pageToken" to next, "orderBy" to "folder,name_natural", "fields" to "nextPageToken,files($FIELDS)", "spaces" to "drive",
                "supportsAllDrives" to "true", "includeItemsFromAllDrives" to "true", "corpora" to (if (drive == null) "user" else "drive"), "driveId" to drive,
            ),
        ),
    )

    /** Col permesso ristretto: quelli la cui cartella non si vede. Vanno letti tutti insieme, se no non si sa quali cartelle si vedono. */
    private fun pickedRoot(): RemotePage {
        val all = ArrayList<JsonObject>()
        var next: String? = null
        do {
            val o = query("trashed = false", null, next, 1000)
            all += Api.objects(o["files"])
            next = o["nextPageToken"].text
        } while (next != null && all.size < MOST)
        val ids = all.mapNotNullTo(HashSet()) { it["id"].text }
        return RemotePage(all.filter { o -> parents(o).none { it in ids } }.map(::entryOf))
    }

    private fun sharedDrives(): List<RemoteEntry> = try {
        val all = ArrayList<RemoteEntry>()
        var next: String? = null
        do {
            val o = api.json(Request("GET", "$host/drive/v3/drives?" + Http.query("pageSize" to "100", "pageToken" to next, "fields" to "nextPageToken,drives(id,name)")))
            all += Api.objects(o["drives"]).map(::driveEntry)
            next = o["nextPageToken"].text
        } while (next != null)
        all
    } catch (e: RemoteException) {
        // chi non può averne non deve perdere anche il suo Drive
        if (e.problem != RemoteProblem.FORBIDDEN && e.problem != RemoteProblem.NOT_FOUND) throw e
        emptyList()
    }

    private fun driveEntry(o: JsonObject): RemoteEntry = o["id"].text.orEmpty().let { RemoteEntry("$it/$it", shown(o["name"].text), folder = true) }

    override fun entry(id: String): RemoteEntry {
        // col permesso ristretto la radice vera non si può chiedere
        if (id == root) return RemoteEntry(root, "Google Drive", folder = true)
        if (id == RemoteStore.SHARED) return RemoteEntry(id, "", folder = true)
        val ref = ItemRef.parse(id)
        if (ref.isDrive) return driveEntry(api.json(Request("GET", "$host/drive/v3/drives/${Http.encode(ref.item)}?fields=id,name")))
        return described(get(ref.item))
    }

    /** Una scorciatoia ha il suo nome e il contenuto della destinazione. */
    private fun described(o: JsonObject): RemoteEntry {
        val e = entryOf(o)
        val target = ItemRef.parse(e.id).target ?: return e
        val t = entryOf(get(target.item))
        return RemoteEntry(e.id, e.name, t.folder, t.size, t.modified, t.version, t.mime, t.converted)
    }

    override fun read(id: String, from: Long): InputStream {
        val item = ItemRef.parse(id).real.item
        val mime = get(item)["mimeType"].text.orEmpty()
        val at = "$files/${Http.encode(item)}"
        // compressi durante il viaggio, i pezzi non corrisponderebbero
        val plain = mapOf("Accept-Encoding" to "identity")
        if (mime.startsWith(GOOGLE)) {
            val export = EXPORTS[mime] ?: throw RemoteException(RemoteProblem.UNSUPPORTED, "documento Google senza conversione")
            return Api.skip(api.send(Request("GET", "$at/export?" + Http.query("mimeType" to export.mime), plain)).body(), from)
        }
        val r = api.send(Request("GET", "$at?alt=media&supportsAllDrives=true", if (from > 0) plain + ("Range" to "bytes=$from-") else plain), accept = setOf(416))
        if (r.code == 416) return ByteArray(0).inputStream().also { r.close() }
        return if (from > 0 && r.code != 206) Api.skip(r.body(), from) else r.body()
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        Api.requireName(name)
        val type = mapOf("X-Upload-Content-Length" to "$size")
        val ask = Http.query("uploadType" to "resumable", "supportsAllDrives" to "true", "fields" to FIELDS)
        val upload = "$host/upload/drive/v3/files"
        val start = if (replacing == null) {
            val at = requireFree(folder, name)
            Api.body("POST", "$upload?$ask", JsonObject("name" to JsonText(name), "parents" to JsonArray(listOf(JsonText(at.item)))), type)
        } else {
            requireSame(replacing)
            // il nome resta quello che ha: cambiarlo è un'altra operazione
            Api.body("PATCH", "$upload/${Http.encode(ItemRef.parse(replacing.id).real.item)}?$ask", JsonObject(), type)
        }
        val at = api.send(start).use { it.header("Location") } ?: throw RemoteException(RemoteProblem.BROKEN, "caricamento senza indirizzo")
        val pieces = Pieces(source, size, PIECE)
        while (true) {
            val from = pieces.at
            val data = pieces.next()
            // Drive non sa sostituire «solo se è ancora quella versione»: si guarda di nuovo appena prima che il file diventi vero
            if (pieces.finished && size > PIECE) if (replacing != null) requireSame(replacing) else requireFree(folder, name)
            val p = sendPiece(
                data, from,
                put = { i, bytes -> progress(at, if (size == 0L) null else "bytes $i-${i + bytes.size - 1}/$size", bytes) },
                status = { progress(at, "bytes */$size", ByteArray(0)) },
            )
            val done = p.done
            if (done != null) return if (replacing == null) entryOf(done) else described(get(ItemRef.parse(replacing.id).item))
            if (pieces.finished) throw RemoteException(RemoteProblem.BROKEN, "caricamento non concluso")
        }
    }

    /** L'indirizzo del caricamento vale da solo: niente token, che così può anche scadere a metà. */
    private fun progress(at: String, range: String?, data: ByteArray): Progress {
        val r = api.send(Request("PUT", at, if (range == null) emptyMap() else mapOf("Content-Range" to range), data), accept = setOf(308, 404, 410), authorized = false)
        return r.use {
            when (r.code) {
                308 -> Progress(r.header("Range")?.substringAfter('-')?.toLongOrNull()?.plus(1) ?: 0)
                404, 410 -> throw RemoteException(RemoteProblem.BROKEN, "caricamento scaduto")
                else -> r.json().let { Progress(0, it) }
            }
        }
    }

    override fun createFolder(folder: String, name: String): RemoteEntry {
        Api.requireName(name)
        val at = requireFree(folder, name)
        val o = JsonObject("name" to JsonText(name), "mimeType" to JsonText(FOLDER), "parents" to JsonArray(listOf(JsonText(at.item))))
        return entryOf(api.json(Api.body("POST", "$files?" + Http.query("supportsAllDrives" to "true", "fields" to FIELDS), o)))
    }

    override fun rename(entry: RemoteEntry, name: String): RemoteEntry {
        val me = own(entry)
        // l'estensione della conversione l'aggiunge entryOf: nel nome vero non c'è
        val export = if (entry.converted) entry.name.substring(entry.name.lastIndexOf('.')) else ""
        val real = name.removeSuffix(export)
        Api.requireName(real)
        val now = get(me.item)
        if (now["name"].text == real) return described(now)
        for (p in parents(now)) if (twins(ItemRef(now["driveId"].text, p), real).any { it != me.item }) throw RemoteException(RemoteProblem.EXISTS, "nome già usato")
        return described(change(me, JsonObject("name" to JsonText(real))))
    }

    /** Gli omonimi in una cartella che, col permesso ristretto o se il file è di altri, può non vedersi: allora non si vedono nemmeno loro. */
    private fun twins(at: ItemRef, name: String): List<String?> = try {
        find(at, name)
    } catch (e: RemoteException) {
        if (e.problem != RemoteProblem.NOT_FOUND) throw e
        emptyList()
    }

    override fun move(entry: RemoteEntry, folder: String): RemoteEntry {
        val me = own(entry)
        val now = get(me.item)
        val to = requireFree(folder, now["name"].text.orEmpty(), except = me.item)
        return described(change(me, JsonObject(), "addParents" to to.item, "removeParents" to parents(now).joinToString(",").ifEmpty { null }))
    }

    override fun delete(entry: RemoteEntry) {
        val me = own(entry)
        get(me.item)
        change(me, JsonObject("trashed" to JsonBool(true)))
    }

    private fun change(ref: ItemRef, o: JsonObject, vararg fields: Pair<String, String?>): JsonObject =
        api.json(Api.body("PATCH", "$files/${Http.encode(ref.item)}?" + Http.query("supportsAllDrives" to "true", "fields" to FIELDS, *fields), o))

    override fun space(): RemoteSpace {
        val q = api.json(Request("GET", "$host/drive/v3/about?fields=storageQuota"))["storageQuota"] as? JsonObject
        return RemoteSpace(Api.long(q?.get("usage")) ?: 0, Api.long(q?.get("limit")))
    }

    /** Il link dell'anteprima scade in fretta: si chiede ogni volta, per la destinazione se è una scorciatoia. */
    override fun thumbnail(entry: RemoteEntry, side: Int): InputStream? {
        if (entry.folder) return null
        val o = api.json(Request("GET", "$files/${Http.encode(ItemRef.parse(entry.id).real.item)}?" + Http.query("supportsAllDrives" to "true", "fields" to "thumbnailLink,trashed")))
        if (o["trashed"] == JsonBool(true)) throw RemoteException(RemoteProblem.NOT_FOUND, "nel cestino")
        // la misura sta in coda: «=s220»
        val link = o["thumbnailLink"].text?.replace(Regex("=s\\d+$"), "=s$side") ?: return null
        // se il file non è pubblico il link vuole il token, che va solo a Google
        if (!ours(link)) return null
        val r = api.send(Request("GET", link), accept = setOf(404))
        if (r.code == 404) return null.also { r.close() }
        return r.body()
    }

    private fun ours(link: String): Boolean {
        if (link.startsWith("$host/")) return true
        val uri = try {
            java.net.URI(link)
        } catch (_: java.net.URISyntaxException) {
            return false
        }
        val name = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && uri.rawUserInfo == null && GOOGLE_HOSTS.any { name == it || name.endsWith(".$it") }
    }

    override fun close() = Unit

    private fun get(item: String): JsonObject {
        val o = api.json(Request("GET", "$files/${Http.encode(item)}?" + Http.query("supportsAllDrives" to "true", "fields" to FIELDS)))
        // Drive risponde anche per quello che è nel cestino
        if (o["trashed"] == JsonBool(true)) throw RemoteException(RemoteProblem.NOT_FOUND, "nel cestino")
        return o
    }

    /** La cartella, se c'è ancora: scrivere in una finita nel cestino nasconderebbe il file. */
    private fun folderAt(ref: ItemRef): JsonObject = get(ref.item).also { if (it["mimeType"].text != FOLDER) throw RemoteException(RemoteProblem.UNSUPPORTED, "non è una cartella") }

    private fun requireFree(folder: String, name: String, except: String? = null): ItemRef {
        if (folder == RemoteStore.SHARED) throw RemoteException(RemoteProblem.FORBIDDEN, "fra i Drive condivisi non si scrive")
        var at = ItemRef.parse(folder).real
        if (folder != root && !at.isDrive) at = ItemRef(folderAt(at)["driveId"].text, at.item)
        if (find(at, name).any { it != except }) throw RemoteException(RemoteProblem.EXISTS, "nome già usato")
        return at
    }

    private fun find(at: ItemRef, name: String): List<String?> {
        val quoted = name.replace("\\", "\\\\").replace("'", "\\'")
        return Api.objects(query("'${at.item}' in parents and name = '$quoted' and trashed = false", at.drive, null, 100)["files"]).filter { it["name"].text == name }.map { it["id"].text }
    }

    private fun requireSame(seen: RemoteEntry) {
        if (seen.converted) throw RemoteException(RemoteProblem.UNSUPPORTED, "un documento Google non si riscrive")
        val now = entryOf(get(ItemRef.parse(seen.id).real.item))
        if (now.converted || now.folder) throw RemoteException(RemoteProblem.UNSUPPORTED, "non è un file")
        // dall'elenco una scorciatoia arriva senza versione: meglio chiedere che sostituire alla cieca
        if (now.version == null || now.version != seen.version) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    /** La voce da rinominare, spostare o eliminare: non la radice né un Drive condiviso. */
    private fun own(e: RemoteEntry): ItemRef = ItemRef.parse(e.id).also { if (e.id == root || e.id == RemoteStore.SHARED || it.isDrive) throw RemoteException(RemoteProblem.FORBIDDEN, "un Drive intero non si tocca") }

    private val ItemRef.isDrive: Boolean get() = drive == item

    private fun parents(o: JsonObject): List<String> = (o["parents"] as? JsonArray)?.items.orEmpty().mapNotNull { it.text }

    private fun entryOf(o: JsonObject): RemoteEntry {
        val details = o["shortcutDetails"] as? JsonObject
        val mime = details?.get("targetMimeType").text ?: o["mimeType"].text.orEmpty()
        val folder = mime == FOLDER
        val google = !folder && mime.startsWith(GOOGLE)
        val export = EXPORTS[mime]
        val modified = Api.time(o["modifiedTime"])
        return RemoteEntry(
            id = ItemRef(o["driveId"].text, o["id"].text ?: throw RemoteException(RemoteProblem.BROKEN, "voce senza codice"), details?.get("targetId").text?.let { ItemRef(null, it) }).toString(),
            name = shown(o["name"].text) + export?.extension.orEmpty(),
            folder = folder,
            // la misura di un documento Google non è quella del file convertito
            size = if (folder || google || details != null) null else Api.long(o["size"]),
            modified = modified,
            version = when {
                folder || details != null -> null
                google -> modified?.toString()
                else -> o["headRevisionId"].text ?: o["md5Checksum"].text ?: modified?.toString()
            },
            mime = if (folder) null else export?.mime ?: mime.ifEmpty { null },
            converted = google,
        )
    }

    /** In Drive un nome può contenere una barra: sul telefono diventerebbe un percorso. */
    private fun shown(name: String?): String = name.orEmpty().map { if (it == '/' || it < ' ') '_' else it }.joinToString("").let { if (it.isBlank() || it == "." || it == "..") "_" else it }

    private class Export(val mime: String, val extension: String)

    private companion object {
        const val GOOGLE = "application/vnd.google-apps."
        const val FOLDER = GOOGLE + "folder"
        const val FIELDS = "id,name,mimeType,size,modifiedTime,headRevisionId,md5Checksum,trashed,driveId,parents,shortcutDetails(targetId,targetMimeType)"
        /** Multiplo di 256 KiB, come vuole Drive. */
        const val PIECE = 5 * 1024 * 1024
        const val MOST = 20_000
        const val OFFICE = "application/vnd.openxmlformats-officedocument."
        val EXPORTS = mapOf(
            GOOGLE + "document" to Export(OFFICE + "wordprocessingml.document", ".docx"),
            GOOGLE + "spreadsheet" to Export(OFFICE + "spreadsheetml.sheet", ".xlsx"),
            GOOGLE + "presentation" to Export(OFFICE + "presentationml.presentation", ".pptx"),
            GOOGLE + "drawing" to Export("application/pdf", ".pdf"),
        )
        val BUSY = setOf("rateLimitExceeded", "userRateLimitExceeded")
        val GOOGLE_HOSTS = listOf("googleusercontent.com", "googleapis.com", "google.com")
    }
}

private fun driveReason(body: String): String {
    val e = Response.parse(body)?.get("error") as? JsonObject
    return Api.objects(e?.get("errors")).firstOrNull()?.get("reason").text ?: e?.get("status").text.orEmpty()
}

private fun driveProblem(e: ApiError): RemoteProblem = when (e.reason) {
    "storageQuotaExceeded", "teamDriveFileLimitExceeded", "numChildrenInNonRootLimitExceeded", "activeItemCreationLimitExceeded" -> RemoteProblem.FULL
    "dailyLimitExceeded" -> RemoteProblem.BUSY
    // il permesso dato non basta: si rientra
    "insufficientPermissions", "insufficientScopes" -> RemoteProblem.AUTH
    "exportSizeLimitExceeded", "fileNotDownloadable", "fileNotExportable" -> RemoteProblem.UNSUPPORTED
    else -> when (e.code) {
        403 -> RemoteProblem.FORBIDDEN
        404 -> RemoteProblem.NOT_FOUND
        else -> RemoteProblem.BROKEN
    }
}
