package net.maxeo.casadoc.cloud

/** Il servizio finto c'è solo nella build di debug (src/debug). */
internal object TrialStores {
    val kinds = emptySet<RemoteKind>()

    fun open(@Suppress("UNUSED_PARAMETER") account: RemoteAccount): RemoteStore? = null
}
