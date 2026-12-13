package pl.ktotaniej.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Język aplikacji niezależny od języka telefonu.
 *
 * Android 13+ ma własny wybór języka dla aplikacji (LocaleManager, także w ustawieniach systemu),
 * na starszych wersjach zapamiętujemy wybór i podmieniamy konfigurację kontekstu aktywności.
 */
object AppLanguage {
    enum class Lang(val tag: String) { SYSTEM(""), PL("pl"), RU("ru") }

    private const val PREFS = "app_language"
    private const val KEY = "lang"

    fun current(context: Context): Lang {
        val tag = if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
                ?.takeIf { !it.isEmpty }?.get(0)?.language.orEmpty()
        } else {
            stored(context)
        }
        return fromTag(tag)
    }

    fun fromTag(tag: String?): Lang = when (tag?.substringBefore('-')?.lowercase()) {
        "pl" -> Lang.PL
        "ru" -> Lang.RU
        else -> Lang.SYSTEM
    }

    fun set(activity: Activity, lang: Lang) {
        if (current(activity) == lang) return
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, lang.tag).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            // System sam odtworzy aktywność z nowym językiem.
            activity.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (lang == Lang.SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(lang.tag)
        } else {
            activity.recreate()
        }
    }

    /** Dla attachBaseContext aktywności: na Androidzie < 13 nakłada zapamiętany język. */
    fun wrap(base: Context): Context =
        if (Build.VERSION.SDK_INT >= 33) base else localized(base, stored(base))

    internal fun localized(base: Context, tag: String): Context {
        if (tag.isEmpty()) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
        return base.createConfigurationContext(config)
    }

    private fun stored(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
}
