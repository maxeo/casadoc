package net.maxeo.casadoc.library

// oltre, le cartelle non le ha fatte l'app: rimetterle a posto terrebbe occupata la libreria a ogni avvio
internal const val MAX_FOLDERS = 20_000
private const val MAX_FOLDER_DEPTH = 100

/** Se sono cartelle che può aver fatto qualcuno, e non un file ostile. */
internal val FolderTree.sane: Boolean get() {
    if (all.size > MAX_FOLDERS) return false
    val parents = all.associate { it.id to it.parent }
    return all.none { f -> generateSequence(f.parent) { parents[it] }.take(MAX_FOLDER_DEPTH + 1).count() > MAX_FOLDER_DEPTH }
}

/** A quale cartella di [ours] corrisponde ognuna di [theirs]: la stessa, o una con lo stesso nome nello stesso posto; le altre sono da aggiungere, dalla cima. */
internal fun matchFolders(theirs: FolderTree, ours: FolderTree): Pair<Map<String, String>, List<LibraryFolder>> {
    val map = HashMap<String, String>()
    val new = ArrayList<LibraryFolder>()
    val inside = theirs.all.groupBy { it.parent }
    val names = (ours.all).associateByTo(HashMap()) { it.parent to it.name.lowercase() }
    val queue = ArrayDeque(inside[null].orEmpty())
    while (queue.isNotEmpty()) {
        val f = queue.removeFirst()
        val parent = f.parent?.let(map::get)
        val name = runCatching { Library.cleanTitle(f.name.replace('/', '-')) }.getOrDefault("-")
        val own = ours[f.id] ?: names[parent to name.lowercase()] ?: LibraryFolder(f.id, name, parent).also {
            new += it
            names[parent to name.lowercase()] = it
        }
        map[f.id] = own.id
        queue += inside[f.id].orEmpty()
    }
    return map to new
}
