package net.maxeo.casadoc.web

import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.vault.VaultKit
import java.io.File
import java.io.OutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

internal val HERE: InetAddress = InetAddress.getByName("127.0.0.1")

internal class Answer(val status: Int, val headers: Map<String, List<String>>, val bytes: ByteArray) {
    val text get() = bytes.decodeToString()
    val json get() = Json.parse(text) as JsonObject
    fun header(name: String) = headers[name]?.single()
}

/** Legge una risposta intera; la lunghezza la prende dall'intestazione o dai pezzi, e se manca qualcosa lancia. */
internal fun InputStream.answer(body: Boolean = true): Answer {
    fun line(): String {
        val s = StringBuilder()
        while (true) {
            val c = read()
            check(c >= 0) { "chiuso" }
            if (c == '\n'.code) return s.toString().removeSuffix("\r")
            s.append(c.toChar())
        }
    }
    fun exactly(n: Int) = ByteArray(n).also { b ->
        var at = 0
        while (at < n) at += read(b, at, n - at).also { check(it > 0) { "interrotto" } }
    }
    val status = line().split(' ')[1].toInt()
    val headers = generateSequence { line().ifEmpty { null } }.groupBy({ it.substringBefore(':').lowercase() }, { it.substringAfter(": ") })
    if (!body) return Answer(status, headers, ByteArray(0))
    if (headers["transfer-encoding"] == null) return Answer(status, headers, exactly(headers.getValue("content-length").single().toInt()))
    var all = ByteArray(0)
    while (true) {
        val n = line().toInt(16)
        if (n > 0) all += exactly(n)
        check(line().isEmpty())
        if (n == 0) return Answer(status, headers, all)
    }
}

/** Manda [text] così com'è, e legge quello che torna. */
internal fun raw(port: Int, text: String, body: Boolean = true): Answer = Socket(HERE, port).use { s ->
    s.soTimeout = 20_000
    s.getOutputStream().write(text.toByteArray(Charsets.ISO_8859_1))
    s.getInputStream().buffered().answer(body)
}

/** Un browser di prova: si ricorda dei biscotti e del segno, e si presenta come quello vero. */
internal class Browser(val port: Int, val agent: String = "Mozilla/5.0 (Windows NT 10.0) Chrome/143.0 Safari/537.36") {
    val cookies = LinkedHashMap<String, String>()
    var sign: String? = null
    val origin get() = "http://127.0.0.1:$port"

    fun send(method: String, path: String, body: ByteArray? = null, vararg headers: Pair<String, String>): Answer {
        val lines = LinkedHashMap<String, String>()
        lines["Host"] = "127.0.0.1:$port"
        lines["User-Agent"] = agent
        lines["Connection"] = "close"
        if (cookies.isNotEmpty()) lines["Cookie"] = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        if (body != null) lines["Content-Length"] = "${body.size}"
        for ((k, v) in headers) lines[k] = v
        return Socket(HERE, port).use { s ->
            s.soTimeout = 60_000
            val out = s.getOutputStream()
            out.write("$method $path HTTP/1.1\r\n${lines.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }}\r\n".toByteArray(Charsets.ISO_8859_1))
            body?.let(out::write)
            s.getInputStream().buffered().answer(method != "HEAD")
        }.also { a ->
            for (c in a.headers["set-cookie"].orEmpty()) c.substringBefore(';').let { cookies[it.substringBefore('=')] = it.substringAfter('=') }
        }
    }

    fun get(path: String, vararg query: Pair<String, String>, headers: List<Pair<String, String>> = emptyList()) = send("GET", path + query(query.toList()), null, *headers.toTypedArray())

    fun post(path: String, body: JsonObject = JsonObject(), vararg headers: Pair<String, String>) =
        send("POST", path, Json.compact(body).toByteArray(), "Content-Type" to "application/json", "Origin" to origin, *listOfNotNull(sign?.let { "X-CasaDoc" to it }).toTypedArray(), *headers)

    /** Comincia un arrivo; [how] dice che cosa fare di un nome già preso. */
    fun part(at: String, name: String, size: Long, how: String = "both", batch: String? = null) =
        post("/api/part", JsonObject("at" to JsonText(at), "name" to JsonText(name), "size" to JsonNumber(size), "how" to JsonText(how), "batch" to batch?.let(::JsonText)))

    fun fill(id: String, from: Long, bytes: ByteArray) =
        send("POST", "/api/upload" + query(listOf("id" to id, "from" to "$from")), bytes, "Content-Type" to "application/octet-stream", "Origin" to origin, "X-CasaDoc" to sign.orEmpty())

    fun upload(at: String, name: String, bytes: ByteArray, how: String = "both", batch: String? = null): Answer = part(at, name, bytes.size.toLong(), how, batch).let { a -> a.json["id"].text?.let { fill(it, 0, bytes) } ?: a }

    /** La cornice di un file: niente biscotti, niente segno, un'origine che non è di nessuno. */
    fun framed(id: String, path: String = "", method: String = "GET") = Browser(port).send(method, "/view/$id/$path", null, "Origin" to "null")

    fun login(password: String): JsonObject = post("/api/login", JsonObject("password" to JsonText(password))).json.also { a -> a["sign"].text?.let { sign = it } }

    /** Nome e posto di quello che c'è in [at]. */
    fun list(at: String): Map<String, String> = items(get("/api/list", "at" to at).also { check(it.status == 200) { "$at: ${it.status} ${it.text}" } })

    companion object {
        fun query(all: List<Pair<String, String>>) = if (all.isEmpty()) "" else all.joinToString("&", "?") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }

        fun items(a: Answer): Map<String, String> = (a.json["items"] as JsonArray).items.associate { (it as JsonObject)["name"].text!! to it["at"].text!! }
    }
}

internal fun ats(vararg at: String, to: String? = null) = JsonObject("at" to JsonArray(at.map(::JsonText)), "to" to to?.let(::JsonText))

/** Un telefono di prova intero: libreria con la sua cassaforte, memoria, e il server vero acceso su 127.0.0.1. */
internal class WebKit(root: File, port: Int = 0, picture: (File, Int) -> ByteArray? = { _, _ -> byteArrayOf(1, 2, 3) }, code: (String) -> List<String>? = { listOf("10", "01") }) : AutoCloseable {
    val time = AtomicLong(1_000_000)
    val vault = VaultKit(File(root, "app"))
    val library get() = vault.library
    val phone = File(root, "phone").also { it.mkdirs() }
    val second = File(root, "card").also { it.mkdirs() }
    val outside = File(root, "outside").also { it.mkdirs() }
    var memories = listOf(Memory(phone, "Memoria interna"))
    var entry = Entry.PASSWORD
    var password: String? = "cavallo-pila-graffetta"
    var held: (Set<String>) -> UiText? = { null }
    var recording: String? = null
    var locked: Set<String> = emptySet()
    var leaves: (File) -> Leaves? = { null }
    val changed: MutableList<File> = Collections.synchronizedList(ArrayList())
    val work = File(root, "work").also(WorkFiles::start)
    val access = Access({ entry }, { password }, time::get)
    private val volumeOf = { f: File -> if (f.startsWith(second)) second else phone }
    val uploads = Uploads(time::get)
    private fun asset(name: String) = File("src/main/assets/$name").takeIf { it.isFile }?.readBytes()
    val pictures: MutableList<File> = Collections.synchronizedList(ArrayList())
    /** Quello che è arrivato allo schermo dell'app. */
    val screen: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val screens = object : Screens {
        override fun start(guest: Guest, width: Int, height: Int, dpi: Int, take: Boolean) = JsonObject().also { screen += "start ${guest.id} $width $height $dpi $take" }
        override fun stop(guest: Guest) { screen += "stop ${guest.id}" }
        override fun input(guest: Guest, body: JsonObject) { screen += "input ${guest.id}" }
        override fun frames(guest: Guest, out: OutputStream) { screen += "frames ${guest.id}"; out.write("immagini".toByteArray()) }
    }
    val site: WebSite
    val server: HttpServer

    init {
        lateinit var s: HttpServer
        site = WebSite({ s.host }, access, listOf(
            DocumentShelf(library, { held(it) }, {}, { it in locked }) { it == recording },
            PhoneShelf({ memories }, listOf(File(root, "app"), File(phone, "Android/media/net.maxeo.casadoc")), FileOperations(volumeOf), { Trashing(volumeOf, phone, null) }, { changed += it }),
        ), { entry }, { true }, { File("src/main/assets/web-access/$it").readBytes() }, ::webTexts, code, { f, side -> pictures += f; picture(f, side) }, time::get, uploads, Frames({ asset("viewer/$it") }, { asset("editor/$it") }, { asset("web-access/frame/$it")!! }), leaves = { leaves(it) }, screens = screens)
        s = HttpServer(HERE, port, framed = { it.startsWith(Openings.WAY) }, handle = site::handle)
        server = s
    }

    /** Un browser già entrato. */
    fun inside() = Browser(server.port).also {
        time.addAndGet(Access.PAUSE)
        check(it.login(password!!)["sign"] != null)
    }

    override fun close() {
        server.close()
        site.close()
    }
}

internal fun JsonObject.yes(name: String) = (this[name] as? JsonBool)?.value == true
