package net.maxeo.casadoc.web

import net.maxeo.casadoc.format.JsonObject
import java.io.OutputStream

/** L'app mandata al browser di un altro telefono: quello che [WebSite] ne sa, senza Android. Tutti i metodi da un thread del sito. */
interface Screens {
    /**
     * Apre lo schermo per [guest], o gli dà la misura nuova. Se lo sta usando un altro lo dice soltanto, a meno che [take] non chieda di prenderne
     * il posto; se prima deve rispondere chi usa il telefono lo dice, e si richiede finché non ha risposto.
     */
    fun start(guest: Guest, width: Int, height: Int, dpi: Int, take: Boolean): JsonObject

    fun stop(guest: Guest)

    /** Tocchi, tasti e testo, in ordine. */
    fun input(guest: Guest, body: JsonObject)

    /** Le immagini, una dietro l'altra, finché [guest] è dentro e lo schermo è aperto. */
    fun frames(guest: Guest, out: OutputStream)
}
