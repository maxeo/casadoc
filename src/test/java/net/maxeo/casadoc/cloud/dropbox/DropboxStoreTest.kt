package net.maxeo.casadoc.cloud.dropbox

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
import net.maxeo.casadoc.format.JsonBool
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

/** Il collaudo comune e i casi propri, contro un Dropbox finto scritto dalla specifica pubblica delle API: col servizio vero non è stato provato. */
class DropboxStoreTest : RemoteStoreContract() {
    private val box = FakeDropbox()
    @get:Rule val servers = FakeServers()
    override val large = 12L * 1024 * 1024

    override fun connect(): RemoteStore = box.store()
    override fun wrongCredentials(): RemoteStore = DropboxStore(box.tokens.session(box.http.url, token = "sbagliato"), box.http.url, box.http.url)
    override fun unreachable(): RemoteStore = "http://127.0.0.1:9".let { DropboxStore(box.tokens.session(it), it, it) }
    override fun almostFull(): RemoteStore = FakeDropbox(quota = 1000).store()

    @Test fun thumbnails() {
        val photo = write("Foto.JPG", "x")
        box.items.getValue(photo.id).thumb = "anteprima".toByteArray()
        assertEquals("anteprimaw480h320", store.thumbnail(photo, 320)!!.use { String(it.readBytes()) })
        assertEquals("anteprimaw256h256", store.thumbnail(photo, 200)!!.use { String(it.readBytes()) })
        // un'immagine che Dropbox non sa ridurre, e un tipo che non riduce: senza chiedere
        assertNull(store.thumbnail(write("rotta.png", "y"), 320))
        val text = write("testo.txt", "z")
        val seen = box.http.seen.size
        assertNull(store.thumbnail(text, 320))
        assertNull(store.thumbnail(photo.copy(size = 21L shl 20), 320))
        assertEquals(seen, box.http.seen.size)
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.thumbnail(photo.copy(id = "/non/c'è.jpg"), 320) })
        box.http.before = { if ("thumbnail" in it.path) Answer(429, "") else null }
        assertEquals(RemoteProblem.BUSY, problem { store.thumbnail(photo, 320) })
        box.http.before = { null }
    }

    @Test fun capitalsAreTheSameName() {
        val e = write("Foto.TXT", "x")
        assertEquals("Foto.TXT", e.name)
        assertEquals("Foto.TXT", list().single().name)
        assertEquals(RemoteProblem.EXISTS, problem { write("foto.txt", "y") })
        assertEquals("lo dice la documentazione di move_v2", RemoteProblem.UNSUPPORTED, problem { store.rename(e, "foto.txt") })
        assertEquals("Foto.TXT", store.rename(e, "Foto.TXT").name)
        val dir = store.createFolder(folder.id, "Viaggi È")
        assertEquals("y", text(write("A.txt", "y", into = dir)))
        assertEquals(listOf("A.txt"), list(dir.id).map { it.name })
    }

    @Test fun sameContentIsStillAConflict() {
        val e = write("a.txt", "uguale")
        assertEquals(RemoteProblem.EXISTS, problem { write("a.txt", "uguale") })
        store.delete(e)
        assertEquals(RemoteProblem.CONFLICT, problem { write("a.txt", "uguale", e) })
        assertEquals(emptyList<Any>(), list())
    }

    @Test fun documentsWithoutAFile() {
        box.items["${folder.id}/conti.gsheet"] = FakeDropbox.Item("conti.gsheet", "x".toByteArray(), export = "xlsx")
        val e = list().single()
        assertEquals(listOf("conti.gsheet.xlsx", true, null), listOf(e.name, e.converted, e.size))
        assertEquals("convertito", text(e))
        assertEquals(RemoteProblem.UNSUPPORTED, problem { write(e.name, "y", e) })
        val r = store.rename(e, "spese.gsheet.xlsx")
        assertEquals("spese.gsheet.xlsx", r.name)
        val dir = store.createFolder(folder.id, "d")
        assertEquals("${dir.id}/spese.gsheet", store.move(r, dir.id).id)
    }

    @Test fun uploadGoesOnWhereItStopped() {
        for (fault in Fault.entries) for (at in listOf("append_v2" to 1, "append_v2" to 3, "finish" to 1)) {
            var n = 0
            box.http.fault = { if (it.path.endsWith(at.first) && ++n == at.second) fault else null }
            val size = 12L * 1024 * 1024
            val e = store.write(folder.id, "$fault-$at", size, Noise(size))
            box.http.fault = { null }
            assertEquals("$fault $at", digest(Noise(size)).toList(), store.read(e.id).use { digest(it) }.toList())
        }
        assertEquals(6, list().size)
        // la risposta persa di una sostituzione non è un conflitto con sé stessi
        val e = list().first()
        box.http.fault = { if (it.path.endsWith("finish")) Fault.LOST.also { box.http.fault = { null } } else null }
        assertEquals("nuovo", text(write(e.name, "nuovo", e)))
    }

    @Test fun tokenExpiresInTheMiddle() {
        var n = 0
        box.http.before = { if (it.path.endsWith("append_v2") && ++n == 2) box.tokens.expire(); null }
        val size = 12L * 1024 * 1024
        assertEquals(size, store.write(folder.id, "a", size, Noise(size)).size)
        assertEquals(2, box.tokens.renewals.get())
    }

    @Test fun teamSpace() {
        val team = FakeDropbox(rootSpace = "7")
        team.store().check()
        assertEquals("""{".tag":"root","root":"7"}""", team.lastRoot)
        box.store().check()
        assertEquals(null, box.lastRoot)
    }

    @Test fun errorsOfTheDocumentation() {
        fun error(code: Int, summary: String, vararg h: Pair<String, String>) = Answer(code, """{"error_summary": "$summary/...", "error": {".tag": "x"}}""", *h)
        val expected = mapOf(
            error(409, "path/not_found") to RemoteProblem.NOT_FOUND, error(409, "path/restricted_content") to RemoteProblem.FORBIDDEN, error(409, "path/malformed_path") to RemoteProblem.UNSUPPORTED,
            error(409, "path/insufficient_space") to RemoteProblem.FULL, error(401, "expired_access_token") to RemoteProblem.AUTH, error(401, "missing_scope") to RemoteProblem.AUTH,
            error(429, "too_many_requests", "Retry-After" to "1") to RemoteProblem.BUSY, error(429, "too_many_requests", "Retry-After" to "300") to RemoteProblem.BUSY,
            error(409, "too_many_write_operations") to RemoteProblem.BUSY, error(403, "") to RemoteProblem.FORBIDDEN, Answer(400, "Error in call to API function") to RemoteProblem.BROKEN,
            Answer(500, "") to RemoteProblem.BUSY,
        )
        for ((a, p) in expected) {
            box.http.before = { if (it.path.endsWith("get_metadata")) a else null }
            assertEquals(String(a.body), p, problem { store.entry("/x") })
        }
        box.http.before = { null }
    }

    @Test fun sessionOfAnUploadIsNotAFile() {
        box.http.before = { if (it.path.endsWith("finish")) Answer(409, """{"error_summary": "lookup_failed/not_found/.", "error": {".tag": "lookup_failed"}}""") else null }
        assertEquals(RemoteProblem.BROKEN, problem { write("a.txt", "x") })
        box.http.before = { null }
        assertTrue(list().isEmpty())
        assertFalse(box.http.seen.isEmpty())
    }
}

class FakeDropbox(private val quota: Long = 2L shl 30, private val rootSpace: String = "1") {
    class Item(val name: String, val data: ByteArray?, val rev: String = "a1c10ce0dd78", val export: String? = null) {
        var thumb: ByteArray? = null
    }

    private class Session(val data: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream())

    val tokens = FakeTokens()
    /** Per percorso in minuscolo, come fa Dropbox. */
    val items = java.util.TreeMap<String, Item>()
    private val sessions = HashMap<String, Session>()
    private val cursors = HashMap<String, List<JsonObject>>()
    private var count = 0
    var lastRoot: String? = null
        private set
    val http = FakeHttp { c -> synchronized(this) { answer(c) } }

    fun store() = DropboxStore(tokens.session(http.url), http.url, http.url)

    private fun error(summary: String, detail: String = "") = Answer(409, """{"error_summary": "$summary/..", "error": {".tag": "${summary.substringBefore('/')}"$detail}}""")

    private fun json(path: String, i: Item, tag: Boolean = true) = JsonObject(
        ".tag" to (if (tag) JsonText(if (i.data == null) "folder" else "file") else null), "name" to JsonText(i.name), "id" to JsonText("id:$path"), "path_lower" to JsonText(path), "path_display" to JsonText(path),
        "rev" to i.data?.let { JsonText(i.rev) }, "size" to i.data?.let { JsonNumber(it.size.toLong()) }, "server_modified" to i.data?.let { JsonText(java.time.Instant.now().toString()) },
        "is_downloadable" to i.data?.let { JsonBool(i.export == null) }, "export_info" to i.export?.let { JsonObject("export_as" to JsonText(it)) },
        "content_hash" to i.data?.let { d -> JsonText(ContentHash().also { h -> for (at in d.indices step ContentHash.BLOCK) h.add(d.copyOfRange(at, minOf(d.size, at + ContentHash.BLOCK))) }.value) },
    )

    private fun ok(o: JsonObject) = Answer(200, Json.compact(o))

    private fun answer(c: Call): Answer {
        if (c.path == "/token") return tokens.answer(c)
        if (!tokens.allows(c)) return Answer(401, """{"error_summary": "expired_access_token/...", "error": {".tag": "expired_access_token"}}""")
        if (c.method != "POST") return Answer(400, "solo POST")
        val route = c.path.removePrefix("/2/")
        if (route == "users/get_current_account") return Answer(200, """{"email": "franz@example.com", "root_info": {".tag": "user", "root_namespace_id": "$rootSpace", "home_namespace_id": "1"}}""")
        lastRoot = c.headers["dropbox-api-path-root"]
        if (route == "users/get_space_usage") return Answer(200, """{"used": ${items.values.sumOf { it.data?.size ?: 0 }}, "allocation": {".tag": "individual", "allocated": $quota}}""")
        val arg = c.headers["dropbox-api-arg"]
        if (arg != null) {
            if (c.headers["content-type"] != "application/octet-stream" || arg.any { it !in ' '..'~' }) return Answer(400, "intestazioni sbagliate")
            return content(route.removePrefix("files/"), c, Json.parse(arg) as JsonObject)
        }
        if (c.headers["content-type"] != "application/json") return Answer(400, "tipo sbagliato")
        val o = c.json
        val path = o["path"].text?.lowercase()
        return when (route.removePrefix("files/")) {
            "list_folder" -> {
                if (path == "/") return Answer(400, "la radice è vuota")
                if (path != "" && path !in items) return error("path/not_found")
                if (items[path]?.data != null) return error("path/not_folder")
                page(items.filter { it.key.substringBeforeLast('/') == path }.map { json(it.key, it.value) })
            }
            "list_folder/continue" -> page(cursors.remove(o["cursor"].text) ?: return error("reset"))
            "get_metadata" -> ok(json(path!!, items[path] ?: return error("path/not_found")))
            "create_folder_v2" -> put(o["path"].text!!, null, "path")?.let { return it } ?: ok(JsonObject("metadata" to json(path!!, items.getValue(path), tag = false)))
            "delete_v2" -> {
                val i = items[path] ?: return error("path_lookup/not_found")
                under(path!!).forEach(items::remove)
                ok(JsonObject("metadata" to json(path, i)))
            }
            "move_v2" -> {
                val from = o["from_path"].text!!.lowercase()
                val to = o["to_path"].text!!
                val i = items[from] ?: return error("from_lookup/not_found")
                if (to.lowercase().startsWith("$from/")) return error("cant_move_folder_into_itself")
                val old = under(from).associateWith { items.getValue(it) }
                put(to, i.data, "to", i.export)?.let { return it }
                old.keys.forEach(items::remove)
                for ((k, v) in old) items[to.lowercase() + k.removePrefix(from)] = if (k == from) Item(to.substringAfterLast('/'), v.data, v.rev, v.export) else v
                ok(JsonObject("metadata" to json(to.lowercase(), items.getValue(to.lowercase()))))
            }
            else -> Answer(400, "Unknown API function")
        }
    }

    private fun under(path: String) = items.keys.filter { it == path || it.startsWith("$path/") }

    private fun page(all: List<JsonObject>): Answer {
        val cursor = "c${++count}"
        cursors[cursor] = all.drop(400)
        return ok(JsonObject("entries" to JsonArray(all.take(400)), "cursor" to JsonText(cursor), "has_more" to JsonBool(all.size > 400)))
    }

    private fun put(path: String, data: ByteArray?, where: String, export: String? = null): Answer? {
        val key = path.lowercase()
        items[key]?.let { return error("$where/conflict/" + if (it.data == null) "folder" else "file") }
        items[key] = Item(path.substringAfterLast('/'), data, "a1c10ce0d%04x".format(++count), export)
        return null
    }

    private fun content(route: String, c: Call, o: JsonObject): Answer {
        val path = o["path"].text?.lowercase()
        when (route) {
            "get_thumbnail_v2" -> {
                val r = o["resource"] as JsonObject
                if (r[".tag"].text != "path" || o["format"].text != "jpeg" || o["mode"].text != "bestfit") return Answer(400, "argomenti sbagliati")
                val i = items[r["path"].text] ?: return error("path/not_found")
                return Answer(200, (i.thumb ?: return error("unsupported_image")) + o["size"].text!!.toByteArray())
            }
            "download", "export" -> {
                val i = items[path] ?: return error("path/not_found")
                if (route == "export") return if (i.export == null) error("non_exportable") else Answer(200, "convertito")
                return if (i.export != null) error("unsupported_file") else FakeDrive.ranged(c, i.data ?: return error("path/not_file"))
            }
            "upload_session/start" -> return Answer(200, """{"session_id": "s${++count}"}""").also { sessions["s$count"] = Session() }
        }
        val cursor = o["cursor"] as JsonObject
        val lookup = if (route.endsWith("finish")) "lookup_failed/" else ""
        val s = sessions[cursor["session_id"].text] ?: return error(lookup + "not_found")
        if ((cursor["offset"] as JsonNumber).raw != "${s.data.size()}") return error(lookup + "incorrect_offset", """, "correct_offset": ${s.data.size()}""")
        s.data.write(c.body)
        if (route == "upload_session/append_v2") return Answer(200, "null")
        val commit = o["commit"] as JsonObject
        val to = commit["path"].text!!
        val now = items[to.lowercase()]
        if (s.data.size() > quota) return error("path/insufficient_space")
        val update = (commit["mode"] as? JsonObject)?.get("update").text
        val strict = commit["strict_conflict"] == JsonBool(true)
        val same = now?.data?.contentEquals(s.data.toByteArray()) == true
        if (update != null && (now == null && strict || now != null && now.rev != update && (strict || !same)) || update == null && now != null && (strict || !same)) return error("path/conflict/" + if (now != null && now.data == null) "folder" else "file")
        sessions.remove(cursor["session_id"].text)
        items.remove(to.lowercase())
        put(to, s.data.toByteArray(), "path")
        // sostituendo resta il nome che aveva
        if (now != null) items[to.lowercase()] = items.getValue(to.lowercase()).let { Item(now.name, it.data, it.rev) }
        return ok(json(to.lowercase(), items.getValue(to.lowercase()), tag = false))
    }
}
