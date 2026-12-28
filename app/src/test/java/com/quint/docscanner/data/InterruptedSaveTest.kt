package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.acceptance.samplePdf
import com.quint.docscanner.reading.ReadingScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        scan = Uri.fromFile(temporaryFolder.newFile("scan.pdf").apply { writeBytes(samplePdf("Scan")) })
    }

    private fun repository(patienceMillis: Long = 500) = ArchiveRepository(
        context,
        readingScheduler = object : ReadingScheduler {
            override suspend fun schedule(archive: Uri) = Unit
        },
        savePatienceMillis = patienceMillis
    )

    private fun save(name: String = "Letter", folder: String = "Taxes", repository: ArchiveRepository = repository()) =
        runBlocking {
            repository.savePdf(scan, archive.uri, ArchiveFolder(folder), name, DocumentDetails(sender = "Musterwerke"))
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

        assertEquals(SavedScan("Letter.pdf", "Taxes", wasSavedBefore = false), saved)
        assertSavedOnce()
    }

    @Test
    fun savingUnderAnotherNameAfterThePdfGotItsName_saysWhereItIs() {
        loseTheAnswerToNaming()

        val saved = save(name = "Letter (2)", folder = "Receipts")

        assertEquals(SavedScan("Letter.pdf", "Taxes", wasSavedBefore = true), saved)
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
        writing.await(10, TimeUnit.SECONDS)
        val second = async(Dispatchers.IO) { save() }
        delay(200)
        proceed.countDown()

        first.await()
        second.await()
        assertSavedOnce()
    }
}
