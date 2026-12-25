package net.maxeo.casadoc.convert

import android.content.Context

/** L'elenco unico dei convertitori: per aggiungerne uno basta una riga qui. */
object Converters {
    val all: List<Converter> = listOf()

    fun targets(context: Context, extension: String): List<Target> = all.flatMap { it.targets(context, extension) }.distinct()

    fun find(context: Context, extension: String, target: Target): Converter? = all.firstOrNull { target in it.targets(context, extension) }
}
