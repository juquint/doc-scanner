package com.quint.docscanner

import android.content.Context
import java.time.LocalDate

/** One version of `CHANGELOG.md`, which the build puts into the app as it is. */
data class ChangelogVersion(
    /** Null as long as the entries are not released. */
    val release: Release?,
    val groups: List<Group>
) {
    data class Release(val version: String, val date: LocalDate)

    /** Entries under one heading, such as "Neu". */
    data class Group(val title: String, val entries: List<String>)
}

fun readChangelog(context: Context): List<ChangelogVersion> =
    context.assets.open("CHANGELOG.md").bufferedReader().use { parseChangelog(it.readText()) }

/**
 * The versions in the order of the file, without those that have no entries. Knows only the format that
 * `check_format` in `scripts/release.py` allows, and leaves out what does not fit, such as the introduction.
 */
fun parseChangelog(text: String): List<ChangelogVersion> {
    val versions = mutableListOf<ChangelogVersion>()
    var release: ChangelogVersion.Release? = null
    var groups = mutableListOf<ChangelogVersion.Group>()
    var entries = mutableListOf<String>()

    fun finishVersion() {
        val filled = groups.filter { it.entries.isNotEmpty() }
        if (filled.isNotEmpty()) versions += ChangelogVersion(release, filled)
        groups = mutableListOf()
        entries = mutableListOf()
    }

    text.lineSequence().map(String::trimEnd).forEach { line ->
        val released = RELEASED.matchEntire(line)
        when {
            released != null || line == UNRELEASED -> {
                finishVersion()
                release = released?.destructured
                    ?.let { (version, date) -> ChangelogVersion.Release(version, LocalDate.parse(date)) }
            }
            line.startsWith(GROUP) -> {
                entries = mutableListOf()
                groups += ChangelogVersion.Group(line.removePrefix(GROUP), entries)
            }
            line.startsWith(ENTRY) -> entries += line.removePrefix(ENTRY)
        }
    }
    finishVersion()
    return versions
}

private const val UNRELEASED = "## Unreleased"
private val RELEASED = Regex("""## (\d+\.\d+\.\d+) - (\d{4}-\d{2}-\d{2})""")
private const val GROUP = "### "
private const val ENTRY = "- "
