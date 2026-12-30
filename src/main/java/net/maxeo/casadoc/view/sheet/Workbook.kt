package net.maxeo.casadoc.view.sheet

import java.io.Closeable
import java.lang.ref.SoftReference

/**
 * Una cartella di fogli. Un foglio si legge con [load] solo quando serve, e si può dimenticare se la memoria manca: [load] deve
 * poterlo rileggere. [file] è quello che resta aperto per farlo, e si chiude alla fine.
 */
class Workbook(
    val names: List<String>,
    /** Se le date si contano dal 1904, come nei vecchi Excel per Mac. */
    val date1904: Boolean = false,
    /** Quello che non si vede, nella lingua dell'app. */
    val warnings: List<String> = emptyList(),
    private val file: Closeable? = null,
    /** C'è solo per le cartelle con fogli divisi in parti: cerca in tutti senza passare da [load]. */
    val finder: SheetFinder? = null,
    private val load: (index: Int) -> Sheet,
) : Closeable {
    private val loaded = HashMap<Int, SoftReference<Sheet>>()

    fun sheet(index: Int): Sheet = loaded[index]?.get() ?: load(index).also { loaded[index] = SoftReference(it) }

    override fun close() {
        file?.close()
    }
}
