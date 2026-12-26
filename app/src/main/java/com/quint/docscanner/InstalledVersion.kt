package com.quint.docscanner

import android.content.Context
import androidx.core.content.edit

/** The installed version of the app, and whether the user has seen what it changed. */
class InstalledVersion(private val context: Context) {
    private val installed = context.packageManager.getPackageInfo(context.packageName, 0)
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val name: String = installed.versionName.orEmpty()

    /** Whether the app has been updated to this version and the user has not yet seen what is new. */
    fun isUnseenUpdate(): Boolean {
        // Debug builds all have the same name, so an update cannot be told from the version before.
        if (name == DEBUG_VERSION) return false
        val seen = preferences.getString(KEY, null)
        // Nothing is stored on a new installation, nor on the update that brings this feature.
        if (seen == null && installed.lastUpdateTime == installed.firstInstallTime) {
            markSeen()
            return false
        }
        return seen != name
    }

    fun markSeen() = preferences.edit { putString(KEY, name) }

    private companion object {
        const val KEY = "seen_version"
        /** Set in app/build.gradle.kts. */
        const val DEBUG_VERSION = "dev"
    }
}
