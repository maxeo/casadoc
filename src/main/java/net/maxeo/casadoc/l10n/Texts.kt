package net.maxeo.casadoc.l10n

import android.content.Context
import android.os.LocaleList
import net.maxeo.casadoc.R
import java.util.Locale
import java.util.ServiceLoader

/** Da dove vengono i testi dell'app. */
interface Texts {
    /** La lingua in cui sono scritti, per date e numeri: non sempre quella del telefono, che può non esserci fra le traduzioni. */
    val locale: Locale

    fun string(id: Int, args: Array<Any>): String

    fun plural(id: Int, n: Int, args: Array<Any>): String

    companion object {
        /** Li dà l'app appena parte ([AndroidTexts]); le prove sul PC, dove Android non c'è, li leggono da `values-it`. */
        var current: Texts
            get() = chosen ?: ServiceLoader.load(Texts::class.java, Texts::class.java.classLoader).first().also { chosen = it }
            set(x) {
                chosen = x
            }

        @Volatile private var chosen: Texts? = null
    }
}

/** I testi dalle risorse di [context], quello dell'applicazione: da Android 13, cambiando lingua, le aggiorna lui (prima vedi [AppLanguage]). */
class AndroidTexts(context: Context) : Texts {
    private val resources = context.resources

    // i fogli di calcolo la chiedono per ogni cella: si ricalcola solo se cambiano le lingue del telefono o dell'app
    @Volatile private var known: Pair<LocaleList, Locale>? = null

    override val locale: Locale
        get() {
            val locales = resources.configuration.locales
            known?.let { if (it.first == locales) return it.second }
            // la lingua è quella della cartella scelta da Android; il paese, che conta per date e numeri, quello del telefono
            val own = Locale.forLanguageTag(resources.getString(R.string.language_tag))
            return ((0 until locales.size()).map { locales[it] }.firstOrNull { it.language == own.language } ?: own).also { known = locales to it }
        }

    override fun string(id: Int, args: Array<Any>): String = if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)

    override fun plural(id: Int, n: Int, args: Array<Any>): String = resources.getQuantityString(id, n, *args)
}
