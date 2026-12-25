package net.maxeo.casadoc.ui

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Names
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException

/**
 * I file estratti in [folder], che sta nella cache, da portare dove li vuole chi usa l'app: in una cartella [name] di Download o
 * di quella scelta col selettore di Android. Ogni file copiato si toglie subito dalla cache, così lo spazio non raddoppia.
 */
internal class Unpacked(private val context: Context, private val folder: File, name: String, private val progress: Progress) {
    private val resolver = context.contentResolver
    private val name = Names.forDisk(name)
    private val total = folder.walk().filter { it.isFile }.sumOf { it.length() }
    private var done = 0L
    private val created = ArrayList<Uri>()

    /** [tree] null per Download; dà il nome del posto. Annullando si toglie quello che si è già copiato. */
    fun moveTo(tree: Uri?): String = try {
        if (tree == null) {
            toDownloads()
            "Download/$name"
        } else {
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            toTree(folder, document(root, DocumentsContract.Document.MIME_TYPE_DIR, name).also(created::add))
            name
        }
    } catch (e: Throwable) {
        for (u in created.asReversed()) runCatching { if (tree == null) resolver.delete(u, null, null) else DocumentsContract.deleteDocument(resolver, u) }
        throw if (e is SecurityException) CasadocException(UiText(R.string.document_folder_not_writable)) else e
    }

    private fun toDownloads() {
        for (f in folder.walk().filter { it.isFile }) {
            val inside = f.parentFile!!.relativeTo(folder).invariantSeparatorsPath
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                // con un tipo generico il nome resta com'è
                put(MediaStore.Downloads.MIME_TYPE, GENERIC)
                put(MediaStore.Downloads.RELATIVE_PATH, listOf(Environment.DIRECTORY_DOWNLOADS, name, inside).filter { it.isNotEmpty() }.joinToString("/"))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("File non creato")
            created += uri
            copy(f, uri)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        }
    }

    private fun toTree(from: File, into: Uri) {
        for (f in from.listFiles().orEmpty()) {
            if (f.isDirectory) toTree(f, document(into, DocumentsContract.Document.MIME_TYPE_DIR, f.name)) else copy(f, document(into, GENERIC, f.name))
        }
    }

    private fun document(parent: Uri, mime: String, name: String) = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IOException("File non creato")

    private fun copy(f: File, to: Uri) {
        (resolver.openOutputStream(to, "w") ?: throw IOException("File non scritto")).use { out ->
            f.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    progress.step(done, total, f.name)
                }
            }
        }
        f.delete()
        progress.step(done, total, f.name)
    }

    private companion object {
        const val GENERIC = "application/octet-stream"
    }
}
