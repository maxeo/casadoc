package net.maxeo.casadoc.ui.files

import java.io.File

/** Che cosa si fa nel posto che si sceglie: dà il nome al tasto in fondo al selettore. */
enum class SaveAction { COPY, MOVE, SAVE, EXTRACT }

/**
 * Dove salvare, come risponde il selettore di CasaDoc: una cartella del telefono, la cartella Download quando manca l'accesso ai file
 * (ci si scrive con MediaStore), o una cartella di un collegamento con quelle che ci portano.
 */
sealed interface SavePlace {
    data class Phone(val folder: File) : SavePlace
    data object Downloads : SavePlace
    data class Remote(val account: String, val steps: List<Step>) : SavePlace

    /** Una riga di testo, da passare fra le finestre e da tenere mentre Android chiude l'app. */
    fun encode(): String = when (this) {
        is Phone -> pack(listOf(PHONE, folder.path))
        Downloads -> DOWNLOADS
        is Remote -> pack(listOf(REMOTE, account) + steps.flatMap { listOf(it.id, it.name) })
    }

    /** Dove ci si trova nel selettore. */
    fun place(): Place = when (this) {
        is Phone -> Place.Folder(folder)
        Downloads -> Place.Downloads
        is Remote -> Place.Remote(account, steps)
    }

    companion object {
        const val EXTRA = "savePlace"
        private const val PHONE = "phone"
        private const val DOWNLOADS = "downloads"
        private const val REMOTE = "remote"

        /** null se il testo non è un posto. */
        fun decode(text: String?): SavePlace? {
            val parts = text?.let(::unpack) ?: return null
            return when (parts.firstOrNull()) {
                PHONE -> parts.getOrNull(1)?.takeIf { parts.size == 2 && it.isNotEmpty() }?.let { Phone(File(it)) }
                DOWNLOADS -> Downloads.takeIf { parts.size == 1 }
                REMOTE -> if (parts.size >= 4 && parts.size % 2 == 0 && parts[1].isNotEmpty()) Remote(parts[1], parts.drop(2).chunked(2).map { Step(it[0], it[1]) }) else null
                else -> null
            }
        }

        /** Il posto del selettore in cui si salva; null se lì non si può. */
        fun of(place: Place): SavePlace? = when (place) {
            is Place.Folder -> Phone(place.file)
            Place.Downloads -> Downloads
            is Place.Remote -> if (place.isShared) null else Remote(place.account, place.steps)
            else -> null
        }

        // i nomi delle cartelle remote possono avere qualunque carattere: «\» e il capo si scrivono preceduti da «\»
        private fun pack(parts: List<String>) = parts.joinToString("\n") { it.replace("\\", "\\\\").replace("\n", "\\n") }

        private fun unpack(text: String): List<String> {
            val parts = ArrayList<String>()
            val now = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                when {
                    c == '\n' -> {
                        parts += now.toString()
                        now.clear()
                    }
                    c != '\\' -> now.append(c)
                    i >= text.length -> return emptyList()
                    else -> when (text[i++]) {
                        '\\' -> now.append('\\')
                        'n' -> now.append('\n')
                        else -> return emptyList()
                    }
                }
            }
            parts += now.toString()
            return parts
        }
    }
}
