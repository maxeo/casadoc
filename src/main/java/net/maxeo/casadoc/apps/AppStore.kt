package net.maxeo.casadoc.apps

/** La pagina di un'app nello store che l'ha installata, non in uno qualunque. */
object AppStore {
    fun address(id: String) = "market://details?id=$id"

    /** Lo store di un'app installata da [installer]; null se non si sa chi è stato, o se non sa aprire quella pagina: allora la voce non c'è. */
    fun of(installer: String?, opens: (String) -> Boolean): String? = installer?.takeIf { it.isNotBlank() && opens(it) }
}
