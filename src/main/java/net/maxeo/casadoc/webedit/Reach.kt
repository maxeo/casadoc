package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.soundedit.SoundDraft
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.ui.files.AppOutside
import net.maxeo.casadoc.video.MadePhoto
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.Spot
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.web.DocumentShelf
import net.maxeo.casadoc.web.Memory
import net.maxeo.casadoc.web.Missing
import net.maxeo.casadoc.web.PhoneShelf
import net.maxeo.casadoc.web.Shelf
import net.maxeo.casadoc.web.folded
import net.maxeo.casadoc.web.namedBackup
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Un file che si chiama [name] dal browser poi non si vedrebbe. */
internal fun unseen(name: String) = folded(name).let { it.isEmpty() || it.startsWith('.') } || namedBackup(name)

/** Quali file può usare un browser: quelli che si vedono dal suo elenco, coi suoi controlli. Una bozza e un montaggio possono averne altri, messi dal telefono. Bloccante. */
class Reach(private val app: CasadocApp, private val shelf: (String) -> Shelf) {
    private val projects = checkNotNull(app.library.projects)

    internal fun spot(f: File) = ProjectPlace.spot(f, projects.base)

    /** Un posto che non c'è, al posto di [f]. */
    internal fun blank(f: File) = projects.missing("${VideoCommands.tag(f)}.${f.extension}")

    /** Un file da aggiungere, chiamato col suo posto; solo quelli che un progetto può usare. */
    fun file(at: String): File {
        val s = try {
            shelf(at).serve(at)
        } catch (e: Missing) {
            throw FileProblem(UiText(R.string.common_file_gone))
        }
        if (s.make != null || spot(s.source).let { it !is Spot.Phone && it !is Spot.Document }) throw FileProblem(UiText(R.string.studio_cannot_use, s.name))
        return s.source
    }

    /** Come si chiama dal browser un posto; null se da lì non si vede. */
    fun at(p: PhotoPlace): String? {
        val at = when {
            p.path != null -> p.volume?.let { root -> "${PhoneShelf.TOP}:${Memory(File(root), "").id}/${File(p.path).relativeTo(File(root)).invariantSeparatorsPath}" }
            p.document != null -> "${DocumentShelf.TOP}:a/${p.document}/${p.item}"
            else -> p.item?.let { "${DocumentShelf.TOP}:i/$it" }
        }
        // passa dagli stessi controlli di quando lo si chiede
        return at?.takeIf { runCatching { shelf(it).serve(it).source == app.soundDesk.fileOf(p) }.getOrDefault(false) }
    }

    fun at(f: File) = at(PhotoPlace(f.path, AppOutside(app).volumeOf(f).path))

    /** Si può usare; quello che l'editor si è fatto da sé, di suo, sì. */
    fun has(f: File): Boolean = when (val s = spot(f)) {
        is Spot.Own -> true
        is Spot.Document -> "${DocumentShelf.TOP}:i/${s.id}".let { at -> runCatching { shelf(at).serve(at) }.isSuccess }
        is Spot.Phone -> at(f) != null
        else -> false
    }

    /** C'è ancora, dov'era: nascondere una cartella le cambia il nome. Svelto, perché si chiede di continuo. */
    fun stays(f: File): Boolean = when (val s = spot(f)) {
        is Spot.Document -> app.library.has(s.id)
        is Spot.Phone -> f.isFile
        else -> true
    }

    /** Da dove viene un'immagine, e quello che ci è finito dentro, si vede da qui ed è ancora lo stesso: dentro la bozza ce ne sono i punti. */
    internal fun draft(i: DraftInfo): Boolean {
        val from = i.origin.takeIf { !it.nowhere && at(it) != null }?.let(app.photoDesk::fileOf) ?: return false
        return same(from, i.mark) && kept(i)
    }

    /** Come [draft], per un'immagine aperta adesso sul telefono: può non avere un posto suo, ma solo il file in cui è stata salvata. */
    internal fun live(i: DraftInfo) = if (i.origin.nowhere) i.target != null && kept(i) else draft(i)

    /** Un audio a metà: si vedono, e sono ancora gli stessi, quello da cui viene e quelli che gli si sono messi accanto. */
    internal fun draft(d: SoundDraft) = heard(d.origin, d.file, d.project.files) && (d.project.files + d.file).all { same(it, d.marks[it]) }

    /** Come [draft], per un audio aperto adesso sul telefono. */
    internal fun live(w: SoundWork) = heard(w.origin, w.file, w.files)
    private fun heard(origin: PhotoPlace, file: File, files: Collection<File>) = at(origin) != null && files.all { it == file || has(it) }

    private fun kept(i: DraftInfo) = !i.unknown && (i.target == null || at(i.target) != null) && i.added.all { has(it.file) && same(it.file, it.mark) }

    private fun same(f: File, mark: String?) = mark != null && try {
        Drafts.mark(f) == mark
    } catch (e: IOException) {
        false
    }
}

/** I file di un montaggio visti da un browser: quelli che non raggiunge per lui mancano. Da qualunque thread; bloccante la prima volta che si chiede di un file. */
internal class Reached(private val reach: Reach) {
    private val known = ConcurrentHashMap<File, Boolean>()
    private fun has(f: File) = known.getOrPut(f) { reach.has(f) }

    /** Uno che si poteva usare non c'è più. */
    fun lost(files: Collection<File>) = files.any { has(it) && !reach.stays(it) }

    /**
     * I file di [p] che non si possono usare. Un'immagine fatta dall'editor si vede se si vede quello da cui viene: di una foto cambiata e di un ritocco si sa, di
     * un fermo immagine no, e allora devono vedersi tutte le riprese e le foto.
     */
    fun closed(p: VideoProject): Set<File> {
        fun made(f: File) = reach.spot(f) is Spot.Made
        fun open(f: File) = f.isFile && has(f)
        val pictures = p.clips.flatMap { listOfNotNull(it.file, it.second?.file, it.made?.original) } + p.overlays.flatMap { listOfNotNull(it.file, it.made?.original) }
        val whole = pictures.all { made(it) || open(it) }
        val safe = HashSet<File>()
        fun piece(file: File, photo: MadePhoto?, patches: List<File>) {
            if (photo != null && !made(photo.original) && open(photo.original)) safe += listOf(file, photo.layers)
            if (file in safe || !made(file) && open(file)) safe += patches
        }
        for (c in p.clips) piece(c.file, c.made, c.patches.map { it.file })
        for (o in p.overlays) piece(o.file, o.made, o.patches.map { it.file })
        return p.files.filterTo(HashSet()) { if (made(it)) !whole && it !in safe else !has(it) }
    }

    /** [p] coi soli file che si possono usare. */
    fun open(p: VideoProject): VideoProject = closed(p).let { no -> if (no.isEmpty()) p else p.withFiles { if (it in no) reach.blank(it) else it } }
}
