package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.acceptance.samplePdf
import com.quint.docscanner.backup.BackupStorage
import com.quint.docscanner.reading.ReadingScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Saving a scan is cut off, by a lost connection or because Android ends the app. */
@RunWith(AndroidJUnit4::class)
class InterruptedSaveTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var archive: SampleArchive
    private lateinit var scan: Uri

    @Before
    fun setUp() {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        context.contentResolver.takePersistableUriPermission(
            archive.uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        scan = Uri.fromFile(temporaryFolder.newFile().apply { writeBytes(samplePdf("Scan")) })
    }

    private fun repository() = ArchiveRepository(
        context,
        readingScheduler = object : ReadingScheduler {
            override suspend fun schedule(archive: Uri) = Unit
        },
        savePatienceMillis = 500
    )

    private fun save(name: String = "Letter", folder: String = "Taxes") =
        runBlocking {
            repository().savePdf(scan, archive.uri, ArchiveFolder(folder), name, DocumentDetails(sender = "Musterwerke"))
        }

    private fun documents() = runBlocking {
        repository().listDocuments(archive.uri, ArchiveFolder("Taxes")).entries
    }

    private fun unfinished() = archive.fileNames("Taxes").filter { it.endsWith(".docscanner-part") }

    private fun assertSavedOnce() {
        assertEquals(listOf("Letter.pdf"), archive.fileNames("Taxes").filter { it.startsWith("Letter") })
        assertArrayEquals(samplePdf("Scan"), archive.file("Taxes/Letter.pdf").readBytes())
        assertEquals("Musterwerke", documents().single { it.name == "Letter.pdf" }.sender)
    }

    @Test
    fun whileThePdfArrives_noDocumentHasItsName() {
        var namesMeanwhile = emptySet<String>()
        archive.storage.beforeRenaming = { namesMeanwhile = archive.fileNames("Taxes") }

        save()

        assertFalse("Letter.pdf" in namesMeanwhile)
        assertSavedOnce()
        assertEquals(emptyList<String>(), unfinished())
    }

    /** What Android leaves when it ends the app is the same: an unfinished file. */
    @Test
    fun afterALostConnection_theScanCanBeSavedUnderTheSameName() {
        archive.storage.onWrite = { archive.storage.isUnreachable = true }

        val error = assertThrows(ArchiveException::class.java) { save() }

        assertEquals(context.getString(R.string.cause_pdf_not_saved), error.text.resolve(context.resources))
        assertFalse("Letter.pdf" in archive.fileNames("Taxes"))
        assertEquals(1, unfinished().size)
        archive.storage.onWrite = {}
        archive.storage.isUnreachable = false
        save()
        assertSavedOnce()
        assertEquals(emptyList<String>(), unfinished())
    }

    @Test
    fun aPdfThatDoesNotArrive_isNotKept() {
        archive.storage.losesPdfs = true

        assertThrows(ArchiveException::class.java) { save() }

        assertFalse("Letter.pdf" in archive.fileNames("Taxes"))
        assertEquals(emptyList<String>(), unfinished())
    }

    @Test
    fun anUnfinishedFile_isNotListedAndRemoved() {
        archive.addDocument("Taxes/1234.docscanner-part")

        assertTrue(documents().none { it.name.endsWith(".docscanner-part") })
        assertEquals(emptyList<String>(), unfinished())
    }

    @Test
    fun aFileThatIsBeingWritten_isNotRemovedByAReload() {
        var leftMeanwhile = 0
        archive.storage.onWrite = {
            documents()
            leftMeanwhile = unfinished().size
        }

        save()

        assertEquals(1, leftMeanwhile)
        assertSavedOnce()
    }

    /** As if Android had ended the app just after the PDF got its name. */
    private fun loseTheAnswerToNaming() {
        archive.storage.beforeRenaming = {
            archive.storage.losesOnlyAnswers = true
            archive.storage.fails = { true }
        }
        assertThrows(ArchiveException::class.java) { save() }
        archive.storage.beforeRenaming = {}
        archive.storage.fails = { false }
        assertTrue("Letter.pdf" in archive.fileNames("Taxes"))
    }

    @Test
    fun savingAgainAfterThePdfGotItsName_makesNoSecondCopy() {
        loseTheAnswerToNaming()

        val saved = save()

        assertEquals(SavedScan("Letter.pdf", "Taxes", isElsewhere = false), saved)
        assertSavedOnce()
    }

    /** Another row would have the text read again and the PDF backed up again. */
    @Test
    fun savingAgainAPdfThatWasListedMeanwhile_keepsItsRow() {
        loseTheAnswerToNaming()
        val listed = documents().single { it.name == "Letter.pdf" }.metadataId

        save()

        assertEquals(listed, documents().single { it.name == "Letter.pdf" }.metadataId)
        assertSavedOnce()
    }

    @Test
    fun savingUnderAnotherNameAfterThePdfGotItsName_saysWhereItIs() {
        loseTheAnswerToNaming()

        val saved = save(name = "Letter (2)", folder = "Receipts")

        assertEquals(SavedScan("Letter.pdf", "Taxes", isElsewhere = true), saved)
        assertEquals(emptySet<String>(), archive.fileNames("Receipts"))
        assertSavedOnce()
    }

    @Test
    fun anotherDocumentOfThatName_isNotTakenForTheScan() {
        loseTheAnswerToNaming()
        archive.file("Taxes/Letter.pdf").writeBytes(samplePdf("Other"))

        val error = assertThrows(ArchiveException::class.java) { save() }

        assertEquals(context.getString(R.string.cause_name_taken, "Letter.pdf"), error.text.resolve(context.resources))
    }

    @Test
    fun aNameThatIsTakenWhileThePdfArrives_isNotTakenOver() {
        archive.storage.onWrite = { archive.addDocument("Taxes/Letter.pdf") }

        val error = assertThrows(ArchiveException::class.java) { save() }

        assertEquals(context.getString(R.string.cause_name_taken, "Letter.pdf"), error.text.resolve(context.resources))
        assertArrayEquals(samplePdf("Letter.pdf"), archive.file("Taxes/Letter.pdf").readBytes())
    }

    /** With "Don't keep activities", the save of the old screen goes on while the new one offers the scan. */
    @Test
    fun savingWhileTheSameScanIsStillBeingSaved_makesOneCopy() = runBlocking {
        val writing = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        archive.storage.onWrite = {
            writing.countDown()
            proceed.await(10, TimeUnit.SECONDS)
        }
        val first = async(Dispatchers.IO) { save() }
        assertTrue(writing.await(10, TimeUnit.SECONDS))
        val second = async(Dispatchers.IO) { save() }
        // Time to reach its turn, which does not come while the first one is writing.
        assertNull(withTimeoutOrNull(1_000) { second.await() })
        proceed.countDown()

        assertEquals(SavedScan("Letter.pdf", "Taxes", isElsewhere = false), first.await())
        assertEquals(SavedScan("Letter.pdf", "Taxes", isElsewhere = false), second.await())
        assertEquals(1, archive.storage.writes)
        assertSavedOnce()
    }

    /** A storage provider may alter a name, which the app then does not learn if the answer is lost. */
    @Test
    fun aPdfThatHasAnotherNameThanAskedFor_isNotSavedASecondTime() {
        loseTheAnswerToNaming()
        assertTrue(archive.file("Taxes/Letter.pdf").renameTo(archive.file("Taxes/Letter_.pdf")))

        val saved = save()

        assertEquals(SavedScan("Letter_.pdf", "Taxes", isElsewhere = true), saved)
        assertEquals(listOf("Letter_.pdf"), archive.fileNames("Taxes").filter { it.startsWith("Letter") })
    }

    /** Network drives refuse some characters, which would be noticed only after the whole PDF was sent. */
    @Test
    fun charactersThatNetworkDrivesRefuse_areLeftOutOfTheName() {
        val saved = save(name = "Bill 12:30 why?*.PDF")

        assertEquals(SavedScan("Bill 12-30 why.PDF", "Taxes", isElsewhere = false), saved)
        assertTrue("Bill 12-30 why.PDF" in archive.fileNames("Taxes"))
    }

    @Test
    fun slashesAndQuotationMarks_doNotEndUpInTheName() {
        val saved = save(name = "\"Bill 1/2.pdf\"")

        assertEquals(SavedScan("Bill 1-2.pdf", "Taxes", isElsewhere = false), saved)
    }

    @Test
    fun aNameWithNothingBeforeTheExtension_isRefusedAsEmpty() {
        listOf("??", ".pdf", "?.pdf", "-.pdf", "/.pdf", "?.pdf?").forEach { name ->
            val error = assertThrows(name, ArchiveException::class.java) { save(name = name) }

            assertEquals(context.getString(R.string.cause_document_name_empty), error.text.resolve(context.resources))
        }
        assertTrue(archive.fileNames("Taxes").none { it.equals(".pdf", ignoreCase = true) })
    }

    @Test
    fun suchCharactersJustBeforeTheExtension_leaveNoTrace() {
        assertEquals("Bill.pdf", save(name = "Bill ?.pdf").name)
    }

    @Test
    fun aColonJustBeforeTheExtension_leavesNoTrace() {
        assertEquals("Bill.PDF", save(name = "Bill:.PDF").name)
    }

    /** Such a space comes with text pasted from elsewhere. */
    @Test
    fun noBreakSpacesAtTheEnd_leaveNoTraceEither() {
        assertEquals("Bill.pdf", save(name = "Bill ?.pdf\u00A0").name)
        listOf("Letter:.pdf\u00A0", "Letter -\u00A0", "Letter\u00A0.pdf", "Letter ?.pdf\u00A0?").forEach { name ->
            assertEquals(name, "Letter.pdf", DocumentNamePolicy.normalizePdfName(DocumentNamePolicy.cleanScanName(name)))
        }
        assertThrows(ArchiveException::class.java) { save(name = "\u00A0-\u00A0") }
    }

    /** CIFS Documents Provider may go on sending an unfinished file, or pretend to delete it. */
    @Test
    fun whileDeletingTheOldUnfinishedFileOnlyPretendsToWork_theScanCanBeSavedAgain() {
        saveWithAnOldFileThatStays(pretendsDeleting = true)
    }

    @Test
    fun whileDeletingTheOldUnfinishedFileIsRefused_theScanCanBeSavedAgain() {
        saveWithAnOldFileThatStays(pretendsDeleting = false)
    }

    private fun saveWithAnOldFileThatStays(pretendsDeleting: Boolean) {
        archive.storage.onWrite = { archive.storage.isUnreachable = true }
        assertThrows(ArchiveException::class.java) { save() }
        archive.storage.onWrite = {}
        archive.storage.isUnreachable = false
        archive.storage.undeletable += "Taxes/${unfinished().single()}"
        archive.storage.pretendsDeleting = pretendsDeleting

        save()

        assertSavedOnce()
        assertEquals(1, unfinished().size)
    }

    @Test
    fun aFailureOfAnyKind_isToldInTheLanguageOfTheApp() {
        archive.storage.onWrite = { throw IllegalStateException("Technical text") }

        val error = assertThrows(ArchiveException::class.java) { save() }

        assertEquals(context.getString(R.string.cause_pdf_not_saved), error.text.resolve(context.resources))
    }

    @Test
    fun whicheverAccessIsTheFirstToFail_savingAgainMakesOneWholeCopy() = failEachAccess(losesOnlyAnswers = false)

    @Test
    fun whicheverAnswerIsTheFirstToGetLost_savingAgainMakesOneWholeCopy() = failEachAccess(losesOnlyAnswers = true)

    /** Each round saves a scan of its own, and lets one access more work than the round before. */
    private fun failEachAccess(losesOnlyAnswers: Boolean) {
        var accessesThatWork = 0
        do {
            val content = samplePdf("Scan $accessesThatWork")
            scan = Uri.fromFile(temporaryFolder.newFile().apply { writeBytes(content) })
            val name = "Round $accessesThatWork"
            var accesses = 0
            archive.storage.losesOnlyAnswers = losesOnlyAnswers
            archive.storage.fails = { accesses++ >= accessesThatWork }
            val hasFailed = runCatching { save(name) }.isFailure
            val file = archive.file("Taxes/$name.pdf")
            assertTrue("After $accessesThatWork", !file.exists() || file.readBytes().contentEquals(content))
            archive.storage.fails = { false }
            save(name)
            assertArrayEquals("After $accessesThatWork", content, file.readBytes())
            assertEquals(listOf("$name.pdf"), archive.fileNames("Taxes").filter { it.startsWith("$name.") || it.startsWith("$name (") })
            accessesThatWork++
        } while (hasFailed)
        documents()
        assertEquals(emptyList<String>(), unfinished())
    }

    /** As on the FRITZ!Box. */
    @Test
    fun aPdfThatArrivesLittleByLittle_isWaitedFor() {
        archive.storage.arrivingBytes = samplePdf("Scan").size / 3L

        save()

        assertSavedOnce()
    }

    /** A restore looks into the folder and deletes what an interrupted run has left there. */
    @Test
    fun aFileThatIsBeingWritten_isNotRemovedByARestore() {
        var leftMeanwhile = 0
        archive.storage.onWrite = {
            runBlocking { BackupStorage(context.contentResolver, archive.uri).deleteUnfinishedIn("Taxes") }
            leftMeanwhile = unfinished().size
        }

        save()

        assertEquals(1, leftMeanwhile)
        assertSavedOnce()
    }
}
