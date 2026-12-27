package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBufferedFileInputStream
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException

/** Un PDF da lavorare, che si mostra come [name]; la password resta in memoria e basta. */
class PdfSource(val file: File, val password: String = "", val name: String = file.name)

/** Serve una password: [wrong] se quella data non va, [owner] se apre il PDF ma non permette di cambiarlo. */
class PdfPasswordException(val wrong: Boolean, val owner: Boolean) : Exception(), ShownProblem {
    override val text get() = UiText(if (owner) R.string.pdftools_owner_needed else if (wrong) R.string.pdftools_password_wrong else R.string.pdftools_password_needed)
    override val message get() = text.toString()
}

/** Quello che si vede di un PDF senza leggerlo tutto con pdfbox, che per uno grande ci mette molto. */
class PdfTraits(val locked: Boolean, val signed: Boolean)

/** Che cosa permette a chi lo apre un PDF protetto: cambiarlo ([edit]), compilarne il modulo ([fill]). */
class PdfAccess(val edit: Boolean, val fill: Boolean)

/** Gli strumenti PDF: leggono i file dati e ne scrivono di nuovi. pdfbox lavora su file d'appoggio in una cartella che chi chiama poi butta. Tutto bloccante. */
object PdfTools {
    /** Quanto pdfbox tiene in memoria prima di passare al disco. */
    private const val IN_MEMORY = 16L * 1024 * 1024
    const val MAX_PASSWORD_BYTES = 127

    /** Le chiavi di cifratura e firma stanno sempre in chiaro nel file: si cercano così, senza interpretarlo. */
    fun traits(file: File): PdfTraits {
        val wanted = listOf("/Encrypt", "/ByteRange").map { it.toByteArray() }
        val found = BooleanArray(wanted.size)
        val buffer = ByteArray(256 * 1024)
        var kept = 0
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buffer, kept, buffer.size - kept)
                if (n < 0) break
                val end = kept + n
                for (i in 0 until end) if (buffer[i] == '/'.code.toByte()) wanted.forEachIndexed { w, word ->
                    if (!found[w] && i + word.size <= end && word.indices.all { buffer[i + it] == word[it] }) found[w] = true
                }
                // una parola può stare a cavallo di due letture
                kept = minOf(end, 16)
                buffer.copyInto(buffer, 0, end - kept, end)
            }
        }
        return PdfTraits(found[0], found[1])
    }

    /** Quante pagine ha; lancia [PdfPasswordException] se la password di [source] non basta. */
    fun pages(source: PdfSource, work: File, progress: Progress = Progress()): Int = guarded(work) { open(source, work, Track(progress, "")).use { it.numberOfPages } }

    /** Unisce [sources] in quell'ordine. */
    fun merge(sources: List<PdfSource>, target: File, work: File, progress: Progress) = guarded(work) {
        val total = sources.sumOf { it.file.length() }.coerceAtLeast(1).toDouble()
        blank(work).use { out ->
            var done = 0L
            val copier = PageCopier(out)
            for (s in sources) {
                val track = Track(progress, s.name, done / total * 0.7, (done + s.file.length()) / total * 0.7)
                open(s, work, track).use { copier.add(it, it.pages.indices(), track) }
                done += s.file.length()
            }
            copier.finish()
            save(out, target, sources.sumOf { it.file.length() }, Track(progress, target.name, 0.7, 1.0))
        }
    }

    /** Porta le [pages] (da 0) di [source] in fondo al PDF di [copier]; dà le pagine nuove. */
    internal fun bring(source: PdfSource, pages: List<Int>, copier: PageCopier, work: File, progress: Progress): List<PDPage> = guarded(work) {
        val track = Track(progress, source.name)
        open(source, work, track).use { copier.add(it, pages, track) }
    }

    /** Un file per ognuno dei [groups] di pagine, nella cartella [folder] e in quell'ordine; con la password di [source], se ne ha una. */
    fun split(source: PdfSource, groups: List<List<Int>>, folder: File, work: File, progress: Progress): List<File> = guarded(work) {
        val name = source.name
        open(source, work, Track(progress, name, 0.0, 0.3)).use { pdf ->
            groups.mapIndexed { i, pages ->
                val track = Track(progress, name, 0.3 + 0.7 * i / groups.size, 0.3 + 0.7 * (i + 1) / groups.size)
                track.at(0.0)
                val target = File(folder, "part-$i.pdf")
                blank(work).use { out ->
                    PageCopier(out).run {
                        add(pdf, pages, track)
                        finish()
                    }
                    if (source.password.isNotEmpty() && pdf.isEncrypted) protect(out, source.password)
                    save(out, target, source.file.length() * pages.size / pdf.numberOfPages, track)
                }
                target
            }
        }
    }

    /** Scrive una copia con le immagini ridotte; falso, e niente file, se non è venuta più piccola. */
    fun compress(source: PdfSource, target: File, level: ShrinkLevel, work: File, progress: Progress, codec: ImageCodec = AndroidImages): Boolean = guarded(work) {
        val name = source.name
        open(source, work, Track(progress, name, 0.0, 0.2)).use { pdf ->
            ImageShrinker(pdf, level, codec).run(Track(progress, name, 0.2, 0.85))
            if (source.password.isNotEmpty() && pdf.isEncrypted) protect(pdf, source.password)
            save(pdf, target, source.file.length(), Track(progress, name, 0.85, 1.0))
        }
        (target.length() < source.file.length()).also { if (!it) target.delete() }
    }

    /** Una copia che si apre solo con [password] (AES-256), riaperta per essere certi che sia così. */
    fun lock(source: PdfSource, target: File, password: String, work: File, progress: Progress) = guarded(work) {
        val name = source.name
        val pages = open(source, work, Track(progress, name, 0.0, 0.35)).use { pdf ->
            try {
                protect(pdf, password)
                save(pdf, target, source.file.length(), Track(progress, name, 0.35, 0.7))
            } catch (e: IllegalArgumentException) {
                // la norma vieta qualche carattere (di controllo, non assegnati)
                throw CasadocException(UiText(R.string.pdftools_password_characters))
            }
            pdf.numberOfPages
        }
        open(PdfSource(target, password), work, Track(progress, name, 0.7, 1.0)).use { if (it.numberOfPages != pages || !it.isEncrypted) throw IOException("copia cifrata diversa") }
    }

    /** Una copia che si apre senza password. */
    fun unlock(source: PdfSource, target: File, work: File, progress: Progress) = guarded(work) {
        open(source, work, Track(progress, source.name, 0.0, 0.5)).use { pdf ->
            pdf.isAllSecurityToBeRemoved = true
            save(pdf, target, source.file.length(), Track(progress, source.name, 0.5, 1.0))
        }
    }

    /** Scrive in [target] una copia in chiaro da guardare e basta: qui va bene anche la password di chi può solo leggere. */
    fun read(source: PdfSource, target: File, work: File, progress: Progress): PdfAccess = guarded(work) {
        open(source, work, Track(progress, source.name, 0.0, 0.5), reading = true).use { pdf ->
            val can = pdf.currentAccessPermission
            pdf.isAllSecurityToBeRemoved = true
            save(pdf, target, source.file.length(), Track(progress, source.name, 0.5, 1.0))
            PdfAccess(can.canModify(), can.canModify() || can.canFillInForm() || can.canModifyAnnotations())
        }
    }

    /** Lancia un'eccezione se [copy] non è protetto, o non si apre con [password]. */
    fun check(copy: File, password: String, work: File): Unit = guarded(work) {
        open(PdfSource(copy, password), work, Track(Progress(), ""), reading = true).use { if (!it.isEncrypted) throw IOException("copia senza protezione") }
    }

    private fun protect(pdf: PDDocument, password: String) {
        pdf.isAllSecurityToBeRemoved = false
        pdf.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply {
            encryptionKeyLength = 256
            isPreferAES = true
        })
    }

    private fun setting(work: File) = MemoryUsageSetting.setupMixed(IN_MEMORY).setTempDir(work)

    private fun blank(work: File) = PDDocument(setting(work))

    // come PDDocument.load, ma si può annullare mentre legge
    private fun open(source: PdfSource, work: File, track: Track, reading: Boolean = false): PDDocument {
        val size = source.file.length().coerceAtLeast(1)
        val input = object : RandomAccessBufferedFileInputStream(source.file) {
            // quanto si è letto, non dove si è: l'indice e le pagine si guardano per primi, e stanno sparsi fino in fondo
            private var done = 0L
            override fun read(): Int = super.read().also { if (it >= 0) done++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) done += it }
            override fun seek(position: Long) {
                track.at((done.toDouble() / size).coerceAtMost(1.0))
                super.seek(position)
            }
        }
        val scratch = ScratchFile(setting(work))
        val pdf = try {
            PDFParser(input, source.password, scratch).run {
                parse()
                pdDocument
            }
        } catch (e: InvalidPasswordException) {
            scratch.close()
            input.close()
            throw PdfPasswordException(wrong = source.password.isNotEmpty(), owner = false)
        } catch (e: Throwable) {
            scratch.close()
            input.close()
            throw e
        }
        try {
            // si apre, ma chi l'ha fatto non voleva che si cambiasse: ci vuole la password dei permessi
            if (!reading && pdf.isEncrypted && !pdf.currentAccessPermission.isOwnerPermission) throw PdfPasswordException(wrong = false, owner = true)
            if (pdf.numberOfPages == 0) throw CasadocException(UiText(R.string.pdf_no_pages))
        } catch (e: Throwable) {
            pdf.close()
            throw e
        }
        return pdf
    }

    private fun save(pdf: PDDocument, target: File, expected: Long, track: Track) {
        val total = expected.coerceAtLeast(1).toDouble()
        val out = object : FilterOutputStream(target.outputStream().buffered(64 * 1024)) {
            private var written = 0L
            private var told = 0L
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
                written += len
                if (written - told > 64 * 1024) {
                    told = written
                    track.at(written / total)
                }
            }
        }
        (out as OutputStream).use { pdf.save(it) }
    }

    // un PDF rovinato fa cadere pdfbox in molti modi: per chi usa l'app sono tutti lo stesso
    private inline fun <T> guarded(work: File, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: OutOfMemoryError) {
        throw CasadocException(UiText(R.string.pdftools_too_large))
    } catch (e: StackOverflowError) {
        throw CasadocException(UiText(R.string.pdftools_damaged))
    } catch (e: Exception) {
        throw when {
            e is ShownProblem -> e
            work.usableSpace < FileOperations.RESERVE -> FileProblem(FileOperations.NO_SPACE)
            else -> CasadocException(UiText(R.string.pdftools_damaged))
        }
    }

    private fun Iterable<*>.indices() = (0 until count()).toList()
}

/** Il pezzo di avanzamento, da [from] a [to] (su 1), di un passo del lavoro. */
internal class Track(private val progress: Progress, private val name: String, private val from: Double = 0.0, private val to: Double = 1.0) {
    private var last = 0.0

    /** A che punto è questo passo, da 0 a 1; si ferma qui se si è annullato. */
    fun at(fraction: Double) {
        last = maxOf(last, fraction.coerceIn(0.0, 1.0))
        progress.step(((from + (to - from) * last) * 1000).toLong(), 1000, name)
    }

    fun check() = at(last)
}
