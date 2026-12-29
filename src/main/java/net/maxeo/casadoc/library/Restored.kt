package net.maxeo.casadoc.library

import net.maxeo.casadoc.files.entries
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

// L'ultimo passo di un ripristino. Quello che si aggiunge si prepara a parte (backup/Restore.kt) con la stessa forma della libreria, e diventa
// `restored/` in un colpo solo: fino ad allora la libreria non è cambiata, da lì in poi si arriva in fondo anche se l'app muore, perché ogni
// passo rifatto dà lo stesso risultato.

/** Rende definitivo quello che c'è in [prepared] e lo mette al suo posto; [check] può ancora rinunciare, lanciando. */
internal fun Library.adoptRestored(prepared: File, check: () -> Unit, step: () -> Unit = {}) = atomically {
    // quello di prima, se non era riuscito
    finishRestore()
    check()
    move(prepared, restored)
    try {
        finishRestore(step)
    } catch (e: IOException) {
        // un secondo tentativo riprende da dove si era; se non va, si riprova al prossimo avvio
        finishRestore()
    }
}

/** Porta nella libreria quello che aspetta in `restored/`. Niente di quello che c'è si tocca: un nome o un id presi ne prendono un altro. */
internal fun Library.finishRestore(step: () -> Unit = {}) {
    val from = restored
    if (!from.isDirectory) return
    // senza un posto dove metterle non si va avanti: alla fine quello che resta qui si elimina
    File(from, VAULTS_TO_ADD).takeIf { it.isDirectory }?.let { (vaults ?: throw IOException("nessun posto per le cassaforti")).adopt(it, step) }
    val new = File(from, FOLDERS_TO_ADD).takeIf { it.isFile }?.let { FolderTree.list(it.readText()) }.orEmpty()
    val all = readFolders().all.toMutableList()
    val known = all.mapTo(HashSet()) { it.id }
    val inside = all.groupByTo(HashMap()) { it.parent }.mapValuesTo(HashMap()) { (_, there) -> there.mapTo(HashSet()) { it.name.lowercase() } }
    // chi contiene viene prima di chi è contenuto
    for (f in new) if (known.add(f.id)) {
        val parent = f.parent?.takeIf { it in known && it != f.id }
        all += f.copy(name = Library.free(f.name, isFolder = true, inside.getOrPut(parent) { HashSet() }), parent = parent)
    }
    val tree = FolderTree(all)
    step()
    if (new.isNotEmpty()) writeFolders(tree.all)
    val names = TakenNames()
    fun free(id: String) = if (home(id).exists() || File(trash, id).exists()) UUID.randomUUID().toString() else id
    // un elenco che non si legge non è vuoto: si lancia, e si riprova quando si potrà
    fun waiting(name: String) = File(from, name).let { if (Files.notExists(it.toPath())) emptyList() else it.entries() }
    for (d in waiting(Library.DOCUMENTS)) {
        step()
        plain(d)?.let { called(it, names.take(it.name, tree[folderIn(d)]?.id)) }
        step()
        move(d, home(free(d.name)))
    }
    // prima le voci e i file fatti dall'editor, e poi i montaggi che li usano; che i posti siano liberi l'ha già guardato chi prepara
    for ((name, to) in listOf(VOICES_TO_ADD to projects?.voices, MADE_TO_ADD to projects?.made, PROJECTS_TO_ADD to projects?.folder)) for (f in waiting(name)) {
        step()
        move(f, File(to ?: throw IOException("nessun posto per i progetti"), f.name).also { it.parentFile!!.mkdirs() })
    }
    trash.mkdirs()
    for (d in waiting("trash")) {
        step()
        move(d, File(trash, free(d.name)))
    }
    step()
    // se ne va solo vuota: quello che è rimasto non è da nessun'altra parte
    if (from.entries().any { it.name != FOLDERS_TO_ADD && it.entries().isNotEmpty() }) throw IOException("ripristino non finito")
    remove(from)
}

internal const val FOLDERS_TO_ADD = "folders.json"
internal const val VAULTS_TO_ADD = "vaults"
internal const val VOICES_TO_ADD = "voices"
internal const val MADE_TO_ADD = "made"
internal const val PROJECTS_TO_ADD = "projects"
