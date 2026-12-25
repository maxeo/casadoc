package net.maxeo.casadoc.convert

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** L'elenco unico dei convertitori: per aggiungerne uno basta una riga qui. */
object Converters {
    val all: List<Converter> = listOf(DocumentConverter, PdfConverter, PhotoConverter, BookConverter, DataConverter, MediaConverter, ArchiveConverter)

    // si chiede a ogni apertura di un menu, e i codificatori del telefono non cambiano
    private val known = ConcurrentHashMap<String, List<Target>>()

    fun targets(context: Context, extension: String): List<Target> = known.getOrPut(extension) { all.flatMap { it.targets(context, extension) }.distinct() }

    /** Le conversioni che vanno bene per tutti i [files]. */
    fun targets(context: Context, files: List<File>): List<Target> =
        files.map { it.extension.lowercase() }.distinct().map { targets(context, it) }.reduceOrNull { a, b -> a.filter { it in b } }.orEmpty()

    fun find(context: Context, extension: String, target: Target): Converter? = all.firstOrNull { target in it.targets(context, extension) }
}
