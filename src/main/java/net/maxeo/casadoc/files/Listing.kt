package net.maxeo.casadoc.files

import java.io.File
import java.io.IOException

/** Quello che c'è in una cartella: una che non si lascia leggere non è una cartella vuota, e qui si lancia. */
fun File.entries(): List<File> = listFiles()?.toList() ?: throw IOException("cartella non letta")

/** Tutti i file sotto questa cartella. Se anche una sola non si legge lancia: chi copia e poi elimina perderebbe quello che non ha visto. */
fun File.everyFile(): List<File> = entries().flatMap { f ->
    when {
        f.isDirectory -> f.everyFile()
        f.isFile -> listOf(f)
        else -> throw IOException("file non letto")
    }
}
