package net.maxeo.casadoc.l10n

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.ChecksSdkIntAtLeast
import net.maxeo.casadoc.BuildConfig
import java.util.Locale

/**
 * La lingua scelta per l'app. Da Android 13 la ricorda Android, che la mostra anche nelle sue impostazioni e la applica rifacendo la
 * schermata; prima sta nelle preferenze dell'app, e la applica [wrap] nei contesti dell'applicazione, della schermata e dei servizi.
 */
object AppLanguage {
    @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    private val bySystem get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Le lingue in cui è tradotta l'app, in ordine di nome: l'elenco lo fa la compilazione dalle cartelle `values-xx`. */
    val all: List<Locale> = BuildConfig.LANGUAGES.split(',').map(Locale::forLanguageTag).sortedBy(::name)

    /** Quella scelta fra [all]; null se si segue il telefono. */
    fun chosen(context: Context): Locale? =
        if (bySystem) context.getSystemService(LocaleManager::class.java).applicationLocales.let { if (it.isEmpty) null else among(it[0]) }
        else saved(context)

    /** Con null si torna a seguire il telefono. */
    fun choose(activity: Activity, locale: Locale?) {
        if (bySystem) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales = if (locale == null) LocaleList.getEmptyLocaleList() else LocaleList(locale)
            return
        }
        if (locale == saved(activity)) return
        preferences(activity).edit().apply { if (locale == null) remove(KEY) else putString(KEY, locale.toLanguageTag()) }.apply()
        // il contesto dell'applicazione è già fatto, con la lingua di prima: i testi fuori dalla schermata si prendono da uno nuovo
        Texts.current = AndroidTexts(wrap(activity.application.createPackageContext(activity.packageName, 0)))
        activity.recreate()
    }

    /** Il contesto con la lingua scelta, per `attachBaseContext`. Da Android 13 è già quello giusto. */
    fun wrap(base: Context): Context {
        if (bySystem) return base
        val phone = Resources.getSystem().configuration.locales
        val own = saved(base)
        if (own == null) {
            LocaleList.setDefault(phone)
            return base
        }
        val list = LocaleList(*order(own, (0 until phone.size()).map { phone[it] }).toTypedArray())
        LocaleList.setDefault(list)
        // il resto della configurazione, qui vuoto, lo decide sempre il telefono
        return base.createConfigurationContext(Configuration().apply { setLocales(list) })
    }

    /** La lingua dell'app e poi quelle del telefono. */
    fun used(context: Context): List<Locale> = (listOf(Texts.current.locale) + phone(context)).distinct()

    private fun phone(context: Context): List<Locale> =
        (if (bySystem) context.getSystemService(LocaleManager::class.java).systemLocales else Resources.getSystem().configuration.locales).let { all -> (0 until all.size()).map { all[it] } }

    /** Aggiornato il telefono ad Android 13, la scelta fatta prima passa a lui, una volta sola. */
    fun handOver(context: Context) {
        if (!bySystem) return
        val saved = preferences(context)
        val tag = saved.getString(KEY, null) ?: return
        val manager = context.getSystemService(LocaleManager::class.java)
        passed(tag, manager.applicationLocales.isEmpty)?.let { manager.applicationLocales = LocaleList(it) }
        saved.edit().remove(KEY).apply()
    }

    /** Il nome della lingua come lo scrive chi la parla: «Italiano», «Português (Brasil)». */
    // il cinese si distingue per scrittura e non per paese: «中文 (中国)» non lo scrive nessuno
    fun name(l: Locale): String = if (l.language == "zh") "简体中文" else l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }

    /** Quella di [all] che corrisponde a [wanted], o null se non c'è. */
    fun among(wanted: Locale): Locale? = all.firstOrNull { it == wanted } ?: all.firstOrNull { it.language == wanted.language && !isTraditional(wanted) }

    // il cinese tradizionale è un'altra scrittura: a chi legge quello Android non dà i testi in cinese semplificato
    private fun isTraditional(l: Locale) = l.language == "zh" && (l.script == "Hant" || l.script.isEmpty() && l.country in setOf("TW", "HK", "MO"))

    /** Quella in cui si vede l'app seguendo il telefono: la prima delle sue che c'è, se no l'inglese. */
    fun system(context: Context): Locale = followed(phone(context))

    fun followed(phone: List<Locale>): Locale = phone.firstNotNullOfOrNull(::among) ?: Locale.ENGLISH

    /** Le lingue da provare: prima la scelta, poi quelle del telefono, come fa Android 13. */
    fun order(chosen: Locale, phone: List<Locale>): List<Locale> = (listOf(chosen) + phone).distinct()

    /** La scelta salvata da passare ad Android, se lì non se n'è già fatta un'altra. */
    fun passed(tag: String, free: Boolean): Locale? = if (free) among(Locale.forLanguageTag(tag)) else null

    private fun saved(context: Context): Locale? = preferences(context).getString(KEY, null)?.let { among(Locale.forLanguageTag(it)) }

    private fun preferences(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private const val KEY = "language"
}
