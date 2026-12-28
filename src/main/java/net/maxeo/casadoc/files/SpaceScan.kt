package net.maxeo.casadoc.files

import java.io.File
import java.util.PriorityQueue

/**
 * Quanto occupano i file per gruppo (null: tutti gli altri) e le cartelle con più roba dentro, contando solo i file loro; [largest] sono i
 * pesi dei [SpaceScan.TOP] file più grandi, dal più grande.
 */
class Space(val kinds: Map<Category?, Long>, val folders: List<Pair<File, Long>>, val largest: List<Long>)

object SpaceScan {
    const val TOP = 3

    /** Conta i file di [roots]; quelli di [others], le altre memorie, solo per dire i più grandi. */
    fun of(roots: List<File>, count: Int, progress: Progress, others: List<File> = emptyList()): Space {
        val kinds = HashMap<Category?, Long>()
        val folders = HashMap<File, Long>()
        val largest = PriorityQueue<Long>()
        var seen = 0L
        fun weigh(size: Long) {
            largest += size
            if (largest.size > TOP) largest.poll()
        }
        for (root in roots) FileTree.walk(root, hidden = true) { f, a ->
            progress.step(++seen, 0, f.name)
            weigh(a.size())
            kinds.merge(Category.of(f.name), a.size(), Long::plus)
            f.parentFile?.let { folders.merge(it, a.size(), Long::plus) }
        }
        for (root in others) FileTree.walk(root, hidden = true) { f, a ->
            progress.step(++seen, 0, f.name)
            weigh(a.size())
        }
        return Space(kinds, folders.entries.sortedByDescending { it.value }.take(count).filter { it.value > 0 }.map { it.key to it.value }, largest.sortedDescending())
    }
}
