package net.maxeo.casadoc

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.backup.BackupPlace
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.lock.DeviceAuth
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.delivery
import net.maxeo.casadoc.vault.CodeMistake
import net.maxeo.casadoc.vault.PasswordDraft
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.VaultSetup
import net.maxeo.casadoc.web.screen.ScreenBar
import java.io.IOException

/** Le schermate della Cassaforte: farla, aprirla, cambiarla e toglierla. Quello che contiene è di `VaultItems`. Codici e password stanno solo in memoria. */
class VaultFlow(private val model: AppViewModel) {
    /** [HOME] è quello che contiene, o la porta se è chiusa. */
    enum class Page { HOME, SETUP, CODE, VERIFY, SETTINGS, NEW_PASSWORD, PASSWORD, APART }

    /** Perché si sceglie una password nuova: per passare a Massima, per cambiarla, o per ricollegare il telefono dopo il codice. */
    enum class NewPassword { TO_MAXIMUM, CHANGE, LINK }

    /** Le domande in una finestra. */
    enum class Ask { SCREEN_LOCK, NO_CODE, NEW_CODE, COPIES, REMOVE, SAVE_CODE, WATCHED }

    /** Quando il codice è stato fatto e ricontrollato, in millisecondi; 0 se non si sa. */
    class CodeDates(val made: Long, val checked: Long)

    private val app = model.app
    private val vault = app.vault
    private val saved = app.getSharedPreferences("vault", Context.MODE_PRIVATE)

    /** La Cassaforte è sullo schermo. */
    var shown by mutableStateOf(false)
        private set
    private var chosen by mutableStateOf(Page.HOME)

    /** Da chiusa ci sono solo la porta e il codice; riaprendo si torna dov'era. */
    val page get() = when {
        vault.state == null -> Page.SETUP
        vault.open == null -> if (chosen == Page.CODE) Page.CODE else Page.HOME
        else -> chosen
    }
    var setup by mutableStateOf<VaultSetup?>(null)
        private set
    var ask by mutableStateOf<Ask?>(null)

    val hasCode get() = vault.state?.hasCode == true

    /** Android sta chiedendo, o si sta lavorando: i pulsanti aspettano. */
    var busy by mutableStateOf(false)
        private set

    /** Perché non è riuscito, da dire nella pagina. */
    var problem by mutableStateOf<UiText?>(null)
        private set

    /** La password di adesso, o il codice intero, mentre li si scrive. */
    var password by mutableStateOf("")
        private set
    var passwordProblem by mutableStateOf<UiText?>(null)
        private set
    var code by mutableStateOf("")
        private set
    var mistake by mutableStateOf<CodeMistake?>(null)
        private set
    val draft = PasswordDraft()
    var draftFor by mutableStateOf(NewPassword.CHANGE)
        private set
    // in Massima, per il codice nuovo: già controllata
    private var current: String? = null
    private var then: (() -> Unit)? = null

    /** Quelle tornate da una copia, che non sono questa. */
    val apart = VaultApartFlow(model, this)

    var dates by mutableStateOf(CodeDates(0, 0))
        private set

    /** A che punto è la rimozione, null se non si sta togliendo; sotto zero se non si sa ancora. */
    var removing by mutableStateOf<Float?>(null)
        private set
    private var removal: Progress? = null

    /** Lo schermo non va fotografato: se lo si è scelto per tutta la cassaforte o per il file aperto, e sempre con un codice o una password davanti. */
    val secret get() = shown && (vault.covered || when (page) {
        // alla porta, in Massima, si scrive la password
        Page.HOME -> if (vault.open == null) vault.state?.level == VaultLevel.MAXIMUM else model.vaultItems.covered
        Page.CODE, Page.VERIFY, Page.NEW_PASSWORD, Page.PASSWORD -> true
        Page.APART -> apart.secret
        Page.SETUP -> setup?.step in listOf(VaultSetup.Step.PASSWORD, VaultSetup.Step.SHOW, VaultSetup.Step.CHECK)
        else -> false
    })

    /** Il divieto di fotografare vale già: prima, di quello che è [secret] non si disegna niente (vedi `ui/lock/LockGate`). */
    var safe by mutableStateOf(false)
        internal set

    /** Sullo schermo c'è solo la porta: non mostra niente di quello che sta dentro, e la sua richiesta vale anche per il Blocco. */
    val atDoor get() = shown && vault.state != null && vault.open == null

    // chiusa da sola mentre si scriveva una password, o si è usciti dalla porta: non resta in memoria
    private val closing = {
        current = null
        draft.clear()
        password = ""
        code = ""
    }.also(vault.onClose::add).also(vault.onLeave::add)

    fun dispose() {
        setup?.forget()
        vault.onClose -= closing
        vault.onLeave -= closing
    }

    // ---------------------------------------------------------------- entrare e uscire

    /** Dalla scheda in Documenti: aperta si vede quello che contiene, chiusa la porta. */
    fun enter() {
        if (watched()) return
        clear()
        // una che non si leggeva per un guasto passeggero può essere tornata
        if (vault.open == null) vault.reload()
        chosen = Page.HOME
        if (vault.state == null) return start()
        dates = readDates()
        shown = true
    }

    /** «Crea una cassaforte». Senza un blocco schermo Android non può tenere la chiave. */
    fun start() {
        if (watched()) return
        if (vault.state != null) return enter()
        if (!lockable()) return
        clear()
        setup = VaultSetup()
        chosen = Page.SETUP
        shown = true
    }

    /** Mentre l'app è aperta anche su un altro dispositivo la Cassaforte sta chiusa dappertutto: qui lo si dice. */
    private fun watched() = ScreenBar.on.also { if (it) ask = Ask.WATCHED }

    /** Chi la sta guardando da lontano. */
    val watcher get() = app.webOrNull?.screens?.shown?.guest?.name.orEmpty()

    /** Chiude l'app là, ed entra. */
    fun enterAlone() {
        app.webOrNull?.screens?.endForVault()
        enter()
    }

    private fun lockable() = DeviceAuth.available(app).also { if (!it) ask = Ask.SCREEN_LOCK }

    /** La apre se è chiusa, e poi fa [then]; se non c'è propone di farla, e [then] si lascia perdere. */
    fun ensureOpen(then: () -> Unit) {
        if (vault.open != null) return then()
        if (watched()) return
        val before = shown
        enter()
        if (vault.state != null) this.then = {
            shown = before
            then()
        }
    }

    /** Lascia la Cassaforte, che resta aperta quanto dice il suo livello. */
    fun leave() {
        shown = false
        ask = null
        clear()
    }

    private fun clear() {
        setup?.forget()
        setup = null
        current = null
        then = null
        chosen = Page.HOME
        tidy()
    }

    private fun tidy() {
        problem = null
        password = ""
        passwordProblem = null
        code = ""
        mistake = null
        draft.clear()
    }

    internal fun go(page: Page) {
        tidy()
        chosen = page
    }

    fun openSettings() {
        dates = readDates()
        go(Page.SETTINGS)
    }

    fun back() {
        if (busy) return
        problem = null
        when (page) {
            Page.HOME -> leave()
            Page.SETUP -> if (setup?.back() != true) leaveSetup()
            Page.CODE, Page.SETTINGS -> go(Page.HOME)
            Page.NEW_PASSWORD -> if (draftFor == NewPassword.LINK) inside(UiText(R.string.vault_not_linked)) else go(Page.SETTINGS)
            Page.VERIFY, Page.PASSWORD -> go(Page.SETTINGS)
            Page.APART -> go(apart.from)
        }
    }

    private fun leaveSetup() {
        val goal = setup?.goal
        if (goal == null || goal == VaultSetup.Goal.CREATE) return leave()
        setup?.forget()
        setup = null
        current = null
        go(if (goal == VaultSetup.Goal.ADD_CODE) Page.HOME else Page.SETTINGS)
    }

    // ---------------------------------------------------------------- lavori ed errori

    internal fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        model.viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: VaultException) {
                failed(e.problem)
            } catch (e: Exception) {
                tell(model.explain(e))
            } finally {
                busy = false
            }
        }
    }

    // la pagina di quello che contiene non è di qui: lì si dice con un avviso
    fun tell(text: UiText) {
        if (vault.open != null && page == Page.HOME) model.say(text) else problem = text
    }

    private fun failed(x: VaultProblem) {
        when (x) {
            VaultProblem.WRONG_PASSWORD -> passwordProblem = UiText(R.string.vault_password_wrong)
            VaultProblem.WRONG_CODE -> mistake = CodeMistake.Other
            VaultProblem.KEY_GONE -> if (page == Page.APART) apart.keyGone() else if (vault.open != null) tell(textOf(VaultProblem.KEY_BUSY)) else cannotOpen()
            VaultProblem.NO_CODE -> ask = Ask.NO_CODE
            else -> tell(textOf(x))
        }
    }

    fun textOf(x: VaultProblem) = UiText(when (x) {
        VaultProblem.CLOSED -> R.string.vault_problem_closed
        VaultProblem.NEWER -> R.string.vault_problem_newer
        VaultProblem.DAMAGED -> R.string.vault_problem_damaged
        VaultProblem.KEY_BUSY -> R.string.vault_problem_busy
        VaultProblem.MEMORY -> R.string.vault_problem_memory
        VaultProblem.FULL -> R.string.common_no_space_on_phone
        VaultProblem.CHANGING -> R.string.vault_problem_changing
        VaultProblem.GONE -> R.string.vault_problem_gone
        VaultProblem.WRONG_PASSWORD -> R.string.vault_password_wrong
        VaultProblem.WRONG_CODE -> R.string.vault_code_other
        VaultProblem.KEY_GONE, VaultProblem.NO_CODE -> R.string.vault_no_code_title
    })

    // ---------------------------------------------------------------- aprire

    fun typePassword(text: String) {
        password = text
        passwordProblem = null
    }

    fun typeCode(text: String) {
        code = text
        mistake = null
    }

    /** Se manca la password, che serve, lo dice accanto. */
    internal fun missing(needed: Boolean): Boolean = (needed && password.isEmpty()).also { if (it) passwordProblem = UiText(R.string.vault_password_missing) }

    /** Il codice scritto, o null dopo averne detto lo sbaglio accanto. */
    internal fun written(): RecoveryCode? {
        mistake = CodeMistake.of(code)
        return if (mistake == null) RecoveryCode.parse(code) else null
    }

    fun unlock(activity: Activity) {
        if (watched()) return
        val maximum = vault.state?.level == VaultLevel.MAXIMUM
        if (missing(maximum)) return
        run {
            val written = password.takeIf { maximum }
            if (vault.unlock(activity, tr(R.string.vault_open_it), written)) {
                // il codice nuovo lasciato a metà la vorrebbe un'altra volta
                if (setup?.goal == VaultSetup.Goal.NEW_CODE) current = written
                entered()
            }
        }
    }

    // si torna dov'era quando si è chiusa: a metà di un codice nuovo, o a quello che contiene
    private fun entered() {
        tidy()
        dates = readDates()
        if (chosen == Page.CODE || setup?.step == VaultSetup.Step.READY) chosen = Page.HOME
        val next = then ?: return
        then = null
        next()
    }

    /** «Non riesco ad aprirla». Dalla pagina del codice si può sempre tornare a riprovare. */
    fun cannotOpen() {
        val state = vault.state ?: return
        if (state.hasCode) go(Page.CODE) else ask = Ask.NO_CODE
    }

    fun recover(activity: Activity) {
        if (watched()) return
        val written = written() ?: return
        run {
            // il codice apre la cassaforte, non il Blocco: quello vuole che ci si faccia riconoscere
            if (!app.lock.ask()) return@run
            vault.recover(written)
            note(made = false)
            val maximum = vault.state?.level == VaultLevel.MAXIMUM
            when {
                !DeviceAuth.available(activity) -> {
                    model.say(UiText(R.string.vault_opened_no_screen_lock))
                    entered()
                }
                maximum -> askPassword(NewPassword.LINK)
                else -> link(activity, null)
            }
        }
    }

    private suspend fun link(activity: Activity, password: String?) {
        val result = try {
            UiText(if (vault.reseal(activity, tr(R.string.vault_prompt_link), vault.state!!.level, password)) R.string.vault_linked else R.string.vault_not_linked)
        } catch (e: VaultException) {
            textOf(e.problem)
        }
        inside(result)
    }

    // aperta lo è già: collegata o no, si va a quello che contiene
    private fun inside(message: UiText) {
        model.say(message)
        chosen = Page.HOME
        entered()
    }

    /** Dalle impostazioni, se dopo il codice si era rinunciato. */
    fun link(activity: Activity) {
        if (!lockable()) return
        if (vault.state?.level == VaultLevel.MAXIMUM) askPassword(NewPassword.LINK)
        else run { link(activity, null) }
    }

    // ---------------------------------------------------------------- creare

    fun refuseCode(activity: Activity) {
        val s = setup ?: return
        s.accept()
        if (s.goal == VaultSetup.Goal.CREATE) finish(activity) else leaveSetup()
    }

    fun verifyGroups(activity: Activity) {
        if (setup?.verify() == true) finish(activity)
    }

    // se si rinuncia al riconoscimento si resta dov'era, e lo stesso pulsante riprova
    private fun finish(activity: Activity) {
        val s = setup ?: return
        val plan = s.plan ?: return
        // può essere stato tolto intanto
        if (watched() || s.goal != VaultSetup.Goal.ADD_CODE && !lockable()) return
        run {
            if (s.goal == VaultSetup.Goal.CREATE) {
                if (!vault.create(activity, tr(R.string.vault_prompt_create), plan.level, plan.password, plan.code)) return@run
                note(made = true, code = plan.code != null)
                s.done()
            } else {
                if (!vault.setCode(activity, tr(R.string.vault_prompt_code), plan.code!!, current)) return@run
                note(made = true)
                s.forget()
                setup = null
                current = null
                go(Page.SETTINGS)
                model.say(UiText(R.string.vault_code_right))
            }
        }
    }

    /** Dalla pagina «è pronta». */
    fun showItems() {
        setup = null
        go(Page.HOME)
    }

    /** «Crealo»: a una cassaforte senza codice. */
    fun addCode() {
        setup = VaultSetup(VaultSetup.Goal.ADD_CODE)
        go(Page.SETUP)
    }

    /** Uno al posto di quello di prima. In Massima prima la password: scoprirla dimenticata dopo aver stampato il codice sarebbe tardi. */
    fun newCode() {
        when {
            vault.state?.level != VaultLevel.MAXIMUM -> makeNew()
            vault.loose -> askPassword(NewPassword.LINK)
            else -> go(Page.PASSWORD)
        }
    }

    private fun makeNew() {
        setup = VaultSetup(VaultSetup.Goal.NEW_CODE)
        go(Page.SETUP)
    }

    fun confirmPassword() {
        if (missing(true)) return
        run {
            val written = password
            val open = vault.open ?: throw VaultException(VaultProblem.CLOSED)
            if (withContext(Dispatchers.IO) { open.isPassword(written) } != true) throw VaultException(VaultProblem.WRONG_PASSWORD)
            current = written
            makeNew()
        }
    }

    // ---------------------------------------------------------------- impostazioni

    /** Un altro livello; verso Massima prima la password. */
    fun changeLevel(activity: Activity, level: VaultLevel) {
        if (level == vault.state?.level || !lockable()) return
        if (level == VaultLevel.MAXIMUM) return askPassword(NewPassword.TO_MAXIMUM)
        run { if (vault.reseal(activity, tr(R.string.vault_prompt_level), level, null)) model.say(UiText(R.string.vault_level_changed)) }
    }

    fun askPassword(why: NewPassword) {
        go(Page.NEW_PASSWORD)
        draftFor = why
    }

    fun setPassword(activity: Activity) {
        if (!draft.accept() || !lockable()) return
        run {
            val new = draft.first
            when (draftFor) {
                NewPassword.LINK -> link(activity, new)
                NewPassword.TO_MAXIMUM -> if (vault.reseal(activity, tr(R.string.vault_prompt_level), VaultLevel.MAXIMUM, new)) {
                    go(Page.SETTINGS)
                    model.say(UiText(R.string.vault_level_changed))
                }
                NewPassword.CHANGE -> if (vault.reseal(activity, tr(R.string.vault_change_password), VaultLevel.MAXIMUM, new)) {
                    go(Page.SETTINGS)
                    model.say(UiText(R.string.vault_password_changed))
                }
            }
        }
    }

    fun openVerify() = go(Page.VERIFY)

    /** Tutta nera negli screenshot, o no. */
    fun cover(on: Boolean) = run { vault.cover(on) }

    fun verifyCode() {
        val written = written() ?: return
        run {
            if (!vault.check(written)) throw VaultException(VaultProblem.WRONG_CODE)
            note(made = false)
            go(Page.SETTINGS)
            model.say(UiText(R.string.vault_code_right))
        }
    }

    fun remove(activity: Activity) = run {
        // senza un blocco schermo non c'è con che riconoscere: ci si è entrati col codice, e basta quello
        if (DeviceAuth.available(activity) && !vault.recognize(activity, tr(R.string.vault_remove))) return@run
        // il lavoro è dell'app: girando il telefono o uscendo continua
        app.scope.launch { takeAllOut() }.join()
    }

    private suspend fun takeAllOut() {
        removing = -1f
        try {
            model.jobs.alongside(UiText(R.string.vault_removing), { done, total -> removing = if (total > 0) done.toFloat() / total else -1f }) { progress ->
                removal = progress
                vault.remove(progress)
            }
            saved.edit().clear().apply()
            leave()
            // una tornata da una copia può averne preso il posto
            model.say(UiText(if (vault.state == null) R.string.vault_removed else R.string.vault_removed_another))
        } catch (e: CancellationException) {
            model.say(UiText(R.string.vault_remove_stopped))
        } catch (e: VaultException) {
            model.say(if (e.problem == VaultProblem.DAMAGED) UiText(R.string.vault_remove_left) else textOf(e.problem))
        } catch (e: Exception) {
            model.say(model.explain(e))
        } finally {
            removing = null
            removal = null
            app.changed()
        }
    }

    fun stopRemoving() {
        removal?.cancel()
    }

    // ---------------------------------------------------------------- il codice su carta o altrove

    /** Il codice in un file di testo, nel posto scelto: si scrive lì, o in una cartella di passaggio che si svuota subito. */
    fun saveCode(place: SavePlace?) {
        val text = (setup?.code ?: return).text
        if (place == null) return
        val bytes = (tr(R.string.vault_paper_title) + "\n\n" + text + "\n\n" + tr(R.string.vault_paper_text) + "\n").toByteArray()
        run {
            val name = model.waiting(UiText(R.string.vault_code_saving)) {
                BackupPlace.keepIn(place, app, app.delivery(), app.remoteWork(), Progress(), tr(R.string.vault_paper_title) + ".txt", bytes.size.toLong(), { it.write(bytes) }) {
                    if (!it.readBytes().contentEquals(bytes)) throw IOException("codice non riletto")
                }
            }
            model.say(UiText(R.string.vault_code_saved, name))
        }
    }

    // ---------------------------------------------------------------- quando è stato fatto e controllato

    private fun readDates(): CodeDates = if (vault.open == null || saved.getString(ID, null) != vault.open?.keys?.id) CodeDates(0, 0) else CodeDates(saved.getLong(MADE, 0), saved.getLong(CHECKED, 0))

    private fun note(made: Boolean, code: Boolean = true) {
        val id = vault.open?.keys?.id ?: return
        val now = System.currentTimeMillis()
        val old = readDates()
        saved.edit().putString(ID, id).putLong(MADE, if (!code) 0 else if (made) now else old.made).putLong(CHECKED, if (code) now else 0).apply()
        dates = readDates()
    }

    private companion object {
        const val ID = "id"
        const val MADE = "made"
        const val CHECKED = "checked"
    }
}
