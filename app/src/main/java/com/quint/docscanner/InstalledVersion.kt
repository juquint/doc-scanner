package com.quint.docscanner

import android.content.Context
import androidx.core.content.edit

/** The installed version of the app, and whether the user has seen what it changed. */
class InstalledVersion(context: Context) {
    private val installed = context.packageManager.getPackageInfo(context.packageName, 0)
    private val preferences = settingsPreferences(context)

    val name: String = installed.versionName.orEmpty()

    /**
     * Whether the app has been updated to this version and the user has not yet seen what is new. Until its
     * first update, the app counts its version as seen and stores that. So installing the same version
     * once more, such as a release after its trial, does not count as an update either.
     */
    fun isUnseenUpdate(): Boolean {
        // Debug builds all have the same name, so an update cannot be told from the version before.
        if (name == DEBUG_VERSION) return false
        // Whatever is stored, because a new phone receives the settings of the old one. For a user added
        // later, the first installation can be after the last update.
        if (installed.lastUpdateTime <= installed.firstInstallTime) {
            markSeen()
            return false
        }
        // Nothing is stored yet on the update that brings this feature.
        return preferences.getString(KEY, null) != name
    }

    fun markSeen() = preferences.edit { putString(KEY, name) }

    private companion object {
        const val KEY = "seen_version"
        /** Set in app/build.gradle.kts. */
        const val DEBUG_VERSION = "dev"
    }
}
