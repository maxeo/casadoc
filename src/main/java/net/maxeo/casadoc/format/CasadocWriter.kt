package net.maxeo.casadoc.format

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Scrive il .casadoc di una cartella estratta, a flusso: casadoc.json, testo.md, i JSON della tipologia, immagini, audio e
 * allegati degli elenchi, extensions/ tale e quale (anche le cartelle vuote). Quello che l'app non conosce esce com'è entrato.
 */
object CasadocWriter {
    /** Scrive in [target] e dà l'impronta del contenuto (la stessa che darebbe [CasadocReader]); [through] può contare quello che passa, e fermare tutto.
     *  [elsewhere] dice dove stanno le voci che non sono nella cartella. */
    fun write(folder: File, target: File, elsewhere: Map<String, File> = emptyMap(), through: (InputStream) -> InputStream = { it }): String {
        val manifest = Manifest.parse(File(folder, CasadocFormat.MANIFEST).readBytes())
        val hashes = ArrayList<String>()
        FileOutputStream(target).use { file ->
            file.write(CasadocFormat.MAGIC)
            file.write(CasadocFormat.CONTAINER_VERSION)
            val brotli = StoredBrotliOutputStream(file)
            val tar = TarWriter(brotli)
            val folders = HashSet<String>()
            fun parents(name: String) {
                var slash = name.indexOf('/')
                while (slash > 0) {
                    if (folders.add(name.substring(0, slash))) tar.directory(name.substring(0, slash))
                    slash = name.indexOf('/', slash + 1)
                }
            }
            for (name in entries(folder, manifest)) {
                val from = elsewhere[name] ?: File(folder, name)
                parents(if (from.isDirectory) "$name/" else name)
                if (from.isDirectory) continue
                val size = from.length()
                val sha = MessageDigest.getInstance("SHA-256")
                from.inputStream().use { tar.file(name, size, DigestInputStream(through(it), sha)) }
                hashes += CasadocReader.entryHash(name, size, sha.digest())
            }
            tar.finish()
            brotli.finish()
            file.fd.sync()
        }
        return CasadocReader.digestOf(hashes)
    }

    /** Le voci da scrivere, coi percorsi dentro l'archivio. */
    fun entries(folder: File, manifest: Manifest): List<String> {
        fun names(dir: File, valid: (String) -> Boolean) = dir.list().orEmpty().filter(valid).sorted()
        val out = ArrayList<String>()
        out += CasadocFormat.MANIFEST
        if (File(folder, CasadocFormat.TEXT).isFile) out += CasadocFormat.TEXT
        out += names(folder) { it != CasadocFormat.MANIFEST && CasadocFormat.validExtraJson(it) }
        out += names(File(folder, "images"), CasadocFormat::validImageName).map { "images/$it" }
        out += manifest.audio.map { it.file }
        // le copie per l'ascolto di una visita non sono nell'elenco del manifesto
        if (manifest.kind == CasadocFormat.KIND_VISIT)
            out += Visit.parse(File(folder, CasadocFormat.VISIT).readBytes(), manifest).listening.values
        out += manifest.attachments.map { it.file }
        out += File(folder, "extensions").walkTopDown().drop(1).map { it.relativeTo(folder).invariantSeparatorsPath }.sorted()
        return out
    }
}
