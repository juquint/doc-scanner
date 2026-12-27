package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

/** The app starts, but cannot read which archive the user has chosen. */
@RunWith(AndroidJUnit4::class)
class UnreadableSettingsWalkthroughTest {
    private val app = AcceptanceRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            RuntimeEnvironment.getApplication().preferencesDataStoreFile("archive_settings").apply {
                parentFile?.mkdirs()
                writeText("not what the app has stored")
            }
        }
    }).around(app)

    @Test
    fun theAppAsksForTheArchive_andOpensIt() {
        app.waitForText("Set up your archive")
        app.openSampleArchive()
        app.compose.onNodeWithText("Car policy").assertIsDisplayed()
    }
}
