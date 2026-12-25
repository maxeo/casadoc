package net.maxeo.casadoc.cloud.onedrive

import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.RemoteStoreContract
import net.maxeo.casadoc.cloud.google.FakeDrive
import net.maxeo.casadoc.cloud.oauth.Answer
import net.maxeo.casadoc.cloud.oauth.Call
import net.maxeo.casadoc.cloud.oauth.FakeHttp
import net.maxeo.casadoc.cloud.oauth.FakeServers
import net.maxeo.casadoc.cloud.oauth.FakeTokens
import net.maxeo.casadoc.cloud.oauth.Fault
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Il collaudo comune e i casi propri, contro un Microsoft Graph finto scritto dalla documentazione: col servizio vero non è stato provato. */
class OneDriveStoreTest : RemoteStoreContract() {
    private val graph = FakeGraph()
    @get:Rule val servers = FakeServers()
    override val large = 12L * 1024 * 1024
    override val names get() = super.names.filter { n -> n.none { it in "\"*:<>?/\\|" } }

    override fun connect(): RemoteStore = graph.store()
    override fun wrongCredentials(): RemoteStore = OneDriveStore(graph.tokens.session(graph.http.url, token = "sbagliato"), graph.base)
    override fun unreachable(): RemoteStore = OneDriveStore(graph.tokens.session("http://127.0.0.1:9"), "http://127.0.0.1:9")
    override fun almostFull(): RemoteStore = FakeGraph(quota = 1000).store()

    @Test fun thumbnails() {
        val photo = write("foto.jpg", "x")
        val item = graph.items.values.first { it.name == "foto.jpg" }
        item.thumb = "anteprima".toByteArray()
        // l'anteprima sta su un altro server, come il contenuto: lì il token non va
        assertEquals("anteprimac320x320", store.thumbnail(photo, 320)!!.use { String(it.readBytes()) })
        assertNull(store.thumbnail(write("b.txt", "y"), 320))
        assertNull(store.thumbnail(folder, 320))
        graph.http.before = { if ("/thumbnails/" in it.path) Answer(429, "") else null }
        assertEquals(RemoteProblem.BUSY, problem { store.thumbnail(photo, 320) })
        graph.http.before = { if ("/thumbnails/" in it.path) Answer(403, """{"error": {"code": "accessDenied"}}""") else null }
        assertEquals(RemoteProblem.FORBIDDEN, problem { store.thumbnail(photo, 320) })
        graph.http.before = { null }
    }

    @Test fun namesOneDriveRefuses() {
        val e = write("a.txt", "x")
        for (n in listOf("a:b", "a*", "chi?", "\"a\"", "a<b", "a|b", "a\\b", " a", "a ", "CON", "com1.txt", "~\$doc.docx", "x_vti_y", "desktop.ini", ".lock")) {
            assertEquals(n, RemoteProblem.UNSUPPORTED, problem { write(n, "x") })
            assertEquals(n, RemoteProblem.UNSUPPORTED, problem { store.rename(e, n) })
        }
        assertEquals(RemoteProblem.UNSUPPORTED, problem { store.createFolder(folder.id, "cartella.") })
        assertEquals("console.txt", write("console.txt", "x").name)
        assertEquals(2, list().size)
    }

    @Test fun capitalsCanChange() {
        val e = write("Foto.txt", "x")
        assertEquals(RemoteProblem.EXISTS, problem { write("foto.TXT", "y") })
        assertEquals("foto.txt", store.rename(e, "foto.txt").name)
    }

    @Test fun foldersOfOthers() {
        graph.addDrive("b!altro")
        val there = graph.add("condivisa", "root", null, drive = "b!altro")
        graph.add("dentro.txt", there.id, "loro", drive = "b!altro")
        graph.add("Loro cartella", folder.id, null, remote = there)
        val link = list().single()
        assertTrue(link.folder)
        assertEquals("Loro cartella", store.entry(link.id).name)
        assertEquals("loro", text(list(link.id).single()))
        val mine = write("mio.txt", "x", into = link)
        assertEquals("x", text(store.entry(mine.id)))
        assertEquals(2, list(link.id).size)
        assertEquals("da un disco all'altro no", RemoteProblem.UNSUPPORTED, problem { store.move(mine, folder.id) })
        store.delete(link)
        assertEquals("tolto il collegamento, non la cartella", "loro", String(graph.items.values.single { it.name == "dentro.txt" }.data!!))
    }

    @Test fun metadataIsNotAConflict() {
        val e = write("a.txt", "x")
        // un cambio di soli dati (una condivisione) muove l'eTag, non il cTag
        graph.items.values.single { it.name == "a.txt" }.etag++
        assertEquals("y", text(write("a.txt", "y", e)))
    }

    @Test fun uploadGoesOnWhereItStopped() {
        for (fault in Fault.entries) for (at in 1..3) {
            var n = 0
            graph.http.fault = { if (it.method == "PUT" && ++n == at) fault else null }
            val size = 12L * 1024 * 1024
            val e = store.write(folder.id, "$fault-$at", size, Noise(size))
            graph.http.fault = { null }
            assertEquals("$fault $at", digest(Noise(size)).toList(), store.read(e.id).use { digest(it) }.toList())
        }
        assertEquals(6, list().size)
    }

    @Test fun changedDuringALongUpload() {
        val e = write("a.txt", "prima")
        var n = 0
        graph.http.before = { if (it.method == "PUT" && ++n == 2) graph.items.values.single { i -> i.name == "a.txt" }.run { data = "altro".toByteArray(); ctag++ }; null }
        val size = 12L * 1024 * 1024
        assertEquals(RemoteProblem.CONFLICT, problem { store.write(folder.id, "a.txt", size, Noise(size), e) })
        graph.http.before = { null }
        assertEquals("altro", text(e))
        assertTrue("il caricamento lasciato a metà si toglie", graph.uploads.isEmpty())
    }

    @Test fun tokenIsRenewedAndKept() {
        var saved = ""
        val s = OneDriveStore(graph.tokens.session(graph.http.url) { saved = it }, graph.base)
        s.check()
        graph.tokens.expire()
        s.check()
        assertEquals(graph.tokens.refresh, saved)
        // con quello conservato si rientra
        OneDriveStore(graph.tokens.session(graph.http.url, token = saved), graph.base).check()
    }

    @Test fun listDoesNotLeaveMicrosoft() {
        assertEquals(RemoteProblem.BROKEN, problem { store.list(folder.id, "https://example.org/v1.0/x") })
    }

    /** L'errore d'esempio della guida ai limiti, e i codici della pagina degli errori. */
    @Test fun errorsOfTheDocumentation() {
        fun error(code: Int, reason: String, vararg h: Pair<String, String>) = Answer(code, """{"error": {"code": "$reason", "innerError": {"code": "$code"}, "message": "Please retry again later."}}""", *h)
        val expected = mapOf(
            error(429, "TooManyRequests", "Retry-After" to "10") to RemoteProblem.BUSY, error(503, "serviceNotAvailable") to RemoteProblem.BUSY, error(507, "insufficientStorage") to RemoteProblem.FULL,
            error(403, "accessDenied") to RemoteProblem.FORBIDDEN, error(423, "locked") to RemoteProblem.FORBIDDEN, error(404, "itemNotFound") to RemoteProblem.NOT_FOUND,
            error(409, "nameAlreadyExists") to RemoteProblem.EXISTS, error(412, "resourceModified") to RemoteProblem.CONFLICT, error(401, "InvalidAuthenticationToken") to RemoteProblem.AUTH,
            error(400, "invalidRequest") to RemoteProblem.BROKEN,
        )
        for ((a, p) in expected) {
            graph.http.before = { if (it.path == "/token") null else a }
            assertEquals(String(a.body), p, problem { store.entry("x") })
        }
        graph.http.before = { null }
        assertFalse(problem { store.entry("x") } == null)
    }
}

class FakeGraph(private val quota: Long = 5L shl 30) {
    class Item(val id: String, var name: String, var data: ByteArray?, var parent: String, val drive: String, val remote: Item?) {
        var etag = 1
        var ctag = 1
        var thumb: ByteArray? = null
    }

    class Upload(val finish: (ByteArray) -> Answer) {
        val data = java.io.ByteArrayOutputStream()
    }

    val tokens = FakeTokens(rotate = true)
    val items = LinkedHashMap<String, Item>()
    val uploads = java.util.concurrent.ConcurrentHashMap<String, Upload>()
    private val downloads = HashMap<String, ByteArray>()
    private var count = 0
    val http = FakeHttp { c -> synchronized(this) { answer(c) } }
    val base = "${http.url}/v1.0"

    init {
        addDrive(MINE)
    }

    fun store() = OneDriveStore(tokens.session(http.url), base)

    fun addDrive(id: String) {
        items["$id!root"] = Item("$id!root", "root", null, "", id, null)
    }

    @Synchronized fun add(name: String, parent: String, text: String?, drive: String = MINE, remote: Item? = null): Item =
        Item("$drive!${++count}", name, text?.toByteArray(), if (parent == "root") "$drive!root" else parent, drive, remote).also { items[it.id] = it }

    private fun error(code: Int, reason: String) = Answer(code, """{"error": {"code": "$reason", "message": "…"}}""")

    private fun json(i: Item): JsonObject = JsonObject(
        "id" to JsonText(i.id), "name" to JsonText(i.name), "eTag" to JsonText("${i.id},${i.etag}"), "cTag" to i.data?.let { JsonText("c:${i.id},${i.ctag}") },
        "size" to JsonNumber((i.data?.size ?: 0).toLong()), "lastModifiedDateTime" to JsonText(java.time.Instant.now().toString()), "parentReference" to JsonObject("driveId" to JsonText(i.drive), "id" to JsonText(i.parent)),
        "file" to i.data?.let { JsonObject("mimeType" to JsonText("text/plain")) }, "folder" to (if (i.data == null && i.remote == null) JsonObject("childCount" to JsonNumber(0L)) else null), "remoteItem" to i.remote?.let(::json),
    )

    private fun ok(i: Item, code: Int = 200) = Answer(code, Json.compact(json(i)))

    private fun child(parent: Item, name: String) = items.values.firstOrNull { it.parent == parent.id && it.name.equals(name, ignoreCase = true) }

    private fun answer(c: Call): Answer {
        if (c.path == "/token") return tokens.answer(c)
        if (c.path.startsWith("/up/")) return upload(c, c.path.substringAfterLast('/'))
        if (c.path.startsWith("/dl/")) return if (c.headers["authorization"] != null) error(401, "unauthenticated") else FakeDrive.ranged(c, downloads.getValue(c.path.substringAfterLast('/')))
        if (!tokens.allows(c)) return error(401, "InvalidAuthenticationToken")
        val m = Regex("/v1.0/(me/drive|drives/([^/]+))(?:/(root|items/([^/:]+)))?(?::/([^:]+?)(?::(?=/)|$))?(/.+)?", RegexOption.DOT_MATCHES_ALL).matchEntire(c.path) ?: return error(400, "invalidRequest")
        val drive = m.groupValues[2].ifEmpty { MINE }
        if (m.groupValues[3].isEmpty()) return Answer(200, """{"id": "$drive", "quota": {"total": $quota, "used": ${items.values.sumOf { it.data?.size ?: 0 }}}}""")
        val at = items[m.groupValues[4].ifEmpty { "$drive!root" }]?.takeIf { it.drive == drive } ?: return error(404, "itemNotFound")
        val name = m.groups[5]?.value
        val item = if (name == null) at else child(at, name)
        if (m.groupValues[6].startsWith("/thumbnails/0/") && m.groupValues[6].endsWith("/content")) {
            downloads["${++count}"] = (item?.thumb ?: return error(404, "itemNotFound")) + m.groupValues[6].split('/')[3].toByteArray()
            return Answer(302, "", "Location" to "${http.url}/dl/$count")
        }
        when (m.groupValues[6]) {
            "/children" -> return if (c.method == "POST") {
                val o = c.json
                if (child(at, o["name"].text!!) != null) error(409, "nameAlreadyExists") else ok(add(o["name"].text!!, at.id, null, drive), 201)
            } else {
                if (at.data != null) return error(400, "invalidRequest")
                val all = items.values.filter { it.parent == at.id }
                val from = c.query["\$skiptoken"]?.toInt() ?: 0
                val page = all.drop(from).take(c.query["\$top"]?.toInt() ?: 200)
                Answer(200, Json.compact(JsonObject("value" to JsonArray(page.map(::json)), "@odata.nextLink" to (from + page.size).takeIf { it < all.size }?.let { JsonText("$base/${c.path.removePrefix("/v1.0/")}?\$skiptoken=$it") })))
            }
            "/content" -> return if (c.method == "PUT") save(at, name, item, c.body, c.query["@microsoft.graph.conflictBehavior"] ?: "replace") else {
                downloads["${++count}"] = item?.data ?: return error(404, "itemNotFound")
                Answer(302, "", "Location" to "${http.url}/dl/$count")
            }
            "/createUploadSession" -> {
                val behavior = (c.json["item"] as JsonObject)["@microsoft.graph.conflictBehavior"].text!!
                if (item != null && c.headers["if-match"].let { it != null && it != "c:${item.id},${item.ctag}" && it != "${item.id},${item.etag}" }) return error(412, "resourceModified")
                if (name != null && item != null && behavior == "fail") return error(409, "nameAlreadyExists")
                uploads["u${++count}"] = Upload { save(at, name, item, it, behavior) }
                return Answer(200, """{"uploadUrl": "${http.url}/up/u$count", "expirationDateTime": "2026-12-29T09:21:55.523Z"}""")
            }
        }
        if (item == null) return error(404, "itemNotFound")
        when (c.method) {
            "DELETE" -> {
                fun gone(i: Item): Unit = items.values.filter { it.parent == i.id }.forEach(::gone).also { items.remove(i.id) }
                gone(item)
                return Answer(204, "")
            }
            "PATCH" -> {
                val to = (c.json["parentReference"] as? JsonObject)?.get("id").text ?: item.parent
                val called = c.json["name"].text ?: item.name
                if (to == "root") return error(400, "invalidRequest")
                if (generateSequence(to) { items[it]?.parent }.any { it == item.id }) return error(400, "invalidRequest")
                if (child(items.getValue(to), called).let { it != null && it !== item }) return error(409, "nameAlreadyExists")
                item.name = called
                item.parent = to
                item.etag++
            }
        }
        return ok(item)
    }

    /** Come gli esempi della guida, la risposta di un caricamento non ha il cTag né il disco. */
    private fun save(at: Item, name: String?, item: Item?, data: ByteArray, behavior: String): Answer {
        if (data.size > quota) return error(507, "insufficientStorage")
        val now = if (name == null) item else child(at, name)
        if (name != null && now != null && behavior == "fail") return error(409, "nameAlreadyExists")
        val i = now ?: Item("${at.drive}!${++count}", name!!, null, at.id, at.drive, null).also { items[it.id] = it }
        i.data = data
        i.ctag++
        i.etag++
        return Answer(if (now == null) 201 else 200, Json.compact(json(i).without("cTag").without("eTag").without("parentReference")))
    }

    private fun upload(c: Call, id: String): Answer {
        if (c.headers["authorization"] != null) return error(401, "unauthenticated")
        val u = uploads[id] ?: return error(404, "itemNotFound")
        if (c.method == "DELETE") return Answer(204, "").also { uploads.remove(id) }
        if (c.method == "PUT") {
            val (from, _, size) = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(c.headers.getValue("content-range"))!!.destructured
            if (from.toInt() != u.data.size()) return error(416, "invalidRange")
            if (size.toInt() != from.toInt() + c.body.size && c.body.size % 327680 != 0) return error(400, "invalidRequest")
            u.data.write(c.body)
            if (u.data.size() == size.toInt()) return u.finish(u.data.toByteArray()).also { uploads.remove(id) }
        }
        return Answer(if (c.method == "GET") 200 else 202, """{"expirationDateTime": "2026-12-29T09:21:55.523Z", "nextExpectedRanges": ["${u.data.size()}-"]}""")
    }

    private companion object {
        const val MINE = "MIO"
    }
}
