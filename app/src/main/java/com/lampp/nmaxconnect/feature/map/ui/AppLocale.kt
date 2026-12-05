package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.i18n.NavStringsRegistry
import java.util.Locale

/**
 * The language Map renders in: the app's own (per-app locale, set in the app's Settings) or the
 * phone's. It drives the generated nav text (via [NavStringsRegistry]) and the scrape locale.
 * Pushed into the registry EXPLICITLY here (main thread, at startup and on re-create) rather than calling
 * `Locale.getDefault()` deep in the nav/TTS code, which runs off the main thread.
 */
object AppLocale {
    private val ENDONYMS = mapOf(
        "en" to "English", "fr" to "Français", "de" to "Deutsch", "es" to "Español",
        "it" to "Italiano", "pt" to "Português (Portugal)", "pt-BR" to "Português (Brasil)", "nl" to "Nederlands", "ru" to "Русский",
        "pl" to "Polski", "sv" to "Svenska", "uk" to "Українська", "hu" to "Magyar", "ro" to "Română", "et" to "Eesti",
        "zh" to "简体中文", "zh-TW" to "繁體中文（台灣）", "ja" to "日本語", "he" to "עברית", "vi" to "Tiếng Việt",
    )

    /** The language's own name (endonym) — what a speaker of it expects to see in a language list. */
    fun endonym(code: String): String = ENDONYMS[code] ?: code.replaceFirstChar { it.uppercase() }

    fun init(@Suppress("UNUSED_PARAMETER") context: Context) {
        NavStringsRegistry.setLocale(effective())
    }

    /** Set by the hosting Activity so a language change can re-create it. Null until registered. */
    var onLocaleChanged: (() -> Unit)? = null

    /** The resolved locale: the process default, which the per-app locale sets. */
    fun effective(): Locale = Locale.getDefault()

    /** Runs on every activity (re)create, so a per-app language change reaches the nav text too.
     *  Native Google requests name the same languages the WebViews do: both read the default
     *  locale list, through Chrome's own expansion. */
    fun wrap(base: Context): Context {
        NavStringsRegistry.setLocale(effective())
        com.lampp.nmaxconnect.feature.map.core.data.google.BrowserHeaders.acceptLanguage = com.lampp.nmaxconnect.feature.map.core.data.google.BrowserHeaders
            .acceptLanguageFor(android.os.LocaleList.getDefault().toLanguageTags().split(','))
        return base
    }
}
