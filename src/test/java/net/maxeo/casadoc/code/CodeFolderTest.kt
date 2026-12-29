package net.maxeo.casadoc.code

import net.maxeo.casadoc.photo.PcImages
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Il lettore su una cartella di immagini vere, a richiesta (-Pcodes=cartella): che cosa legge in ognuna, e in quanto tempo. */
class CodeFolderTest {
    @Test fun cartella() {
        val folder = System.getProperty("codes.folder")?.let(::File)
        assumeTrue(folder?.isDirectory == true)
        val files = folder!!.walkTopDown().filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png") }.sortedBy { it.path }.toList()
        val table = StringBuilder("| Immagine | Misura | Tipo | Testo | ms |\n|---|---|---|---|---|\n")
        var read = 0
        for (file in files) {
            val p = PcImages.read(file)
            val start = System.nanoTime()
            val found = CodeReader.read(Gray.of(p.width, p.height, p.argb), thorough = true)
            val ms = (System.nanoTime() - start) / 1_000_000
            if (found.isNotEmpty()) read++
            val name = file.relativeTo(folder).invariantSeparatorsPath
            if (found.isEmpty()) table.append("| $name | ${p.width}×${p.height} | — | — | $ms |\n")
            for (c in found) table.append("| $name | ${p.width}×${p.height} | ${c.format.label} | ${c.text.replace("|", "\\|").replace("\r", "").replace("\n", "⏎")} | $ms |\n")
        }
        table.append("\nImmagini con almeno un codice: $read su ${files.size}.\n")
        File("build").mkdirs()
        File("build/codes-folder.md").writeText(table.toString())
        println(table)
    }
}
