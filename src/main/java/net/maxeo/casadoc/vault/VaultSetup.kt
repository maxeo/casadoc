package net.maxeo.casadoc.vault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Una password nuova, scritta due volte. Sta solo in memoria. */
class PasswordDraft {
    enum class Problem { SHORT, DIFFERENT }

    var first by mutableStateOf("")
        private set
    var again by mutableStateOf("")
        private set
    var problem by mutableStateOf<Problem?>(null)
        private set

    fun write(first: String = this.first, again: String = this.again) {
        this.first = first
        this.again = again
        problem = null
    }

    /** Se va bene. */
    fun accept(): Boolean {
        problem = if (first.length < MIN) Problem.SHORT else if (first != again) Problem.DIFFERENT else null
        return problem == null
    }

    fun clear() = write("", "")

    companion object {
        const val MIN = 8
    }
}

/** Che cosa non va in un codice scritto tutto, prima di provarlo. */
sealed interface CodeMistake {
    data class Length(val written: Int) : CodeMistake
    data object Typo : CodeMistake
    /** Scritto bene, ma è di un'altra cassaforte. */
    data object Other : CodeMistake

    companion object {
        /** Null se è scritto bene. */
        fun of(typed: String): CodeMistake? {
            val size = RecoveryCode.clean(typed).length
            return if (size != RecoveryCode.LENGTH) Length(size) else if (RecoveryCode.parse(typed) == null) Typo else null
        }
    }
}

/**
 * I passi per fare una cassaforte, o solo il suo codice di recupero. Non tocca il disco: a chi la crea dà [plan], che c'è soltanto dopo aver
 * ricontrollato il codice o accettato il rischio di non averlo. Codice e password stanno solo qui, in memoria: se l'app muore si ricomincia.
 */
class VaultSetup(val goal: Goal = Goal.CREATE) {
    /** [ADD_CODE] a chi non l'aveva, [NEW_CODE] al posto di quello di prima. */
    enum class Goal { CREATE, ADD_CODE, NEW_CODE }
    enum class Step { WHAT, LEVEL, PASSWORD, CODE, SHOW, CHECK, READY }

    class Plan(val level: VaultLevel, val password: String?, val code: RecoveryCode?)

    var step by mutableStateOf(when (goal) {
        Goal.CREATE -> Step.WHAT
        Goal.ADD_CODE -> Step.CODE
        Goal.NEW_CODE -> Step.SHOW
    })
        private set
    var level by mutableStateOf(VaultLevel.RECOMMENDED)
    val password = PasswordDraft()

    /** Si sta chiedendo se davvero si vuole fare a meno del codice. */
    var warning by mutableStateOf(false)
        private set
    var code: RecoveryCode? = if (goal == Goal.NEW_CODE) RecoveryCode.create() else null
        private set

    /** I due gruppi da riscrivere, contati da zero, e quello che se n'è scritto. */
    var groups = draw()
        private set
    val typed = mutableStateListOf("", "")

    /** Quale dei due non è uguale. */
    var wrong by mutableStateOf<Int?>(null)
        private set
    private var checked = false
    private var risked = false

    /** Quello che si è deciso; null finché manca qualcosa. */
    val plan: Plan? get() = if (!checked && !risked) null
    else Plan(level, password.first.takeIf { goal == Goal.CREATE && level == VaultLevel.MAXIMUM }, if (checked) code else null)

    private fun draw() = (0 until GROUPS).shuffled(java.security.SecureRandom()).take(2).sorted()

    /** Avanti nei passi che non chiedono niente, o la password. */
    fun next() {
        when (step) {
            Step.WHAT -> step = Step.LEVEL
            Step.LEVEL -> step = if (level == VaultLevel.MAXIMUM) Step.PASSWORD else Step.CODE
            Step.PASSWORD -> if (password.accept()) step = Step.CODE
            Step.SHOW -> {
                typed[0] = ""
                typed[1] = ""
                wrong = null
                step = Step.CHECK
            }
            else -> Unit
        }
    }

    /** Falso se si era al primo: allora si esce. */
    fun back(): Boolean {
        step = when (step) {
            Step.LEVEL -> Step.WHAT
            Step.PASSWORD -> Step.LEVEL
            Step.CODE -> if (goal != Goal.CREATE) return false else if (level == VaultLevel.MAXIMUM) Step.PASSWORD else Step.LEVEL
            Step.SHOW -> if (goal == Goal.NEW_CODE) return false else Step.CODE
            Step.CHECK -> Step.SHOW
            else -> return false
        }
        return true
    }

    /** Mostra il codice. Tornando indietro resta lo stesso: potrebbe essere già stato stampato. */
    fun makeCode() {
        check(step == Step.CODE)
        warning = false
        risked = false
        checked = false
        if (code == null) code = RecoveryCode.create()
        step = Step.SHOW
    }

    /** «Continua senza codice»: prima si dice che cosa si rischia. */
    fun refuse() {
        check(step == Step.CODE)
        warning = true
    }

    fun reconsider() {
        warning = false
    }

    /** Letto il rischio, si va avanti lo stesso. */
    fun accept() {
        check(warning)
        warning = false
        checked = false
        risked = true
    }

    fun type(field: Int, text: String) {
        typed[field] = text
        wrong = null
    }

    /** Se i due gruppi sono uguali a quelli del codice; se no [wrong] dice quale rivedere. */
    fun verify(): Boolean {
        check(step == Step.CHECK)
        val parts = code!!.text.split("-")
        wrong = groups.indices.firstOrNull { RecoveryCode.clean(typed[it]) != parts[groups[it]] }
        checked = wrong == null
        if (checked) risked = false
        return checked
    }

    /** La cassaforte c'è: i segreti qui non servono più. */
    fun done() {
        forget()
        step = Step.READY
    }

    fun forget() {
        password.clear()
        code = null
        checked = false
        risked = false
        typed[0] = ""
        typed[1] = ""
    }

    private companion object {
        const val GROUPS = RecoveryCode.LENGTH / 4
    }
}
