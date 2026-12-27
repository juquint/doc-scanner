package com.quint.docscanner

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/**
 * The app's language setting. Android stores it and shows the same setting in its own settings; without
 * a choice it follows the phone's languages.
 */
enum class AppLanguage(private val tag: String?) {
    SYSTEM(null),
    GERMAN("de"),
    ENGLISH("en");

    /** Android recreates the activity if this changes the language. */
    fun saveAsAppLanguage(context: Context) {
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }

    companion object {
        fun current(context: Context): AppLanguage {
            val chosen = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (chosen.isEmpty) return SYSTEM
            return entries.firstOrNull { it.tag == chosen[0].language } ?: SYSTEM
        }
    }
}

/** The language the texts of the app are in, whether it was chosen or follows from the phone's languages. */
enum class TextLanguage { GERMAN, ENGLISH }

@Composable
fun textLanguage(): TextLanguage =
    if (stringResource(R.string.language_tag) == "de") TextLanguage.GERMAN else TextLanguage.ENGLISH
