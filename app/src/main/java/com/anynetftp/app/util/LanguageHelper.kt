package com.anynetftp.app.util

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

object LanguageHelper {
    private const val PREFS_NAME = "anynetftp_prefs"
    private const val KEY_LANG = "app_language" // "system", "ar", "en"

    fun getSavedLanguage(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LANG, "system") ?: "system"
    }

    fun applySavedLanguage(context: Context) {
        val saved = getSavedLanguage(context)
        val target = when (saved) {
            "ar" -> LocaleListCompat.forLanguageTags("ar")
            "en" -> LocaleListCompat.forLanguageTags("en")
            else -> LocaleListCompat.getEmptyLocaleList()
        }
        AppCompatDelegate.setApplicationLocales(target)
    }

    fun toggleLanguage(context: Context): String {
        val currentlyArabic = isArabic(context)
        val next = if (currentlyArabic) "en" else "ar"
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANG, next)
            .apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(next))
        return next
    }

    fun isArabic(context: Context): Boolean {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val lang = if (!appLocales.isEmpty) {
            appLocales[0]?.language
        } else {
            context.resources.configuration.locales[0]?.language ?: Locale.getDefault().language
        }
        return lang == "ar"
    }
}
