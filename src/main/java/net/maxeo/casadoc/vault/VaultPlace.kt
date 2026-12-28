package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.entries
import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Dove stanno le cassaforti del telefono: quella di casa in `<id>/`, e in `.restored-…/` quelle tornate da una copia che non hanno potuto
 * prenderne il posto. Di queste non si perde e non si unisce niente finché non si aprono (VaultUnion.kt). Non crea cassaforti e non elimina
 * quelle a metà: lo può usare anche chi fa una copia mentre un altro ne sta creando una.
 */
class VaultPlace(val parent: File, internal val disk: VaultDisk) {
    // una cartella che non si lascia leggere non è una cartella vuota: la copia riuscirebbe senza la cassaforte
    private fun folders(wanted: (String) -> Boolean): List<VaultFolder> = if (Files.notExists(parent.toPath())) emptyList() else
        parent.entries().filter { wanted(it.name) }.sortedBy { it.name }.onEach { if (!it.isDirectory) throw IOException("cassaforte non letta") }.map { VaultFolder(it, disk) }

    /** Quella di casa: di solito una, o nessuna. */
    fun home(): VaultFolder? = homes().firstOrNull()

    private fun homes() = folders(VaultKeys::validId)

    /** Quelle a parte, che aspettano di essere unite. */
    fun waiting(): List<VaultFolder> = folders { it.startsWith(WAITING) }

    fun all(): List<VaultFolder> = homes() + waiting()

    /** Finisce un ripristino rimasto a metà e dà la cassaforte di casa. Da chiamare all'avvio, e dopo averne tolta una: se ce n'è una a parte prende il suo posto. */
    fun ready(library: Library): VaultFolder? = library.atomically {
        promote()
        home()
    }

    /** Porta qui quelle che un ripristino ha preparato in [prepared]. Rifatto, dà lo stesso risultato. */
    internal fun adopt(prepared: File, step: () -> Unit) {
        parent.mkdirs()
        for (d in prepared.entries().sortedBy { it.name }) {
            step()
            disk.move(d, File(parent, WAITING + d.name))
        }
        step()
        promote()
    }

    private fun promote() {
        val homes = homes()
        // una creazione che sembrava non riuscita può averne lasciate due: resta quella coi documenti, e le altre si uniscono come quelle tornate da una copia
        if (homes.size > 1) homes.sortedByDescending { it.itemNames().size }.drop(1).forEach { disk.move(it.root, File(parent, WAITING + it.root.name)) }
        if (homes.isNotEmpty()) return
        for (f in waiting()) {
            val id = try {
                f.keys().id
            } catch (e: VaultException) {
                continue
            }
            // prima di diventare quella di casa: chi la apre deve sapere che i giorni del suo cestino non contano
            disk.create(f.returned) {}
            return disk.move(f.root, File(parent, id))
        }
    }

    internal companion object {
        // col punto davanti non è un id: chi cerca la cassaforte di casa non la vede
        const val WAITING = ".restored-"
    }
}
