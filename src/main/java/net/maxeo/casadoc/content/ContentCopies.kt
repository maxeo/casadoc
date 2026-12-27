package net.maxeo.casadoc.content

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID

/** Per aprire questo contenuto ne serve una copia in chiaro, che non si fa: se [canAsk] la si può chiedere a chi usa l'app. */
class CopyNeededException(val canAsk: Boolean) : IOException("serve una copia in chiaro")

/** Il solo posto dove un contenuto senza file diventa un file in chiaro, dentro [folder]. All'avvio, e quando si chiude tutto, si svuota con [clear]. */
class ContentCopies(private val folder: File) {
    /** Un percorso da leggere finché non si chiude. */
    class Copy internal constructor(val file: File, private val own: File?) : Closeable {
        override fun close() {
            own?.deleteRecursively()
        }
    }

    /** Il percorso di [content]: il suo, se è un file; se no una copia, quando la sua regola lo permette o chi usa l'app ha [agreed]. */
    fun of(content: Content, agreed: Boolean = false): Copy {
        content.file?.let { return Copy(it, null) }
        if (content.copies == CopyRule.NEVER || content.copies == CopyRule.ASK && !agreed) throw CopyNeededException(content.copies == CopyRule.ASK)
        val own = File(folder, UUID.randomUUID().toString())
        try {
            if (!own.mkdirs()) throw IOException("cartella non creata")
            // l'estensione serve a chi legge, il nome no
            val extension = content.name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).take(10)
            val target = File(own, if (extension.isEmpty()) "copy" else "copy.$extension")
            content.stream().use { from -> target.outputStream().use { from.copyTo(it, 1 shl 16) } }
            return Copy(target, own)
        } catch (e: Throwable) {
            own.deleteRecursively()
            throw e
        }
    }

    fun clear() {
        folder.deleteRecursively()
    }
}
