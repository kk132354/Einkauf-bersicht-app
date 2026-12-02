package de.einkauf.uebersicht.core

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Wendet die gewählte App-Sprache (Deutsch/Englisch/System) auf einen Context an – auch für Benachrichtigungen und Hintergrundjobs. */
object LocaleManager {
    fun localeFor(language: String): Locale? = when (language) { "de" -> Locale.GERMAN; "en" -> Locale.ENGLISH; else -> null }

    fun wrap(base: Context, language: String): Context {
        val locale = localeFor(language) ?: return base
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLayoutDirection(locale)
        return base.createConfigurationContext(cfg)
    }

    fun effectiveLocale(language: String): Locale = localeFor(language) ?: Locale.getDefault()
}
