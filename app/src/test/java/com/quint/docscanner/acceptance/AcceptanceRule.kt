package com.quint.docscanner.acceptance

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.quint.docscanner.ArchiveViewModel
import com.quint.docscanner.MainActivity
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.recognition.DocumentDateRecognizer
import com.quint.docscanner.recognition.TextLine
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * Runs the real [MainActivity] against a fresh [SampleArchive]. Only the two system screens the app
 * leaves for are replaced: the folder picker ([openSampleArchive]) and the scanner ([finishScan]).
 */
class AcceptanceRule : TestRule {
    val compose = createAndroidComposeRule<MainActivity>()
    lateinit var archive: SampleArchive
        private set

    private val temporaryFolder = TemporaryFolder()
    private val freshInstall = object : ExternalResource() {
        override fun before() {
            forgetProcessSingletons()
            archive = SampleArchive(temporaryFolder.root)
        }
    }

    override fun apply(base: Statement, description: Description): Statement =
        RuleChain.outerRule(temporaryFolder).around(freshInstall).around(compose)
            .apply(base, description)

    /** Taps through first-run setup and picks the sample archive in place of the system picker. */
    fun openSampleArchive() {
        waitForText("Choose archive directory")
        compose.onNodeWithText("Choose archive directory").performClick()
        val picker = shadowOf(compose.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, picker.intent.action)
        compose.runOnUiThread {
            shadowOf(compose.activity).receiveResult(
                picker.intent,
                Activity.RESULT_OK,
                Intent().setData(archive.uri)
            )
        }
        waitForText("Car policy")
    }

    /**
     * Continues from the moment the scanner has returned a PDF. [readPages] stands in for the text
     * recognition, which needs a device, and returns the lines of the scanned page.
     */
    fun finishScan(readPages: suspend () -> List<String> = { emptyList() }) {
        val scan = File(temporaryFolder.root, "scan.pdf").apply { writeBytes(samplePdf("Scan")) }
        compose.runOnUiThread {
            val viewModel = ViewModelProvider(compose.activity)[ArchiveViewModel::class.java]
            val recognizer = DocumentDateRecognizer({
                readPages().mapIndexed { i, text -> TextLine(text, 0, i * 60, 900, i * 60 + 40) }
            })
            ArchiveViewModel::class.java.getDeclaredField("dateRecognizer").apply {
                isAccessible = true
                set(viewModel, recognizer)
            }
            viewModel.prepareScannedPdf(Uri.fromFile(scan), listOf(Uri.fromFile(scan)))
        }
        waitForText("Name scanned document")
    }

    fun waitForText(text: String) = compose.waitUntil(TIMEOUT_MILLIS) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** Saves what is on screen, dialogs included, to `app/build/acceptance/<name>.png`. */
    fun screenshot(name: String) {
        compose.waitForIdle()
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val target = File("build/acceptance/$name.png").apply { parentFile?.mkdirs() }
        target.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * Robolectric gives every test its own app storage but keeps statics, so the database and
     * settings singletons would still point at the previous test's files.
     */
    private fun forgetProcessSingletons() {
        ArchiveDatabase::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            (get(null) as ArchiveDatabase?)?.close()
            set(null, null)
        }
        val settings = Class.forName("com.quint.docscanner.data.ArchiveRepositoryKt")
            .getDeclaredField("archiveDataStore\$delegate")
            .apply { isAccessible = true }
            .get(null)
        settings.javaClass.getDeclaredField("INSTANCE").apply {
            isAccessible = true
            set(settings, null)
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
