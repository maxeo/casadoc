package net.maxeo.casadoc.web

import net.maxeo.casadoc.format.JsonObject
import java.io.OutputStream

/** PROVA 1B. L'app mandata al browser di un altro telefono: quello che [WebSite] ne sa, senza Android. Tutti i metodi da un thread del sito. */
interface Screens {
    /** Apre lo schermo per [guest], o gli dà la misura nuova. */
    fun start(guest: Guest, width: Int, height: Int, dpi: Int): JsonObject

    fun stop(guest: Guest)

    /** Tocchi, tasti e testo, in ordine; dice se adesso si sta scrivendo in un campo. */
    fun input(guest: Guest, body: JsonObject): JsonObject

    /** Le immagini, una dietro l'altra, finché [guest] è dentro e lo schermo è aperto. */
    fun frames(guest: Guest, out: OutputStream)

    /** Lo schermo di adesso senza perdite (PNG), o compresso a [quality], per confrontare la nitidezza. Null se non c'è. */
    fun exact(guest: Guest, quality: Int?): ByteArray?
}
