package net.maxeo.casadoc.cloud.s3

import net.maxeo.casadoc.cloud.*
import net.maxeo.casadoc.cloud.http.RemoteHttp
import net.maxeo.casadoc.cloud.http.RemoteNode
import net.maxeo.casadoc.cloud.http.percent
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * Un bucket S3, di Amazon o compatibile. Gli id sono le chiavi degli oggetti; una cartella è un prefisso, e finisce con «/».
 *
 * Un oggetto cambia solo quando è arrivato tutto. Per non coprire il lavoro di altri si manda If-Match o If-None-Match, ma alcuni server la
 * ignorano o la rifiutano: perciò si controlla sempre anche prima, e lì fra il controllo e la scrittura resta un istante scoperto.
 * [part] e [copyLimit] sono più piccoli solo nelle prove.
 */
class S3Store internal constructor(account: RemoteAccount, private val part: Int, private val copyLimit: Long) : RemoteStore {
    constructor(account: RemoteAccount) : this(account, 8 * 1024 * 1024, 5L * 1024 * 1024 * 1024)

    private val s3 = S3Client(account)

    override val root = segments(account.field(RemoteField.FOLDER)).joinToString("") { "$it/" }
    override val features = setOf(RemoteFeature.RANGE, RemoteFeature.MOVE)

    override fun check() {
        list(root)
    }

    override fun list(folder: String, next: String?): RemotePage {
        val entries = ArrayList<RemoteEntry>()
        var any = false
        val more = keys(folder, next, true) { key, node ->
            any = true
            val name = key.removePrefix(folder).removeSuffix("/")
            // i nomi che non si possono mostrare (barre doppie) si saltano; la cartella stessa pure
            if (!isName(name) || !key.startsWith(folder)) return@keys
            if (key.endsWith('/')) entries += folder(key)
            else entries += RemoteEntry(key, name, false, node.text("Size")?.toLongOrNull(), node.text("LastModified")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }, etag(node.text("ETag")))
        }
        if (!any && next == null && folder != root) throw RemoteException(RemoteProblem.NOT_FOUND, "cartella che non c'è")
        return RemotePage(entries.distinctBy { it.id }, more)
    }

    /** Una pagina di chiavi sotto [prefix]; [flat] ferma alle cartelle. Torna il segno per il seguito. */
    private fun keys(prefix: String, next: String?, flat: Boolean, max: Int? = null, take: (String, RemoteNode) -> Unit): String? {
        val query = ArrayList<Pair<String, String>>()
        query += "list-type" to "2"
        // senza, un nome con caratteri di controllo renderebbe illeggibile la risposta
        query += "encoding-type" to "url"
        query += "prefix" to prefix
        if (flat) query += "delimiter" to "/"
        if (next != null) query += "continuation-token" to next
        if (max != null) query += "max-keys" to "$max"
        val found = ArrayList<Pair<String, RemoteNode>>()
        val r = s3.xml("GET", "", query, each = setOf("Contents", "CommonPrefixes")) { n ->
            if (found.size > 10_000) throw RemoteException(RemoteProblem.BROKEN, "pagina troppo lunga")
            (n.child("Key") ?: n.child("Prefix"))?.let { found += it.content.toString() to n }
        }
        val encoded = r.text("EncodingType") == "url"
        for ((key, n) in found) take(if (encoded) runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key) else key, n)
        val token = r.text("NextContinuationToken")?.ifEmpty { null }
        if (token != null && token == next) throw RemoteException(RemoteProblem.BROKEN, "elenco che non finisce")
        return if (r.text("IsTruncated") == "true") token else null
    }

    private fun folder(key: String) = RemoteEntry(key, key.trimEnd('/').substringAfterLast('/'), true)

    private fun etag(s: String?) = s?.trim()?.removePrefix("W/")?.trim('"')?.ifEmpty { null }

    private fun folderExists(key: String): Boolean {
        var any = false
        keys(key, null, false, 1) { _, _ -> any = true }
        return any
    }

    override fun entry(id: String): RemoteEntry {
        if (id == root || id.endsWith('/')) return if (id == root || folderExists(id)) folder(id) else throw RemoteException(RemoteProblem.NOT_FOUND, "cartella che non c'è")
        return s3.send("HEAD", id) { r ->
            RemoteEntry(
                id, id.substringAfterLast('/'), false, r.header("Content-Length")?.toLongOrNull(),
                r.header("Last-Modified")?.let { runCatching { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(it)).toEpochMilli() }.getOrNull() },
                etag(r.header("ETag")), r.header("Content-Type")?.substringBefore(';')?.takeIf { it != "binary/octet-stream" },
            )
        }
    }

    private fun entryOrNull(id: String) = try {
        entry(id)
    } catch (e: RemoteException) {
        if (e.problem == RemoteProblem.NOT_FOUND) null else throw e
    }

    /** Il posto è libero (né file né cartella con quel nome), o c'è ancora la voce da sostituire. */
    private fun ready(key: String, replacing: RemoteEntry?) {
        val now = entryOrNull(key)
        if (replacing == null) {
            if (now != null || folderExists("$key/")) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        } else if (now == null || changed(replacing, now)) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    override fun read(id: String, from: Long): InputStream {
        val (call, r) = s3.open("GET", id, headers = if (from > 0) mapOf("Range" to "bytes=$from-") else emptyMap(), accept = setOf(416))
        if (r.code == 416) {
            r.close()
            return ByteArray(0).inputStream()
        }
        return RemoteHttp.content(call, r, from)
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        val key = replacing?.id ?: (folder + checkedName(name))
        ready(key, replacing)
        val data = ExactSource(source, size)
        val condition = if (replacing == null) mapOf("If-None-Match" to "*") else replacing.version?.let { mapOf("If-Match" to "\"$it\"") }.orEmpty()
        try {
            if (size <= part) {
                val bytes = remotely { data.chunk(part) }
                conditional(condition) { s3.send("PUT", key, headers = it + TYPE, body = bytes) {} }
            } else inParts(key, data, replacing, condition)
        } catch (e: RemoteException) {
            throw if (e.problem == RemoteProblem.CONFLICT && replacing == null) RemoteException(RemoteProblem.EXISTS, "c'è già", e) else e
        }
        return entry(key)
    }

    /** Con la condizione; se il server non la conosce, senza: il controllo di prima c'è già stato. */
    private fun conditional(condition: Map<String, String>, send: (Map<String, String>) -> Unit) = try {
        send(condition)
    } catch (e: RemoteException) {
        if (e.problem != RemoteProblem.UNSUPPORTED || condition.isEmpty()) throw e
        send(emptyMap())
    }

    /** Un pezzo per volta in memoria: così si firma e, se serve, si rimanda. I pezzi di un caricamento fallito si tolgono, perché si pagano. */
    private fun inParts(key: String, data: ExactSource, replacing: RemoteEntry?, condition: Map<String, String>) {
        val size = maxOf(part.toLong(), (data.size / 9_900 / MB + 1) * MB)
        if (size > 64 * MB) throw RemoteException(RemoteProblem.UNSUPPORTED, "file troppo grande")
        val upload = start(key)
        try {
            val tags = ArrayList<String>()
            while (data.left > 0) {
                val bytes = remotely { data.chunk(size.toInt()) }
                tags += retried { s3.send("PUT", key, listOf("partNumber" to "${tags.size + 1}", "uploadId" to upload), body = bytes) { r -> r.header("ETag") } ?: throw RemoteException(RemoteProblem.BROKEN, "pezzo senza ETag") }
            }
            ready(key, replacing)
            conditional(condition) { finish(key, upload, tags, it) }
        } catch (e: Exception) {
            tidy { abort(key, upload) }
            throw remote(e)
        }
    }

    /** Un pezzo che non passa si riprova: con un file grande una caduta di rete è probabile, e ricominciare costa. */
    private fun <T> retried(send: () -> T): T {
        repeat(2) { n ->
            try {
                return send()
            } catch (e: RemoteException) {
                if (Thread.currentThread().isInterrupted || e.problem != RemoteProblem.OFFLINE && e.problem != RemoteProblem.BUSY) throw e
                remotely { Thread.sleep(1000L * (n + 1)) }
            }
        }
        return send()
    }

    private fun start(key: String) = s3.xml("POST", key, listOf("uploads" to ""), TYPE).text("UploadId")?.ifEmpty { null } ?: throw RemoteException(RemoteProblem.BROKEN, "caricamento senza codice")

    private fun abort(key: String, upload: String) = s3.send("DELETE", key, listOf("uploadId" to upload)) {}

    private fun finish(key: String, upload: String, tags: List<String>, condition: Map<String, String>) {
        val body = tags.withIndex().joinToString("", "<CompleteMultipartUpload xmlns=\"$NS\">", "</CompleteMultipartUpload>") { (i, t) -> "<Part><PartNumber>${i + 1}</PartNumber><ETag>${xml(t)}</ETag></Part>" }
        s3.xml("POST", key, listOf("uploadId" to upload), condition, body.toByteArray(), patience = 10)
    }

    override fun createFolder(folder: String, name: String): RemoteEntry {
        val key = folder + checkedName(name)
        ready(key, null)
        s3.send("PUT", "$key/", body = ByteArray(0)) {}
        return folder("$key/")
    }

    override fun rename(entry: RemoteEntry, name: String) = relocate(entry, entry.id.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + checkedName(name))

    override fun move(entry: RemoteEntry, folder: String) = relocate(entry, folder + entry.name)

    /** S3 non sa spostare: si copia tutto e si cancella solo quando ogni copia è riuscita. Se una non riesce si tolgono quelle fatte. */
    private fun relocate(entry: RemoteEntry, to: String): RemoteEntry {
        if (to == entry.id.trimEnd('/')) return entry(entry.id)
        if (entry.folder) checkNotInside(entry.id, to)
        val now = entry(entry.id)
        ready(to, null)
        val target = if (entry.folder) "$to/" else to
        val moved = if (entry.folder) everything(entry.id) else listOf(entry.id to (now.size ?: 0))
        val copied = ArrayList<String>()
        try {
            for ((key, size) in moved) {
                val new = target + key.removePrefix(entry.id)
                copy(key, new, size)
                copied += new
            }
        } catch (e: Exception) {
            tidy { deleteAll(copied) }
            throw remote(e)
        }
        deleteAll(moved.map { it.first })
        return entry(target)
    }

    /** Tutti gli oggetti sotto una cartella, con la grandezza. */
    private fun everything(prefix: String): List<Pair<String, Long>> {
        val all = ArrayList<Pair<String, Long>>()
        var next: String? = null
        do {
            next = keys(prefix, next, false) { key, n -> if (key.startsWith(prefix)) all += key to (n.text("Size")?.toLongOrNull() ?: 0) }
            if (all.size > MAX_ENTRIES) throw RemoteException(RemoteProblem.UNSUPPORTED, "cartella troppo grande")
        } while (next != null)
        return all
    }

    private fun copy(from: String, to: String, size: Long) {
        val source = mapOf("x-amz-copy-source" to "/${percent(s3.bucket)}/" + from.split('/').joinToString("/", transform = ::percent))
        if (size <= copyLimit) {
            s3.xml("PUT", to, emptyList(), source, patience = 10)
            return
        }
        // oltre 5 GB una copia sola non si può: a pezzi
        val upload = start(to)
        try {
            val step = maxOf(copyLimit / 5, size / 9_900 + 1)
            val tags = (0 until size step step).mapIndexed { i, at ->
                val range = mapOf("x-amz-copy-source-range" to "bytes=$at-${minOf(at + step, size) - 1}")
                s3.xml("PUT", to, listOf("partNumber" to "${i + 1}", "uploadId" to upload), source + range, patience = 10).text("ETag") ?: throw RemoteException(RemoteProblem.BROKEN, "pezzo senza ETag")
            }
            finish(to, upload, tags, emptyMap())
        } catch (e: Exception) {
            tidy { abort(to, upload) }
            throw remote(e)
        }
    }

    override fun delete(entry: RemoteEntry) {
        if (entry.id == root) throw RemoteException(RemoteProblem.UNSUPPORTED, "la cartella di partenza non si cancella")
        if (entry.folder) deleteAll(everything(entry.id).map { it.first }) else s3.send("DELETE", entry.id) {}
    }

    private fun deleteAll(keys: List<String>) {
        // un nome coi caratteri di controllo non si può scrivere in XML
        val (single, batch) = if (keys.size == 1) keys to emptyList() else keys.partition { k -> k.any { it < ' ' } }
        for (page in batch.chunked(1000)) {
            val body = page.joinToString("", "<Delete xmlns=\"$NS\"><Quiet>true</Quiet>", "</Delete>") { "<Object><Key>${xml(it)}</Key></Object>" }.toByteArray()
            val md5 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(body))
            try {
                val r = s3.xml("POST", "", listOf("delete" to ""), mapOf("Content-MD5" to md5), body, patience = 5)
                r.child("Error")?.let { throw S3Error(200, it.text("Code").orEmpty(), it.text("Message").orEmpty()).exception() }
            } catch (e: RemoteException) {
                // non tutti sanno cancellare a gruppi
                if (e.problem != RemoteProblem.UNSUPPORTED) throw e
                page.forEach { s3.send("DELETE", it) {} }
            }
        }
        single.forEach { s3.send("DELETE", it) {} }
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    override fun space(): RemoteSpace? = null

    override fun close() = s3.close()

    private companion object {
        const val MB = 1024L * 1024
        const val NS = "http://s3.amazonaws.com/doc/2006-03-01/"
        val TYPE = mapOf("Content-Type" to "application/octet-stream")
    }
}
