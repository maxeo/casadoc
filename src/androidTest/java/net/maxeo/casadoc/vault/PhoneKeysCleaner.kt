package net.maxeo.casadoc.vault

import java.security.KeyStore

/** Via tutte le chiavi delle cassaforti, com'è all'inizio di ogni prova: l'app non lo fa mai, toglie solo quelle che ha appena sostituito. */
fun clearPhoneKeys() = KeyStore.getInstance("AndroidKeyStore").run {
    load(null)
    aliases().toList().filter { it.startsWith("casadoc_vault_") }.forEach(::deleteEntry)
}
