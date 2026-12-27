package com.quint.docscanner

import android.app.Activity
import android.content.Context
import androidx.annotation.StyleRes
import androidx.core.content.edit

/** The colours of the app. Each theme exists in light and dark, which [Appearance] decides. */
enum class ColorTheme(
    /** Has the background of the theme, for the start window and for what is behind the screen. */
    @param:StyleRes val windowTheme: Int
) {
    PAPER(R.style.Theme_DocScanner),
    PLUM(R.style.Theme_DocScanner_Plum),

    /** Takes the colours Android derives from the wallpaper. */
    PHONE(R.style.Theme_DocScanner_Phone);

    fun save(activity: Activity) {
        settingsPreferences(activity).edit { putString(KEY, name) }
        handToAndroid(activity)
    }

    /**
     * Android remembers the theme of the start window, which it shows before the app runs. Not in onCreate:
     * Android 17 accepts it there, but that is not confirmed for the versions before.
     */
    fun handToAndroid(activity: Activity) = activity.splashScreen.setSplashScreenTheme(windowTheme)

    companion object {
        private const val KEY = "colorTheme"

        fun current(context: Context): ColorTheme {
            val chosen = settingsPreferences(context).getString(KEY, null)
            return entries.firstOrNull { it.name == chosen } ?: PAPER
        }
    }
}
