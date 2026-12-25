package net.maxeo.casadoc.files

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** C'è qualcosa con questo nome? Vero anche per un collegamento che non porta da nessuna parte. */
internal fun File.present() = Files.exists(toPath(), LinkOption.NOFOLLOW_LINKS)

internal fun File.isLink() = Files.isSymbolicLink(toPath())

/** Quanto c'è in un file o in una cartella intera. */
data class TreeSize(val bytes: Long, val files: Int, val folders: Int) {
    operator fun plus(o: TreeSize) = TreeSize(bytes + o.bytes, files + o.files, folders + o.folders)
}

/** Giri su una cartella intera. I collegamenti simbolici sono foglie: non si seguono mai. */
object FileTree {
    /** Misura [root]; la cartella stessa non si conta. Quello che non si può leggere ferma tutto se [strict], se no si salta. */
    fun measure(root: File, strict: Boolean = false, step: () -> Unit = {}): TreeSize {
        var bytes = 0L
        var files = 0
        var folders = 0
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                step()
                if (dir != root.toPath()) folders++
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                files++
                if (a.isRegularFile) bytes += a.size()
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, e: IOException): FileVisitResult = if (strict) throw e else FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult = if (strict && e != null) throw e else FileVisitResult.CONTINUE
        })
        return TreeSize(bytes, files, folders)
    }

    /** Cancella [root] con tutto quello che contiene; di un collegamento sparisce solo il collegamento. */
    fun delete(root: File, step: (String) -> Unit = {}) {
        if (!root.present()) return
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                step(file.fileName.toString())
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult {
                if (e != null) throw e
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** I file veri sotto [root], dando [visit] man mano; salta quello che non si legge, i cestini e, se non [hidden], i nascosti. */
    fun walk(root: File, hidden: Boolean, folders: Boolean = false, visit: (File, BasicFileAttributes) -> Unit) {
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                val f = dir.toFile()
                if (dir == root.toPath()) return FileVisitResult.CONTINUE
                if (Trash.owns(f) || Trash.isSystem(f) || !hidden && f.name.startsWith('.') || isReserved(f)) return FileVisitResult.SKIP_SUBTREE
                if (folders) visit(f, a)
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                val f = file.toFile()
                if (a.isRegularFile && !Trash.isSystem(f) && (hidden || !f.name.startsWith('.'))) visit(f, a)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, e: IOException?) = FileVisitResult.CONTINUE
        })
    }

    /** Le cartelle private delle altre app: Android non le lascia leggere a nessuno. */
    fun isReserved(f: File) = (f.name == "data" || f.name == "obb") && f.parentFile?.name == "Android"
}
