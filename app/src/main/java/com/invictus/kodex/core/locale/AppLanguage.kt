package com.invictus.kodex.core.locale

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * In-app language choice. "" follows the phone's language; otherwise a BCP-47 tag from [options].
 * The pick is stored in plain SharedPreferences (read synchronously from attachBaseContext) and applied by
 * wrapping the base context of the Application and every Activity, so it works on every Android version.
 */
object AppLanguage {
    data class Option(val tag: String, val nativeName: String)

    /** "" (system default) is handled by the UI; names are shown in their own language. */
    val options: List<Option> = listOf(
        Option("en", "English"),
        Option("hi", "हिन्दी"),
        Option("es", "Español"),
        Option("ja", "日本語"),
        Option("zh", "中文"),
        Option("ru", "Русский"),
        Option("ar", "العربية"),
    )

    private const val PREFS = "app_language"
    private const val KEY = "tag"

    fun stored(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()

    /** Saves the choice; the caller recreates the activity so every string and the layout direction refresh. */
    fun set(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
    }

    fun label(context: Context, tag: String, systemLabel: String): String =
        options.firstOrNull { it.tag == tag }?.nativeName ?: systemLabel

    /** Base context with the chosen locale (and its layout direction); the original when following the system. */
    fun wrap(base: Context): Context {
        val tag = stored(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
