package com.quint.docscanner.backup

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.SampleBackupLocation
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.ui.theme.PaperDark
import com.quint.docscanner.ui.theme.PaperLight
import com.quint.docscanner.ui.theme.PlumDark
import com.quint.docscanner.ui.theme.PlumLight
import com.quint.docscanner.ui.theme.folderAccentColor
import com.quint.docscanner.ui.theme.folderEdgeColor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.LocalDate

/** The page that a run puts next to the PDFs. `scripts/backup_page.test.mjs` tests its search and orders. */
@RunWith(AndroidJUnit4::class)
class BackupPageTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var archive: SampleArchive
    private lateinit var location: SampleBackupLocation
    private lateinit var repository: ArchiveRepository
    private lateinit var backup: ArchiveBackup

    @Before
    fun openArchive() = runBlocking {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        location = SampleBackupLocation(temporaryFolder.root)
        repository = ArchiveRepository(app)
        backup = ArchiveBackup(app, IdleScheduler, PATIENCE)
        app.contentResolver.takePersistableUriPermission(archive.uri, ACCESS)
        repository.selectArchiveRoot(archive.uri)
    }

    @Test
    fun afterARun_thePageShowsWhatTheDataFileSays() = runBlocking {
        repository.updateDocumentDetails(
            archive.uri, document("Car policy"), DocumentDetails(LocalDate.of(2026, 3, 1), "invoice", "Müller & Söhne")
        )
        backUpEverything()

        val page = location.pageData()
        assertEquals(repository.rootName(archive.uri), page.getString("archive"))
        assertEquals(JSONObject(location.file(BackupData.FILE_NAME).readText()).getString("savedAt"), page.getString("savedAt"))
        assertEquals(
            listOf("Insurance" to "BLUE", "Medical" to "GREEN", "Receipts" to "YELLOW", "Taxes" to "RED"),
            page.getJSONArray("folders").objects().map { it.getString("name") to it.getString("color") }
        )
        assertEquals(location.files(), documents().map { it.getString("path") }.toSet())
        val policy = documents().single { it.getString("name") == "Car policy.pdf" }
        assertEquals("Insurance", policy.getString("folder"))
        assertEquals("2026-03-01", policy.getString("documentDate"))
        // As the filters of the app count it.
        assertEquals("Rechnung", policy.getString("kind"))
        assertEquals("Müller & Söhne", policy.getString("sender"))
        assertTrue(status().outstanding.isEmpty())
    }

    @Test
    fun aRunWithoutChanges_leavesThePageAlone_andADeletedOneComesBack() = runBlocking {
        backUpEverything()
        val before = page().readText()
        val writes = location.storage.writes

        assertTrue(run())
        assertEquals(writes, location.storage.writes)

        page().delete()
        assertTrue(run())
        assertEquals(before, page().readText())
    }

    @Test
    fun changesReachThePage_andTheTrashDoesNot() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, INSURANCE, document("Car policy"), "Car")
        repository.deleteDocument(archive.uri, INSURANCE, document("Home contents"))
        repository.updateFolderColor(archive.uri, INSURANCE, FolderColor.PINK)

        assertTrue(run())

        val inInsurance = documents().filter { it.getString("folder") == "Insurance" }
        assertEquals(listOf("Insurance/Car.pdf"), inInsurance.map { it.getString("path") })
        assertEquals("PINK", location.pageData().getJSONArray("folders").objects().first().getString("color"))
    }

    @Test
    fun aBackupFromBeforeThePage_getsOne() = runBlocking {
        backUpEverything()
        // As the update leaves it.
        page().delete()
        val dao = ArchiveDatabase.getInstance(app).backupDao()
        dao.putLocation(dao.location(archive.uri.toString())!!.copy(savedPageVersion = null))

        // This is what makes the app start a run.
        assertTrue(status().outstanding.single() is OutstandingChange.Page)
        assertEquals(0, status().waitingDocuments)
        assertTrue(run())

        assertTrue(page().exists())
        assertTrue(status().outstanding.isEmpty())
    }

    @Test
    fun ifThePageCannotBeReplaced_theDocumentsCountAndItIsTriedAgain() = runBlocking {
        backUpEverything()
        location.storage.undeletable += BackupPage.FILE_NAME
        saveScan("Letter")

        assertFalse(run())

        assertTrue(location.file("Insurance/Letter.pdf").exists())
        assertEquals(0, status().waitingDocuments)
        assertNull(status().problem)
        assertTrue(status().outstanding.single() is OutstandingChange.Page)

        location.storage.undeletable -= BackupPage.FILE_NAME
        assertTrue(run())
        assertTrue(documents().any { it.getString("path") == "Insurance/Letter.pdf" })
        assertEquals(setOf(BackupData.FILE_NAME, BackupPage.FILE_NAME), filesNextToTheFolders())
    }

    @Test
    fun aFileOfTheUserWithTheNameOfThePage_stays() = runBlocking {
        page().writeText("<!doctype html><title>Mine</title>")

        backUpEverything()
        saveScan("Letter")
        assertTrue(run())

        assertEquals("<!doctype html><title>Mine</title>", page().readText())
        assertTrue(location.pageData("DocScanner (2).html").getJSONArray("documents").length() == 6)
        assertEquals(
            setOf(BackupData.FILE_NAME, BackupPage.FILE_NAME, "DocScanner (2).html"), filesNextToTheFolders()
        )
    }

    @Test
    fun aPageWithANumber_keepsItsNameWhenTheOtherFileIsGone() = runBlocking {
        page().writeText("<!doctype html><title>Mine</title>")
        backUpEverything()
        page().delete()
        saveScan("Letter")

        assertTrue(run())

        assertEquals(setOf(BackupData.FILE_NAME, "DocScanner (2).html"), filesNextToTheFolders())
        assertEquals(6, location.pageData("DocScanner (2).html").getJSONArray("documents").length())
    }

    @Test
    fun anUnreadableFileWithASimilarName_doesNotHoldUpThePage() = runBlocking {
        backUpEverything()
        location.file("DocScanner (2).html").writeText("locked on the PC")
        location.storage.unreadable += "DocScanner (2).html"
        saveScan("Letter")

        assertTrue(run())

        assertEquals(6, documents().size)
    }

    @Test
    fun aPageThatCouldNotBeReplaced_stillLinksToFilesThatAreThere() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, INSURANCE, document("Car policy"), "Car")
        location.storage.undeletable += BackupPage.FILE_NAME

        assertFalse(run())

        assertTrue(location.file("Insurance/Car.pdf").exists())
        documents().forEach { assertTrue(location.file(it.getString("path")).exists()) }

        location.storage.undeletable -= BackupPage.FILE_NAME
        assertTrue(run())
        assertFalse(location.file("Insurance/Car policy.pdf").exists())
        documents().forEach { assertTrue(location.file(it.getString("path")).exists()) }
    }

    @Test
    fun ifTheFirstBackupIsStopped_thePageShowsWhatHadArrivedByTheNext() = runBlocking {
        backup.chooseLocation(location.uri)
        // The data file twice, a page without documents, and two PDFs.
        location.storage.writesLeft = 4
        assertFalse(run())
        location.storage.isUnreachable = false
        location.storage.writesLeft = null
        val arrived = location.files().filter { it.endsWith(".pdf") }.toSet()
        assertTrue("$arrived", arrived.isNotEmpty() && arrived.size < 5)

        // Nothing more arrives, but the page does.
        location.storage.failsWhenNamingPdf = true
        assertFalse(run())
        location.storage.isUnreachable = false

        assertEquals(arrived, documents().map { it.getString("path") }.toSet())
    }

    @Test
    fun aNameThatLooksLikeCode_staysAName() = runBlocking {
        repository.updateDocumentDetails(
            archive.uri, document("Car policy"), DocumentDetails(sender = "</script><script>alert(1)</script> {{hash}}")
        )
        backUpEverything()

        assertFalse("<script>alert" in page().readText())
        assertEquals(
            "</script><script>alert(1)</script> {{hash}}",
            documents().single { it.getString("name") == "Car policy.pdf" }.getString("sender")
        )
    }

    @Test
    fun thePage_hasTheColoursOfTheApp_andLoadsNothing() {
        val template = app.assets.open("backup-page.html").use { it.readBytes().decodeToString() }
        val (light, dark) = template.substringAfter("<style>").substringBefore("</style>")
            .split("@media(prefers-color-scheme:dark)")
        for ((css, schemes) in listOf(light to listOf(PaperLight, PlumLight), dark to listOf(PaperDark, PlumDark))) {
            schemes.forEach { scheme ->
                val used = with(scheme) {
                    mapOf(
                        "bg" to background, "card" to surfaceContainerLow, "bar" to surfaceContainer,
                        "high" to surfaceContainerHighest, "main" to primary, "tint" to primaryContainer,
                        "ontint" to onPrimaryContainer, "text" to onBackground, "soft" to onSurfaceVariant,
                        "line" to outlineVariant, "outline" to outline
                    )
                }
                val expected = used.entries.joinToString(";") { (name, color) -> "--$name:${color.hex()}" }
                assertTrue(expected, expected in css)
            }
        }
        FolderColor.entries.forEach { color ->
            assertTrue("--$color:${folderAccentColor(color, dark = false).hex()}" in light)
            assertTrue("--$color:${folderAccentColor(color, dark = true).hex()}" in dark)
            for ((css, isDark) in listOf(light to false, dark to true)) {
                val edge = Regex("--edge-$color:(#[0-9A-F]{6})").find(css)?.groupValues?.get(1)
                    ?: folderAccentColor(color, isDark).hex()
                assertEquals(folderEdgeColor(color, isDark).hex(), edge)
            }
        }
        assertTrue("default-src 'none'" in template)
        // The namespace of its symbols is only a name.
        assertEquals(listOf("http://www.w3.org/2000/svg"), Regex("https?://[^\"' ]+").findAll(template).map { it.value }.toList())
    }

    private fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)

    private fun page() = location.file(BackupPage.FILE_NAME)

    private fun documents() = location.pageData().getJSONArray("documents").objects()

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private fun filesNextToTheFolders() =
        location.directory.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()

    private suspend fun backUpEverything() {
        backup.chooseLocation(location.uri)
        assertTrue(run())
    }

    private suspend fun run() = BackupRunner(app, PATIENCE).run()

    private suspend fun status() = backup.status.first()!!

    private suspend fun document(title: String): ArchiveDocument =
        repository.listDocuments(archive.uri, INSURANCE).entries.single { it.name == "$title.pdf" }

    private suspend fun saveScan(name: String) {
        val scan = temporaryFolder.newFile().apply { writeText("%PDF $name") }
        repository.savePdf(Uri.fromFile(scan), archive.uri, INSURANCE, name, DocumentDetails())
    }

    private companion object {
        const val PATIENCE = 1_000L
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val INSURANCE = ArchiveFolder("Insurance")
    }
}
