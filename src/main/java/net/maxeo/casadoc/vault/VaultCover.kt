package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject

/**
 * Che cosa nelle foto e nelle registrazioni dello schermo si vede nero: tutta la cassaforte, o solo certi documenti quando sono aperti. Le
 * scelte sono cifrate coi dati a cui si riferiscono: per cambiarle serve la cassaforte aperta, e tornano con lei da una copia di sicurezza.
 */
object VaultCover {
    private const val COVER = "covered"

    // Massima ha una scelta sua: parte accesa anche se prima, con un altro livello, la si era spenta
    private fun slot(level: VaultLevel) = if (level == VaultLevel.MAXIMUM) "maximum" else "other"

    fun all(store: SealedStore, level: VaultLevel): Boolean = ((store.extra()[COVER] as? JsonObject)?.get(slot(level)) as? JsonBool)?.value ?: (level == VaultLevel.MAXIMUM)

    fun setAll(store: SealedStore, level: VaultLevel, on: Boolean) = store.folder.working {
        val now = store.extra()
        store.writeExtra(now.with(COVER, (now[COVER] as? JsonObject ?: JsonObject()).with(slot(level), JsonBool(on))))
    }

    fun of(x: SealedItem): Boolean = (x.extra[COVER] as? JsonBool)?.value == true

    fun set(store: SealedStore, item: String, on: Boolean) = store.folder.working {
        val x = store.item(item)
        if (of(x) != on) store.edit(item, x.revision, extra = if (on) x.extra.with(COVER, JsonBool(true)) else x.extra.without(COVER))
        Unit
    }
}
