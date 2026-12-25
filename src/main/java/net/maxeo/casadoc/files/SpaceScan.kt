package net.maxeo.casadoc.files

import java.io.File

/** Quanto occupano i file per gruppo (null: tutti gli altri) e le cartelle con più roba dentro, contando solo i file loro. */
class Space(val kinds: Map<Category?, Long>, val folders: List<Pair<File, Long>>)

object SpaceScan {
    fun of(roots: List<File>, count: Int, progress: Progress): Space {
        val kinds = HashMap<Category?, Long>()
        val folders = HashMap<File, Long>()
        var seen = 0L
        for (root in roots) FileTree.walk(root, hidden = true) { f, a ->
            progress.step(++seen, 0, f.name)
            kinds.merge(Category.of(f.name), a.size(), Long::plus)
            f.parentFile?.let { folders.merge(it, a.size(), Long::plus) }
        }
        return Space(kinds, folders.entries.sortedByDescending { it.value }.take(count).filter { it.value > 0 }.map { it.key to it.value })
    }
}
