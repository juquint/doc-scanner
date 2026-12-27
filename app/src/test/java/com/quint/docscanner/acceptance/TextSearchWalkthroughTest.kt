package com.quint.docscanner.acceptance

import android.app.NotificationManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.quint.docscanner.R
import com.quint.docscanner.reading.UnreadablePdfException
import com.quint.docscanner.reading.WorkManagerReadingScheduler
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class TextSearchWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aSavedScan_isFoundByItsText_belowTheDocumentsFoundWithoutIt() {
        app.pdfs.put("Scan", "Musterfunk GmbH", "Zählernummer 12 345 6 für Ihre Strom-\nrechnung und die Car policy")
        app.openSampleArchive()
        saveScan("Letter")
        // Saving has not waited for this.
        assertEquals(emptyList<Pair<String, Int>>(), app.pdfs.read)
        search("zahlernummer")
        app.waitForText(app.text(R.string.no_matches))

        letReadingStart()
        app.waitForText("Found in the text (1)")
        app.compose.onNodeWithText("Letter").assertExists()
        app.screenshot("text-search-only-in-text")

        search("policy")
        app.waitForText("Found in the text (1)")
        app.screenshot("text-search-both-groups")
        assertInOrder("Car policy", "Found in the text (1)", "Letter")

        search("letter stromrechnung 12 345 6")
        app.waitForText("Found in the text (1)")

        // Its name is enough now, so it moves up and the lower group is gone.
        search("letter")
        app.waitForText("Letter")
        app.compose.onNodeWithText("Found in the text", substring = true).assertDoesNotExist()
        assertEquals(1, app.compose.onAllNodesWithText("Letter").fetchSemanticsNodes().size)

        search("zahlernummer 9")
        app.waitForText(app.text(R.string.no_matches))
        app.screenshot("text-search-nothing")
    }

    @Test
    fun aMatchInTheText_showsItsPassageAndPage_andOneByNameDoesNot() {
        app.pdfs.put(
            "Scan",
            "Musterfunk GmbH",
            "Guten Tag Frau Beispiel,\nanbei erhalten Sie die Strom-\nrechnung für den Zähler 12 345 6 in der " +
                "Großen Straße 5.\nBitte prüfen Sie auch die Policy und den Verbrauch der letzten Monate."
        )
        app.openSampleArchive()
        saveScan("Letter")
        letReadingStart()

        search("stromrechnung")
        waitForPassage("Found on page 2: erhalten Sie die Strom- rechnung für den Zähler 12 345 6 in der Großen Straße 5. Bitte prüfen Sie")
        app.screenshot("text-search-passage")

        search("letter 123456 strasse")
        waitForPassage("Found on page 2: für den Zähler 12 345 6 in der")
        app.screenshot("text-search-passage-number")

        // Not the 5 within the number before it.
        search("5")
        waitForPassage("Found on page 2: der Großen Straße 5. Bitte prüfen Sie")
        app.screenshot("text-search-passage-single-character")

        search("policy")
        waitForPassage("Found on page 2: prüfen Sie auch die Policy und den Verbrauch")
        app.compose.onNodeWithText("Car policy").assertExists()
        app.screenshot("text-search-passage-one-group-only")
        app.compose.onAllNodesWithContentDescription("Found on page", substring = true).assertCountEquals(1)
    }

    @Test
    fun theMatchIsVisibleInTheLargestFont() {
        RuntimeEnvironment.setFontScale(2f)
        app.pdfs.put("Scan", "Guten Tag,\nanbei erhalten Sie die Kraftfahrzeugversicherungspolice für Ihren Wagen")
        app.openSampleArchive()
        saveScan("Letter")
        letReadingStart()

        search("versicherung")
        waitForPassage("Found on page 1: ")
        // Lets the message about the saved document go, which covers the passage here.
        app.compose.mainClock.advanceTimeBy(20_000)
        app.screenshot("text-search-passage-large-font")
        val shown = app.compose.onNode(hasContentDescription("Found on page 1: ", substring = true), useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals("…versicherungspolice für Ihren Wagen", shown)
    }

    @Test
    fun theFiltersApplyToMatchesInTheText() {
        app.pdfs.put("Scan", "Kabel")
        app.openSampleArchive()
        saveScan("Letter")
        letReadingStart()
        search("kabel")
        app.waitForText("Found in the text (1)")

        app.compose.onNodeWithText("Medical").performClick()
        app.waitForText(app.text(R.string.no_matches))
        app.compose.onNodeWithText("Insurance").performClick()
        app.waitForText("Found in the text (1)")
    }

    @Test
    fun theReadingGoesOnWithoutTheApp_andTheTextIsStillThereAfterARestart() {
        app.pdfs.put("Scan", "Kabel", "Router")
        app.openSampleArchive()
        saveScan("Letter")
        app.compose.runOnUiThread { app.compose.activity.viewModelStore.clear() }

        letReadingStart()
        waitUntil { runs().all { it.state == WorkInfo.State.SUCCEEDED } }
        assertEquals(listOf("Scan" to 1, "Scan" to 2), app.pdfs.read)

        app.restartApp()
        search("router")
        app.waitForText("Found in the text (1)")
        assertTrue("Nothing is left to read", runs().all { it.state.isFinished })
    }

    @Test
    fun aScanSavedWhileAnotherIsRead_hasARunOfItsOwn_andOneAfterAFailureDoesNotWait() {
        app.pdfs.put("Scan", "Kabel")
        app.openSampleArchive()
        val pageRead = CompletableDeferred<Unit>()
        app.pdfs.beforeReading = { _, _ -> pageRead.await() }
        saveScan("First")
        letReadingStart()
        waitUntil { runs().any { it.state == WorkInfo.State.RUNNING } }
        saveScan("Second")
        assertEquals(
            setOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED), runs().map { it.state }.toSet()
        )

        app.pdfs.beforeReading = { _, _ -> throw IOException() }
        pageRead.completeExceptionally(IOException())
        waitUntil { runs().singleOrNull { !it.state.isFinished }?.state == WorkInfo.State.ENQUEUED }

        app.pdfs.beforeReading = { _, _ -> }
        saveScan("Third")
        assertEquals(0, runs().single { !it.state.isFinished }.initialDelayMillis)
        letReadingStart()
        search("kabel")
        app.waitForText("Found in the text (3)")
    }

    @Test
    fun aLostConnectionAndALockedPdf_doNotEndTheReading() {
        app.pdfs.put("Scan", "Kabel", "Router")
        app.pdfs.put("Car policypdf", "Router")
        app.openSampleArchive()
        saveScan("Letter")
        app.pdfs.beforeReading = { title, number ->
            if (title == "Car policypdf") throw UnreadablePdfException()
            // The first page is stored, the second one never comes.
            if (number == 2) throw IOException()
        }
        letReadingStart()
        waitForRetry()
        search("kabel")
        app.waitForText("Found in the text (1)")

        // Nobody opens the app or loads the archive again, only the time passes.
        app.pdfs.beforeReading = { title, _ -> if (title != "Scan") throw UnreadablePdfException() }
        letRetryStart()
        waitUntil { runs().all { it.state.isFinished } }
        assertEquals(listOf("Scan" to 1, "Scan" to 2), app.pdfs.read)

        // The locked one is found by its name, as before.
        search("policy")
        app.waitForText("Car policy")
        app.screenshot("text-search-locked-pdf")
        search("router")
        app.waitForText("Found in the text (1)")
        app.screenshot("text-search-after-lost-connection")
    }

    @Test
    fun documentsThatWereThereBefore_becomeSearchable_andStaySoWhenTheArchiveCannotBeRead() {
        app.pdfs.put("Vaccination recordpdf", "Impfung", "Tetanus")
        app.openSampleArchive()
        assertEquals(NetworkType.UNMETERED, runs().single().constraints.requiredNetworkType)
        search("tetanus")
        app.waitForText(app.text(R.string.no_matches))
        letReadingStart()
        app.waitForText("Found in the text (1)")
        app.screenshot("text-search-older-document")

        app.archive.makeUnlistable("Medical")
        app.reloadDisturbedArchive()
        app.reloadArchive()
        app.waitForText("Found in the text (1)")
        assertEquals(2, app.pdfs.read.size)
        assertTrue("Nothing is left to read", runs().all { it.state.isFinished })
    }

    @Test
    fun anotherArchive_showsNoMatchesOfThePreviousOne_andIsReadToo() {
        app.pdfs.put("Vaccination recordpdf", "Tetanus")
        app.pdfs.put("Other letter", "Tetanus")
        app.openSampleArchive()
        letReadingStart()
        search("tetanus")
        app.waitForText("Found in the text (1)")
        app.backupLocation.file("Letters").mkdir()
        app.backupLocation.file("Letters/Letter.pdf").writeBytes(samplePdf("Other letter"))

        app.pickDirectory(R.string.change_archive_location, app.backupLocation.uri)
        waitUntil { app.documentNames() == listOf("Letter.pdf") }
        app.waitForText(app.text(R.string.no_matches))
        letReadingStart()
        app.waitForText("Found in the text (1)")
        app.compose.onNodeWithText("Letter").assertExists()
        app.compose.onNodeWithText("Vaccination record").assertDoesNotExist()
    }

    @Test
    fun theSearchFieldKeepsTheFocus_whenMatchesInTheTextAppear() {
        app.pdfs.put("Scan", "Kabel")
        app.openSampleArchive()
        saveScan("Letter")
        letReadingStart()
        app.compose.onNode(hasSetTextAction()).performClick()
        search("kabel")

        app.waitForText("Found in the text (1)")
        app.compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun theNoticeAndTheSettings_followTheReading() {
        putALockedAndASlowPdf()
        app.openSampleArchive()
        app.compose.onNodeWithText("has not been read yet", substring = true).assertDoesNotExist()
        openSettings()
        showProgress("0 of 5 documents read")
        app.screenshot("reading-settings-start")
        app.compose.onNodeWithText(app.text(R.string.reading_unreadable)).assertDoesNotExist()
        closeSettings()

        app.compose.onNode(hasSetTextAction()).performClick()
        search("a")
        app.waitForText("The text of 5 documents has not been read yet. Matches may be missing.")
        app.compose.onNode(hasSetTextAction()).assertIsFocused()
        app.screenshot("reading-notice")

        letReadingReachTheLastPage()
        app.waitForText("The text of 1 document has not been read yet. Matches may be missing.")
        app.compose.onNode(hasSetTextAction()).assertIsFocused()
        app.screenshot("reading-notice-one")
        openSettings()
        showProgress("3 of 5 documents read")
        app.compose.onNodeWithText(app.text(R.string.reading_goes_on)).assertExists()
        app.compose.onNodeWithText("Car policy").assertExists()
        app.screenshot("reading-settings-locked")

        // The number follows while the settings are open.
        lastPage.complete(Unit)
        app.waitForText("4 of 5 documents read")
        app.compose.onNodeWithText(app.text(R.string.reading_goes_on)).assertDoesNotExist()
        app.compose.onNodeWithText(app.text(R.string.reading_unreadable)).assertExists()
        app.screenshot("reading-settings-done")
        closeSettings()
        app.waitForText("Car policy")
        // One PDF is unreadable, but nothing is unread any more.
        app.compose.onNodeWithText("not been read yet", substring = true).assertDoesNotExist()

        val notifications = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
        assertEquals(0, shadowOf(notifications).size())
    }

    @Test
    fun theNoticeGoes_withoutTheSearchFieldLosingTheFocus() {
        putALockedAndASlowPdf()
        app.openSampleArchive()
        app.compose.onNode(hasSetTextAction()).performClick()
        search("policy")
        letReadingReachTheLastPage()
        app.waitForTextPart("The text of 1 document has not been read yet")

        lastPage.complete(Unit)
        waitUntil { app.compose.onAllNodesWithText("not been read yet", substring = true).fetchSemanticsNodes().isEmpty() }
        app.compose.onNode(hasSetTextAction()).assertIsFocused()
        app.screenshot("reading-notice-gone")
    }

    @Test
    fun theListStaysWhereItIs_whenTheNoticeGoesWhileTheUserHasScrolledDown() {
        putALockedAndASlowPdf()
        app.openSampleArchive()
        repeat(12) { app.archive.addDocument("Insurance/Policy $it.pdf") }
        app.reloadArchive()
        search("policy")
        letReadingReachTheLastPage()
        app.waitForTextPart("The text of 1 document has not been read yet")
        val list = app.compose.onNode(hasScrollToNodeAction())
        // The field with the notice, three rows and four documents are further up.
        list.performScrollToIndex(8)
        app.compose.onNodeWithText("not been read yet", substring = true).assertIsNotDisplayed()
        fun shown() = app.compose.onAllNodesWithText("Policy ", substring = true).fetchSemanticsNodes()
            .associate { it.config[SemanticsProperties.Text] to it.boundsInRoot.top }
        val before = shown()
        assertTrue(before.size > 2)

        lastPage.complete(Unit)
        waitUntil { runs().all { it.state.isFinished } }
        assertEquals(before, shown())
        list.performScrollToNode(hasSetTextAction())
        app.compose.onNodeWithText("not been read yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutAnArchive_andWithAnEmptyOne_thereIsNothingToRead() {
        openSettings()
        app.compose.onNodeWithText(app.text(R.string.reading)).assertDoesNotExist()
        closeSettings()

        app.pickDirectory(R.string.setup_choose, app.backupLocation.uri)
        app.waitForText(app.text(R.string.no_documents))
        search("a")
        app.waitForText(app.text(R.string.no_matches))
        app.compose.onNodeWithText("not been read yet", substring = true).assertDoesNotExist()
        openSettings()
        showProgress(app.text(R.string.reading_empty))
        app.screenshot("reading-settings-empty")
    }

    @Test
    fun theSettingsStillShowTheNumbers_whenTheArchiveCannotBeRead_andThoseOfAnotherAfterwards() {
        app.openSampleArchive()
        letReadingStart()
        waitUntil { runs().all { it.state.isFinished } }
        app.archive.makeUnlistable()
        app.reloadDisturbedArchive()
        openSettings()
        showProgress("5 of 5 documents read")
        closeSettings()

        app.backupLocation.file("Letters").mkdir()
        app.backupLocation.file("Letters/Letter.pdf").writeBytes(samplePdf("Other letter"))
        app.pickDirectory(R.string.change_archive_location, app.backupLocation.uri)
        waitUntil { app.documentNames() == listOf("Letter.pdf") }
        openSettings()
        showProgress("0 of 1 document read")
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun theNoticeAndTheSettings_inGerman() {
        showStateInAllSizes("de", "Der Text von 1 Dokument ist noch nicht gelesen. Es können Treffer fehlen.", "3 von 5 Dokumenten gelesen")
    }

    @Test
    fun theNoticeAndTheSettings_inEnglish() {
        showStateInAllSizes("en", "The text of 1 document has not been read yet. Matches may be missing.", "3 of 5 documents read")
    }

    private fun showStateInAllSizes(language: String, notice: String, progress: String) {
        putALockedAndASlowPdf()
        app.openSampleArchive()
        letReadingReachTheLastPage()
        for ((scale, size) in listOf(1f to "", 2f to "-large-font")) {
            RuntimeEnvironment.setFontScale(scale)
            app.compose.activityRule.scenario.recreate()
            search("a")
            app.waitForText(notice)
            app.screenshot("reading-notice-$language$size")
            openSettings()
            showProgress(progress)
            app.screenshot("reading-settings-$language$size")
            app.compose.onNodeWithText("Insurance").performScrollTo()
            app.screenshot("reading-settings-$language$size-end")
            closeSettings()
        }
    }

    /** One PDF is locked. The oldest one fails at first, and then is not read before [lastPage]. */
    private fun putALockedAndASlowPdf() {
        app.pdfs.put("Car policypdf", "Never read")
        app.pdfs.put("Vaccination recordpdf", "Tetanus")
        app.pdfs.beforeReading = { title, _ ->
            when {
                title == "Car policypdf" -> throw UnreadablePdfException()
                app.readingClockAhead == 0L -> throw IOException()
                else -> lastPage.await()
            }
        }
    }

    /** A second run confirms that the locked PDF is unreadable. */
    private fun letReadingReachTheLastPage() {
        letReadingStart()
        waitForRetry()
        letRetryStart()
    }

    private val lastPage = CompletableDeferred<Unit>()

    /** Only one run reads at a time in the whole process, so one that waits would block the next test. */
    @After
    fun endTheReading() {
        lastPage.complete(Unit)
    }

    private fun openSettings() =
        app.compose.onNodeWithContentDescription(app.text(R.string.settings)).performClick()

    private fun closeSettings() = app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()

    private fun showProgress(text: String) {
        app.waitForText(text)
        app.compose.onNodeWithText(text).performScrollTo()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman() {
        app.pdfs.put("Scan", "Kabel")
        app.openSampleArchive()
        saveScan("Brief")
        letReadingStart()
        search("kabel")

        app.waitForText("Im Text gefunden (1)")
        waitForPassage("Gefunden auf Seite 1: Kabel")
        app.screenshot("text-search-german")
    }

    private fun saveScan(name: String) {
        app.finishScan()
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement(name)
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        waitUntil { "$name.pdf" in app.documentNames() }
        app.compose.waitForIdle()
    }

    private fun search(query: String) {
        app.compose.onNode(hasSetTextAction()).performTextReplacement(query)
    }

    /** What a screen reader says about it. */
    private fun waitForPassage(description: String) {
        app.waitForTextPart(" (1)")
        app.compose.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasContentDescription(description, substring = true))
    }

    private fun assertInOrder(vararg texts: String) {
        val tops = texts.map {
            app.compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(it))
            app.compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(tops.sorted(), tops)
    }

    private fun runs(): List<WorkInfo> = WorkManager.getInstance(RuntimeEnvironment.getApplication())
        .getWorkInfosForUniqueWork(WorkManagerReadingScheduler.NAME).get()

    /** Tells Android's scheduler that the battery is not low and the network has no data limit. */
    private fun letReadingStart() {
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED } }
        val run = runs().first { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(run.constraints.requiresBatteryNotLow())
        WorkManagerTestInitHelper.getTestDriver(RuntimeEnvironment.getApplication())!!.setAllConstraintsMet(run.id)
    }

    private fun waitForRetry() =
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.initialDelayMillis > 0 } }

    /** Lets the time pass, for WorkManager and for the run. */
    private fun letRetryStart() {
        app.readingClockAhead += 10 * 60_000L
        val retry = runs().single { it.state == WorkInfo.State.ENQUEUED }
        WorkManagerTestInitHelper.getTestDriver(RuntimeEnvironment.getApplication())!!.setInitialDelayMet(retry.id)
        letReadingStart()
    }

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        app.compose.waitForIdle()
        condition()
    }
}
