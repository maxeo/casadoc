package net.maxeo.casadoc.cloud.oauth

/**
 * Il RemoteEntry.id di Drive e OneDrive: `disco/voce>destinazione`. Il disco c'è solo se non è quello dell'utente, la destinazione solo per le
 * scorciatoie: si apre lei, ma si rinomina, si sposta e si elimina la scorciatoia.
 */
data class ItemRef(val drive: String?, val item: String, val target: ItemRef? = null) {
    /** Quello da aprire. */
    val real: ItemRef get() = target ?: this

    override fun toString(): String = (if (drive == null) "" else "$drive/") + item + (if (target == null) "" else ">$target")

    companion object {
        fun parse(s: String): ItemRef = s.substringBefore('>').let { me ->
            ItemRef(me.substringBefore('/', "").ifEmpty { null }, me.substringAfter('/'), s.substringAfter('>', "").ifEmpty { null }?.let(::parse))
        }
    }
}
