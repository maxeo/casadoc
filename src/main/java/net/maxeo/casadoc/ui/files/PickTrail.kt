package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.files.PickKind
import java.io.File

/**
 * Da dove si è passati nel selettore: [base] è la cartella aperta con un accesso rapido, sopra cui «indietro» non sale; [origin] il
 * posto da cui si è cominciata una ricerca.
 */
class PickTrail(var base: File? = null, var origin: Place = Place.Recent) {
    /** Si sta andando da [from] a [to]; [top] è la cima della memoria in cui sta la cartella. */
    fun moved(from: Place, to: Place, top: File?) {
        if (to is Place.Search) {
            if (from !is Place.Search) origin = from
            return
        }
        val at = base
        base = if (to !is Place.Folder) null else if (at != null && to.file.startsWith(at)) at else top
    }

    /** Dove porta «indietro»; null se da lì si esce. */
    fun up(place: Place): Place? = when (place) {
        is Place.Search -> origin
        is Place.Folder -> if (place.file == base) null else place.file.parentFile?.let(Place::Folder)
        else -> null
    }

    /** Il posto da ricordare: di una ricerca conta quello da cui è partita. */
    fun worth(place: Place) = if (place is Place.Search) origin else place

    companion object {
        fun encode(place: Place): String? = when (place) {
            Place.Recent -> "recent"
            is Place.Kind -> "kind:${place.category.name}"
            is Place.Folder -> "folder:${place.file.path}"
            else -> null
        }

        /** null se non c'è più, o se non serve a scegliere [kind]. */
        fun decode(text: String?, kind: PickKind): Place? = when {
            text == null -> null
            text == "recent" -> Place.Recent
            text.startsWith("kind:") -> kind.categories.firstOrNull { it.name == text.removePrefix("kind:") }?.let(Place::Kind)
            text.startsWith("folder:") -> File(text.removePrefix("folder:")).takeIf { it.isDirectory }?.let(Place::Folder)
            else -> null
        }

        /** Fra gli accessi rapidi [places] quello in cui si trova [place]: di più cartelle la più vicina. */
        fun current(places: List<Place>, place: Place): Place? = places.firstOrNull { it == place }
            ?: (place as? Place.Folder)?.let { at -> places.filterIsInstance<Place.Folder>().filter { at.file.startsWith(it.file) }.maxByOrNull { it.file.path.length } }
    }
}
