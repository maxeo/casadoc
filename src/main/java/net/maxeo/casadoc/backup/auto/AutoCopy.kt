package net.maxeo.casadoc.backup.auto

import net.maxeo.casadoc.backup.BackupException
import net.maxeo.casadoc.backup.BackupKey
import net.maxeo.casadoc.backup.BackupProblem
import net.maxeo.casadoc.backup.BackupSource
import net.maxeo.casadoc.backup.Meter
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteSecrets
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.ui.files.SavePlace
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CancellationException

/** La chiave delle copie automatiche, chiusa da una del Keystore. La password non passa mai di qui. */
class KeptKey(private val secrets: RemoteSecrets) {
    fun close(key: BackupKey): String = secrets.seal(Base64.getEncoder().encodeToString(key.pack()), PLACE)

    /** null se il Keystore non la dà più. Su certi telefoni a volte sbaglia e un attimo dopo va: prima di dirla persa si riprova. */
    fun open(closed: String?): BackupKey? {
        if (closed == null) return null
        repeat(TRIES) { n ->
            if (n > 0) Thread.sleep(300)
            secrets.open(closed, PLACE)?.let { return BackupKey.unpack(Base64.getDecoder().decode(it)) }
        }
        return null
    }

    private companion object {
        const val TRIES = 3
        const val PLACE = "backup/auto"
    }
}

/**
 * Una copia automatica, dall'inizio alla fine: guarda se è cambiato qualcosa, ne mette una nuova al suo posto e poi toglie le più vecchie
 * fatte da qui. [shelfFor] apre il posto e lo chiude da sé; [cleanup] riceve i guai nel togliere, che si ritenta la volta dopo. Bloccante.
 */
class AutoCopy(private val store: AutoStore, private val keys: KeptKey, private val now: () -> Long = System::currentTimeMillis, private val cleanup: (Exception) -> Unit = {},
    private val shelfFor: (place: SavePlace, part: String, use: (BackupShelf) -> Unit) -> Unit) {
    /** Il nome della copia appena fatta, o null se quella di prima andava ancora bene. */
    fun run(source: BackupSource, name: String, progress: Progress): String? {
        val state = store.read()
        val place = state.place ?: throw AutoException(AutoProblem.PLACE)
        // mai una copia aperta al posto di una chiusa
        val key = if (state.open) null else keys.open(state.key) ?: throw AutoException(AutoProblem.KEY)
        val where = place.encode()
        val print = "${key?.id}|${source.print()}"
        var made: String? = null
        shelfFor(place, "casadoc-${state.self}.part") { shelf ->
            shelf.clean()
            val last = state.copies.lastOrNull { it.place == where }
            if (last != null && last.print == print && shelf.look(last) == Presence.OURS) {
                store.update { it.copy(checked = now()).well() }
                return@shelfFor
            }
            val size = source.size()
            val meter = Meter(progress, size * shelf.passes)
            val new = shelf.keep(name, size, meter, { out -> source.write(out, key, meter::passed) }) { source.check(it, key) }
            made = new.name
            val time = now()
            val all = store.update { it.copy(made = time, checked = time, copies = it.copies + AutoCopyMade(where, new.id, new.name, new.size, new.head, print)).well() }
            val gone = tooOld(all.copies.filter { it.place == where }.asReversed(), all.keep, shelf)
            store.update { it.copy(copies = it.copies - gone) }
        }
        return made
    }

    private fun AutoState.well() = copy(problem = null, failures = 0, cuts = 0)

    /**
     * Toglie le copie di troppo di [copies], dalla più nuova, e dà quelle a cui non pensare più. Contano solo quelle che ci sono davvero: una
     * sparita, o diventata un altro file, si dimentica senza toccare niente; una che non si riesce a guardare resta per la volta dopo.
     */
    private fun tooOld(copies: List<AutoCopyMade>, keep: Int, shelf: BackupShelf): Set<AutoCopyMade> {
        var there = 0
        return copies.filterTo(HashSet()) { c ->
            try {
                if (shelf.look(c) != Presence.OURS) return@filterTo true
                if (++there <= keep) return@filterTo false
                shelf.remove(c)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                cleanup(e)
                false
            }
        }
    }

    companion object {
        /** Il perché di [e], in parole da ridire anche dopo, in un'altra lingua. */
        fun problemOf(e: Exception): AutoProblem = when (e) {
            is AutoException -> e.problem
            is StorageException -> AutoProblem.FULL
            is BackupException -> if (e.problem == BackupProblem.VAULT) AutoProblem.VAULT else AutoProblem.OTHER
            is RemoteException -> when (e.problem) {
                RemoteProblem.AUTH, RemoteProblem.CERTIFICATE -> AutoProblem.ACCOUNT
                RemoteProblem.OFFLINE, RemoteProblem.BUSY -> AutoProblem.OFFLINE
                RemoteProblem.NOT_FOUND, RemoteProblem.FORBIDDEN -> AutoProblem.PLACE
                RemoteProblem.FULL -> AutoProblem.FULL
                else -> AutoProblem.OTHER
            }
            // la cartella c'è ma non ci si può scrivere: l'accesso ai file è stato tolto
            is FileNotFoundException, is SecurityException -> AutoProblem.PLACE
            else -> if (e is IOException && "ENOSPC" in e.message.orEmpty()) AutoProblem.FULL else AutoProblem.OTHER
        }
    }
}
