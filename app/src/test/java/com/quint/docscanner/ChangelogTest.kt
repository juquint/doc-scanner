package com.quint.docscanner

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.ChangelogVersion.Group
import com.quint.docscanner.ChangelogVersion.Release
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ChangelogTest {
    @Test
    fun entriesAreReadByVersionAndHeading() {
        val versions = parseChangelog(
            """
            # Changelog

            Introduction.

            ## Unreleased

            ### Neu

            - Something new

            ## 1.1.0 - 2027-01-02

            ### Geändert

            - First change
            - Second - change

            ### Behoben

            - A fix
            """.trimIndent()
        )

        assertEquals(
            listOf(
                ChangelogVersion(null, listOf(Group("Neu", listOf("Something new")))),
                ChangelogVersion(
                    Release("1.1.0", LocalDate.of(2027, 1, 2)),
                    listOf(Group("Geändert", listOf("First change", "Second - change")), Group("Behoben", listOf("A fix")))
                )
            ),
            versions
        )
    }

    @Test
    fun withoutUnreleasedEntries_theListStartsWithTheLatestRelease() {
        val versions = parseChangelog("## Unreleased\n\n### Neu\n\n## 1.0.0 - 2026-12-23\n\n### Neu\n\n- A\n")

        assertEquals(listOf("1.0.0"), versions.map { it.release?.version })
    }

    /** Every line, so that a format the app cannot show is noticed here and not by the user. */
    @Test
    fun theAppContainsTheWholeRealChangelog() {
        val file = File("../CHANGELOG.md").readLines().map(String::trimEnd)
        val expected = file.drop(file.indexOf("## Unreleased")).filter { it.isNotBlank() && it != "## Unreleased" }

        val shown = readChangelog(ApplicationProvider.getApplicationContext()).flatMap { version ->
            listOfNotNull(version.release?.let { "## ${it.version} - ${it.date}" }) +
                version.groups.flatMap { group -> listOf("### ${group.title}") + group.entries.map { "- $it" } }
        }

        assertEquals(expected, shown)
    }
}
