package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.pow

/** glTF e GLB: la forma, i colori di base e la loro immagine. Metri e asse Y in alto diventano millimetri e asse Z in alto. */
class GltfReader private constructor(private val file: ContentInput, private val limit: Int) {
    private lateinit var root: JsonObject
    private var binary = 0L to 0L
    private val inline = HashMap<Int, ByteArray>()
    private val builder = MeshBuilder(limit)
    private val textures = ArrayList<PageResource>()
    private val textureOf = HashMap<Int, Int>()
    private var visits = 0
    private var skipped = false

    private fun read(): Model {
        val head = ByteArray(12)
        val glb = file.length() >= 20 && file.run { readFully(head); String(head, 0, 4, Charsets.ISO_8859_1) == "glTF" }
        val text = if (glb) chunks() else {
            if (file.length() > MAX_TEXT) throw UnreadableException(tr(R.string.common_file_too_large_here))
            bytes(0, file.length().toInt())
        }
        root = try {
            Json.parse(text.toString(Charsets.UTF_8).trimEnd('\u0000', ' ')) as? JsonObject ?: damaged()
        } catch (_: JsonException) {
            damaged()
        }
        val needed = root.list("extensionsRequired").mapNotNull { it.text }
        if (needed.any { "draco" in it || "meshopt" in it }) throw UnreadableException(tr(R.string.model_compressed, needed.first { "draco" in it || "meshopt" in it }))
        if (root.list("buffers").any { b -> (b as? JsonObject)?.get("uri").text?.startsWith("data:") == false }) throw UnreadableException(tr(R.string.model_other_files))
        val nodes = root.list("nodes")
        val scene = root.list("scenes").getOrNull(root.int("scene") ?: 0) as? JsonObject
        val top = scene?.list("nodes")?.mapNotNull(::whole) ?: nodes.indices.toList()
        for (n in top) node(n, UPRIGHT, 0)
        return Model(builder.build(), listOfNotNull((root["asset"] as? JsonObject)?.get("generator").text?.let { Fact(tr(R.string.common_program), it.take(100)) }),
            builder.warnings() + listOfNotNull(tr(R.string.model_parts_hidden).takeIf { skipped }), textures)
    }

    /** I pezzi di un GLB: il testo, e dove comincia e quanto è lungo il blocco dei numeri. */
    private fun chunks(): ByteArray {
        var at = 12L
        var text: ByteArray? = null
        while (at + 8 <= file.length()) {
            val h = ByteBuffer.wrap(bytes(at, 8)).order(ByteOrder.LITTLE_ENDIAN)
            val size = h.getInt(0).toLong() and 0xffffffffL
            val type = h.getInt(4)
            at += 8
            if (type == 0x4e4f534a && text == null) {
                if (size > MAX_TEXT || at + size > file.length()) damaged()
                text = bytes(at, size.toInt())
            } else if (type == 0x004e4942) {
                binary = at to minOf(size, file.length() - at)
                break
            }
            at += size
        }
        return text ?: damaged()
    }

    private fun node(index: Int, outer: DoubleArray, depth: Int) {
        val n = root.list("nodes").getOrNull(index) as? JsonObject ?: return
        if (depth > 64 || ++visits > 50_000) throw UnreadableException(tr(R.string.model_too_many_pieces))
        val at = product(outer, transform(n))
        n.int("mesh")?.let { m ->
            val mesh = root.list("meshes").getOrNull(m) as? JsonObject
            val name = n["name"].text ?: mesh?.get("name").text ?: "Pezzo ${m + 1}"
            builder.separate()
            for (p in mesh?.list("primitives").orEmpty()) (p as? JsonObject)?.let { primitive(it, name.take(80), at) }
        }
        for (c in n.list("children")) whole(c)?.let { node(it, at, depth + 1) }
    }

    private fun primitive(p: JsonObject, name: String, m: DoubleArray) {
        val mode = p.int("mode") ?: 4
        val attributes = p["attributes"] as? JsonObject
        val points = attributes?.int("POSITION")?.let { accessor(it, 3) }
        if (mode !in 4..6 || points == null) {
            skipped = true
            return
        }
        val material = p.int("material")?.let { root.list("materials").getOrNull(it) as? JsonObject }
        val surface = material?.get("pbrMetallicRoughness") as? JsonObject
        val base = surface?.list("baseColorFactor")?.mapNotNull { (it as? JsonNumber)?.double }.orEmpty()
        val picture = surface?.get("baseColorTexture") as? JsonObject
        val uv = picture?.let { attributes.int("TEXCOORD_${it.int("texCoord") ?: 0}") }?.let { accessor(it, 2) }?.takeIf { it.size / 2 >= points.size / 3 }
        val texture = if (uv == null) -1 else texture(picture.int("index") ?: -1)
        val tint = attributes.int("COLOR_0")?.let { accessor(it, 0) }?.takeIf { it.size % (points.size / 3) == 0 && it.size / (points.size / 3) in 3..4 }
        val step = if (tint == null) 0 else tint.size / (points.size / 3)
        fun shade(v: Float?, k: Int) = curve((v ?: 1f) * (base.getOrNull(k) ?: 1.0))
        builder.group(name, if (base.size < 3 && material == null) 0 else Rgba.of(shade(null, 0), shade(null, 1), shade(null, 2)), texture)

        val indices = p.int("indices")?.let { accessor(it, 1) ?: damaged() }
        val size = indices?.size ?: (points.size / 3)
        val v = DoubleArray(9)
        val colors = if (tint == null) null else IntArray(3)
        val at = if (texture < 0) null else FloatArray(6)
        val mirrored = determinant(m) < 0
        var i = 0
        while (i + 2 < size) {
            for (k in 0..2) {
                // strisce e ventagli: ogni punto in più fa un triangolo
                val c = when (mode) {
                    4 -> i + k
                    5 -> if (i % 2 == 1 && k > 0) i + 3 - k else i + k
                    else -> if (k == 0) 0 else i + k
                }
                val to = if (mirrored && k > 0) 3 - k else k
                val n = indices?.get(c)?.toInt() ?: c
                if (n < 0 || n >= points.size / 3) {
                    v[3 * to] = Double.NaN
                    continue
                }
                val x = points[3 * n]; val y = points[3 * n + 1]; val z = points[3 * n + 2]
                for (a in 0..2) v[3 * to + a] = m[a] * x + m[4 + a] * y + m[8 + a] * z + m[12 + a]
                if (tint != null) colors!![to] = Rgba.of(shade(tint[step * n], 0), shade(tint[step * n + 1], 1), shade(tint[step * n + 2], 2))
                if (at != null) for (a in 0..1) at[2 * to + a] = uv!![2 * n + a]
            }
            builder.triangle(v, colors, at)
            i += if (mode == 4) 3 else 1
        }
    }

    /** I numeri di una tabella, [width] per voce (0 = quanti ne dice il file); null se la tabella non è leggibile. */
    private fun accessor(index: Int, width: Int): FloatArray? {
        val a = root.list("accessors").getOrNull(index) as? JsonObject ?: return null
        val count = a.int("count") ?: return null
        val parts = when (a["type"].text) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; else -> return null }
        if (width != 0 && parts != width || count <= 0) return null
        val view = root.list("bufferViews").getOrNull(a.int("bufferView") ?: return null) as? JsonObject ?: return null
        val type = a.int("componentType")
        val bytes = when (type) { 5120, 5121 -> 1; 5122, 5123 -> 2; 5125, 5126 -> 4; else -> return null }
        val stride = view.int("byteStride")?.takeIf { it > 0 } ?: (parts * bytes)
        val offset = (a.int("byteOffset") ?: 0).toLong()
        // un file bugiardo dichiara più numeri di quanti ne ha: si controlla prima di prenotare la memoria
        val need = (count - 1L) * stride + parts * bytes
        if (offset < 0 || need > MAX_TABLE || offset + need > (view.int("byteLength") ?: 0)) damaged()
        val data = ByteBuffer.wrap(view(view, offset, need.toInt())).order(ByteOrder.LITTLE_ENDIAN)
        val scaled = (a["normalized"] as? JsonBool)?.value == true
        return FloatArray(count * parts) { i ->
            val at = i / parts * stride + i % parts * bytes
            when (type) {
                5120 -> data.get(at).let { if (scaled) maxOf(it / 127f, -1f) else it.toFloat() }
                5121 -> (data.get(at).toInt() and 255).let { if (scaled) it / 255f else it.toFloat() }
                5122 -> data.getShort(at).let { if (scaled) maxOf(it / 32767f, -1f) else it.toFloat() }
                5123 -> (data.getShort(at).toInt() and 0xffff).let { if (scaled) it / 65535f else it.toFloat() }
                // fino a 16 milioni un float tiene giusti anche gli indici; oltre il modello è comunque troppo grande
                5125 -> (data.getInt(at).toLong() and 0xffffffffL).toFloat()
                else -> data.getFloat(at)
            }
        }
    }

    private fun view(view: JsonObject, offset: Long, size: Int): ByteArray {
        val from = (view.int("byteOffset") ?: 0) + offset
        val buffer = view.int("buffer") ?: 0
        val uri = (root.list("buffers").getOrNull(buffer) as? JsonObject)?.get("uri").text
        if (uri == null) {
            if (from < 0 || from + size > binary.second) damaged()
            return bytes(binary.first + from, size)
        }
        val all = inline.getOrPut(buffer) { decode(uri) }
        if (from < 0 || from + size > all.size) damaged()
        return all.copyOfRange(from.toInt(), from.toInt() + size)
    }

    private fun decode(uri: String): ByteArray = try {
        Base64.getMimeDecoder().decode(uri.substringAfter(','))
    } catch (_: IllegalArgumentException) {
        damaged()
    }

    /** Il numero in [textures] dell'immagine usata dalla texture [index]; -1 se non si può mostrare. */
    private fun texture(index: Int): Int = textureOf.getOrPut(index) {
        val source = (root.list("textures").getOrNull(index) as? JsonObject)?.int("source") ?: return@getOrPut -1
        val image = root.list("images").getOrNull(source) as? JsonObject ?: return@getOrPut -1
        val view = image.int("bufferView")?.let { root.list("bufferViews").getOrNull(it) as? JsonObject }
        val size = view?.int("byteLength") ?: 0
        val bytes = when {
            view != null -> if (size !in 1..MAX_IMAGE) return@getOrPut -1 else view(view, 0, size)
            image["uri"].text?.startsWith("data:") == true -> decode(image["uri"].text!!)
            else -> return@getOrPut -1
        }
        val type = imageType(bytes) ?: return@getOrPut -1
        if (textures.size == MAX_TEXTURES) return@getOrPut -1
        textures += PageResource(type, bytes)
        textures.size - 1
    }

    private fun transform(n: JsonObject): DoubleArray {
        fun numbers(name: String, vararg default: Double) = n.list(name).mapNotNull { (it as? JsonNumber)?.double }.let { if (it.size == default.size) it.toDoubleArray() else default }
        if (n.list("matrix").size == 16) return numbers("matrix", *IDENTITY)
        val (x, y, z, w) = numbers("rotation", 0.0, 0.0, 0.0, 1.0)
        val s = numbers("scale", 1.0, 1.0, 1.0)
        val t = numbers("translation", 0.0, 0.0, 0.0)
        return doubleArrayOf(
            (1 - 2 * (y * y + z * z)) * s[0], 2 * (x * y + z * w) * s[0], 2 * (x * z - y * w) * s[0], 0.0,
            2 * (x * y - z * w) * s[1], (1 - 2 * (x * x + z * z)) * s[1], 2 * (y * z + x * w) * s[1], 0.0,
            2 * (x * z + y * w) * s[2], 2 * (y * z - x * w) * s[2], (1 - 2 * (x * x + y * y)) * s[2], 0.0,
            t[0], t[1], t[2], 1.0,
        )
    }

    // matrici per colonne, come le scrive glTF
    private fun product(a: DoubleArray, b: DoubleArray) = DoubleArray(16) { i -> (0..3).sumOf { a[it * 4 + i % 4] * b[i / 4 * 4 + it] } }

    private fun determinant(m: DoubleArray) = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[4] * (m[1] * m[10] - m[2] * m[9]) + m[8] * (m[1] * m[6] - m[2] * m[5])

    /** Dalla luce, che glTF usa per i colori, al colore dello schermo. */
    private fun curve(v: Double) = v.coerceIn(0.0, 1.0).let { if (it <= 0.0031308) it * 12.92 else 1.055 * it.pow(1 / 2.4) - 0.055 }

    private fun bytes(at: Long, size: Int) = ByteArray(size).also {
        file.seek(at)
        file.readFully(it)
    }

    private fun JsonObject.list(name: String): List<JsonValue> = (this[name] as? JsonArray)?.items.orEmpty()

    private fun JsonObject.int(name: String): Int? = this[name]?.let(::whole)

    private fun whole(v: JsonValue): Int? = (v as? JsonNumber)?.double?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt()

    companion object {
        private const val MAX_TEXT = 60L shl 20
        private const val MAX_TABLE = 400L shl 20
        private const val MAX_IMAGE = 40 shl 20
        private const val MAX_TEXTURES = 32
        private val IDENTITY = DoubleArray(16) { if (it % 5 == 0) 1.0 else 0.0 }
        private val UPRIGHT = doubleArrayOf(1000.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1000.0, 0.0, 0.0, -1000.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0)

        private fun damaged(): Nothing = throw UnreadableException(tr(R.string.model_damaged, "glTF"))

        fun read(file: File, limit: Int = MeshBuilder.LIMIT): Model = read(file.content(), limit)

        fun read(file: Content, limit: Int = MeshBuilder.LIMIT): Model = file.input().use { GltfReader(it, limit).read() }
    }
}
