package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.Measured
import net.maxeo.casadoc.content.ZipSource
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.File
import java.io.InputStream

/** Un collegamento da una parte del pacchetto a un'altra, o a un indirizzo esterno. */
class Relationship(val id: String, val type: String, val target: String, val external: Boolean)

/**
 * Un pacchetto zip di documenti (OOXML, ma anche ODF ed EPUB): le voci si leggono quando servono, con dei limiti perché un file
 * piccolo non riempia la memoria del telefono.
 */
class OfficePackage private constructor(private val zip: ZipSource) : Closeable {
    private val xml = HashMap<String, XmlNode?>()
    private val relations = HashMap<String, List<Relationship>>()

    val names: List<String> = zip.entries().filter { !it.isDirectory }.map { it.name }.toList()
    private val byLowerName = names.associateBy { it.lowercase() }

    private val defaults = HashMap<String, String>()
    private val overrides = HashMap<String, String>()

    init {
        xml("[Content_Types].xml")?.children?.forEach { n ->
            val type = n["ContentType"].orEmpty()
            if (n.name == "Default") defaults[n["Extension"].orEmpty().lowercase()] = type
            if (n.name == "Override") overrides[n["PartName"].orEmpty().removePrefix("/").lowercase()] = type
        }
    }

    fun has(name: String) = entry(name) != null

    /** I byte di una voce; null se manca. */
    fun bytes(name: String): ByteArray? = open(name)?.use { it.readBytes() }

    fun size(name: String): Long = entry(name)?.size ?: 0

    fun open(name: String): InputStream? = entry(name)?.let { e -> zip.stream(e)?.let { Measured(it, e) } }

    /** Una voce XML, letta una volta sola; null se manca. */
    fun xml(name: String): XmlNode? = xml.getOrPut(name) { open(name)?.use(Xml::parse) }

    /** Il tipo dichiarato di una parte OOXML. */
    fun contentType(name: String): String = overrides[name.lowercase()] ?: defaults[name.substringAfterLast('.', "").lowercase()].orEmpty()

    /** I collegamenti di una parte («» per quelli del pacchetto), con [Relationship.target] già risolto in un nome di voce. */
    fun relationships(part: String): List<Relationship> = relations.getOrPut(part) {
        val folder = part.substringBeforeLast('/', "")
        val file = "${if (folder.isEmpty()) "" else "$folder/"}_rels/${part.substringAfterLast('/')}.rels"
        xml(file)?.children("Relationship").orEmpty().map { n ->
            val external = n["TargetMode"].equals("External", true)
            val target = n["Target"].orEmpty()
            Relationship(n["Id"].orEmpty(), n["Type"].orEmpty().substringAfterLast('/'), if (external) target else resolve(folder, target), external)
        }
    }

    fun relationship(part: String, id: String?): Relationship? = relationships(part).firstOrNull { it.id == id }

    /** La prima parte collegata col tipo dato (l'ultimo pezzo del suo indirizzo: «styles», «theme», «slideMaster»…). */
    fun related(part: String, type: String): String? = relationships(part).firstOrNull { it.type == type && !it.external }?.target

    override fun close() = zip.close()

    private fun entry(name: String) = zip.entry(name) ?: byLowerName[name.lowercase()]?.let(zip::entry)

    companion object {
        private const val MAX_FILE = 200L shl 20
        private const val MAX_ENTRIES = 20_000
        private const val MAX_UNPACKED = 600L shl 20
        private const val RATIO_FROM = 1L shl 20
        private const val MAX_RATIO = 400

        /**
         * Apre il pacchetto; [UnreadableException] se non è uno zip sano o è cifrato. Le voci [apart] non contano nei limiti: sono quelle
         * che non si leggono mai in memoria, come l'audio dentro un libro.
         */
        fun open(file: File, apart: (String) -> Boolean = { false }): OfficePackage = open(file.content(), apart)

        fun open(file: Content, apart: (String) -> Boolean = { false }): OfficePackage {
            if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
            val head = file.head(4).copyOf(4)
            if (head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte()) throw UnreadableException(tr(R.string.common_password_protected))
            if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) throw UnreadableException(tr(R.string.common_wrong_type))
            val zip = ZipSource.open(file)
            try {
                if (zip.count > MAX_ENTRIES) throw UnreadableException(tr(R.string.office_too_many_parts))
                var total = 0L
                var packed = file.size
                for (e in zip.entries()) if (apart(e.name)) packed -= maxOf(0, e.compressedSize)
                if (packed > MAX_FILE) throw UnreadableException(tr(R.string.common_file_too_large_here))
                for (e in zip.entries()) {
                    if (apart(e.name)) continue
                    total += maxOf(0, e.size)
                    if (total > MAX_UNPACKED) throw UnreadableException(tr(R.string.common_file_too_large_here))
                    if (e.size > RATIO_FROM && e.compressedSize > 0 && e.size / e.compressedSize > MAX_RATIO) throw UnreadableException(tr(R.string.office_abnormal_compression))
                }
                return OfficePackage(zip)
            } catch (e: Throwable) {
                zip.close()
                throw e
            }
        }

        /** L'indirizzo [target] scritto in un file della cartella [folder], come nome di voce. */
        fun resolve(folder: String, target: String): String {
            val out = ArrayList<String>()
            if (!target.startsWith("/") && folder.isNotEmpty()) out += folder.split('/')
            for (p in target.split('/')) when (p) {
                "", "." -> {}
                ".." -> out.removeLastOrNull()
                else -> out += p
            }
            return out.joinToString("/")
        }
    }
}
