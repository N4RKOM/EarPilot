package com.n4r.earpilot

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

/** Interface language chosen in the app; [SYSTEM] follows the phone. */
enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    RUSSIAN("ru"),
    ENGLISH("en"),
}

/**
 * Per-app language. Android 13+ keeps it in the system (it also shows up in the phone's
 * app language settings and survives reinstalls through backup). Older versions store it
 * here and every activity and service applies it to its own base context.
 */
object AppLocales {
    private const val PREFERENCES = "app_locale"
    private const val KEY_LANGUAGE = "language"

    fun current(context: Context): AppLanguage {
        val tag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java).applicationLocales
                .takeUnless { it.isEmpty }?.get(0)?.language.orEmpty()
        } else {
            storedTag(context)
        }
        return languageForTag(tag)
    }

    /** Applies [language] to the whole app; open screens restart with the new texts. */
    fun set(activity: Activity, language: AppLanguage) {
        if (current(activity) == language) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The system recreates activities and updates running services itself.
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language == AppLanguage.SYSTEM) LocaleList.getEmptyLocaleList()
                else LocaleList.forLanguageTags(language.tag)
        } else {
            activity.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit { putString(KEY_LANGUAGE, language.tag) }
            activity.recreate()
        }
    }

    /**
     * Before Android 13: the base context for an activity or service in the chosen
     * language. Not used for the Application, whose base context must stay untouched.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = storedTag(base)
        // Dates and numbers follow the interface language as well.
        val locale = if (tag.isEmpty()) Resources.getSystem().configuration.locales[0] else Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        if (tag.isEmpty()) return base
        val configuration = Configuration(base.resources.configuration).apply { setLocales(LocaleList(locale)) }
        return base.createConfigurationContext(configuration)
    }

    internal fun languageForTag(tag: String): AppLanguage =
        AppLanguage.entries.firstOrNull { it != AppLanguage.SYSTEM && it.tag == tag } ?: AppLanguage.SYSTEM

    private fun storedTag(context: Context): String =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null).orEmpty()
}
