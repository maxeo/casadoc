package net.maxeo.casadoc.video.ready

import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.photo.similar.PhotoPrint
import net.maxeo.casadoc.photo.similar.SimilarKind
import net.maxeo.casadoc.photo.similar.SimilarPhoto
import net.maxeo.casadoc.photo.similar.SimilarPhotos
import java.io.File

/** Delle foto quasi uguali ne resta una: la migliore del gruppo, come in «Foto simili». */
object Alike {
    /** I file di [prints] da lasciare fuori. */
    fun extra(prints: Map<File, PhotoPrint>): Set<File> {
        // lo stesso file due volte, anche di una schermata o di un disegno, che il confronto qui sotto lascia stare
        val same = prints.entries.groupBy { (file, p) -> listOf(file.length(), p.width, p.height, p.luma.contentHashCode(), p.chroma.contentHashCode()) }
            .values.flatMapTo(HashSet()) { group -> group.drop(1).map { it.key } }
        val photos = prints.filterKeys { it !in same }.map { (file, print) -> SimilarPhoto(FileEntry(file, false, file.length(), file.lastModified()), print) }
        val found = SimilarPhotos.of(photos)
        return same + (found.groups(SimilarKind.SHOTS) + found.groups(SimilarKind.COPIES)).flatMap { g -> g.photos.drop(1).map { it.entry.file } }
    }
}
