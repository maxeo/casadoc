package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpRequest
import net.maxeo.casadoc.web.HttpResponse
import java.io.File

/**
 * Una strada in più del sito. Chi passa lo decide il sito, come per tutte le altre: con [change] ci vuole anche il segno, e il corpo arriva già letto; con [quiet] si
 * deve essere entrati, ma non conta come qualcuno che usa la pagina.
 */
class Route(val change: Boolean, val quiet: Boolean = false, val serve: (HttpRequest, Guest, JsonObject) -> HttpResponse)

/** Le strade di una parte del sito: un elenco chiuso. */
interface Routes {
    fun find(path: String): Route?

    /** [files] entrano in cassaforte: quello che ne viene non esce più. Da qualunque thread, senza aspettare niente. */
    fun forget(files: Collection<File>)
}
