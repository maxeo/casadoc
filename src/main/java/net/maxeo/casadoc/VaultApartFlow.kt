package net.maxeo.casadoc

import android.app.Activity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.VaultFlow.Page
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.VaultReturns.Apart

/** Aprire una cassaforte tornata da una copia, che non è questa: poi i suoi documenti passano di qui. Finché non si apre resta com'è, e non si propone di eliminarla. */
class VaultApartFlow(model: AppViewModel, private val flow: VaultFlow) {
    private val vault = model.app.vault

    var chosen by mutableStateOf<Apart?>(null)
        private set

    /** Da dove ci si è arrivati. */
    var from = Page.HOME
        private set

    /** Nella pagina si scrive un codice o una password. */
    val secret get() = chosen?.run { hasCode || level == VaultLevel.MAXIMUM } == true

    fun open(x: Apart) {
        from = flow.page
        chosen = x
        flow.go(Page.APART)
        x.problem?.let { flow.tell(flow.textOf(it)) }
    }

    /** Col codice di quando la copia è stata fatta. Chi ne ha più d'una non sa di quale sia: si prova con tutte. */
    fun byCode() {
        val written = flow.written() ?: return
        flow.run { joined(withContext(Dispatchers.IO) { opened(written) }) }
    }

    private fun opened(code: RecoveryCode): OpenVault {
        for (x in (listOfNotNull(chosen) + vault.returns.apart).distinct().filter { it.hasCode }) try {
            return x.folder.open(code)
        } catch (e: VaultException) {
            if (e.problem != VaultProblem.WRONG_CODE) throw e
        }
        throw VaultException(VaultProblem.WRONG_CODE)
    }

    /** Con la chiave del telefono di allora, se c'è ancora; in Massima anche con la password di allora. */
    fun byPhone(activity: Activity) {
        val x = chosen ?: return
        val maximum = x.level == VaultLevel.MAXIMUM
        if (flow.missing(maximum)) return
        flow.run { vault.byPhone(activity, tr(R.string.vault_open_it), x.folder, flow.password.takeIf { maximum })?.let(::joined) }
    }

    private fun joined(x: OpenVault) {
        vault.returns.join(x)
        flow.go(Page.HOME)
    }

    internal fun keyGone() {
        if (chosen?.hasCode == true) flow.tell(UiText(R.string.vault_apart_key_gone)) else flow.ask = VaultFlow.Ask.NO_CODE
    }
}
