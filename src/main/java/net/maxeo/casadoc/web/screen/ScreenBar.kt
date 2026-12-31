package net.maxeo.casadoc.web.screen

import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultProblem

/** PROVA 1B. Mentre l'app è mandata a un browser nessuna cassaforte può essere aperta, nemmeno sul telefono: senza chiavi in memoria non c'è niente da mostrare, qualunque strada si prenda. */
object ScreenBar {
    /** Lo schermo virtuale acceso, o null. */
    @Volatile var display: Int? = null
        internal set

    @Volatile var on = false
        internal set

    fun isOurs(id: Int) = id != 0 && id == display

    /** Passa di qui ogni [net.maxeo.casadoc.vault.OpenVault] che nasce, cioè ogni chiave. */
    fun check() {
        if (on) throw VaultException(VaultProblem.CLOSED)
    }
}
