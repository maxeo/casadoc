package net.maxeo.casadoc.photoedit.zip

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Un file ZIP arrivato da chiunque: di ogni voce si legge solo quanto ci si aspetta. */
internal class Pack(file: File) : Closeable {
    val zip = try {
        ZipFile(file)
    } catch (e: IllegalArgumentException) {
        throw IOException(e)
    }

    fun has(name: String) = zip.getEntry(name)?.isDirectory == false

    fun stream(name: String): InputStream = zip.getInputStream(zip.getEntry(name) ?: throw IOException("manca $name"))

    /** Tutta la voce [name], che non può passare [most] byte: quanto pesa davvero lo dice solo leggerla. */
    fun bytes(name: String, most: Int): ByteArray = stream(name).use { s ->
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(1 shl 16)
        var n = s.read(part)
        while (n >= 0) {
            if (out.size() + n > most) throw IOException("$name è troppo grande")
            out.write(part, 0, n)
            n = s.read(part)
        }
        out.toByteArray()
    }

    fun json(name: String) = try {
        Json.parse(bytes(name, 64 shl 20).toString(Charsets.UTF_8)) as? JsonObject
    } catch (e: JsonException) {
        throw IOException(e)
    }

    fun xml(name: String, most: Int): XmlNode = try {
        Xml.parse(bytes(name, most).inputStream())
    } catch (e: UnreadableException) {
        throw IOException(e)
    }

    override fun close() = zip.close()
}

/** Scrive uno ZIP e si ricorda la somma di ogni voce, per firmare i dati nostri. */
internal class PackWriter(out: OutputStream) : Closeable {
    private val zip = ZipOutputStream(out)
    private val sums = java.util.TreeMap<String, Long>()

    fun stored(name: String, data: ByteArray) {
        val e = ZipEntry(name)
        e.method = ZipEntry.STORED
        e.size = data.size.toLong()
        e.compressedSize = e.size
        e.crc = CRC32().apply { update(data) }.value
        zip.putNextEntry(e)
        zip.write(data)
        zip.closeEntry()
        sums[name] = e.crc
    }

    /** [level] 0: è già compresso. */
    fun entry(name: String, level: Int = Deflater.DEFAULT_COMPRESSION, write: (OutputStream) -> Unit) {
        zip.setLevel(level)
        val e = ZipEntry(name)
        zip.putNextEntry(e)
        // chi scrive può chiudere il suo flusso, ma non lo ZIP
        write(object : OutputStream() {
            override fun write(b: Int) = zip.write(b)
            override fun write(b: ByteArray, from: Int, size: Int) = zip.write(b, from, size)
        })
        zip.closeEntry()
        sums[name] = e.crc
    }

    /** I nostri dati, in fondo: il progetto, e i punti che nelle altre voci non ci sono uguali; [places] dice dove stanno quelli che ci sono. */
    fun own(p: PhotoProject, store: PixelStore, places: Map<String, JsonObject>, folder: File) {
        val seal = OwnData.seal(sums)
        val refs = p.all.flatMap { listOfNotNull((it.content as? Picture)?.pixels, it.mask?.pixels) }.distinctBy { it.name }
        val all = refs.map { it to (places[it.name] ?: JsonObject("file" to JsonText(OwnData.FOLDER + it.name))) }
        for ((r, place) in all) place["file"].text?.let { name -> entry(name, 0) { out -> store.single(r, folder).inputStream().use { it.copyTo(out, 1 shl 16) } } }
        entry(OwnData.PROJECT) { it.write(Json.compact(JsonObject("seal" to JsonNumber(seal), "project" to ProjectJson.write(p), "pixels" to JsonArray(all.map { (r, place) -> place.with("name", JsonText(r.name)) }))).toByteArray()) }
    }

    override fun close() = zip.close()
}

/** Quello che serve a riaprire qui un file com'era; vale solo se nessun altro programma ne ha cambiato il resto. */
internal object OwnData {
    const val FOLDER = "casadoc/"
    const val PROJECT = "casadoc/project.json"

    fun seal(sums: Map<String, Long>): Long {
        val c = CRC32()
        for ((name, sum) in sums.toSortedMap()) c.update("$name:$sum\n".toByteArray())
        return c.value
    }

    /** Il progetto, o null se non c'è o non vale più. [native] rilegge dalle altre voci i punti di un livello. */
    fun read(pack: Pack, store: PixelStore, width: Int, height: Int, native: (JsonObject, PixelRef) -> PixelRef): PhotoProject? = try {
        if (!pack.has(PROJECT)) null else {
            val o = pack.json(PROJECT)!!
            val sums = HashMap<String, Long>()
            for (e in pack.zip.entries()) if (!e.isDirectory && !e.name.startsWith(FOLDER)) sums[e.name] = e.crc
            if ((o["seal"] as? JsonNumber)?.raw?.toLongOrNull() != seal(sums)) null else restore(o, width, height) { place, r -> place["file"].text?.let { name -> store.adopt(r) { target -> pack.stream(name).use { s -> target.outputStream().use { s.copyTo(it, 1 shl 16) } } } } ?: native(place, r) }
        }
    } catch (e: Exception) {
        // dati nostri rovinati: ci sono sempre i livelli del file
        null
    }

    /** Il progetto scritto in [o]; [read] dà i punti di un livello, da dove dice il suo posto. */
    fun restore(o: JsonObject, width: Int, height: Int, read: (JsonObject, PixelRef) -> PixelRef): PhotoProject {
        val p = ProjectJson.read(o["project"] ?: throw IOException("dati"))
        if (p.width != width || p.height != height) throw IOException("misure")
        val places = (o["pixels"] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>().associateBy { it["name"].text }
        val fresh = HashMap<String, PixelRef>()
        fun pixels(r: PixelRef) = fresh.getOrPut(r.name) {
            val place = places[r.name] ?: throw IOException("punti")
            val got = read(place, r)
            if (got.width != r.width || got.height != r.height) throw IOException("punti")
            got.copy(clear = r.clear)
        }
        fun layer(l: Layer): Layer = l.copy(content = when (val c = l.content) {
            is Picture -> c.copy(pixels = pixels(c.pixels))
            is Group -> c.copy(layers = c.layers.map(::layer))
            is Adjust -> c
        }, mask = l.mask?.let { it.copy(pixels = pixels(it.pixels)) })
        return p.copy(layers = p.layers.map(::layer))
    }
}
