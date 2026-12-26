package net.maxeo.casadoc.l10n

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * Un testo per chi usa l'app, ancora da tradurre: porta la risorsa e gli argomenti, e diventa parole solo quando si mostra
 * ([toString]). Lo usano view model, motori ed errori, che così non dipendono da Android; nei composable basta `stringResource`.
 * Un argomento può essere a sua volta un [UiText].
 */
class UiText private constructor(private val id: Int, private val count: Int?, private val args: List<Any>) {
    constructor(@StringRes id: Int, vararg args: Any) : this(id, count = null, args = args.toList())

    /** Il testo nella lingua di adesso. */
    override fun toString(): String {
        val words = args.map { if (it is UiText) it.toString() else it }.toTypedArray()
        return when {
            id == 0 -> words[0].toString()
            count != null -> Texts.current.plural(id, count, words)
            else -> Texts.current.string(id, words)
        }
    }

    /** È il testo [id], qualunque siano le parole che ci vanno dentro. */
    fun isAbout(@StringRes id: Int) = this.id == id

    override fun equals(other: Any?) = other is UiText && id == other.id && count == other.count && args == other.args

    override fun hashCode() = 31 * (31 * id + (count ?: 0)) + args.hashCode()

    companion object {
        /** Una quantità: [n] sceglie la forma, e se nella frase si legge va anche fra gli [args]. */
        fun plural(@PluralsRes id: Int, n: Int, vararg args: Any) = UiText(id, count = n, args = args.toList())

        /** Un testo che non si traduce, come il nome di un file. */
        fun plain(text: String) = UiText(0, count = null, args = listOf<Any>(text))
    }
}

/** Un errore da mostrare com'è a chi usa l'app. */
interface ShownProblem {
    val text: UiText
}

/** Un testo già nella lingua dell'app, per le pagine HTML dei visori e i nomi dei file nuovi. */
fun tr(@StringRes id: Int, vararg args: Any): String = UiText(id, *args).toString()

/** Come [tr], per una quantità. */
fun trCount(@PluralsRes id: Int, n: Int, vararg args: Any): String = UiText.plural(id, n, *args).toString()
