package net.maxeo.casadoc.files

import java.io.File
import java.util.UUID

/**
 * Le copie di lavoro: quello che si scrive per un momento e si toglie appena finito, anche in chiaro. Stanno tutte sotto una cartella della
 * cache, e ogni processo ne ha una sua, nuova: quelle nelle altre sono di un'app morta a metà e si buttano senza guardare ([tidy],
 * [clear]), quelle nella sua sono in uso e le toglie chi le ha fatte. Chi scrive un file di passaggio lo chiede qui, mai a `cacheDir` o a
 * `File.createTempFile`.
 */
object WorkFiles {
    private const val ROOT = "work"

    /** Quelle che aspettano una scelta in un'altra schermata: se intanto Android chiude l'app si ritrovano. */
    private const val WAITING = "waiting"
    private const val A_DAY = 24 * 3_600_000L

    // dove stavano fino alla 0.4.12: qui non ci scrive più nessuno
    private val OLD_FOLDERS = setOf("auto-backup", "convert", "extract", "index", "motion", "office-edit", "pdf-edit", "pdf-form", "pdf-open", "pdf-tools", "photo-pdf", "print",
        "remote-work", "retouch", "save-as", "speech-audio", "speech-live", "video-sound", "viewer-pdf")
    private val OLD_NAMES = Regex("livelli\\d+|disegno\\d+\\.pdf|signed\\d+\\.tmp|PDFBox\\d+\\.tmp|second-.+\\.mp4|studio-blank\\.png(\\.tmp)?")

    // sul computer, nelle prove, non c'è un'app che chiami [start]
    @Volatile private var cache = File(System.getProperty("java.io.tmpdir").orEmpty(), "casadoc")
    @Volatile private var own = UUID.randomUUID().toString()
    private val held = HashSet<File>()

    private val root get() = File(cache, ROOT)

    /** All'avvio, prima di tutto il resto: da qui in poi le copie dei processi di prima non le usa più nessuno. Non tocca il disco. */
    fun start(cache: File) {
        this.cache = cache
        own = UUID.randomUUID().toString()
        synchronized(held) { held.clear() }
    }

    /** La cartella dei lavori di un tipo; può non esserci ancora. */
    fun folder(kind: String) = File(root, "$own/$kind")

    /** Una cartella nuova, già fatta, per un lavoro solo. */
    fun fresh(kind: String) = File(folder(kind), UUID.randomUUID().toString()).also { it.mkdirs() }

    /** Dove scrivere un file nuovo, per un lavoro solo. */
    fun file(kind: String, extension: String) = File(folder(kind).also { it.mkdirs() }, "${UUID.randomUUID()}.$extension")

    /** Una cartella nuova per un file che aspetta una scelta: la toglie chi l'ha avuta, dopo. */
    fun waiting() = File(root, "$WAITING/${UUID.randomUUID()}").also {
        hold(it)
        it.mkdirs()
    }

    /** [folder], di quelle date da [waiting], serve ancora: anche a chi la ritrova in un altro processo. */
    fun hold(folder: File) {
        synchronized(held) { held += folder }
    }

    /** Le copie rimaste da un processo morto; quelle che forse aspettano ancora una scelta restano un giorno. Bloccante. */
    fun tidy() = sweep { it.lastModified() < System.currentTimeMillis() - A_DAY }

    /** Tutte quelle che questo processo non sta usando: un documento entra in cassaforte, e una potrebbe essere sua. Bloccante. */
    fun clear() = sweep { true }

    private fun sweep(gone: (File) -> Boolean) {
        for (f in root.listFiles().orEmpty()) when (f.name) {
            own -> {}
            WAITING -> for (w in f.listFiles().orEmpty()) if (gone(w) && synchronized(held) { w !in held }) w.deleteRecursively()
            else -> f.deleteRecursively()
        }
        for (f in cache.listFiles().orEmpty()) if (f.name in OLD_FOLDERS || OLD_NAMES.matches(f.name)) f.deleteRecursively()
    }
}
