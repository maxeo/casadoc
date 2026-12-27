package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Names
import net.maxeo.casadoc.archive.ZipDirectory
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Un file che il progetto usa: [name] si può dare a un file. [inside] dice se è nello ZIP, e allora [bytes] è quanto pesa. */
class ImportFile internal constructor(val name: String, internal val entry: String?, val bytes: Long, internal val media: List<InMedia>) {
    val inside get() = entry != null

    /** Il progetto dice dov'era: un titolo o uno sfondo generato non è un file da ritrovare. */
    val real get() = inside || media.any { it.path.isNotEmpty() }
}

/** Il montaggio nuovo, che cosa non si è capito e i file che mancano: nel montaggio ci sono, e si ritrovano con «Trova il file». */
class ImportedProject(val project: VideoProject, val notes: List<Note>, val missing: List<File>)

/** Un progetto di un altro programma, da solo o dentro uno ZIP. Con [open] si legge, con [extract] si tirano fuori i suoi file, con [build] diventa un montaggio. */
class ProjectImport private constructor(private val source: File, val format: ExchangeFormat, private val timeline: InTimeline, val files: List<ImportFile>) {
    /** Il nome che ha nel progetto; può essere vuoto. */
    val name get() = SafeXml.clean(timeline.name).lineSequence().first().take(120).trim()

    /** Quanto spazio serve per i file che sono nello ZIP. */
    val bytes get() = files.sumOf { it.bytes }

    /**
     * Copia dallo ZIP il file [file] in [out], che resta aperto. [progress] riceve i byte scritti, e per annullare lancia un'eccezione. Se il file nello ZIP è
     * rovinato o non è quello che dice, [UnreadableException].
     */
    fun extract(file: ImportFile, out: OutputStream, progress: (Long) -> Unit = {}) {
        val entry = requireNotNull(file.entry)
        reading {
            ZipFile(source, charset(source)).use { zip ->
                val e = zip.getEntry(entry) ?: throw UnreadableException(tr(R.string.common_file_damaged))
                zip.getInputStream(e).use { input ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    val crc = CRC32()
                    while (true) {
                        val n = try {
                            input.read(buffer)
                        } catch (x: IOException) {
                            throw UnreadableException(tr(R.string.common_file_damaged), x)
                        }
                        if (n < 0) break
                        done += n
                        // non più di quanto ha detto: il posto si è contato su quello
                        if (done > file.bytes) throw UnreadableException(tr(R.string.common_file_damaged))
                        crc.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        progress(done)
                    }
                    // ZipFile non lo controlla: un video rovinato passerebbe per buono
                    if (done != file.bytes || e.crc >= 0 && e.crc != crc.value) throw UnreadableException(tr(R.string.common_file_damaged))
                }
            }
        }
    }

    /**
     * Il montaggio. [at] dice dove sta ognuno di [files], o dove starebbe se manca; [info] che cos'è un file, null se non c'è o non si legge. In [blank] si scrive, solo
     * se serve, la foto nera (PNG) che riempie i vuoti: dev'essere un posto che resta, come quello degli altri file.
     */
    fun build(name: String, blank: File, id: String = VideoProjects.newId(), newId: () -> String = VideoProjects::newId, at: (ImportFile) -> File, info: (File) -> MediaInfo?): ImportedProject {
        val places = files.associateWith(at)
        val infos = places.values.distinct().associateWith(info)
        val builder = InBuilder(timeline, places.flatMap { (f, file) -> f.media.map { it to file } }.toMap(), infos, blank, newId)
        val project = builder.build(id, name)
        if (builder.usesBlank && project.clips.any { it.file == blank }) blank.writeBytes(black(builder.frame))
        val used = project.files.toSet()
        val notes = Tally<NoteKind>()
        for (n in timeline.notes.list(::Note) + builder.found) notes.add(n.kind, n.count)
        return ImportedProject(project, notes.list(::Note), infos.filter { it.value == null && it.key in used }.keys.toList())
    }

    companion object {
        /** Un progetto vero di centinaia di pezzi pesa pochi MB. */
        const val MAX_DOCUMENT = 24 shl 20
        private const val MAX_ENTRIES = 20_000
        private const val MAX_FILES = 2000
        private const val RATIO_FROM = 1L shl 20
        private const val MAX_RATIO = 400

        /** Le estensioni che si possono aprire, oltre a `zip`. */
        val EXTENSIONS = ExchangeFormat.entries.map { it.extension }

        /**
         * Se [file] è di sicuro un progetto di un altro editor, dal nome e da come comincia: gli altri XML e ZIP restano quello che sono. In uno ZIP il progetto
         * dev'essere in cima, o in una cartella sola: più in fondo è un archivio che ne contiene uno. Bloccante, non lancia niente.
         */
        fun recognizes(file: File): Boolean = try {
            when (file.extension.lowercase()) {
                in EXTENSIONS -> file.inputStream().use(::startsRight)
                "zip" -> ZipDirectory.read(file.content())?.takeIf { it.plain }?.let { d -> ZipFile(file, d.charset).use { zip -> projects(zip, d).any { (parts, e) -> parts.size <= 2 && zip.getInputStream(e).use(::startsRight) } } } == true
                else -> false
            }
        } catch (e: IOException) {
            false
        } catch (e: IllegalArgumentException) {
            false
        }

        /** Legge il progetto in [file]; [UnreadableException], con le parole per chi usa l'app, se non si può. */
        fun open(file: File): ProjectImport = reading {
            if (file.length() == 0L) throw UnreadableException(tr(R.string.common_file_empty))
            val head = file.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
            if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) zipped(file)
            else {
                val (format, t) = parse(file.inputStream().use(::bounded))
                ProjectImport(file, format, t, files(t, "", emptyMap()))
            }
        }

        /** Qualunque cosa vada storta leggendo il file di un altro è un file che non si legge, mai una caduta. */
        private inline fun <T> reading(read: () -> T): T = try {
            read()
        } catch (e: java.util.zip.ZipException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        } catch (e: java.io.EOFException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        } catch (e: ArithmeticException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        } catch (e: IllegalArgumentException) {
            // Android rifiuta così gli zip con «..» nei nomi
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        }

        private fun bounded(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > MAX_DOCUMENT) throw UnreadableException(tr(R.string.common_file_too_large_here))
                out.write(buffer, 0, n)
            }
        }

        private fun parse(data: ByteArray): Pair<ExchangeFormat, InTimeline> {
            val start = data.indices.firstOrNull { data[it] > ' '.code.toByte() }
            if (start != null && data[start] == '{'.code.toByte()) return ExchangeFormat.OTIO to OtioReader(OtioReader.parse(data)).read()
            if (start == null || data[start] != '<'.code.toByte()) throw UnreadableException(tr(R.string.common_wrong_type))
            val root = SafeXml.parse(data)
            return when (root.name) {
                "xmeml" -> ExchangeFormat.XMEML to XmemlReader(root).read()
                "fcpxml" -> ExchangeFormat.FCPXML to FcpxmlReader(root).read()
                else -> throw UnreadableException(tr(R.string.common_wrong_type))
            }
        }

        private fun charset(file: File) = ZipDirectory.read(file.content())?.charset ?: throw UnreadableException(tr(R.string.common_file_damaged))

        private fun zipped(file: File): ProjectImport {
            val directory = ZipDirectory.read(file.content()) ?: throw UnreadableException(tr(R.string.common_file_damaged))
            if (!directory.plain) throw UnreadableException(tr(R.string.common_unreadable_way))
            ZipFile(file, directory.charset).use { zip ->
                if (zip.size() > MAX_ENTRIES) throw UnreadableException(tr(R.string.office_too_many_parts))
                val entries = entries(zip, directory)
                for ((parts, e) in projects(zip, directory)) {
                    if (zip.getInputStream(e).use(::startsRight)) {
                        val (format, t) = parse(zip.getInputStream(e).use(::bounded))
                        return ProjectImport(file, format, t, files(t, parts.dropLast(1).joinToString("/"), entries.associate { it.first.joinToString("/") to it.second }))
                    }
                }
                throw UnreadableException(tr(R.string.common_unreadable_way))
            }
        }

        /** Collegamenti e nomi che escono dalla cartella non si usano: è come se non ci fossero. */
        private fun entries(zip: ZipFile, directory: ZipDirectory) = zip.entries().asSequence().filter { !it.isDirectory && it.name !in directory.special }.mapNotNull { e ->
            Names.split(e.name)?.takeIf { it.joinToString("/") == e.name.removePrefix("./") }?.let { it to e }
        }.toList()

        /** I file dello ZIP che potrebbero essere un progetto, da quello più in cima. */
        private fun projects(zip: ZipFile, directory: ZipDirectory) =
            if (zip.size() > MAX_ENTRIES) emptyList() else entries(zip, directory).filter { it.first.last().substringAfterLast('.').lowercase() in EXTENSIONS }.sortedBy { it.first.size }.take(20)

        private fun startsRight(input: InputStream) = looksRight(input.readUpTo(4096))

        private fun InputStream.readUpTo(most: Int): ByteArray {
            val b = ByteArray(most)
            var n = 0
            while (n < most) n += read(b, n, most - n).also { if (it < 0) return b.copyOf(n) }
            return b
        }

        /** Uno ZIP può avere dentro altri XML che non c'entrano. */
        private fun looksRight(head: ByteArray) = String(head, Charsets.ISO_8859_1).filter { it != '\u0000' }.let { "<xmeml" in it || "<fcpxml" in it || "OTIO_SCHEMA" in it }

        private fun files(t: InTimeline, folder: String, entries: Map<String, ZipEntry>): List<ImportFile> {
            val all = (t.video + t.audio).flatMap { it.items }.mapNotNull { it.media }.distinctBy { it.key }
            if (all.size > MAX_FILES) throw UnreadableException(tr(R.string.office_too_many_parts))
            val byName = entries.keys.groupBy { it.substringAfterLast('/').lowercase() }
            val names = MediaNames()
            // lo stesso file può essere citato due volte con nomi interni diversi
            return all.groupBy { m -> find(m, folder, entries, byName) ?: "\u0000${m.path.ifEmpty { m.key }}" }.map { (key, media) ->
                val e = entries[key]
                if (e != null && (e.size < 0 || e.size > RATIO_FROM && e.compressedSize > 0 && e.size / e.compressedSize > MAX_RATIO)) throw UnreadableException(tr(R.string.office_abnormal_compression))
                ImportFile(names.name(e?.let { key.substringAfterLast('/') } ?: media[0].name), e?.name, e?.size ?: 0, media)
            }
        }

        /** Il file nello ZIP: quello del percorso scritto, se resta dentro; se no quello con lo stesso nome, e fra più d'uno quello con le stesse cartelle. */
        private fun find(m: InMedia, folder: String, entries: Map<String, ZipEntry>, byName: Map<String, List<String>>): String? {
            val path = ArrayList(folder.split('/').filter { it.isNotEmpty() })
            val parts = m.path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
            val inside = !m.path.startsWith("/") && parts.all { p -> if (p == "..") path.removeLastOrNull() != null else path.add(p) }
            if (inside) path.joinToString("/").let { if (it in entries) return it }
            val same = byName[m.name.lowercase()].orEmpty().groupBy { e -> e.split('/').asReversed().zip(parts.asReversed()).takeWhile { (a, b) -> a.equals(b, true) }.size }
            return same.maxByOrNull { it.key }?.value?.singleOrNull()
        }

        /** Un PNG tutto nero, a un bit per punto. Ha la forma del montaggio, perché da noi la decide il primo pezzo. */
        internal fun black(shape: Pair<Int, Int>): ByteArray {
            val shrink = maxOf(1.0, maxOf(shape.first, shape.second) / 3840.0)
            fun side(n: Int) = maxOf(2, (n / shrink).toInt() / 2 * 2)
            val (w, h) = side(shape.first) to side(shape.second)
            val out = ByteArrayOutputStream()
            val data = DataOutputStream(out)
            fun chunk(type: String, body: ByteArray) {
                data.writeInt(body.size)
                val all = type.toByteArray() + body
                data.write(all)
                data.writeInt(CRC32().apply { update(all) }.value.toInt())
            }
            data.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
            chunk("IHDR", ByteArrayOutputStream().also { b -> DataOutputStream(b).run { writeInt(w); writeInt(h); write(byteArrayOf(1, 0, 0, 0, 0)) } }.toByteArray())
            val rows = ByteArrayOutputStream()
            val deflater = Deflater()
            DeflaterOutputStream(rows, deflater).use { d -> ByteArray(1 + (w + 7) / 8).let { row -> repeat(h) { d.write(row) } } }
            deflater.end()
            chunk("IDAT", rows.toByteArray())
            chunk("IEND", ByteArray(0))
            return out.toByteArray()
        }
    }
}
