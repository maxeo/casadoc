package net.maxeo.casadoc.ui.files

import android.content.Context
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.cloud.SavedRemote
import net.maxeo.casadoc.convert.Converters
import net.maxeo.casadoc.format.FileTypes
import android.content.Intent
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.SavedStateHandle
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Icons
import java.io.File

/** Che cosa succede ai file scelti insieme: dà il nome al tasto in fondo al selettore. Agli strumenti lo dà [Tool]. */
enum class PickVerb { ADD, CONVERT, UPLOAD }

/** Che cosa ha chiesto chi apre il selettore: che file, se più d'uno e al massimo quanti; con [save] si sceglie invece dove salvare. */
class PickRequest(val kind: PickKind, val multiple: Boolean, val limit: Int = MAX_FILES, val tool: Tool? = null, val save: SaveAction? = null, val verb: PickVerb = PickVerb.ADD) {
    fun into(intent: Intent): Intent = intent.putExtra(KIND, kind.name).putExtra(MULTIPLE, multiple).putExtra(LIMIT, limit).putExtra("tool", tool?.name).putExtra(SAVE, save?.name).putExtra(VERB, verb.name)

    companion object {
        /** Quanti ne passano fra due schermate senza superare quello che Android accetta. */
        const val MAX_FILES = 500
        private const val KIND = "kind"
        private const val MULTIPLE = "multiple"
        private const val LIMIT = "limit"
        private const val SAVE = "save"
        private const val VERB = "verb"

        fun of(intent: Intent) = PickRequest(PickKind.entries.firstOrNull { it.name == intent.getStringExtra(KIND) } ?: PickKind.FILES,
            intent.getBooleanExtra(MULTIPLE, false), intent.getIntExtra(LIMIT, MAX_FILES), Tool.entries.find { it.name == intent.getStringExtra("tool") },
            SaveAction.entries.find { it.name == intent.getStringExtra(SAVE) }, PickVerb.entries.find { it.name == intent.getStringExtra(VERB) } ?: PickVerb.ADD)
    }
}

/** Un accesso rapido del selettore. */
class QuickPlace(val place: Place, val label: UiText, val icon: ImageVector)

/** Quello che [FilesViewModel] fa di diverso quando si scelgono dei file per un'altra schermata: ordine e aspetto sono a parte. */
class Choosing(private val context: Context, private val saved: SavedStateHandle, val request: PickRequest) {
    private val kind = request.kind
    val settings = context.getSharedPreferences(if (kind.media) "pick-media" else "pick", Context.MODE_PRIVATE)

    /** Quello che si vede: le cartelle, e i file adatti se non si sta scegliendo dove salvare. */
    fun shows(entry: FileEntry) = entry.folder || request.save == null && accepts(entry.name)

    fun accepts(name: String) = kind.accepts(name) && (request.tool?.accepts(name) {
        Converters.targets(context, FileTypes.extensionOf(name)).isNotEmpty()
    } ?: true)

    val categories = when (request.tool) {
        null -> kind.categories
        Tool.CONVERT -> kind.categories + Category.ARCHIVES
        Tool.PHOTO_PDF, Tool.RETOUCH, Tool.OCR -> listOf(Category.PHOTOS)
        Tool.TRIM, Tool.EDITOR -> listOf(Category.VIDEOS)
        Tool.AUDIO -> listOf(Category.AUDIO)
        else -> listOf(Category.DOCUMENTS)
    }
    private val last = if (request.save != null) "last-folder" else "last-$kind"
    private val granted = PhoneStorage(context).granted()

    /** Il posto in cui si era prima che Android chiudesse l'app, o quello da cui si è scelto l'ultima volta. */
    val start: Place = PickTrail.decode(saved[PLACE], kind)?.takeIf(::usable) ?: if (request.tool != null) Place.Recent else PickTrail.decode(settings.getString(last, null), kind)?.takeIf(::usable) ?:
        if (request.save == null) Place.Recent else if (granted) Place.Folder(Environment.getExternalStorageDirectory()) else Place.Downloads

    /** Si può ripartire da [place]: per salvare servono una cartella che si può vedere o un collegamento che c'è ancora. */
    private fun usable(place: Place) = when (place) {
        is Place.Folder -> granted
        Place.Downloads -> request.save != null && !granted
        is Place.Remote -> request.save != null && (context as CasadocApp).remotes.find(place.account)?.locked == false
        else -> request.save == null
    }
    val trail = PickTrail(saved.get<String>(BASE)?.let(::File) ?: (start as? Place.Folder)?.file)
    val picked: Set<String> = saved.get<ArrayList<String>>(PICKED).orEmpty().toSet()

    /** Vuoti finché non si sono lette le memorie. */
    var places by mutableStateOf<List<QuickPlace>>(emptyList())

    /** Un avviso da mostrare e dimenticare. */
    var notice by mutableStateOf<UiText?>(null)

    fun moved(from: Place, to: Place, top: File?) {
        trail.moved(from, to, top)
        saved[PLACE] = PickTrail.encode(trail.worth(to))
        saved[BASE] = trail.base?.path
    }

    fun keep(selected: Set<String>) { saved[PICKED] = ArrayList(selected) }

    /** Si è scelto da [place]: la prossima volta si riparte da lì. */
    fun remember(place: Place) = settings.edit().putString(last, PickTrail.encode(trail.worth(place))).apply()

    /** Bloccante. */
    fun read(volumes: List<Volume>, primary: File, favorites: List<String>, remotes: List<SavedRemote>, granted: Boolean): List<QuickPlace> {
        if (request.save != null) return savePlaces(granted, volumes, primary, favorites, remotes)
        val downloads = File(primary, Environment.DIRECTORY_DOWNLOADS)
        return (listOf(QuickPlace(Place.Recent, UiText(R.string.files_recent), Icons.Clock)) +
            categories.map { QuickPlace(Place.Kind(it), UiText(if (it == Category.PHOTOS) R.string.files_pictures else it.label), iconOf(it)) } +
            listOfNotNull(if (downloads.isDirectory) QuickPlace(Place.Folder(downloads), UiText(R.string.files_downloads), Icons.Save) else null) +
            volumes.map { QuickPlace(Place.Folder(it.root), it.name, if (it.removable) Icons.Card else Icons.Phone) } +
            favorites.map(::File).filter { it.isDirectory }.map { QuickPlace(Place.Folder(it), UiText.plain(it.name), Icons.Star) }).distinctBy { it.place }
    }

    private companion object {
        const val PLACE = "pickPlace"
        const val BASE = "pickBase"
        const val PICKED = "picked"
    }
}
