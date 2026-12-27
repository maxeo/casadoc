package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Metafile
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.Base64

/** Da dove si legge una presentazione: lo zip, o l'unico XML delle versioni «piatte» ([pack] null). */
internal class OdpFile private constructor(private val file: Content, private val pack: OfficePackage?) : Closeable {
    private val images = pack?.let(::PackageImages)

    val flat get() = pack == null

    fun content(): InputStream = pack?.open("content.xml") ?: file.stream().buffered()

    fun styles(): InputStream? = pack?.open("styles.xml")

    /** L'XML di un oggetto incorporato: dentro l'elemento nei file piatti, in una sua cartella negli altri. */
    fun embedded(node: XmlNode): List<XmlNode> {
        node.child("document")?.let { return listOf(it) }
        val folder = name(node["href"] ?: return emptyList())
        return listOf("styles.xml", "content.xml").mapNotNull { part -> pack?.takeIf { it.size("$folder/$part") <= MAX_OBJECT }?.open("$folder/$part")?.use(Xml::parse) }
    }

    /** L'indirizzo da mettere in `src` per un `draw:image` o un `draw:fill-image`; null se manca o non si può mostrare. */
    fun image(node: XmlNode): String? {
        node.child("binary-data")?.let { return inline(it.text) }
        val name = name(node["href"] ?: return null)
        if (pack == null || !pack.has(name) || pack.size(name) > MAX_IMAGE) return null
        // le immagini di riserva degli oggetti non hanno estensione
        if (name.substringAfterLast('/').contains('.')) return images?.address(name)
        return if (kind(start(name)) == null) null else "res/$PLAIN" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }

    /** L'inizio di un'immagine, che ne dice la misura. */
    fun imageStart(node: XmlNode): ByteArray = node["href"]?.let { start(name(it)) } ?: ByteArray(0)

    fun resource(name: String): PageResource? {
        if (!name.startsWith(PLAIN)) return images?.resource(name)
        val plain = name.removePrefix(PLAIN)
        val bytes = pack?.takeIf { it.size(plain) <= MAX_IMAGE }?.bytes(plain) ?: return null
        return picture(bytes)
    }

    override fun close() = pack?.close() ?: Unit

    private fun name(href: String) = OfficePackage.resolve("", href)

    private fun start(name: String): ByteArray = pack?.open(name)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < START) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    } ?: ByteArray(0)

    // nei file piatti l'immagine è già testo: resta dov'è, nella pagina
    private fun inline(text: String): String? {
        val bytes = try {
            Base64.getMimeDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return picture(bytes)?.let { "data:${it.type};base64," + Base64.getEncoder().encodeToString(it.bytes) }
    }

    private fun picture(bytes: ByteArray): PageResource? {
        val type = kind(bytes) ?: return null
        return if (type != "image/emf") PageResource(type, bytes) else Metafile.toSvg(bytes)?.let { PageResource("image/svg+xml", it.toByteArray()) }
    }

    companion object {
        private const val PLAIN = "senza-nome/"
        private const val START = 256 * 1024
        private const val MAX_IMAGE = 40L shl 20
        private const val MAX_OBJECT = 20L shl 20

        fun open(file: File): OdpFile = open(file.content())

        fun open(file: Content): OdpFile {
            val start = file.head(200)
            if (String(start, Charsets.ISO_8859_1).trimStart('\u00ef', '\u00bb', '\u00bf', ' ', '\r', '\n', '\t').startsWith("<")) return OdpFile(file, null)
            val pack = OfficePackage.open(file)
            try {
                val encrypted = pack.has("encrypted-package") || pack.xml("META-INF/manifest.xml")?.descendants()?.any { it.name == "encryption-data" } == true
                if (encrypted) throw UnreadableException(tr(R.string.common_password_protected))
                if (!pack.has("content.xml")) throw UnreadableException(tr(R.string.common_wrong_type))
                return OdpFile(file, pack)
            } catch (e: Throwable) {
                pack.close()
                throw e
            }
        }

        /** Il tipo di un'immagine dai suoi primi byte. */
        private fun kind(b: ByteArray): String? {
            fun has(at: Int, vararg bytes: Int) = b.size >= at + bytes.size && bytes.indices.all { b[at + it] == bytes[it].toByte() }
            return when {
                has(0, 0x89, 0x50, 0x4e, 0x47) -> "image/png"
                has(0, 0xff, 0xd8) -> "image/jpeg"
                has(0, 0x47, 0x49, 0x46) -> "image/gif"
                has(0, 0x42, 0x4d) -> "image/bmp"
                has(0, 1, 0, 0, 0) && has(40, 0x20, 0x45, 0x4d, 0x46) || has(0, 0xd7, 0xcd, 0xc6, 0x9a) || has(0, 1, 0, 9, 0) -> "image/emf"
                String(b, 0, minOf(b.size, 1000), Charsets.ISO_8859_1).let { it.trimStart().startsWith("<") && "<svg" in it } -> "image/svg+xml"
                else -> null
            }
        }
    }
}
