package net.maxeo.casadoc.ui.code

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.view.card.barcode.Barcode

/** Che cosa si è letto: l'immagine com'era, se c'è, e i codici che ci sono dentro. */
internal class Reading(val picture: Bitmap?, val codes: List<FoundCode>)

/** Che cosa si sta per scrivere in un codice. */
internal enum class Making { TEXT, WIFI, CONTACT, PRODUCT }

/** Quello che si sta scrivendo in «Crea un codice». */
internal class CodeDraft {
    var making by mutableStateOf(Making.TEXT)
    var text by mutableStateOf("")
    var textCode by mutableStateOf(Barcode.QR)
    var network by mutableStateOf("")
    var password by mutableStateOf("")
    var openNetwork by mutableStateOf(false)
    var hiddenNetwork by mutableStateOf(false)
    var name by mutableStateOf("")
    var phone by mutableStateOf("")
    var email by mutableStateOf("")
    var company by mutableStateOf("")
    var number by mutableStateOf("")
    var productCode by mutableStateOf(Barcode.EAN13)
}

/**
 * Le due voci dei codici in Strumenti. Quello che si legge o si scrive sta solo qui, in memoria: non in file, registri o stato salvato,
 * e sparisce chiudendo.
 */
class Codes {
    var open by mutableStateOf<Tool?>(null)
        private set
    internal var reading by mutableStateOf<Reading?>(null)
    internal var chosen by mutableStateOf<FoundCode?>(null)
    internal var draft = CodeDraft()
        private set

    fun show(tool: Tool) {
        close()
        open = tool
    }

    internal fun found(picture: Bitmap?, codes: List<FoundCode>) {
        reading = Reading(picture, codes)
        chosen = codes.singleOrNull()
    }

    /** Indietro di un passo: dal codice scelto all'elenco, da quello che si è letto alla fotocamera, poi fuori. */
    fun back() {
        val found = reading
        when {
            found != null && chosen != null && found.codes.size > 1 -> chosen = null
            found != null -> again()
            else -> close()
        }
    }

    fun again() {
        reading = null
        chosen = null
    }

    fun close() {
        open = null
        again()
        draft = CodeDraft()
    }
}
