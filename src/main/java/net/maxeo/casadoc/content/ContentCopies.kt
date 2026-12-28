package net.maxeo.casadoc.content

import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.Channels
import java.nio.channels.SeekableByteChannel
import java.util.UUID

/** Per aprire questo contenuto ne serve una copia in chiaro, che non si fa: se [canAsk] la si può chiedere a chi usa l'app. */
class CopyNeededException(val canAsk: Boolean) : IOException("serve una copia in chiaro")

/** Una copia in chiaro da guardare come se non fosse un file: così chi la mostra non ne scrive miniature, testo o posizioni. */
class CopyContent(override val name: String, internal val copy: File) : Content {
    override val size get() = copy.length()
    override fun stream(): InputStream = copy.inputStream()
    override fun channel(): SeekableByteChannel = FileInputStream(copy).channel
}

/** Il solo posto dove un contenuto senza file diventa un file in chiaro, dentro [folder]. All'avvio, e quando si chiude tutto, si svuota con [clear]. */
class ContentCopies(private val folder: File) {
    /** Un percorso da leggere finché non si chiude. */
    inner class Copy internal constructor(val file: File, private val own: File?) : Closeable {
        override fun close() {
            own?.let(::drop)
        }
    }

    // quelle che un'altra app sta ancora leggendo, e fra loro quelle da togliere appena ha finito
    private val lent = HashMap<File, Int>()
    private val waiting = HashSet<File>()

    private fun drop(own: File) = synchronized(lent) {
        if (own in lent) waiting += own else own.deleteRecursively()
        Unit
    }

    /** [content] dato a un'altra app col nome [name]: la copia resta finché non si chiude questo, anche se intanto la si toglie. */
    fun lend(content: CopyContent, name: String): Content = synchronized(lent) {
        val own = content.copy.parentFile!!
        lent[own] = (lent[own] ?: 0) + 1
        Lent(CopyContent(name, content.copy)) {
            synchronized(lent) {
                val left = lent.getValue(own) - 1
                if (left > 0) lent[own] = left else {
                    lent -= own
                    if (waiting.remove(own)) own.deleteRecursively()
                }
            }
        }
    }

    /** Chiudendolo si chiudono anche i canali: un file tolto si leggerebbe ancora da chi l'ha già aperto. */
    private class Lent(private val base: Content, private var end: (() -> Unit)?) : Content by base, Closeable {
        private val channels = HashSet<SeekableByteChannel>()

        override fun stream(): InputStream = Channels.newInputStream(channel())

        @Synchronized override fun channel(): SeekableByteChannel {
            if (end == null) throw IOException("prestito finito")
            return base.channel().also { channels += it }
        }

        @Synchronized override fun close() {
            channels.forEach { runCatching { it.close() } }
            channels.clear()
            end?.invoke()
            end = null
        }
    }

    /** Il percorso di [content]: il suo, se è un file; se no una copia, quando la sua regola lo permette o chi usa l'app ha [agreed]. */
    fun of(content: Content, agreed: Boolean = false): Copy {
        content.file?.let { return Copy(it, null) }
        if (content.copies == CopyRule.NEVER || content.copies == CopyRule.ASK && !agreed) throw CopyNeededException(content.copies == CopyRule.ASK)
        return make(content.name) { target -> content.stream().use { from -> target.outputStream().use { from.copyTo(it, 1 shl 16) } } }
    }

    /** Una copia che scrive [write], per quello che esce da un archivio o da un PDF con la password. [name] dice solo l'estensione. */
    fun make(name: String, write: (File) -> Unit): Copy {
        val own = File(folder, UUID.randomUUID().toString())
        try {
            if (!own.mkdirs()) throw IOException("cartella non creata")
            // l'estensione serve a chi legge, il nome no
            val extension = name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).take(10)
            val target = File(own, if (extension.isEmpty()) "copy" else "copy.$extension")
            write(target)
            return Copy(target, own)
        } catch (e: Throwable) {
            own.deleteRecursively()
            throw e
        }
    }

    fun clear() = folder.listFiles().orEmpty().forEach(::drop)
}
