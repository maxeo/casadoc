package net.maxeo.casadoc.vault

import net.maxeo.casadoc.developer.requireDisk
import net.maxeo.casadoc.format.CasadocReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Tutto quello che la cassaforte scrive, sposta e toglie passa di qui: [step] arriva prima di ogni operazione, e le prove ci fermano
 * l'app in ogni punto. Le date sul disco sono tutte uguali, così non raccontano quando si è lavorato.
 */
class VaultDisk(private val freeSpace: () -> Long, private val step: () -> Unit = {}) {
    fun requireSpace(size: Long) {
        if (size > freeSpace() - CasadocReader.RESERVE) throw VaultException(VaultProblem.FULL)
    }

    private inline fun <T> act(block: () -> T): T {
        step()
        return try {
            requireDisk()
            block()
        } catch (e: VaultException) {
            throw e
        } catch (e: IOException) {
            throw if (freeSpace() < CasadocReader.RESERVE) VaultException(VaultProblem.FULL, e) else e
        }
    }

    fun folder(folder: File) = act { if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cartella non creata") }

    /** Un file nuovo, scritto da [block] e già sul disco quando si torna. */
    fun create(file: File, block: (OutputStream) -> Unit) = act {
        FileOutputStream(file).use { out ->
            // chi cifra chiude il flusso per scrivere la fine: il file si chiude dopo essere arrivato sul disco
            block(object : OutputStream() {
                override fun write(b: Int) = out.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    requireDisk()
                    out.write(b, off, len)
                }
            })
            out.fd.sync()
        }
        hide(file)
    }

    /** Il contenuto di [target] tutto insieme: finché il nuovo non è al sicuro in [temp] resta quello di prima. */
    fun write(target: File, temp: File, bytes: ByteArray) {
        create(temp) { it.write(bytes) }
        move(temp, target)
    }

    /** Se lancia può essersi già spostato, ma non si sa se resterà: chi chiama non elimina niente finché non riesce. */
    fun move(from: File, to: File) {
        act { Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        sync(to.parentFile!!)
        if (from.parentFile != to.parentFile) sync(from.parentFile!!)
    }

    /** Toglie [gone], che nessuno cita più: se ci si ferma a metà si finisce la prossima volta. */
    fun delete(gone: File) = act {
        if (!gone.deleteRecursively()) throw IOException("file non tolto")
        hide(gone.parentFile!!)
    }

    /** Un'operazione sulla libreria, che non è cosa di qui ma è un passo anche lei. */
    fun outside(block: () -> Unit) = act(block)

    /** Mette sul disco anche i nomi: senza, dopo uno spegnimento una rinomina può non esserci stata. Se non riesce lancia. */
    fun sync(folder: File) {
        syncOnly(folder)
        hide(folder)
    }

    /** Come sopra, senza toccare la data: per le cartelle della libreria. */
    fun syncOnly(folder: File) = act {
        if (!WINDOWS) FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }

    companion object {
        // lì una cartella non si può aprire: ci girano solo le prove
        private val WINDOWS = File.separatorChar == '\\'

        // il 1° gennaio 2020: una data qualsiasi, uguale per tutti
        private const val DATE = 1_577_836_800_000L

        fun hide(file: File) {
            file.setLastModified(DATE)
        }
    }
}
