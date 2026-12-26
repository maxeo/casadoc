package net.maxeo.casadoc.convert

import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.format.FileTypes
import java.io.File

/** Dei file che non hanno un formato in comune, i gruppi fra cui scegliere quali convertire. */
object ConvertGroups {
    /** Per genere (foto, documenti…); se il genere è uno solo, per estensione. */
    fun of(files: List<File>): List<List<File>> =
        files.groupBy { Category.of(it.name) }.values.toList().takeIf { it.size > 1 } ?: files.groupBy { FileTypes.extensionOf(it.name) }.values.toList()
}
