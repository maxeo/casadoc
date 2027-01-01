package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * I file che stanno arrivando dal browser. Ognuno si riempie in un file nascosto e prende il suo nome solo quando è intero: se la rete cade, o
 * si ricarica la pagina, si riprende da dove era. Vive più del sito, che cambiando rete si spegne. Il codice di un arrivo è a caso, e serve
 * comunque essere entrati. Da qualunque thread.
 */
class Uploads(private val clock: () -> Long) {
    class Part internal constructor(val id: String, internal val shelf: Shelf, val at: String, val name: String, val size: Long, internal val modified: Long?, internal val replace: Boolean,
        /** Gli arrivi partiti insieme si annullano insieme. */ internal val batch: String, internal val file: File) {
        /** Quanti byte ci sono. */
        @Volatile var have = 0L
            internal set

        /** Col suo nome, finito. */
        @Volatile var landed: Landed? = null
            internal set

        /** Perché non può finire, anche riprovando. */
        @Volatile var problem: UiText? = null
            internal set

        /** Perché si è fermato, se non è stata la rete: con un po' di posto in più può riprendere. */
        @Volatile var stopped: UiText? = null
            internal set

        /** Chi lo sta caricando: dopo un rientro è chi lo riprende. */
        @Volatile internal lateinit var guest: Guest

        // da quando chi lo caricava non è più dentro; 0 se c'è
        @Volatile internal var left = 0L

        // cresce a ogni ripresa: chi stava scrivendo su un collegamento caduto si ferma
        internal var turn = 0
        internal var over = false
        @Volatile internal var touched = 0L
    }

    private val parts = ConcurrentHashMap<String, Part>()

    @Synchronized fun start(guest: Guest, shelf: Shelf, at: String, name: String, size: Long, modified: Long?, replace: Boolean, batch: String): Part {
        tidy()
        val open = parts.values.filter { it.landed == null }
        if (open.count { it.guest === guest } >= EACH) throw FileProblem(UiText(R.string.web_too_many_uploads))
        // prima di dire di no si lasciano andare quelli di chi è uscito
        for (p in open.filter { it.left > 0 }.sortedBy { it.left }.take(maxOf(0, open.size - MOST + 1))) drop(p.id)
        if (parts.values.count { it.landed == null } >= MOST) throw HttpProblem(429)
        val p = Part(UUID.randomUUID().toString(), shelf, at, name, size, modified, replace, batch, shelf.part(at, name, size))
        p.guest = guest
        p.touched = clock()
        parts[p.id] = p
        return p
    }

    operator fun get(id: String): Part? = parts[id]

    /** Aggiunge a [p] quello che arriva da [input], che comincia al byte [from]; falso se non è lì che si era rimasti. Quello arrivato prima di un'interruzione resta. */
    fun fill(guest: Guest, p: Part, from: Long, input: InputStream): Boolean {
        val mine = synchronized(p) {
            if (p.over || p.landed != null || from != p.have) return false
            p.stopped = null
            p.guest = guest
            p.left = 0
            ++p.turn
        }
        fun sure() {
            if (p.over || p.turn != mine || !guest.inside) throw IOException("ripreso o annullato")
        }
        try {
            RandomAccessFile(p.file, "rw").use { f ->
                f.seek(from)
                val b = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(b)
                    if (n < 0) break
                    synchronized(p) {
                        sure()
                        if (p.have + n > p.size) throw HttpProblem(400)
                        keep(p, f, b, n)
                    }
                }
                synchronized(p) {
                    sure()
                    if (p.have == p.size) f.fd.sync()
                }
            }
        } catch (e: IOException) {
            p.touched = clock()
            throw e
        }
        if (p.have == p.size) land(p, mine)
        return true
    }

    private fun keep(p: Part, f: RandomAccessFile, b: ByteArray, n: Int) {
        try {
            f.write(b, 0, n)
        } catch (e: IOException) {
            p.stopped = FileOperations.NO_SPACE
            throw FileProblem(FileOperations.NO_SPACE)
        }
        p.have += n
        p.touched = clock()
    }

    private fun land(p: Part, mine: Int) = synchronized(p) {
        if (p.over || p.turn != mine || p.landed != null) return
        try {
            p.landed = p.shelf.land(p.at, p.name, p.file, p.modified, p.replace)
        } catch (e: Exception) {
            p.problem = (e as? ShownProblem)?.text ?: UiText(if (e is Missing) R.string.common_file_gone else R.string.files_failed_io)
            throw e
        } finally {
            p.shelf.drop(p.file)
        }
    }

    /** Rinuncia a [id]: di quello che era arrivato non resta niente. */
    fun drop(id: String) {
        val p = parts.remove(id) ?: return
        synchronized(p) {
            p.over = true
            if (p.landed == null) p.shelf.drop(p.file)
        }
    }

    /** [guest] se n'è andato da sé: quello che aveva a metà non serve più. */
    fun leave(guest: Guest) = parts.values.filter { it.guest === guest && it.landed == null }.forEach { drop(it.id) }

    /** Via quelli che nessuno riprende da troppo tempo, e il ricordo di quelli finiti. */
    fun tidy() {
        val now = clock()
        for (p in parts.values) {
            if (p.left == 0L && !p.guest.inside) p.left = now
            val waiting = p.landed == null && p.problem == null
            if (now - p.touched > (if (waiting) KEEP else DONE) || waiting && p.left > 0 && now - p.left > AWAY) drop(p.id)
        }
    }

    fun clear() = parts.keys.toList().forEach(::drop)

    companion object {
        /** Quanto si tiene un arrivo fermo. */
        const val KEEP = 6 * 3_600_000L
        private const val DONE = 10 * 60_000L
        private const val MOST = 100

        /** Quanti ne può avere a metà uno solo: la pagina ne manda tre per volta, gli altri sono quelli in pausa. */
        const val EACH = 20

        /** Quanto si aspetta che rientri chi è stato scollegato, o ha cambiato rete. */
        const val AWAY = 30 * 60_000L
    }
}
