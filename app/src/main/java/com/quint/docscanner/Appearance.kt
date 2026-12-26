package com.quint.docscanner

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Whether the app is light or dark. Android stores the choice and applies it from the start window on,
 * but does not tell the app what was chosen. So the app stores it as well.
 */
enum class Appearance(private val nightMode: Int) {
    /** AUTO makes a single app follow the phone. */
    SYSTEM(UiModeManager.MODE_NIGHT_AUTO),
    LIGHT(UiModeManager.MODE_NIGHT_NO),
    DARK(UiModeManager.MODE_NIGHT_YES);

    fun save(context: Context) {
        settingsPreferences(context).edit { putString(KEY, name) }
        handToAndroid(context)
    }

    /** Android recreates the activity if this changes whether the app is light or dark. */
    fun handToAndroid(context: Context) {
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(nightMode)
    }

    companion object {
        private const val KEY = "appearance"

        fun current(context: Context): Appearance {
            val chosen = settingsPreferences(context).getString(KEY, null)
            return entries.firstOrNull { it.name == chosen } ?: SYSTEM
        }
    }
}

/** What the app stores about itself. The archive has its own store. */
fun settingsPreferences(context: Context): SharedPreferences =
    context.getSharedPreferences("settings", Context.MODE_PRIVATE)
