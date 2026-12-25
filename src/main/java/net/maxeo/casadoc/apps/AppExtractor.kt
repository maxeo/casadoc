package net.maxeo.casadoc.apps

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Tira fuori da un'app installata il file per rimetterla: un apk, o un apks (che Casadoc sa installare) se è in più pezzi. */
object AppExtractor {
    fun nameOf(name: String, version: String, parts: Int): String {
        val clean = "$name $version".replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").replace(Regex(" +"), " ").trim(' ', '.').take(100).ifEmpty { tr(R.string.common_app_file) }
        return clean + if (parts > 1) ".apks" else ".apk"
    }

    fun write(parts: List<File>, target: File, progress: Progress) {
        val total = parts.sumOf { it.length() }
        var done = 0L
        fun copy(from: File, write: (ByteArray, Int) -> Unit) = from.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                write(buffer, n)
                done += n
                progress.step(done, total, target.name)
            }
        }
        if (parts.size == 1) target.outputStream().use { out -> copy(parts[0]) { b, n -> out.write(b, 0, n) } }
        else ZipOutputStream(target.outputStream().buffered()).use { zip ->
            // gli apk sono già compressi
            zip.setLevel(Deflater.NO_COMPRESSION)
            for (p in parts) {
                zip.putNextEntry(ZipEntry(p.name))
                copy(p) { b, n -> zip.write(b, 0, n) }
                zip.closeEntry()
            }
        }
    }
}
