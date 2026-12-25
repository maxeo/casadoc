package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.Closeable
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.URLDecoder
import java.util.Collections

/** Le parti di un XPS, comprese quelle che le stampanti virtuali spezzano in `nome/[0].piece`, `nome/[1].last.piece`. */
internal class XpsParts(private val pack: OfficePackage) : Closeable {
    private val pieces: Map<String, List<String>> = pack.names.filter { it.endsWith(".piece", true) && '/' in it }
        .groupBy { it.substringBeforeLast('/').lowercase() }.mapValues { (_, all) -> all.sortedBy { it.substringAfterLast('[').substringBefore(']').toIntOrNull() ?: Int.MAX_VALUE } }

    val names: List<String> = pack.names.map { if (it.endsWith(".piece", true)) it.substringBeforeLast('/') else it }.distinct()

    fun has(name: String) = pack.has(name) || name.lowercase() in pieces

    fun open(name: String): InputStream? = pack.open(name) ?: pieces[name.lowercase()]?.let { all -> SequenceInputStream(Collections.enumeration(all.mapNotNull(pack::open))) }

    fun size(name: String): Long = if (pack.has(name)) pack.size(name) else pieces[name.lowercase()].orEmpty().sumOf(pack::size)

    fun bytes(name: String): ByteArray? = open(name)?.use { it.readBytes() }

    // le pagine non si tengono in memoria: un documento può averne centinaia
    fun xml(name: String): XmlNode? = if (size(name) > MAX_XML) null else open(name)?.use(Xml::parse)

    fun start(): String? = xml("_rels/.rels")?.children("Relationship")?.firstOrNull { it["Type"].orEmpty().endsWith("/fixedrepresentation") }?.get("Target")?.let { OfficePackage.resolve("", it) }?.takeIf(::has)
        ?: names.firstOrNull { it.endsWith(".fdseq", true) } ?: names.firstOrNull { it.endsWith(".fdoc", true) }

    /** L'indirizzo [target] scritto nella parte [from]. */
    fun resolve(from: String, target: String): String {
        val plain = OfficePackage.resolve(from.substringBeforeLast('/', ""), target.substringBefore('#'))
        if (has(plain) || '%' !in plain) return plain
        return try {
            URLDecoder.decode(plain.replace("+", "%2B"), "UTF-8")
        } catch (e: IllegalArgumentException) {
            plain
        }
    }

    override fun close() = pack.close()

    private companion object {
        const val MAX_XML = 60L shl 20
    }
}
