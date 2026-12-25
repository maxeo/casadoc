package net.maxeo.casadoc.cloud.google

import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.RemoteStoreContract
import net.maxeo.casadoc.cloud.oauth.Answer
import net.maxeo.casadoc.cloud.oauth.Call
import net.maxeo.casadoc.cloud.oauth.FakeHttp
import net.maxeo.casadoc.cloud.oauth.FakeServers
import net.maxeo.casadoc.cloud.oauth.FakeTokens
import net.maxeo.casadoc.cloud.oauth.Fault
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import net.maxeo.casadoc.cloud.RemoteEntry
import org.junit.Rule
import org.junit.Test

/** Il collaudo comune e i casi propri, contro un Drive finto scritto dalla documentazione: col servizio vero non è stato provato. */
class DriveStoreTest : RemoteStoreContract() {
    private val drive = FakeDrive()
    @get:Rule val servers = FakeServers()
    override val large = 12L * 1024 * 1024

    override fun connect(): RemoteStore = drive.store()
    override fun wrongCredentials(): RemoteStore = DriveStore(drive.tokens.session(drive.http.url, token = "sbagliato"), drive.http.url)
    override fun unreachable(): RemoteStore = DriveStore(drive.tokens.session("http://127.0.0.1:9"), "http://127.0.0.1:9")
    override fun almostFull(): RemoteStore = FakeDrive(quota = 1000).store()

    private fun thumb(e: RemoteEntry, side: Int = 320) = store.thumbnail(e, side)?.use { String(it.readBytes()) }

    @Test fun thumbnails() {
        val photo = write("foto.jpg", "x")
        drive.items.getValue(photo.id).thumb = "anteprima".toByteArray()
        // la misura in coda al link è quella chiesta
        assertEquals("anteprimas320", thumb(photo))
        assertEquals("anteprimas96", thumb(photo, 96))
        assertNull("senza anteprima", thumb(write("b.txt", "y")))
        assertNull(thumb(folder))
        // una scorciatoia mostra la destinazione, un documento Google quella di Google
        drive.add("collegamento", folder.id, target = photo.id)
        assertEquals("anteprimas320", thumb(list().first { it.name == "collegamento" }))
        drive.add("Relazione", folder.id, mime = "application/vnd.google-apps.document").thumb = "pagina".toByteArray()
        assertEquals("paginas320", thumb(list().first { it.name == "Relazione.docx" }))
    }

    @Test fun thumbnailTokenOnlyToGoogle() {
        val photo = write("foto.jpg", "x")
        drive.items.getValue(photo.id).thumb = "anteprima".toByteArray()
        val foreign = FakeHttp { Answer(200, "presa") }
        drive.thumbHost = foreign.url
        assertNull(thumb(photo))
        assertTrue(foreign.seen.isEmpty())
        // nomi che somigliano a Google: non si va nemmeno a cercarli
        for (fake in listOf("https://googleusercontent.com.example.org", "https://lh3.googleusercontent.com@example.org", "http://lh3.googleusercontent.com", "https://examplegoogle.com")) {
            drive.thumbHost = fake
            assertNull(fake, thumb(photo))
        }
    }

    private fun driveError(code: Int, reason: String) = Answer(code, """{"error": {"errors": [{"domain": "global", "reason": "$reason", "message": "…"}], "code": $code, "message": "…"}}""")

    @Test fun thumbnailProblems() {
        val photo = write("foto.jpg", "x")
        drive.items.getValue(photo.id).thumb = "anteprima".toByteArray()
        drive.http.before = { if (it.path.startsWith("/thumb/")) driveError(404, "notFound") else null }
        assertNull(thumb(photo))
        drive.http.before = { if (it.path.startsWith("/thumb/")) driveError(403, "forbidden") else null }
        assertEquals(RemoteProblem.FORBIDDEN, problem { thumb(photo) })
        drive.http.before = { if (it.path.startsWith("/thumb/")) Answer(429, "") else null }
        assertEquals(RemoteProblem.BUSY, problem { thumb(photo) })
        drive.http.before = { null }
        drive.items.getValue(photo.id).trashed = true
        assertEquals(RemoteProblem.NOT_FOUND, problem { thumb(photo) })
    }

    @Test fun twinsAreBothThere() {
        drive.add("a.txt", folder.id, "uno")
        drive.add("a.txt", folder.id, "due")
        assertEquals(setOf("uno", "due"), list().map(::text).toSet())
        // si riscrive proprio quello visto, e un terzo non si crea
        val one = list().first { text(it) == "uno" }
        write("a.txt", "nuovo", one)
        assertEquals(setOf("nuovo", "due"), list().map(::text).toSet())
        assertEquals(RemoteProblem.EXISTS, problem { write("a.txt", "tre") })
    }

    @Test fun googleDocuments() {
        drive.add("Relazione", folder.id, mime = "application/vnd.google-apps.document")
        drive.add("Modulo", folder.id, mime = "application/vnd.google-apps.form")
        val (form, doc) = list().sortedBy { it.name }
        assertEquals(listOf("Relazione.docx", true, null), listOf(doc.name, doc.converted, doc.size))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", doc.mime)
        assertEquals("convertito", text(doc))
        assertEquals("la conversione non si legge a pezzi, ma si riparte lo stesso", "tito", text(doc, 6))
        assertEquals(RemoteProblem.UNSUPPORTED, problem { write("Relazione.docx", "x", doc) })
        assertEquals("Altra.docx", store.rename(doc, "Altra.docx").name)
        assertEquals("Altra", drive.items.getValue(doc.id).name)
        assertTrue(form.converted)
        assertEquals(RemoteProblem.UNSUPPORTED, problem { text(form) })
    }

    @Test fun shortcuts() {
        val far = store.createFolder(folder.id, "lontano")
        val file = write("vero.txt", "contenuto", into = far)
        val here = store.createFolder(folder.id, "qui")
        drive.add("scorciatoia", here.id, target = file.id)
        drive.add("cartella", here.id, target = far.id)
        val (dir, link) = list(here.id).sortedBy { it.name }
        assertTrue(dir.folder)
        assertEquals(listOf("vero.txt"), list(dir.id).map { it.name })
        assertEquals("contenuto", text(link))
        val full = store.entry(link.id)
        assertEquals(listOf("scorciatoia", 9L, file.version), listOf(full.name, full.size, full.version))
        // dall'elenco non si sa la versione: non si sostituisce alla cieca
        assertEquals(RemoteProblem.CONFLICT, problem { write("scorciatoia", "x", link) })
        assertEquals("scorciatoia", write("scorciatoia", "cambiato", full).name)
        assertEquals("cambiato", text(file))
        // un file scritto nella scorciatoia finisce nella cartella vera
        write("altro.txt", "x", into = dir)
        assertEquals(2, list(far.id).size)
        // eliminarla non tocca quello a cui porta
        store.delete(link)
        store.delete(dir)
        assertEquals("cambiato", text(store.entry(file.id)))
    }

    @Test fun sharedDrives() {
        drive.addDrive("0ADcondiviso", "Studio")
        // hanno un posto loro: fra le cartelle dell'utente non si riconoscerebbero
        assertEquals(listOf("Studio"), store.list(store.root).shared.map { it.name })
        assertFalse(list(store.root).any { it.name == "Studio" })
        val d = list(RemoteStore.SHARED).single()
        for (b in listOf<() -> Unit>({ store.createFolder(RemoteStore.SHARED, "x") }, { write("x.txt", "x", into = store.entry(RemoteStore.SHARED)) })) assertEquals(RemoteProblem.FORBIDDEN, problem(b))
        assertEquals("Studio", store.entry(d.id).name)
        assertEquals(emptyList<Any>(), list(d.id))
        val sub = store.createFolder(d.id, "dentro")
        assertEquals("x", text(write("a.txt", "x", into = sub)))
        assertEquals(listOf("a.txt"), list(sub.id).map { it.name })
        for (b in listOf<() -> Unit>({ store.delete(d) }, { store.rename(d, "x") }, { store.delete(store.entry(store.root)) })) assertEquals(RemoteProblem.FORBIDDEN, problem(b))
    }

    @Test fun onlyPickedFiles() {
        val narrow = FakeDrive(scope = DriveAccess.PICKED)
        val s = narrow.store()
        narrow.add("nascosto.txt", "root", "no")
        narrow.add("scelto.txt", "cartella-che-non-si-vede", "sì", mine = true)
        s.check()
        val dir = s.createFolder(s.root, "mia")
        s.write(dir.id, "dentro.txt", 1, "x".byteInputStream())
        assertEquals(setOf("scelto.txt", "mia"), s.list(s.root).entries.map { it.name }.toSet())
        assertEquals(listOf("dentro.txt"), s.list(dir.id).entries.map { it.name })
        val e = s.list(s.root).entries.single { it.name == "scelto.txt" }
        assertEquals("nuovo", String(s.read(s.write(s.root, e.name, 5, "nuovo".byteInputStream(), e).id).readBytes()))
        assertEquals("altro.txt", s.rename(e, "altro.txt").name)
        assertTrue(s.entry(s.root).folder)
        // i Drive condivisi non si chiedono nemmeno
        assertFalse(narrow.http.seen.any { "/drives" in it })
    }

    @Test fun slashesInNames() {
        drive.add("conti 1/2", folder.id, "x")
        drive.add("..", folder.id, "y")
        assertEquals(setOf("conti 1_2", "_"), list().map { it.name }.toSet())
    }

    @Test fun uploadGoesOnWhereItStopped() {
        for (fault in Fault.entries) for (at in 1..3) {
            var n = 0
            drive.http.fault = { if (it.method == "PUT" && "bytes */" !in it.headers["content-range"].orEmpty() && ++n == at) fault else null }
            val size = 12L * 1024 * 1024
            val e = store.write(folder.id, "$fault-$at", size, Noise(size))
            drive.http.fault = { null }
            assertEquals("$fault $at", digest(Noise(size)).toList(), store.read(e.id).use { digest(it) }.toList())
        }
        assertEquals(6, list().size)
        assertTrue("si è chiesto dove si era arrivati", drive.asked > 0)
    }

    @Test fun tokenExpiresInTheMiddle() {
        val e = write("a.txt", "ciao")
        var n = 0
        drive.http.before = { if (it.path.startsWith("/upload") && ++n == 2) drive.tokens.expire(); null }
        val size = 12L * 1024 * 1024
        assertEquals(size, store.write(folder.id, "a.txt", size, Noise(size), e).size)
        drive.http.before = { null }
        drive.tokens.expire()
        assertEquals(1, list().size)
        // tolto dalle impostazioni di Google
        drive.tokens.revoke()
        assertEquals(RemoteProblem.AUTH, problem { list() })
        // un collegamento rifiutato non insiste: ce ne vuole uno nuovo
        drive.tokens.allow()
        store = connect()
    }

    /** Gli errori d'esempio di «Resolve errors». */
    @Test fun errorsOfTheDocumentation() {
        fun error(code: Int, reason: String) = Answer(code, """{"error": {"errors": [{"domain": "global", "reason": "$reason", "message": "…"}], "code": $code, "message": "…"}}""")
        val expected = mapOf(
            (403 to "storageQuotaExceeded") to RemoteProblem.FULL, (403 to "insufficientFilePermissions") to RemoteProblem.FORBIDDEN, (403 to "appNotAuthorizedToFile") to RemoteProblem.FORBIDDEN,
            (403 to "domainPolicy") to RemoteProblem.FORBIDDEN, (403 to "dailyLimitExceeded") to RemoteProblem.BUSY, (403 to "rateLimitExceeded") to RemoteProblem.BUSY,
            (429 to "rateLimitExceeded") to RemoteProblem.BUSY, (404 to "notFound") to RemoteProblem.NOT_FOUND, (401 to "authError") to RemoteProblem.AUTH,
            (500 to "backendError") to RemoteProblem.BUSY, (400 to "badRequest") to RemoteProblem.BROKEN, (403 to "exportSizeLimitExceeded") to RemoteProblem.UNSUPPORTED,
        )
        for ((e, p) in expected) {
            drive.http.before = { if (it.path == "/token") null else error(e.first, e.second) }
            assertEquals("$e", p, problem { store.entry("x") })
        }
        // passa dopo due tentativi: chi chiama non se ne accorge
        var n = 0
        drive.http.before = { if (it.path != "/token" && ++n <= 2) error(403, "userRateLimitExceeded") else null }
        assertEquals(folder.name, store.entry(folder.id).name)
        drive.http.before = { null }
    }
}

class FakeDrive(private val quota: Long = 15L shl 30, scope: String = DriveAccess.ALL) {
    class Item(val id: String, var name: String, val mime: String, var parent: String, val drive: String?, val target: String?, val mine: Boolean) {
        var data = ByteArray(0)
        var revision = 0
        var trashed = false
        /** L'anteprima che Google ne fa, se c'è. */
        var thumb: ByteArray? = null
    }

    private class Upload(val item: Item, val new: Boolean, val size: Int) {
        val data = java.io.ByteArrayOutputStream()
        var done = false
    }

    private val narrow = scope == DriveAccess.PICKED
    val tokens = FakeTokens(scope = scope)
    val items = LinkedHashMap<String, Item>()
    private val drives = LinkedHashMap<String, String>()
    private val uploads = HashMap<String, Upload>()
    private var count = 0
    var asked = 0
        private set
    val http = FakeHttp { c -> synchronized(this) { answer(c) } }
    /** Dove stanno le anteprime: lo stesso servizio, se non si dice altro. */
    var thumbHost: String? = null

    fun store() = DriveStore(tokens.session(http.url), http.url)

    @Synchronized fun add(name: String, parent: String, text: String = "", mime: String = "text/plain", target: String? = null, mine: Boolean = false): Item {
        val drive = items[parent]?.drive ?: parent.takeIf { it in drives }
        return Item("f${++count}", name, if (target != null) SHORTCUT else mime, parent.substringAfter('/'), drive, target?.substringAfter('/'), mine).also { it.data = text.toByteArray(); items[it.id] = it }
    }

    fun addDrive(id: String, name: String) {
        drives[id] = name
    }

    private fun error(code: Int, reason: String) = Answer(code, """{"error": {"errors": [{"domain": "global", "reason": "$reason", "message": "File not found: ."}], "code": $code, "message": "File not found: ."}}""")

    private fun json(i: Item): JsonObject {
        val folder = i.mime == FOLDER
        val google = i.mime.startsWith("application/vnd.google-apps.")
        return JsonObject(
            "id" to JsonText(i.id), "name" to JsonText(i.name), "mimeType" to JsonText(i.mime), "trashed" to JsonBool(i.trashed), "modifiedTime" to JsonText(java.time.Instant.now().toString()),
            "parents" to (if (narrow && !i.mine) null else JsonArray(listOf(JsonText(i.parent)))), "driveId" to i.drive?.let(::JsonText),
            "size" to (if (folder || i.target != null) null else JsonText("${i.data.size}")), "headRevisionId" to (if (google) null else JsonText("r${i.revision}-${i.id}")),
            "shortcutDetails" to i.target?.let { JsonObject("targetId" to JsonText(it), "targetMimeType" to JsonText(items.getValue(it).mime)) },
            "thumbnailLink" to i.thumb?.let { JsonText("${thumbHost ?: http.url}/thumb/${i.id}=s220") },
        )
    }

    private fun ok(o: JsonObject) = Answer(200, Json.compact(o))

    private fun visible(i: Item) = !narrow || i.mine

    private fun trashed(i: Item): Boolean = i.trashed || items[i.parent]?.let(::trashed) == true

    private fun answer(c: Call): Answer {
        if (c.path == "/token") return tokens.answer(c)
        // l'indirizzo di un caricamento vale da solo
        if (c.method == "PUT") return upload(c)
        if (!tokens.allows(c)) return error(401, "authError")
        if (c.path.startsWith("/thumb/")) return items[c.path.substringAfterLast('/').substringBefore('=')]?.thumb?.let { Answer(200, it + c.path.substringAfterLast('=').toByteArray()) } ?: error(404, "notFound")
        val id = c.path.substringAfterLast("/files", "").removePrefix("/").substringBefore('/')
        if (c.path.startsWith("/drive/v3/drives")) {
            if (narrow) return error(403, "insufficientPermissions")
            val all = drives.map { JsonObject("id" to JsonText(it.key), "name" to JsonText(it.value)) }
            return ok(all.firstOrNull { it["id"].text == c.path.substringAfterLast('/') } ?: JsonObject("drives" to JsonArray(all)))
        }
        if (c.path == "/drive/v3/about") return ok(Json.parse("""{"storageQuota": {"limit": "$quota", "usage": "${items.values.sumOf { it.data.size.toLong() }}"}}""") as JsonObject)
        if (id.isEmpty() && c.method == "GET") return search(c)
        val item = items[id]?.takeIf(::visible)
        val body = if (c.body.isEmpty() || c.method == "GET") JsonObject() else c.json
        if (id.isEmpty()) {
            val parent = (body["parents"] as JsonArray).items.single().text!!
            if (parent != "root" && parent !in items && parent !in drives) return error(404, "notFound")
            val new = Item("f${++count}", body["name"].text!!, body["mimeType"].text ?: "application/octet-stream", parent, items[parent]?.drive ?: parent.takeIf { it in drives }, null, true)
            if (!c.path.startsWith("/upload")) return ok(json(new.also { items[it.id] = it }))
            return session(Upload(new, true, c.headers.getValue("x-upload-content-length").toInt()))
        }
        if (item == null) return error(404, "notFound")
        if (c.path.startsWith("/upload")) return session(Upload(item, false, c.headers.getValue("x-upload-content-length").toInt()))
        if (c.method == "PATCH") {
            if (item.trashed && body["trashed"] == null) return error(403, "cannotModifyTrashed")
            body["name"].text?.let { item.name = it }
            if (body["trashed"] == JsonBool(true)) item.trashed = true
            c.query["addParents"]?.let { to ->
                if (generateSequence(to) { items[it]?.parent }.any { it == id }) return error(400, "badRequest")
                item.parent = to
            }
            return ok(json(item))
        }
        if (c.path.endsWith("/export")) return if (item.mime.startsWith("application/vnd.google-apps.")) Answer(200, "convertito") else error(403, "fileNotExportable")
        if (c.query["alt"] == "media") return ranged(c, item.data)
        return ok(json(item).let { if (trashed(item)) it.with("trashed", JsonBool(true)) else it })
    }

    private fun session(u: Upload): Answer {
        if (u.size > quota) return error(403, "storageQuotaExceeded")
        uploads["${++count}"] = u
        return Answer(200, "", "Location" to "${http.url}/upload/drive/v3/files?uploadType=resumable&upload_id=$count")
    }

    private fun upload(c: Call): Answer {
        if (c.headers["authorization"] != null) return error(400, "nonServeIlToken")
        val u = uploads[c.query["upload_id"]] ?: return error(404, "notFound")
        val range = c.headers["content-range"]
        if (range?.startsWith("bytes */") == true) asked++
        if (!u.done) {
            if (range != null && !range.startsWith("bytes */")) {
                assertNull("pezzi multipli di 256 KiB", (c.body.size % 262144).takeIf { it != 0 && u.data.size() + c.body.size < u.size })
                if (range.substringAfter(' ').substringBefore('-').toInt() != u.data.size()) return error(400, "badRequest")
                u.data.write(c.body)
            }
            if (u.data.size() < u.size) return Answer(308, "", *(if (u.data.size() > 0) arrayOf("Range" to "bytes=0-${u.data.size() - 1}") else emptyArray()))
            u.done = true
            u.item.data = u.data.toByteArray()
            u.item.revision++
            items[u.item.id] = u.item
        }
        return ok(json(u.item))
    }

    private fun search(c: Call): Answer {
        val q = Regex("""(?:'([^']+)' in parents and )?(?:name = '((?:[^'\\]|\\.)*)' and )?trashed = false""").matchEntire(c.query["q"] ?: "trashed = false") ?: return error(400, "invalid")
        val parent = q.groups[1]?.value
        val name = q.groups[2]?.value?.replace(Regex("""\\(.)"""), "$1")
        if (parent != null && parent != "root" && parent !in items && parent !in drives) return error(404, "notFound")
        // senza «corpora=drive» le voci mai aperte di un Drive condiviso non arrivano
        val found = items.values.filter { visible(it) && !trashed(it) && (parent == null || it.parent == parent && it.drive == c.query["driveId"]) && (name == null || it.name.equals(name, ignoreCase = true)) }
        val from = c.query["pageToken"]?.toInt() ?: 0
        val page = found.drop(from).take(minOf(400, c.query["pageSize"]!!.toInt()))
        return ok(JsonObject("files" to JsonArray(page.map(::json)), "nextPageToken" to (from + page.size).takeIf { it < found.size }?.let { JsonText("$it") } ))
    }

    companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        const val SHORTCUT = "application/vnd.google-apps.shortcut"

        fun ranged(c: Call, data: ByteArray): Answer {
            val from = c.headers["range"]?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: return Answer(200, data)
            return if (from >= data.size) Answer(416, "") else Answer(206, data.copyOfRange(from, data.size))
        }
    }
}
